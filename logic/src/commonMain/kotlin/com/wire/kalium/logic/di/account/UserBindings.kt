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

import com.wire.kalium.logic.configuration.UserConfigDataSource
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.configuration.server.ServerConfigRepository
import com.wire.kalium.logic.data.auth.verification.SecondFactorVerificationRepository
import com.wire.kalium.logic.data.client.ClientDataSource
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.client.remote.ClientRemoteDataSource
import com.wire.kalium.logic.data.client.remote.ClientRemoteRepository
import com.wire.kalium.logic.data.featureConfig.FeatureConfigDataSource
import com.wire.kalium.logic.data.featureConfig.FeatureConfigRepository
import com.wire.kalium.logic.data.logout.LogoutDataSource
import com.wire.kalium.logic.data.logout.LogoutRepository
import com.wire.kalium.logic.data.properties.ConversationFoldersPropertyDataSource
import com.wire.kalium.logic.data.properties.ConversationFoldersPropertyRepository
import com.wire.kalium.logic.data.properties.LinkPreviewsPropertyDataSource
import com.wire.kalium.logic.data.properties.LinkPreviewsPropertyRepository
import com.wire.kalium.logic.data.properties.ReadReceiptsPropertyDataSource
import com.wire.kalium.logic.data.properties.ReadReceiptsPropertyRepository
import com.wire.kalium.logic.data.properties.ScreenshotCensoringPropertyDataSource
import com.wire.kalium.logic.data.properties.ScreenshotCensoringPropertyRepository
import com.wire.kalium.logic.data.properties.TypingIndicatorPropertyDataSource
import com.wire.kalium.logic.data.properties.TypingIndicatorPropertyRepository
import com.wire.kalium.logic.data.properties.UserPropertiesSyncDataSource
import com.wire.kalium.logic.data.properties.UserPropertiesSyncRepository
import com.wire.kalium.logic.data.properties.UserPropertyDataSource
import com.wire.kalium.logic.data.properties.UserPropertyRepository
import com.wire.kalium.logic.data.team.TeamDataSource
import com.wire.kalium.logic.data.team.TeamRepository
import com.wire.kalium.logic.data.user.AccountRepository
import com.wire.kalium.logic.data.user.AccountRepositoryImpl
import com.wire.kalium.logic.data.user.SelfUserObservationProvider
import com.wire.kalium.logic.data.user.UserDataSource
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.TimestampKeyRepository
import com.wire.kalium.logic.feature.TimestampKeyRepositoryImpl
import com.wire.kalium.logic.feature.auth.AuthenticationScope
import com.wire.kalium.logic.feature.auth.AuthenticationScopeProvider
import com.wire.kalium.logic.feature.client.FetchUsersClientsFromRemoteUseCase
import com.wire.kalium.logic.feature.client.FetchUsersClientsFromRemoteUseCaseImpl
import com.wire.kalium.logic.feature.getProxyCredentials
import com.wire.kalium.logic.feature.getServerConfig
import com.wire.kalium.logic.feature.user.UpdateSelfUserSupportedProtocolsUseCase
import com.wire.kalium.logic.feature.user.UpdateSelfUserSupportedProtocolsUseCaseImpl
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.network.session.SessionManager
import com.wire.kalium.persistence.config.UserConfigStorage
import com.wire.kalium.persistence.dao.UserConfigDAO
import com.wire.kalium.persistence.db.GlobalDatabaseBuilder
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** User, team, client and feature configuration. */
@BindingContainer
internal interface UserBindings {
    @Binds val UserDataSource.bind: UserRepository
    @Binds val UserRepository.bind: SelfUserObservationProvider
    @Binds val TeamDataSource.bind: TeamRepository
    @Binds val ClientDataSource.bind: ClientRepository
    @Binds val ClientRemoteDataSource.bind: ClientRemoteRepository
    @Binds val FeatureConfigDataSource.bind: FeatureConfigRepository
    @Binds val FetchUsersClientsFromRemoteUseCaseImpl.bind: FetchUsersClientsFromRemoteUseCase
    @Binds val UpdateSelfUserSupportedProtocolsUseCaseImpl.bind: UpdateSelfUserSupportedProtocolsUseCase
    @Binds val AccountRepositoryImpl.bind: AccountRepository
    @Binds val LogoutDataSource.bind: LogoutRepository
    @Binds val TimestampKeyRepositoryImpl.bind: TimestampKeyRepository
    @Binds val UserPropertyDataSource.bind: UserPropertyRepository
    @Binds val ReadReceiptsPropertyDataSource.bind: ReadReceiptsPropertyRepository
    @Binds val TypingIndicatorPropertyDataSource.bind: TypingIndicatorPropertyRepository
    @Binds val LinkPreviewsPropertyDataSource.bind: LinkPreviewsPropertyRepository
    @Binds val ScreenshotCensoringPropertyDataSource.bind: ScreenshotCensoringPropertyRepository
    @Binds val UserPropertiesSyncDataSource.bind: UserPropertiesSyncRepository
    @Binds val ConversationFoldersPropertyDataSource.bind: ConversationFoldersPropertyRepository

    companion object {
        @Provides
        @SingleIn(AccountScope::class)
        fun userConfigRepository(
            userConfigStorage: UserConfigStorage,
            userConfigDAO: UserConfigDAO,
            kaliumConfigs: KaliumConfigs,
        ): UserConfigRepository = UserConfigDataSource(userConfigStorage, userConfigDAO, kaliumConfigs.fileRestrictionState)

        @Provides
        @SingleIn(AccountScope::class)
        fun authenticationScope(
            provider: AuthenticationScopeProvider,
            sessionManager: SessionManager,
            globalDatabase: GlobalDatabaseBuilder,
            kaliumConfigs: KaliumConfigs,
        ): AuthenticationScope = provider.provide(
            serverConfig = sessionManager.getServerConfig(),
            proxyCredentials = sessionManager.getProxyCredentials(),
            globalDatabase = globalDatabase,
            kaliumConfigs = kaliumConfigs,
        )

        @Provides fun serverConfigRepository(authenticationScope: AuthenticationScope): ServerConfigRepository =
            authenticationScope.serverConfigRepository

        @Provides
        fun secondFactorVerificationRepository(authenticationScope: AuthenticationScope): SecondFactorVerificationRepository =
            authenticationScope.secondFactorVerificationRepository
    }
}
