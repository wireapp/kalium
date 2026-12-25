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
@file:Suppress("konsist.useCasesShouldNotAccessDaoLayerDirectly", "konsist.useCasesShouldNotAccessNetworkLayerDirectly")

package com.wire.kalium.logic.feature

import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.GlobalKaliumScope
import com.wire.kalium.logic.configuration.ClientConfigImpl
import com.wire.kalium.logic.data.asset.AssetsStorageFolder
import com.wire.kalium.logic.data.asset.CacheFolder
import com.wire.kalium.logic.data.asset.DBFolder
import com.wire.kalium.logic.data.asset.DataStoragePaths
import com.wire.kalium.logic.data.id.toApi
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.di.RootPathsProvider
import com.wire.kalium.logic.di.account.AccountInputs
import com.wire.kalium.logic.di.account.UserAgent
import com.wire.kalium.logic.feature.auth.AuthenticationScopeProvider
import com.wire.kalium.logic.feature.auth.LogoutCallback
import com.wire.kalium.logic.feature.call.GlobalCallManager
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.sync.SyncShutdownCoordinator
import com.wire.kalium.network.NetworkStateObserver
import com.wire.kalium.persistence.db.GlobalDatabaseBuilder
import com.wire.kalium.persistence.kmmSettings.GlobalPrefProvider
import com.wire.kalium.usernetwork.di.UserAuthenticatedNetworkProvider
import com.wire.kalium.userstorage.di.DatabaseStorageType
import com.wire.kalium.userstorage.di.PlatformUserStorageProperties
import com.wire.kalium.userstorage.di.UserStorageProvider
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

@Suppress("LongParameterList")
internal actual open class UserSessionScopeProviderImpl(
    private val authenticationScopeProvider: AuthenticationScopeProvider,
    private val rootPathsProvider: RootPathsProvider,
    private val globalScope: GlobalKaliumScope,
    private val kaliumConfigs: KaliumConfigs,
    private val globalPreferences: GlobalPrefProvider,
    private val globalCallManager: GlobalCallManager,
    private val globalDatabaseBuilder: GlobalDatabaseBuilder,
    private val userStorageProvider: UserStorageProvider,
    private val userAuthenticatedNetworkProvider: UserAuthenticatedNetworkProvider,
    private val networkStateObserver: NetworkStateObserver,
    private val logoutCallback: LogoutCallback,
    userAgent: String,
    private val useInMemoryDatabase: Boolean,
    private val syncShutdownCoordinator: SyncShutdownCoordinator,
) : UserSessionScopeProviderCommon(
    globalCallManager,
    userStorageProvider,
    { userId -> userAuthenticatedNetworkProvider.remove(userId.toApi()) },
    userAgent,
    onStorageRemoved = { if (!useInMemoryDatabase) it.database.close() },
    closeLoggedOut = ::closeCryptoOfLoggedOut
),
    UserSessionScopeProvider {

    actual override fun getOrCreate(userId: UserId): UserSessionScope {
        if (!useInMemoryDatabase) discardInvalidatedSession(userId)
        return super<UserSessionScopeProviderCommon>.getOrCreate(userId)
    }

    actual override fun get(userId: UserId): UserSessionScope? {
        if (!useInMemoryDatabase) discardInvalidatedSession(userId)
        return super<UserSessionScopeProviderCommon>.get(userId)
    }

    private fun discardInvalidatedSession(userId: UserId) {
        // Both local caches reference the wiped database. Detach them together before a new scope can open.
        val (stale, calls) = userScopeStorage.block { scopes ->
            val scope = scopes[userId] ?: return@block null
            val database = scope.graph.userStorage.database
            if (!database.isClosed && !database.isWiping) return@block null
            scopes.remove(userId)
            scope to globalCallManager.detachCallManager(userId)
        } ?: return
        stale.cancel()
        if (calls != null) globalScope.launch(start = CoroutineStart.UNDISPATCHED) { calls.cancelJobs() }
    }

    override fun create(userId: UserId): UserSessionScope {
        val rootAccountPath = rootPathsProvider.rootAccountPath(userId)
        val rootStoragePath = "$rootAccountPath/storage"
        val databaseInfo = if (useInMemoryDatabase) {
            DatabaseStorageType.InMemory
        } else {
            DatabaseStorageType.FiledBacked(
                File(rootStoragePath)
            )
        }
        val rootFileSystemPath = AssetsStorageFolder("$rootStoragePath/files")
        val rootCachePath = CacheFolder("$rootAccountPath/cache")
        val dbPath = DBFolder("$rootAccountPath/database")
        val dataStoragePaths = DataStoragePaths(rootFileSystemPath, rootCachePath, dbPath)
        return UserSessionScope(
            AccountInputs(
                userId = userId,
                userAgent = UserAgent(userAgent),
                kaliumConfigs = kaliumConfigs,
                clientConfig = ClientConfigImpl(),
                globalScope = globalScope,
                globalCallManager = globalCallManager,
                globalPreferences = globalPreferences,
                globalDatabase = globalDatabaseBuilder,
                authenticationScopeProvider = authenticationScopeProvider,
                rootPathsProvider = rootPathsProvider,
                dataStoragePaths = dataStoragePaths,
                userStorageProvider = userStorageProvider,
                platformUserStorageProperties = PlatformUserStorageProperties(rootPathsProvider.rootPath, databaseInfo),
                networkProvider = userAuthenticatedNetworkProvider,
                networkStateObserver = networkStateObserver,
                syncShutdownCoordinator = syncShutdownCoordinator,
                userSessionScopeProvider = this,
                logoutCallback = logoutCallback,
            )
        )
    }
}

@Suppress("TooGenericExceptionCaught")
private suspend fun closeCryptoOfLoggedOut(scope: UserSessionScope) {
    try {
        scope.runtime.closeCryptoClients()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Exception) {
        // The account is logged out either way; only its native resources stay behind.
        kaliumLogger.w("Could not close the crypto clients of a logged out session", failure)
    }
}
