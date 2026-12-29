/*
 * Wire
 * Copyright (C) 2024 Wire Swiss GmbH
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see http://www.gnu.org/licenses/.
 */

package com.wire.kalium.logic

import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.UserSessionScope
import com.wire.kalium.logic.feature.UserSessionScopeProvider
import com.wire.kalium.logic.feature.UserSessionScopeProviderImpl
import com.wire.kalium.logic.feature.asset.AudioNormalizedLoudnessBuilder
import com.wire.kalium.logic.feature.asset.AudioNormalizedLoudnessBuilderImpl
import com.wire.kalium.logic.feature.call.GlobalCallManager
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.network.NetworkStateObserverImpl
import com.wire.kalium.logic.sync.WorkSchedulerProvider
import com.wire.kalium.logic.sync.WorkSchedulerProviderImpl
import com.wire.kalium.logic.util.PlatformContext
import com.wire.kalium.network.NetworkStateObserver
import com.wire.kalium.persistence.db.GlobalDatabaseBuilder
import com.wire.kalium.persistence.db.PlatformDatabaseData
import com.wire.kalium.persistence.db.StorageData
import com.wire.kalium.persistence.db.globalDatabaseProvider
import com.wire.kalium.persistence.kmmSettings.GlobalPrefProvider
import com.wire.kalium.usernetwork.di.PlatformUserAuthenticatedNetworkProvider
import com.wire.kalium.usernetwork.di.UserAuthenticatedNetworkProvider
import com.wire.kalium.util.KaliumDispatcherImpl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.File

/**
 * @sample samples.logic.CoreLogicSamples.versionedAuthScope
 */
public actual class CoreLogic(
    rootPath: String,
    kaliumConfigs: KaliumConfigs,
    userAgent: String,
    useInMemoryStorage: Boolean = false,
    private val userAuthenticatedNetworkProvider: UserAuthenticatedNetworkProvider = PlatformUserAuthenticatedNetworkProvider(),
    resources: KaliumResources,
) : CoreLogicCommon(
    rootPath = rootPath,
    kaliumConfigs = kaliumConfigs,
    userAgent = userAgent,
    platformHttpEngineConfig = resources.platformHttpEngineConfig,
) {

    public constructor(
        rootPath: String,
        kaliumConfigs: KaliumConfigs,
        userAgent: String,
        useInMemoryStorage: Boolean = false,
        userAuthenticatedNetworkProvider: UserAuthenticatedNetworkProvider = PlatformUserAuthenticatedNetworkProvider(),
    ) : this(rootPath, kaliumConfigs, userAgent, useInMemoryStorage, userAuthenticatedNetworkProvider, KaliumResources {})

    actual override val globalPreferences: GlobalPrefProvider =
        GlobalPrefProvider(
            rootPath = rootPath,
            shouldEncryptData = kaliumConfigs.shouldEncryptData()
        )

    actual override val globalDatabaseBuilder: GlobalDatabaseBuilder = globalDatabaseProvider(
        platformDatabaseData = PlatformDatabaseData(
            storageData = if (useInMemoryStorage) {
                StorageData.InMemory
            } else {
                StorageData.FileBacked(File("$rootPath/global-storage"))
            }
        ),
        passphrase = null,
        queriesContext = KaliumDispatcherImpl.io
    )

    private val lifecycleLock = Any()
    private var shutdownResult: CompletableDeferred<Result<Unit>>? = null
    private var initializedGlobalScope: GlobalKaliumScope? = null

    internal override val globalKaliumScope: GlobalKaliumScope
        get() = synchronized(lifecycleLock) {
            check(shutdownResult == null) { "CoreLogic has been shut down" }
            super.globalKaliumScope.also { initializedGlobalScope = it }
        }

    public actual override fun getSessionScope(userId: UserId): UserSessionScope =
        userSessionScopeProvider.value.getOrCreate(userId)

    actual override suspend fun deleteSessionScope(userId: UserId): Unit = releaseSessionScope(userId)

    /**
     * Fully close an account after the host has cancelled and joined its users and collectors: stops its work and
     * closes its crypto clients, network and database, so another process can use the account. [getSessionScope]
     * opens it again. The scope is forgotten even if closing fails; the failure is rethrown.
     */
    public suspend fun releaseSessionScope(userId: UserId): Unit = withContext(NonCancellable) {
        val provider = userSessionScopeProvider.value
        try {
            provider.get(userId)?.closeAccountResources()
        } finally {
            provider.delete(userId)
        }
    }

    public actual override val networkStateObserver: NetworkStateObserver =
        kaliumConfigs.mockNetworkStateObserver ?: NetworkStateObserverImpl()
    private val callScope = CoroutineScope(KaliumDispatcherImpl.io)
    actual override val globalCallManager: GlobalCallManager = GlobalCallManager(
        scope = callScope,
        networkStateObserver = networkStateObserver,
        platformContext = PlatformContext(),
    )

    actual override val workSchedulerProvider: WorkSchedulerProvider = WorkSchedulerProviderImpl()
    private val sessions = lazy(lifecycleLock) {
        UserSessionScopeProviderImpl(
            authenticationScopeProvider,
            rootPathsProvider,
            getGlobalScope(),
            kaliumConfigs,
            globalPreferences,
            globalCallManager,
            globalDatabaseBuilder,
            userStorageProvider,
            userAuthenticatedNetworkProvider,
            networkStateObserver,
            logoutCallbackManager,
            userAgent,
            useInMemoryStorage,
            syncShutdownCoordinator,
        )
    }
    actual override val userSessionScopeProvider: Lazy<UserSessionScopeProvider> = sessions
    public actual override val audioNormalizedLoudnessBuilder: AudioNormalizedLoudnessBuilder = AudioNormalizedLoudnessBuilderImpl()

    /**
     * Cancels this JVM instance's managed scopes and releases its databases without logging out or deleting data.
     * Shared file storage stays open until its last owner releases it. Cached in-memory account data survives.
     *
     * Call from a host-owned coroutine after stopping external operations and observers. A coroutine owned by
     * this instance cannot wait for its own shutdown. Concurrent and repeated calls share the same outcome.
     * A timeout draining account work is reported as an [IllegalStateException] after remaining cleanup runs.
     */
    public suspend fun shutdown(): Unit = withContext(NonCancellable + KaliumDispatcherImpl.io) {
        val result = CompletableDeferred<Result<Unit>>()
        val shared = synchronized(lifecycleLock) { shutdownResult ?: result.also { shutdownResult = it } }
        if (shared === result) {
            val outcome = runCatching {
                try {
                    releaseResources()
                } catch (failure: CancellationException) {
                    // A child timeout during non-cancellable cleanup must not cancel the host's coroutine.
                    throw IllegalStateException("CoreLogic shutdown could not finish all cleanup", failure)
                }
            }
            result.complete(outcome)
        }
        shared.await().getOrThrow()
    }

    private suspend fun releaseResources() {
        val accounts = if (sessions.isInitialized()) sessions.value.beginShutdown() else emptyMap()
        val failures = mutableListOf<Throwable>()
        suspend fun cleanup(block: suspend () -> Unit) {
            runCatching { block() }.onFailure(failures::add)
        }

        initializedGlobalScope?.cancel()
        callScope.cancel()
        accounts.values.forEach { it.cancel() }
        cleanup { stopSyncForRestart() }
        cleanup { initializedGlobalScope?.coroutineContext?.job?.join() }
        cleanup { callScope.coroutineContext.job.join() }
        for ((userId, scope) in accounts) {
            cleanup { scope.stopAccountWork() }
            cleanup { sessions.value.delete(userId) }
        }
        cleanup { globalDatabaseBuilder.close() }
        failures.firstOrNull()?.let { first ->
            failures.drop(1).forEach(first::addSuppressed)
            throw first
        }
    }
}

@Suppress("MayBeConst")
internal actual val clientPlatform: String = "jvm"
