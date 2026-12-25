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

import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.feature.applock.AppLockTeamFeatureConfigObserver
import com.wire.kalium.logic.feature.applock.AppLockTeamFeatureConfigObserverImpl
import com.wire.kalium.logic.feature.applock.MarkTeamAppLockStatusAsNotifiedUseCase
import com.wire.kalium.logic.feature.applock.MarkTeamAppLockStatusAsNotifiedUseCaseImpl
import com.wire.kalium.logic.feature.client.IsProfileQRCodeEnabledUseCase
import com.wire.kalium.logic.feature.client.IsProfileQRCodeEnabledUseCaseImpl
import com.wire.kalium.logic.feature.client.IsWireCellsEnabledForConversationUseCase
import com.wire.kalium.logic.feature.client.IsWireCellsEnabledForConversationUseCaseImpl
import com.wire.kalium.logic.feature.client.IsWireCellsEnabledUseCase
import com.wire.kalium.logic.feature.client.IsWireCellsEnabledUseCaseImpl
import com.wire.kalium.logic.feature.client.ObserveIsWireCellsEnabledUseCase
import com.wire.kalium.logic.feature.client.ObserveIsWireCellsEnabledUseCaseImpl
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveTeamSettingsSelfDeletingStatusUseCase
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveTeamSettingsSelfDeletingStatusUseCaseImpl
import com.wire.kalium.logic.feature.user.GetDefaultProtocolUseCase
import com.wire.kalium.logic.feature.user.GetDefaultProtocolUseCaseImpl
import com.wire.kalium.logic.feature.user.IsFileSharingEnabledUseCase
import com.wire.kalium.logic.feature.user.IsFileSharingEnabledUseCaseImpl
import com.wire.kalium.logic.feature.user.IsPreventAdminlessGroupsEnabledUseCase
import com.wire.kalium.logic.feature.user.IsPreventAdminlessGroupsEnabledUseCaseImpl
import com.wire.kalium.logic.feature.user.MarkFileSharingChangeAsNotifiedUseCase
import com.wire.kalium.logic.feature.user.MarkSelfDeletionStatusAsNotifiedUseCase
import com.wire.kalium.logic.feature.user.MarkSelfDeletionStatusAsNotifiedUseCaseImpl
import com.wire.kalium.logic.feature.user.ObserveFileSharingStatusUseCase
import com.wire.kalium.logic.feature.user.ObserveFileSharingStatusUseCaseImpl
import com.wire.kalium.logic.feature.user.ObserveIsMeetingsEnabledUseCase
import com.wire.kalium.logic.feature.user.ObserveIsMeetingsEnabledUseCaseImpl
import com.wire.kalium.logic.feature.user.guestroomlink.MarkGuestLinkFeatureFlagAsNotChangedUseCase
import com.wire.kalium.logic.feature.user.guestroomlink.MarkGuestLinkFeatureFlagAsNotChangedUseCaseImpl
import com.wire.kalium.logic.feature.user.guestroomlink.ObserveGuestRoomLinkFeatureFlagUseCase
import com.wire.kalium.logic.feature.user.guestroomlink.ObserveGuestRoomLinkFeatureFlagUseCaseImpl
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides

/** Reading the feature flags of the account, and marking their changes as seen. */
@BindingContainer
internal interface FeatureFlagBindings {
    @Binds val IsFileSharingEnabledUseCaseImpl.bind: IsFileSharingEnabledUseCase
    @Binds val ObserveFileSharingStatusUseCaseImpl.bind: ObserveFileSharingStatusUseCase
    @Binds val IsPreventAdminlessGroupsEnabledUseCaseImpl.bind: IsPreventAdminlessGroupsEnabledUseCase
    @Binds val ObserveIsMeetingsEnabledUseCaseImpl.bind: ObserveIsMeetingsEnabledUseCase
    @Binds val MarkGuestLinkFeatureFlagAsNotChangedUseCaseImpl.bind: MarkGuestLinkFeatureFlagAsNotChangedUseCase
    @Binds val ObserveGuestRoomLinkFeatureFlagUseCaseImpl.bind: ObserveGuestRoomLinkFeatureFlagUseCase
    @Binds val AppLockTeamFeatureConfigObserverImpl.bind: AppLockTeamFeatureConfigObserver
    @Binds val MarkTeamAppLockStatusAsNotifiedUseCaseImpl.bind: MarkTeamAppLockStatusAsNotifiedUseCase
    @Binds val MarkSelfDeletionStatusAsNotifiedUseCaseImpl.bind: MarkSelfDeletionStatusAsNotifiedUseCase
    @Binds val ObserveTeamSettingsSelfDeletingStatusUseCaseImpl.bind: ObserveTeamSettingsSelfDeletingStatusUseCase
    @Binds val GetDefaultProtocolUseCaseImpl.bind: GetDefaultProtocolUseCase
    @Binds val IsWireCellsEnabledUseCaseImpl.bind: IsWireCellsEnabledUseCase
    @Binds val ObserveIsWireCellsEnabledUseCaseImpl.bind: ObserveIsWireCellsEnabledUseCase
    @Binds val IsWireCellsEnabledForConversationUseCaseImpl.bind: IsWireCellsEnabledForConversationUseCase
    @Binds val IsProfileQRCodeEnabledUseCaseImpl.bind: IsProfileQRCodeEnabledUseCase

    companion object {
        @Provides
        fun markFileSharingChangeAsNotified(userConfigRepository: UserConfigRepository): MarkFileSharingChangeAsNotifiedUseCase =
            MarkFileSharingChangeAsNotifiedUseCase(userConfigRepository)
    }
}
