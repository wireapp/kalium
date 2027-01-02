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

package com.wire.kalium.logic.feature.user

import com.wire.kalium.logic.feature.asset.DeleteAssetUseCase
import com.wire.kalium.logic.feature.asset.GetAssetSizeLimitUseCase
import com.wire.kalium.logic.feature.asset.GetAvatarAssetUseCase
import com.wire.kalium.logic.feature.auth.PersistSelfUserEmailUseCase
import com.wire.kalium.logic.feature.client.FinalizeMLSClientAfterE2EIEnrollmentUseCase
import com.wire.kalium.logic.feature.client.IsProfileQRCodeEnabledUseCase
import com.wire.kalium.logic.feature.client.IsWireCellsEnabledForConversationUseCase
import com.wire.kalium.logic.feature.client.IsWireCellsEnabledUseCase
import com.wire.kalium.logic.feature.client.ObserveIsWireCellsEnabledUseCase
import com.wire.kalium.logic.feature.conversation.GetAllContactsNotInConversationUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.EnrollE2EIUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.GetMLSClientIdentityUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.GetMembersE2EICertificateStatusesUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.GetUserMlsClientIdentitiesUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.IsOtherUserE2EIVerifiedUseCase
import com.wire.kalium.logic.feature.personaltoteamaccount.CanMigrateFromPersonalToTeamUseCase
import com.wire.kalium.logic.feature.publicuser.GetAllContactsUseCase
import com.wire.kalium.logic.feature.publicuser.GetKnownUserUseCase
import com.wire.kalium.logic.feature.publicuser.RefreshUsersWithoutMetadataUseCase
import com.wire.kalium.logic.feature.user.linkPreviews.ObserveLinkPreviewsEnabledUseCase
import com.wire.kalium.logic.feature.user.linkPreviews.PersistLinkPreviewsStatusConfigUseCase
import com.wire.kalium.logic.feature.user.readReceipts.ObserveReadReceiptsEnabledUseCase
import com.wire.kalium.logic.feature.user.readReceipts.PersistReadReceiptsStatusConfigUseCase
import com.wire.kalium.logic.feature.user.typingIndicator.ObserveTypingIndicatorEnabledUseCase
import com.wire.kalium.logic.feature.user.typingIndicator.PersistTypingIndicatorStatusConfigUseCase
import com.wire.kalium.logic.sync.ForegroundActionsUseCase

public class UserScope internal constructor(private val account: UserAccessors) {
    public val refreshUsersWithoutMetadata: RefreshUsersWithoutMetadataUseCase get() = account.refreshUsersWithoutMetadata
    public val getSelfUser: GetSelfUserUseCase get() = account.getSelfUser
    public val getSelfTeamId: GetSelfTeamIdUseCase get() = account.getSelfTeamId
    public val observeSelfUser: ObserveSelfUserUseCase get() = account.observeSelfUser
    public val observeSelfUserWithTeam: ObserveSelfUserWithTeamUseCase get() = account.observeSelfUserWithTeam
    public val observeUserInfo: ObserveUserInfoUseCase get() = account.observeUserInfo
    public val uploadUserAvatar: UploadUserAvatarUseCase get() = account.uploadUserAvatar
    public val persistSelfUserEmail: PersistSelfUserEmailUseCase get() = account.persistSelfUserEmail
    public val getPublicAsset: GetAvatarAssetUseCase get() = account.getPublicAsset
    public val enrollE2EI: EnrollE2EIUseCase get() = account.enrollE2EI
    public val finalizeMLSClientAfterE2EIEnrollment: FinalizeMLSClientAfterE2EIEnrollmentUseCase
        get() = account.finalizeMLSClientAfterE2EIEnrollment
    public val getE2EICertificate: GetMLSClientIdentityUseCase get() = account.getE2EICertificate
    public val getUserE2eiCertificateStatus: IsOtherUserE2EIVerifiedUseCase get() = account.getUserE2eiCertificateStatus
    public val getUserMlsClientIdentities: GetUserMlsClientIdentitiesUseCase get() = account.getUserMlsClientIdentities
    public val getMembersE2EICertificateStatuses: GetMembersE2EICertificateStatusesUseCase get() = account.getMembersE2EICertificateStatuses
    public val deleteAsset: DeleteAssetUseCase get() = account.deleteAsset
    public val setUserHandle: SetUserHandleUseCase get() = account.setUserHandle
    public val getAllKnownUsers: GetAllContactsUseCase get() = account.getAllKnownUsers
    public val getKnownUser: GetKnownUserUseCase get() = account.getKnownUser
    public val getUserInfo: GetUserInfoUseCase get() = account.getUserInfo
    public val updateSelfAvailabilityStatus: UpdateSelfAvailabilityStatusUseCase get() = account.updateSelfAvailabilityStatus
    public val getAllContactsNotInConversation: GetAllContactsNotInConversationUseCase get() = account.getAllContactsNotInConversation
    public val isPasswordRequired: IsPasswordRequiredUseCase get() = account.isPasswordRequired
    public val isReadOnlyAccount: IsReadOnlyAccountUseCase get() = account.isReadOnlyAccount
    public val getMessageContentPreference: GetMessageContentPreferenceUseCase get() = account.getMessageContentPreference
    public val setMessageContentPreference: SetMessageContentPreferenceUseCase get() = account.setMessageContentPreference
    public val observeReadReceiptsEnabled: ObserveReadReceiptsEnabledUseCase get() = account.observeReadReceiptsEnabled
    public val observeTypingIndicatorEnabled: ObserveTypingIndicatorEnabledUseCase get() = account.observeTypingIndicatorEnabled
    public val observeLinkPreviewsEnabled: ObserveLinkPreviewsEnabledUseCase get() = account.observeLinkPreviewsEnabled
    public val persistReadReceiptsStatusConfig: PersistReadReceiptsStatusConfigUseCase get() = account.persistReadReceiptsStatusConfig
    public val persistTypingIndicatorStatusConfig: PersistTypingIndicatorStatusConfigUseCase
        get() = account.persistTypingIndicatorStatusConfig
    public val persistLinkPreviewsStatusConfig: PersistLinkPreviewsStatusConfigUseCase get() = account.persistLinkPreviewsStatusConfig
    public val serverLinks: SelfServerConfigUseCase get() = account.serverLinks
    public val updateDisplayName: UpdateDisplayNameUseCase get() = account.updateDisplayName
    public val updateAccentColor: UpdateAccentColorUseCase get() = account.updateAccentColor
    public val updateEmail: UpdateEmailUseCase get() = account.updateEmail
    public val getAssetSizeLimit: GetAssetSizeLimitUseCase get() = account.getAssetSizeLimit
    public val deleteAccount: DeleteAccountUseCase get() = account.deleteAccount
    public val updateSupportedProtocols: UpdateSelfUserSupportedProtocolsUseCase get() = account.updateSupportedProtocols
    public val isPersonalToTeamAccountSupportedByBackend: CanMigrateFromPersonalToTeamUseCase
        get() = account.isPersonalToTeamAccountSupportedByBackend
    public val foregroundActions: ForegroundActionsUseCase get() = account.foregroundActions
    public val isWireCellsEnabled: IsWireCellsEnabledUseCase get() = account.isWireCellsEnabled
    public val observeIsWireCellsEnabled: ObserveIsWireCellsEnabledUseCase get() = account.observeIsWireCellsEnabled
    public val isWireCellsEnabledForConversation: IsWireCellsEnabledForConversationUseCase get() = account.isWireCellsEnabledForConversation
    public val isProfileQRCodeEnabled: IsProfileQRCodeEnabledUseCase get() = account.isProfileQRCodeEnabled
}

/** What [UserScope] reads from the account graph. */
internal interface UserAccessors {
    val refreshUsersWithoutMetadata: RefreshUsersWithoutMetadataUseCase
    val getSelfUser: GetSelfUserUseCase
    val getSelfTeamId: GetSelfTeamIdUseCase
    val observeSelfUser: ObserveSelfUserUseCase
    val observeSelfUserWithTeam: ObserveSelfUserWithTeamUseCase
    val observeUserInfo: ObserveUserInfoUseCase
    val uploadUserAvatar: UploadUserAvatarUseCase
    val persistSelfUserEmail: PersistSelfUserEmailUseCase
    val getPublicAsset: GetAvatarAssetUseCase
    val enrollE2EI: EnrollE2EIUseCase
    val finalizeMLSClientAfterE2EIEnrollment: FinalizeMLSClientAfterE2EIEnrollmentUseCase
    val getE2EICertificate: GetMLSClientIdentityUseCase
    val getUserE2eiCertificateStatus: IsOtherUserE2EIVerifiedUseCase
    val getUserMlsClientIdentities: GetUserMlsClientIdentitiesUseCase
    val getMembersE2EICertificateStatuses: GetMembersE2EICertificateStatusesUseCase
    val deleteAsset: DeleteAssetUseCase
    val setUserHandle: SetUserHandleUseCase
    val getAllKnownUsers: GetAllContactsUseCase
    val getKnownUser: GetKnownUserUseCase
    val getUserInfo: GetUserInfoUseCase
    val updateSelfAvailabilityStatus: UpdateSelfAvailabilityStatusUseCase
    val getAllContactsNotInConversation: GetAllContactsNotInConversationUseCase
    val isPasswordRequired: IsPasswordRequiredUseCase
    val isReadOnlyAccount: IsReadOnlyAccountUseCase
    val getMessageContentPreference: GetMessageContentPreferenceUseCase
    val setMessageContentPreference: SetMessageContentPreferenceUseCase
    val observeReadReceiptsEnabled: ObserveReadReceiptsEnabledUseCase
    val observeTypingIndicatorEnabled: ObserveTypingIndicatorEnabledUseCase
    val observeLinkPreviewsEnabled: ObserveLinkPreviewsEnabledUseCase
    val persistReadReceiptsStatusConfig: PersistReadReceiptsStatusConfigUseCase
    val persistTypingIndicatorStatusConfig: PersistTypingIndicatorStatusConfigUseCase
    val persistLinkPreviewsStatusConfig: PersistLinkPreviewsStatusConfigUseCase
    val serverLinks: SelfServerConfigUseCase
    val updateDisplayName: UpdateDisplayNameUseCase
    val updateAccentColor: UpdateAccentColorUseCase
    val updateEmail: UpdateEmailUseCase
    val getAssetSizeLimit: GetAssetSizeLimitUseCase
    val deleteAccount: DeleteAccountUseCase
    val updateSupportedProtocols: UpdateSelfUserSupportedProtocolsUseCase
    val isPersonalToTeamAccountSupportedByBackend: CanMigrateFromPersonalToTeamUseCase
    val foregroundActions: ForegroundActionsUseCase
    val isWireCellsEnabled: IsWireCellsEnabledUseCase
    val observeIsWireCellsEnabled: ObserveIsWireCellsEnabledUseCase
    val isWireCellsEnabledForConversation: IsWireCellsEnabledForConversationUseCase
    val isProfileQRCodeEnabled: IsProfileQRCodeEnabledUseCase
}
