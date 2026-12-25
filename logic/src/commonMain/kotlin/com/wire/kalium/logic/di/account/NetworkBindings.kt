/*
 * Wire
 * Copyright (C) 2026 Wire Swiss GmbH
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

package com.wire.kalium.logic.di.account

import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logic.GlobalKaliumScope
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.toApi
import com.wire.kalium.logic.data.session.SessionRepository
import com.wire.kalium.logic.data.session.token.AccessTokenRepositoryImpl
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.auth.LogoutUseCase
import com.wire.kalium.logic.feature.session.token.AccessTokenRefresher
import com.wire.kalium.logic.feature.session.token.AccessTokenRefresherFactoryImpl
import com.wire.kalium.logic.feature.session.token.AccessTokenRefresherImpl
import com.wire.kalium.logic.featureFlags.FeatureSupport
import com.wire.kalium.logic.featureFlags.FeatureSupportImpl
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.network.SessionManagerImpl
import com.wire.kalium.logic.network.guardedBy
import com.wire.kalium.network.api.base.authenticated.AccessTokenApi
import com.wire.kalium.network.api.base.authenticated.CallApi
import com.wire.kalium.network.api.base.authenticated.GiphyApi
import com.wire.kalium.network.api.base.authenticated.SFTApi
import com.wire.kalium.network.api.base.authenticated.ServerTimeApi
import com.wire.kalium.network.api.base.authenticated.TeamsApi
import com.wire.kalium.network.api.base.authenticated.UpgradePersonalToTeamApi
import com.wire.kalium.network.api.base.authenticated.asset.AssetApi
import com.wire.kalium.network.api.base.authenticated.client.ClientApi
import com.wire.kalium.network.api.base.authenticated.connection.ConnectionApi
import com.wire.kalium.network.api.base.authenticated.conversation.ConversationApi
import com.wire.kalium.network.api.base.authenticated.featureConfigs.FeatureConfigApi
import com.wire.kalium.network.api.base.authenticated.keypackage.KeyPackageApi
import com.wire.kalium.network.api.base.authenticated.logout.LogoutApi
import com.wire.kalium.network.api.base.authenticated.meeting.MeetingApi
import com.wire.kalium.network.api.base.authenticated.message.MLSMessageApi
import com.wire.kalium.network.api.base.authenticated.message.MessageApi
import com.wire.kalium.network.api.base.authenticated.notification.NotificationApi
import com.wire.kalium.network.api.base.authenticated.prekey.PreKeyApi
import com.wire.kalium.network.api.base.authenticated.properties.PropertiesApi
import com.wire.kalium.network.api.base.authenticated.search.UserSearchApi
import com.wire.kalium.network.api.base.authenticated.self.SelfApi
import com.wire.kalium.network.api.base.authenticated.serverpublickey.MLSPublicKeyApi
import com.wire.kalium.network.api.base.authenticated.userDetails.UserDetailsApi
import com.wire.kalium.network.api.base.unbound.acme.ACMEApi
import com.wire.kalium.network.networkContainer.AuthenticatedNetworkContainer
import com.wire.kalium.network.session.SessionManager
import com.wire.kalium.persistence.client.AuthTokenStorage
import com.wire.kalium.persistence.client.TokenStorage
import com.wire.kalium.persistence.kmmSettings.GlobalPrefProvider
import com.wire.kalium.usernetwork.di.UserAuthenticatedNetworkApis
import com.wire.kalium.usernetwork.di.UserAuthenticatedNetworkProvider
import com.wire.kalium.util.AccountResourceAccess
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@BindingContainer
internal object NetworkBindings {
    @Provides fun sessionRepository(globalScope: GlobalKaliumScope): SessionRepository = globalScope.sessionRepository
    @Provides fun authTokenStorage(globalPreferences: GlobalPrefProvider): AuthTokenStorage = globalPreferences.authTokenStorage
    @Provides fun pushTokenStorage(globalPreferences: GlobalPrefProvider): TokenStorage = globalPreferences.tokenStorage
    @Provides fun acmeApi(globalScope: GlobalKaliumScope): ACMEApi = globalScope.network.unboundContainer.acmeApi

    @Provides
    @SingleIn(AccountScope::class)
    fun sessionManager(
        @SelfUserId selfUserId: UserId,
        sessionRepository: SessionRepository,
        currentClientIdProvider: CurrentClientIdProvider,
        tokenStorage: AuthTokenStorage,
        logout: Lazy<LogoutUseCase>,
        resourceAccess: AccountResourceAccess?,
    ): SessionManager = SessionManagerImpl(
        sessionRepository = sessionRepository,
        accessTokenRefresherFactory = AccessTokenRefresherFactoryImpl(selfUserId, tokenStorage),
        userId = selfUserId,
        currentClientIdProvider = currentClientIdProvider,
        tokenStorage = tokenStorage,
        // Token failures can originate in a non-cancellable event worker that logout must drain.
        logout = { reason -> logout.value(reason = reason, waitUntilCompletes = false) },
    ).guardedBy(resourceAccess)

    @Provides
    fun accessTokenRefresher(
        @SelfUserId selfUserId: UserId,
        accessTokenApi: AccessTokenApi,
        tokenStorage: AuthTokenStorage,
        sessionManager: SessionManager,
        resourceAccess: AccountResourceAccess?,
    ): AccessTokenRefresher = AccessTokenRefresherImpl(AccessTokenRepositoryImpl(selfUserId, accessTokenApi, tokenStorage))
        .guardedBy(resourceAccess) { sessionManager.session()?.refreshToken }

    @Provides
    @SingleIn(AccountScope::class)
    fun networkContainer(
        @SelfUserId selfUserId: UserId,
        provider: UserAuthenticatedNetworkProvider,
        sessionManager: SessionManager,
        userAgent: UserAgent,
        globalScope: GlobalKaliumScope,
        kaliumConfigs: KaliumConfigs,
        logger: KaliumLogger,
    ): AuthenticatedNetworkContainer = provider.getOrCreate(selfUserId.toApi()) {
        UserAuthenticatedNetworkApis(
            AuthenticatedNetworkContainer.create(
                sessionManager = sessionManager,
                selfUserId = selfUserId.toApi(),
                userAgent = userAgent.value,
                httpEngineConfig = globalScope.network.httpEngineConfig,
                mockWebSocketSession = kaliumConfigs.mockedWebSocket?.session,
                kaliumLogger = logger,
                wireClientInfo = kaliumConfigs.wireClientInfo,
            )
        )
    }.container

    @Provides
    @SingleIn(AccountScope::class)
    fun featureSupport(sessionManager: SessionManager, kaliumConfigs: KaliumConfigs): FeatureSupport =
        FeatureSupportImpl(sessionManager.serverConfig().metaData.commonApiVersion.version, kaliumConfigs)

    @Provides fun assetApi(container: AuthenticatedNetworkContainer): AssetApi = container.assetApi
    @Provides fun giphyApi(container: AuthenticatedNetworkContainer): GiphyApi = container.giphyApi
    @Provides fun callApi(container: AuthenticatedNetworkContainer): CallApi = container.callApi
    @Provides fun logoutApi(container: AuthenticatedNetworkContainer): LogoutApi = container.logoutApi
    @Provides fun meetingApi(container: AuthenticatedNetworkContainer): MeetingApi = container.meetingApi
    @Provides fun notificationApi(container: AuthenticatedNetworkContainer): NotificationApi = container.notificationApi
    @Provides fun preKeyApi(container: AuthenticatedNetworkContainer): PreKeyApi = container.preKeyApi
    @Provides fun serverTimeApi(container: AuthenticatedNetworkContainer): ServerTimeApi = container.serverTimeApi
    @Provides fun sftApi(container: AuthenticatedNetworkContainer): SFTApi = container.sftApi
    @Provides fun accessTokenApi(container: AuthenticatedNetworkContainer): AccessTokenApi = container.accessTokenApi
    @Provides fun clientApi(container: AuthenticatedNetworkContainer): ClientApi = container.clientApi
    @Provides fun connectionApi(container: AuthenticatedNetworkContainer): ConnectionApi = container.connectionApi
    @Provides fun conversationApi(container: AuthenticatedNetworkContainer): ConversationApi = container.conversationApi
    @Provides fun featureConfigApi(container: AuthenticatedNetworkContainer): FeatureConfigApi = container.featureConfigApi
    @Provides fun keyPackageApi(container: AuthenticatedNetworkContainer): KeyPackageApi = container.keyPackageApi
    @Provides fun messageApi(container: AuthenticatedNetworkContainer): MessageApi = container.messageApi
    @Provides fun mlsMessageApi(container: AuthenticatedNetworkContainer): MLSMessageApi = container.mlsMessageApi
    @Provides fun mlsPublicKeyApi(container: AuthenticatedNetworkContainer): MLSPublicKeyApi = container.mlsPublicKeyApi
    @Provides fun propertiesApi(container: AuthenticatedNetworkContainer): PropertiesApi = container.propertiesApi
    @Provides fun selfApi(container: AuthenticatedNetworkContainer): SelfApi = container.selfApi
    @Provides fun teamsApi(container: AuthenticatedNetworkContainer): TeamsApi = container.teamsApi
    @Provides fun upgradePersonalToTeamApi(container: AuthenticatedNetworkContainer): UpgradePersonalToTeamApi =
        container.upgradePersonalToTeamApi
    @Provides fun userDetailsApi(container: AuthenticatedNetworkContainer): UserDetailsApi = container.userDetailsApi
    @Provides fun userSearchApi(container: AuthenticatedNetworkContainer): UserSearchApi = container.userSearchApi
}
