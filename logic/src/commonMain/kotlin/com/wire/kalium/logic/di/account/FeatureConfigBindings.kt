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

import com.wire.kalium.logic.configuration.ChannelsConfigurationStorage
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.feature.channels.ChannelsFeatureConfigurationHandler
import com.wire.kalium.logic.feature.featureConfig.handler.AppLockConfigHandler
import com.wire.kalium.logic.feature.featureConfig.handler.ClassifiedDomainsConfigHandler
import com.wire.kalium.logic.feature.featureConfig.handler.ConferenceCallingConfigHandler
import com.wire.kalium.logic.feature.featureConfig.handler.E2EIConfigHandler
import com.wire.kalium.logic.feature.featureConfig.handler.FileSharingConfigHandler
import com.wire.kalium.logic.feature.featureConfig.handler.GuestRoomConfigHandler
import com.wire.kalium.logic.feature.featureConfig.handler.SelfDeletingMessagesConfigHandler
import com.wire.kalium.logic.feature.user.IsMeetingsEnabledUseCase
import com.wire.kalium.logic.feature.user.IsMeetingsEnabledUseCaseImpl
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.sync.receiver.handler.AllowedGlobalOperationsHandler
import com.wire.kalium.logic.sync.receiver.handler.AssetAuditLogConfigHandler
import com.wire.kalium.logic.sync.receiver.handler.CellsConfigHandler
import com.wire.kalium.logic.sync.receiver.handler.EnableUserProfileQRCodeConfigHandler
import com.wire.kalium.logic.sync.receiver.handler.MeetingsConfigHandler
import com.wire.kalium.logic.sync.receiver.handler.PreventAdminlessGroupsConfigHandler
import com.wire.kalium.persistence.dao.MetadataDAO
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides

/** One handler per backend feature flag. */
@BindingContainer
internal interface FeatureConfigBindings {
    @Binds val IsMeetingsEnabledUseCaseImpl.bind: IsMeetingsEnabledUseCase

    companion object {
        @Provides
        fun fileSharingConfigHandler(repository: UserConfigRepository): FileSharingConfigHandler =
            FileSharingConfigHandler(repository)

        @Provides
        fun classifiedDomainsConfigHandler(repository: UserConfigRepository): ClassifiedDomainsConfigHandler =
            ClassifiedDomainsConfigHandler(repository)

        @Provides
        fun conferenceCallingConfigHandler(repository: UserConfigRepository): ConferenceCallingConfigHandler =
            ConferenceCallingConfigHandler(repository)

        @Provides
        fun e2EIConfigHandler(repository: UserConfigRepository): E2EIConfigHandler =
            E2EIConfigHandler(repository)

        @Provides
        fun appLockConfigHandler(repository: UserConfigRepository): AppLockConfigHandler =
            AppLockConfigHandler(repository)

        @Provides
        fun allowedGlobalOperationsHandler(repository: UserConfigRepository): AllowedGlobalOperationsHandler =
            AllowedGlobalOperationsHandler(repository)

        @Provides
        fun cellsConfigHandler(repository: UserConfigRepository): CellsConfigHandler =
            CellsConfigHandler(repository)

        @Provides
        fun enableUserProfileQRCodeConfigHandler(repository: UserConfigRepository): EnableUserProfileQRCodeConfigHandler =
            EnableUserProfileQRCodeConfigHandler(repository)

        @Provides
        fun assetAuditLogConfigHandler(repository: UserConfigRepository): AssetAuditLogConfigHandler =
            AssetAuditLogConfigHandler(repository)

        @Provides
        fun preventAdminlessGroupsConfigHandler(repository: UserConfigRepository): PreventAdminlessGroupsConfigHandler =
            PreventAdminlessGroupsConfigHandler(repository)

        @Provides
        fun guestRoomConfigHandler(repository: UserConfigRepository, kaliumConfigs: KaliumConfigs): GuestRoomConfigHandler =
            GuestRoomConfigHandler(repository, kaliumConfigs.guestRoomLink)

        @Provides
        fun selfDeletingMessagesConfigHandler(
            repository: UserConfigRepository,
            kaliumConfigs: KaliumConfigs,
        ): SelfDeletingMessagesConfigHandler = SelfDeletingMessagesConfigHandler(repository, kaliumConfigs.selfDeletingMessages)

        @Provides
        fun meetingsConfigHandler(repository: UserConfigRepository, slowSyncRepository: SlowSyncRepository): MeetingsConfigHandler =
            MeetingsConfigHandler(repository, slowSyncRepository)

        @Provides
        fun channelsConfigurationStorage(metadataDAO: MetadataDAO): ChannelsConfigurationStorage =
            ChannelsConfigurationStorage(metadataDAO)

        @Provides
        fun channelsConfigHandler(storage: ChannelsConfigurationStorage): ChannelsFeatureConfigurationHandler =
            ChannelsFeatureConfigurationHandler(storage)
    }
}
