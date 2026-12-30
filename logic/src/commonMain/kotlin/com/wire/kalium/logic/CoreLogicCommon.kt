/*
 * Wire
 * Copyright (C) 2025 Wire Swiss GmbH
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

import com.wire.kalium.common.logger.CoreLogger
import com.wire.kalium.logger.DelicateLogMaskingApi
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logger.LogMasking
import com.wire.kalium.logic.configuration.server.ServerConfig
import com.wire.kalium.logic.data.auth.login.ProxyCredentials
import com.wire.kalium.logic.data.id.IdMapper
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.di.MapperProvider
import com.wire.kalium.logic.di.PlatformRootPathsProvider
import com.wire.kalium.logic.di.RootPathsProvider
import com.wire.kalium.logic.feature.UserSessionScope
import com.wire.kalium.logic.feature.UserSessionScopeProvider
import com.wire.kalium.logic.feature.asset.AudioNormalizedLoudnessBuilder
import com.wire.kalium.logic.feature.auth.AuthenticationScope
import com.wire.kalium.logic.feature.auth.AuthenticationScopeProvider
import com.wire.kalium.logic.feature.auth.LogoutCallbackManagerImpl
import com.wire.kalium.logic.feature.auth.autoVersioningAuth.AuthenticationScopeForConfigIdUseCase
import com.wire.kalium.logic.feature.auth.autoVersioningAuth.AutoVersionAuthScopeUseCase
import com.wire.kalium.logic.feature.call.GlobalCallManager
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.sync.SyncShutdownCoordinator
import com.wire.kalium.logic.sync.WorkSchedulerProvider
import com.wire.kalium.network.HttpEngineConfig
import com.wire.kalium.network.NetworkStateObserver
import com.wire.kalium.network.PlatformHttpEngineConfig
import com.wire.kalium.network.utils.MockUnboundNetworkClient
import com.wire.kalium.persistence.db.GlobalDatabaseBuilder
import com.wire.kalium.persistence.kmmSettings.GlobalPrefProvider
import com.wire.kalium.persistence.util.configurePersistenceDebug
import com.wire.kalium.userstorage.di.PlatformUserStorageProvider
import com.wire.kalium.userstorage.di.UserStorageProvider

@Suppress("TooManyFunctions")
public abstract class CoreLogicCommon internal constructor(
    protected val rootPath: String,
    protected val userAgent: String,
    protected val kaliumConfigs: KaliumConfigs,
    protected val idMapper: IdMapper = MapperProvider.idMapper(),
    platformHttpEngineConfig: PlatformHttpEngineConfig = PlatformHttpEngineConfig(),
) {
    init {
        configurePersistenceDebug(kaliumConfigs.isDebug)
        configureLogMasking(kaliumConfigs.isLogMaskingRelaxed)
    }

    @OptIn(DelicateLogMaskingApi::class)
    private fun configureLogMasking(isRelaxed: Boolean) {
        LogMasking.isRelaxed = isRelaxed
    }

    /**
     * Registers a logger configuration for Kalium.
     * This can be called after CoreLogic initialization to enable logging.
     * Can be called multiple times to update the logger configuration.
     *
     * @param config The logger configuration to register
     */
    public fun registerLogger(config: KaliumLogger.Config) {
        CoreLogger.init(config)
    }

    protected abstract val globalPreferences: GlobalPrefProvider
    protected abstract val globalDatabaseBuilder: GlobalDatabaseBuilder
    internal abstract val userSessionScopeProvider: Lazy<UserSessionScopeProvider>
    internal val userStorageProvider: UserStorageProvider = PlatformUserStorageProvider()

    private val httpEngineConfig = kaliumConfigs.httpEngineConfig(platformHttpEngineConfig)

    internal val rootPathsProvider: RootPathsProvider = PlatformRootPathsProvider(rootPath)
    internal val authenticationScopeProvider: AuthenticationScopeProvider =
        AuthenticationScopeProvider(userAgent, httpEngineConfig)
    internal val syncShutdownCoordinator = SyncShutdownCoordinator()

    internal open val globalKaliumScope: GlobalKaliumScope by lazy {
        GlobalKaliumScope(
            userAgent,
            globalDatabaseBuilder,
            globalPreferences,
            kaliumConfigs,
            userSessionScopeProvider,
            authenticationScopeProvider,
            logoutCallbackManager,
            workSchedulerProvider,
            audioNormalizedLoudnessBuilder,
            httpEngineConfig,
        )
    }

    /** Permanently stops sync for all accounts and waits for current event processing before restarting the app. */
    public suspend fun stopSyncForRestart() {
        syncShutdownCoordinator.stopForRestart()
    }

    public fun getGlobalScope(): GlobalKaliumScope = globalKaliumScope

    @Suppress("MemberVisibilityCanBePrivate") // Can be used by other targets like iOS and JS
    internal fun getAuthenticationScope(
        serverConfig: ServerConfig,
        proxyCredentials: ProxyCredentials?
    ): AuthenticationScope =
        authenticationScopeProvider.provide(
            serverConfig,
            proxyCredentials,
            globalDatabaseBuilder,
            kaliumConfigs
        )

    @Suppress("MemberVisibilityCanBePrivate") // Can be used by other targets like iOS and JS
    public abstract fun getSessionScope(userId: UserId): UserSessionScope

    /**
     * Opens the account, waiting cancellably for Apple app/extension ownership.
     * On Apple, call this before using the synchronous cached [getSessionScope].
     */
    public suspend fun openSessionScope(userId: UserId): UserSessionScope = userSessionScopeProvider.value.open(userId)

    internal abstract suspend fun deleteSessionScope(userId: UserId) // TODO remove when proper use case is ready

    // TODO: make globalScope a singleton
    public inline fun <T> globalScope(action: GlobalKaliumScope.() -> T): T = getGlobalScope().action()

    public inline fun <T> sessionScope(
        userId: UserId,
        action: UserSessionScope.() -> T
    ): T = getSessionScope(userId).action()

    internal abstract val globalCallManager: GlobalCallManager

    internal abstract val workSchedulerProvider: WorkSchedulerProvider

    public fun versionedAuthenticationScope(serverLinks: ServerConfig.Links): AutoVersionAuthScopeUseCase =
        AutoVersionAuthScopeUseCase(kaliumConfigs, serverLinks, this)

    public val authenticationScopeForConfigId: AuthenticationScopeForConfigIdUseCase
        get() = getGlobalScope().authenticationScopeForConfigId

    public abstract val networkStateObserver: NetworkStateObserver

    internal val logoutCallbackManager = LogoutCallbackManagerImpl()

    internal abstract val audioNormalizedLoudnessBuilder: AudioNormalizedLoudnessBuilder
}

internal fun KaliumConfigs.httpEngineConfig(platform: PlatformHttpEngineConfig = PlatformHttpEngineConfig()) = HttpEngineConfig(
    certificatePinning = certPinningConfig,
    httpTrafficObserver = httpTrafficObserver,
    mockEngine = mockedRequests?.let { requests -> { MockUnboundNetworkClient.createMockEngine(requests) } },
    platform = platform,
)
