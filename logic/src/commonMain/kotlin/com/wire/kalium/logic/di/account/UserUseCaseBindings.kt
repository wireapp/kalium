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

import com.wire.kalium.logic.cache.CachedSelfTeamIdProvider
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.configuration.server.ServerConfigRepository
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.session.SessionRepository
import com.wire.kalium.logic.data.user.AccountRepository
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.asset.DeleteAssetUseCase
import com.wire.kalium.logic.feature.asset.DeleteAssetUseCaseImpl
import com.wire.kalium.logic.feature.asset.GetAssetSizeLimitUseCase
import com.wire.kalium.logic.feature.asset.GetAssetSizeLimitUseCaseImpl
import com.wire.kalium.logic.feature.asset.GetAvatarAssetUseCase
import com.wire.kalium.logic.feature.asset.GetAvatarAssetUseCaseImpl
import com.wire.kalium.logic.feature.auth.PersistSelfUserEmailUseCase
import com.wire.kalium.logic.feature.auth.PersistSelfUserEmailUseCaseImpl
import com.wire.kalium.logic.feature.auth.ValidateUserHandleUseCase
import com.wire.kalium.logic.feature.auth.ValidateUserHandleUseCaseImpl
import com.wire.kalium.logic.feature.conversation.GetAllContactsNotInConversationUseCase
import com.wire.kalium.logic.feature.personaltoteamaccount.CanMigrateFromPersonalToTeamUseCase
import com.wire.kalium.logic.feature.personaltoteamaccount.CanMigrateFromPersonalToTeamUseCaseImpl
import com.wire.kalium.logic.feature.publicuser.GetAllContactsUseCase
import com.wire.kalium.logic.feature.publicuser.GetAllContactsUseCaseImpl
import com.wire.kalium.logic.feature.publicuser.GetKnownUserUseCase
import com.wire.kalium.logic.feature.publicuser.GetKnownUserUseCaseImpl
import com.wire.kalium.logic.feature.publicuser.RefreshUsersWithoutMetadataUseCase
import com.wire.kalium.logic.feature.publicuser.RefreshUsersWithoutMetadataUseCaseImpl
import com.wire.kalium.logic.feature.server.GetTeamUrlUseCase
import com.wire.kalium.logic.feature.user.DeleteAccountUseCase
import com.wire.kalium.logic.feature.user.GetMessageContentPreferenceUseCase
import com.wire.kalium.logic.feature.user.GetSelfTeamIdUseCase
import com.wire.kalium.logic.feature.user.GetSelfTeamIdUseCaseImpl
import com.wire.kalium.logic.feature.user.GetSelfUserUseCase
import com.wire.kalium.logic.feature.user.GetSelfUserUseCaseImpl
import com.wire.kalium.logic.feature.user.GetUserInfoUseCase
import com.wire.kalium.logic.feature.user.GetUserInfoUseCaseImpl
import com.wire.kalium.logic.feature.user.IsPasswordRequiredUseCase
import com.wire.kalium.logic.feature.user.IsReadOnlyAccountUseCase
import com.wire.kalium.logic.feature.user.IsReadOnlyAccountUseCaseImpl
import com.wire.kalium.logic.feature.user.ObserveSelfUserUseCase
import com.wire.kalium.logic.feature.user.ObserveSelfUserUseCaseImpl
import com.wire.kalium.logic.feature.user.ObserveSelfUserWithTeamUseCase
import com.wire.kalium.logic.feature.user.ObserveSelfUserWithTeamUseCaseImpl
import com.wire.kalium.logic.feature.user.ObserveUserInfoUseCase
import com.wire.kalium.logic.feature.user.ObserveUserInfoUseCaseImpl
import com.wire.kalium.logic.feature.user.SelfServerConfigUseCase
import com.wire.kalium.logic.feature.user.SetMessageContentPreferenceUseCase
import com.wire.kalium.logic.feature.user.SetUserHandleUseCase
import com.wire.kalium.logic.feature.user.SyncContactsUseCase
import com.wire.kalium.logic.feature.user.UpdateAccentColorUseCase
import com.wire.kalium.logic.feature.user.UpdateAccentColorUseCaseImpl
import com.wire.kalium.logic.feature.user.UpdateDisplayNameUseCase
import com.wire.kalium.logic.feature.user.UpdateDisplayNameUseCaseImpl
import com.wire.kalium.logic.feature.user.UpdateEmailUseCase
import com.wire.kalium.logic.feature.user.UpdateSelfAvailabilityStatusUseCase
import com.wire.kalium.logic.feature.user.UploadUserAvatarUseCase
import com.wire.kalium.logic.feature.user.UploadUserAvatarUseCaseImpl
import com.wire.kalium.logic.feature.user.linkPreviews.ObserveLinkPreviewsEnabledUseCase
import com.wire.kalium.logic.feature.user.linkPreviews.ObserveLinkPreviewsEnabledUseCaseImpl
import com.wire.kalium.logic.feature.user.linkPreviews.PersistLinkPreviewsStatusConfigUseCase
import com.wire.kalium.logic.feature.user.linkPreviews.PersistLinkPreviewsStatusConfigUseCaseImpl
import com.wire.kalium.logic.feature.user.migration.MigrateFromPersonalToTeamUseCase
import com.wire.kalium.logic.feature.user.migration.MigrateFromPersonalToTeamUseCaseImpl
import com.wire.kalium.logic.feature.user.readReceipts.ObserveReadReceiptsEnabledUseCase
import com.wire.kalium.logic.feature.user.readReceipts.ObserveReadReceiptsEnabledUseCaseImpl
import com.wire.kalium.logic.feature.user.readReceipts.PersistReadReceiptsStatusConfigUseCase
import com.wire.kalium.logic.feature.user.readReceipts.PersistReadReceiptsStatusConfigUseCaseImpl
import com.wire.kalium.logic.feature.user.screenshotCensoring.ObserveScreenshotCensoringConfigUseCase
import com.wire.kalium.logic.feature.user.screenshotCensoring.ObserveScreenshotCensoringConfigUseCaseImpl
import com.wire.kalium.logic.feature.user.screenshotCensoring.PersistScreenshotCensoringConfigUseCase
import com.wire.kalium.logic.feature.user.screenshotCensoring.PersistScreenshotCensoringConfigUseCaseImpl
import com.wire.kalium.logic.feature.user.typingIndicator.ObserveTypingIndicatorEnabledUseCase
import com.wire.kalium.logic.feature.user.typingIndicator.ObserveTypingIndicatorEnabledUseCaseImpl
import com.wire.kalium.logic.feature.user.typingIndicator.PersistTypingIndicatorStatusConfigUseCase
import com.wire.kalium.logic.feature.user.typingIndicator.PersistTypingIndicatorStatusConfigUseCaseImpl
import com.wire.kalium.logic.sync.SyncStateObserver
import com.wire.kalium.messaging.sending.MessageSender
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides

/** The use cases of `UserScope`. */
@BindingContainer
internal interface UserUseCaseBindings {
    @Binds val ValidateUserHandleUseCaseImpl.bind: ValidateUserHandleUseCase
    @Binds val GetSelfUserUseCaseImpl.bind: GetSelfUserUseCase
    @Binds val GetSelfTeamIdUseCaseImpl.bind: GetSelfTeamIdUseCase
    @Binds val ObserveSelfUserUseCaseImpl.bind: ObserveSelfUserUseCase
    @Binds val ObserveUserInfoUseCaseImpl.bind: ObserveUserInfoUseCase
    @Binds val UploadUserAvatarUseCaseImpl.bind: UploadUserAvatarUseCase
    @Binds val PersistSelfUserEmailUseCaseImpl.bind: PersistSelfUserEmailUseCase
    @Binds val GetAvatarAssetUseCaseImpl.bind: GetAvatarAssetUseCase
    @Binds val DeleteAssetUseCaseImpl.bind: DeleteAssetUseCase
    @Binds val GetAllContactsUseCaseImpl.bind: GetAllContactsUseCase
    @Binds val GetKnownUserUseCaseImpl.bind: GetKnownUserUseCase
    @Binds val GetUserInfoUseCaseImpl.bind: GetUserInfoUseCase
    @Binds val IsReadOnlyAccountUseCaseImpl.bind: IsReadOnlyAccountUseCase
    @Binds val ObserveReadReceiptsEnabledUseCaseImpl.bind: ObserveReadReceiptsEnabledUseCase
    @Binds val ObserveTypingIndicatorEnabledUseCaseImpl.bind: ObserveTypingIndicatorEnabledUseCase
    @Binds val ObserveLinkPreviewsEnabledUseCaseImpl.bind: ObserveLinkPreviewsEnabledUseCase
    @Binds val PersistReadReceiptsStatusConfigUseCaseImpl.bind: PersistReadReceiptsStatusConfigUseCase
    @Binds val PersistTypingIndicatorStatusConfigUseCaseImpl.bind: PersistTypingIndicatorStatusConfigUseCase
    @Binds val PersistLinkPreviewsStatusConfigUseCaseImpl.bind: PersistLinkPreviewsStatusConfigUseCase
    @Binds val UpdateDisplayNameUseCaseImpl.bind: UpdateDisplayNameUseCase
    @Binds val UpdateAccentColorUseCaseImpl.bind: UpdateAccentColorUseCase
    @Binds val GetAssetSizeLimitUseCaseImpl.bind: GetAssetSizeLimitUseCase
    @Binds val CanMigrateFromPersonalToTeamUseCaseImpl.bind: CanMigrateFromPersonalToTeamUseCase
    @Binds val RefreshUsersWithoutMetadataUseCaseImpl.bind: RefreshUsersWithoutMetadataUseCase
    @Binds val PersistScreenshotCensoringConfigUseCaseImpl.bind: PersistScreenshotCensoringConfigUseCase
    @Binds val ObserveScreenshotCensoringConfigUseCaseImpl.bind: ObserveScreenshotCensoringConfigUseCase

    companion object {
        @Provides
        fun observeSelfUserWithTeam(userRepository: UserRepository): ObserveSelfUserWithTeamUseCase =
            ObserveSelfUserWithTeamUseCaseImpl(userRepository)

        @Provides
        fun setUserHandle(
            accountRepository: AccountRepository,
            validateUserHandle: ValidateUserHandleUseCase,
            syncManager: SyncStateObserver,
        ): SetUserHandleUseCase = SetUserHandleUseCase(accountRepository, validateUserHandle, syncManager)

        @Provides
        fun updateSelfAvailabilityStatus(
            accountRepository: AccountRepository,
            messageSender: MessageSender,
            provideClientId: CurrentClientIdProvider,
            @SelfUserId selfUserId: UserId,
        ): UpdateSelfAvailabilityStatusUseCase = UpdateSelfAvailabilityStatusUseCase(
            accountRepository,
            messageSender,
            provideClientId,
            selfUserId,
        )

        @Provides
        fun getAllContactsNotInConversation(userRepository: UserRepository): GetAllContactsNotInConversationUseCase =
            GetAllContactsNotInConversationUseCase(userRepository)

        @Provides
        fun isPasswordRequired(@SelfUserId selfUserId: UserId, sessionRepository: SessionRepository): IsPasswordRequiredUseCase =
            IsPasswordRequiredUseCase(selfUserId, sessionRepository)

        @Provides
        fun getMessageContentPreference(repository: UserConfigRepository): GetMessageContentPreferenceUseCase =
            GetMessageContentPreferenceUseCase(repository)

        @Provides
        fun setMessageContentPreference(repository: UserConfigRepository): SetMessageContentPreferenceUseCase =
            SetMessageContentPreferenceUseCase(repository)

        @Provides
        fun updateEmail(accountRepository: AccountRepository): UpdateEmailUseCase = UpdateEmailUseCase(accountRepository)

        @Provides
        fun deleteAccount(accountRepository: AccountRepository): DeleteAccountUseCase = DeleteAccountUseCase(accountRepository)

        @Provides
        fun getTeamUrl(@SelfUserId selfUserId: UserId, serverConfigRepository: ServerConfigRepository): GetTeamUrlUseCase =
            GetTeamUrlUseCase(selfUserId, serverConfigRepository)

        @Provides
        fun selfServerConfig(@SelfUserId selfUserId: UserId, serverConfigRepository: ServerConfigRepository): SelfServerConfigUseCase =
            SelfServerConfigUseCase(selfUserId, serverConfigRepository)

        @Provides
        fun migrateFromPersonalToTeam(
            @SelfUserId selfUserId: UserId,
            userRepository: UserRepository,
            syncContacts: SyncContactsUseCase,
            selfTeamIdProvider: CachedSelfTeamIdProvider,
        ): MigrateFromPersonalToTeamUseCase =
            MigrateFromPersonalToTeamUseCaseImpl(selfUserId, userRepository, syncContacts, selfTeamIdProvider::clear)
    }
}
