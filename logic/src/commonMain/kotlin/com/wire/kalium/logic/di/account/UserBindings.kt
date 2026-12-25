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
import com.wire.kalium.logic.data.client.ClientDataSource
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.client.remote.ClientRemoteDataSource
import com.wire.kalium.logic.data.client.remote.ClientRemoteRepository
import com.wire.kalium.logic.data.featureConfig.FeatureConfigDataSource
import com.wire.kalium.logic.data.featureConfig.FeatureConfigRepository
import com.wire.kalium.logic.data.team.TeamDataSource
import com.wire.kalium.logic.data.team.TeamRepository
import com.wire.kalium.logic.data.user.UserDataSource
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.client.FetchUsersClientsFromRemoteUseCase
import com.wire.kalium.logic.feature.client.FetchUsersClientsFromRemoteUseCaseImpl
import com.wire.kalium.logic.feature.user.UpdateSelfUserSupportedProtocolsUseCase
import com.wire.kalium.logic.feature.user.UpdateSelfUserSupportedProtocolsUseCaseImpl
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.persistence.config.UserConfigStorage
import com.wire.kalium.persistence.dao.UserConfigDAO
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** User, team, client and feature configuration. */
@BindingContainer
internal interface UserBindings {
    @Binds val UserDataSource.bind: UserRepository
    @Binds val TeamDataSource.bind: TeamRepository
    @Binds val ClientDataSource.bind: ClientRepository
    @Binds val ClientRemoteDataSource.bind: ClientRemoteRepository
    @Binds val FeatureConfigDataSource.bind: FeatureConfigRepository
    @Binds val FetchUsersClientsFromRemoteUseCaseImpl.bind: FetchUsersClientsFromRemoteUseCase
    @Binds val UpdateSelfUserSupportedProtocolsUseCaseImpl.bind: UpdateSelfUserSupportedProtocolsUseCase

    companion object {
        @Provides
        @SingleIn(AccountScope::class)
        fun userConfigRepository(
            userConfigStorage: UserConfigStorage,
            userConfigDAO: UserConfigDAO,
            kaliumConfigs: KaliumConfigs,
        ): UserConfigRepository = UserConfigDataSource(userConfigStorage, userConfigDAO, kaliumConfigs.fileRestrictionState)
    }
}
