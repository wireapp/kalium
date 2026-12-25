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

package com.wire.kalium.logic.feature.conversation

import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.feature.connection.MarkConnectionRequestAsNotifiedUseCase
import com.wire.kalium.logic.feature.connection.ObservePendingConnectionRequestsUseCase
import com.wire.kalium.logic.feature.conversation.apps.ChangeAccessForAppsInConversationUseCase
import com.wire.kalium.logic.feature.conversation.createconversation.CreateChannelUseCase
import com.wire.kalium.logic.feature.conversation.createconversation.CreateRegularGroupUseCase
import com.wire.kalium.logic.feature.conversation.delete.DeleteConversationLocallyUseCase
import com.wire.kalium.logic.feature.conversation.delete.GetLocallyDeletedConversationIdsUseCase
import com.wire.kalium.logic.feature.conversation.delete.MarkConversationAsDeletedLocallyUseCase
import com.wire.kalium.logic.feature.conversation.folder.AddConversationToFavoritesUseCase
import com.wire.kalium.logic.feature.conversation.folder.CreateConversationFolderUseCase
import com.wire.kalium.logic.feature.conversation.folder.GetFavoriteFolderUseCase
import com.wire.kalium.logic.feature.conversation.folder.ManageConversationFolderUseCase
import com.wire.kalium.logic.feature.conversation.folder.MoveConversationToFolderUseCase
import com.wire.kalium.logic.feature.conversation.folder.ObserveConversationsFromFolderUseCase
import com.wire.kalium.logic.feature.conversation.folder.ObserveUserFoldersUseCase
import com.wire.kalium.logic.feature.conversation.folder.RemoveConversationFromFavoritesUseCase
import com.wire.kalium.logic.feature.conversation.folder.RemoveConversationFromFolderUseCase
import com.wire.kalium.logic.feature.conversation.guestroomlink.CanCreatePasswordProtectedLinksUseCase
import com.wire.kalium.logic.feature.conversation.guestroomlink.GenerateGuestRoomLinkUseCase
import com.wire.kalium.logic.feature.conversation.guestroomlink.ObserveGuestRoomLinkUseCase
import com.wire.kalium.logic.feature.conversation.guestroomlink.RevokeGuestRoomLinkUseCase
import com.wire.kalium.logic.feature.conversation.messagetimer.UpdateMessageTimerUseCase
import com.wire.kalium.logic.feature.team.DeleteTeamConversationUseCase

public class ConversationScope internal constructor(internal val account: ConversationAccessors) {
    public val getConversations: GetConversationsUseCase get() = account.getConversations
    public val getOneToOneConversation: GetOneToOneConversationDetailsUseCase get() = account.getOneToOneConversation
    public val observeConversationListDetails: ObserveConversationListDetailsUseCase get() = account.observeConversationListDetails
    public val observeConversationListDetailsWithEvents: ObserveConversationListDetailsWithEventsUseCase
        get() = account.observeConversationListDetailsWithEvents
    public val observeConversationMembers: ObserveConversationMembersUseCase get() = account.observeConversationMembers
    public val getConversationMemberCount: GetConversationMemberCountUseCase get() = account.getConversationMemberCount
    public val getMembersToMention: MembersToMentionUseCase get() = account.getMembersToMention
    public val observeEligibleMembersForConversationAdminRole: ObserveEligibleMembersForConversationAdminRoleUseCase
        get() = account.observeEligibleMembersForConversationAdminRole
    public val observeUserListById: ObserveUserListByIdUseCase get() = account.observeUserListById
    public val observeConversationDetails: ObserveConversationDetailsUseCase get() = account.observeConversationDetails
    public val observeConversationRoleForUser: ObserveConversationRoleForUserUseCase get() = account.observeConversationRoleForUser
    public val getConversationProtocolInfo: GetConversationProtocolInfoUseCase get() = account.getConversationProtocolInfo
    public val notifyConversationIsOpen: NotifyConversationIsOpenUseCase get() = account.notifyConversationIsOpen
    public val observeIsSelfUserMemberUseCase: ObserveIsSelfUserMemberUseCase get() = account.observeIsSelfUserMemberUseCase
    public val observeConversationInteractionAvailabilityUseCase: ObserveConversationInteractionAvailabilityUseCase
        get() = account.observeConversationInteractionAvailabilityUseCase
    public val deleteTeamConversation: DeleteTeamConversationUseCase get() = account.deleteTeamConversation
    public val createRegularGroup: CreateRegularGroupUseCase get() = account.createRegularGroup
    public val createChannel: CreateChannelUseCase get() = account.createChannel
    public val addMemberToConversationUseCase: AddMemberToConversationUseCase get() = account.addMemberToConversationUseCase
    public val addServiceToConversationUseCase: AddServiceToConversationUseCase get() = account.addServiceToConversationUseCase
    public val getOrCreateOneToOneConversationUseCase: GetOrCreateOneToOneConversationUseCase
        get() = account.getOrCreateOneToOneConversationUseCase
    public val checkOneToOneConversationIsReadyUseCase: CheckOneToOneConversationIsReadyUseCase
        get() = account.checkOneToOneConversationIsReadyUseCase
    public val isOneToOneConversationCreatedUseCase: IsOneToOneConversationCreatedUseCase
        get() = account.isOneToOneConversationCreatedUseCase
    public val updateConversationMutedStatus: UpdateConversationMutedStatusUseCase get() = account.updateConversationMutedStatus
    public val updateConversationArchivedStatus: UpdateConversationArchivedStatusUseCase get() = account.updateConversationArchivedStatus
    public val observePendingConnectionRequests: ObservePendingConnectionRequestsUseCase get() = account.observePendingConnectionRequests
    public val markConnectionRequestAsNotified: MarkConnectionRequestAsNotifiedUseCase get() = account.markConnectionRequestAsNotified
    public val updateConversationReadDateUseCase: UpdateConversationReadDateUseCase get() = account.updateConversationReadDateUseCase
    public val markConversationAsReadLocally: MarkConversationAsReadLocallyUseCase get() = account.markConversationAsReadLocally
    public val updateConversationAccess: UpdateConversationAccessRoleUseCase get() = account.updateConversationAccess
    public val changeAccessForAppsInConversation: ChangeAccessForAppsInConversationUseCase get() = account.changeAccessForAppsInConversation
    public val updateConversationMemberRole: UpdateConversationMemberRoleUseCase get() = account.updateConversationMemberRole
    public val removeMemberFromConversation: RemoveMemberFromConversationUseCase get() = account.removeMemberFromConversation
    public val leaveConversation: LeaveConversationUseCase get() = account.leaveConversation
    public val promoteAdminAndLeaveConversation: PromoteAdminAndLeaveConversationUseCase get() = account.promoteAdminAndLeaveConversation
    public val checkConversationLeaveConditions: CheckConversationLeaveConditionsUseCase get() = account.checkConversationLeaveConditions
    public val renameConversation: RenameConversationUseCase get() = account.renameConversation
    public val clearConversationContent: ClearConversationContentUseCase get() = account.clearConversationContent
    public val markConversationAsDeletedLocallyUseCase: MarkConversationAsDeletedLocallyUseCase
        get() = account.markConversationAsDeletedLocallyUseCase
    public val getLocallyDeletedConversationIdsUseCase: GetLocallyDeletedConversationIdsUseCase
        get() = account.getLocallyDeletedConversationIdsUseCase
    public val deleteConversationLocallyUseCase: DeleteConversationLocallyUseCase get() = account.deleteConversationLocallyUseCase
    public val joinConversationViaCode: JoinConversationViaCodeUseCase get() = account.joinConversationViaCode
    public val checkIConversationInviteCode: CheckConversationInviteCodeUseCase get() = account.checkIConversationInviteCode
    public val updateConversationReceiptMode: UpdateConversationReceiptModeUseCase get() = account.updateConversationReceiptMode
    public val generateGuestRoomLink: GenerateGuestRoomLinkUseCase get() = account.generateGuestRoomLink
    public val revokeGuestRoomLink: RevokeGuestRoomLinkUseCase get() = account.revokeGuestRoomLink
    public val observeGuestRoomLink: ObserveGuestRoomLinkUseCase get() = account.observeGuestRoomLink
    public val updateMessageTimer: UpdateMessageTimerUseCase get() = account.updateMessageTimer
    public val getConversationUnreadEventsCountUseCase: GetConversationUnreadEventsCountUseCase
        get() = account.getConversationUnreadEventsCountUseCase
    public val refreshConversationsWithoutMetadata: RefreshConversationsWithoutMetadataUseCase
        get() = account.refreshConversationsWithoutMetadata
    public val canCreatePasswordProtectedLinks: CanCreatePasswordProtectedLinksUseCase get() = account.canCreatePasswordProtectedLinks
    public val observeArchivedUnreadConversationsCount: ObserveArchivedUnreadConversationsCountUseCase
        get() = account.observeArchivedUnreadConversationsCount
    public val observeUnreadConversationBadgeCount: ObserveUnreadConversationBadgeCountUseCase
        get() = account.observeUnreadConversationBadgeCount
    public val sendTypingEvent: SendTypingEventUseCase get() = account.sendTypingEvent
    public val observeUsersTyping: ObserveUsersTypingUseCase get() = account.observeUsersTyping
    public val clearUsersTypingEvents: ClearUsersTypingEventsUseCase get() = account.clearUsersTypingEvents
    public val setUserInformedAboutVerificationBeforeMessagingUseCase: SetUserInformedAboutVerificationUseCase
        get() = account.setUserInformedAboutVerificationBeforeMessagingUseCase
    public val observeInformAboutVerificationBeforeMessagingFlagUseCase: ObserveDegradedConversationNotifiedUseCase
        get() = account.observeInformAboutVerificationBeforeMessagingFlagUseCase
    public val setNotifiedAboutConversationUnderLegalHold: SetNotifiedAboutConversationUnderLegalHoldUseCase
        get() = account.setNotifiedAboutConversationUnderLegalHold
    public val observeConversationUnderLegalHoldNotified: ObserveConversationUnderLegalHoldNotifiedUseCase
        get() = account.observeConversationUnderLegalHoldNotified
    public val syncConversationCode: SyncConversationCodeUseCase get() = account.syncConversationCode
    public val observeConversationsFromFolder: ObserveConversationsFromFolderUseCase get() = account.observeConversationsFromFolder
    public val getFavoriteFolder: GetFavoriteFolderUseCase get() = account.getFavoriteFolder
    public val addConversationToFavorites: AddConversationToFavoritesUseCase get() = account.addConversationToFavorites
    public val removeConversationFromFavorites: RemoveConversationFromFavoritesUseCase get() = account.removeConversationFromFavorites
    public val observeUserFolders: ObserveUserFoldersUseCase get() = account.observeUserFolders
    public val moveConversationToFolder: MoveConversationToFolderUseCase get() = account.moveConversationToFolder
    public val removeConversationFromFolder: RemoveConversationFromFolderUseCase get() = account.removeConversationFromFolder
    public val createConversationFolder: CreateConversationFolderUseCase get() = account.createConversationFolder
    public val manageConversationFolder: ManageConversationFolderUseCase get() = account.manageConversationFolder
    public val isSelfUserViewerOnConversation: IsSelfUserViewerOnConversationUseCase get() = account.isSelfUserViewerOnConversation
    internal val conversationRepository: ConversationRepository get() = account.conversationRepository
}

/** What [ConversationScope] reads from the account graph. */
internal interface ConversationAccessors {
    val getConversations: GetConversationsUseCase
    val getOneToOneConversation: GetOneToOneConversationDetailsUseCase
    val observeConversationListDetails: ObserveConversationListDetailsUseCase
    val observeConversationListDetailsWithEvents: ObserveConversationListDetailsWithEventsUseCase
    val observeConversationMembers: ObserveConversationMembersUseCase
    val getConversationMemberCount: GetConversationMemberCountUseCase
    val getMembersToMention: MembersToMentionUseCase
    val observeEligibleMembersForConversationAdminRole: ObserveEligibleMembersForConversationAdminRoleUseCase
    val observeUserListById: ObserveUserListByIdUseCase
    val observeConversationDetails: ObserveConversationDetailsUseCase
    val observeConversationRoleForUser: ObserveConversationRoleForUserUseCase
    val getConversationProtocolInfo: GetConversationProtocolInfoUseCase
    val notifyConversationIsOpen: NotifyConversationIsOpenUseCase
    val observeIsSelfUserMemberUseCase: ObserveIsSelfUserMemberUseCase
    val observeConversationInteractionAvailabilityUseCase: ObserveConversationInteractionAvailabilityUseCase
    val deleteTeamConversation: DeleteTeamConversationUseCase
    val createRegularGroup: CreateRegularGroupUseCase
    val createChannel: CreateChannelUseCase
    val addMemberToConversationUseCase: AddMemberToConversationUseCase
    val addServiceToConversationUseCase: AddServiceToConversationUseCase
    val getOrCreateOneToOneConversationUseCase: GetOrCreateOneToOneConversationUseCase
    val checkOneToOneConversationIsReadyUseCase: CheckOneToOneConversationIsReadyUseCase
    val isOneToOneConversationCreatedUseCase: IsOneToOneConversationCreatedUseCase
    val updateConversationMutedStatus: UpdateConversationMutedStatusUseCase
    val updateConversationArchivedStatus: UpdateConversationArchivedStatusUseCase
    val observePendingConnectionRequests: ObservePendingConnectionRequestsUseCase
    val markConnectionRequestAsNotified: MarkConnectionRequestAsNotifiedUseCase
    val updateConversationReadDateUseCase: UpdateConversationReadDateUseCase
    val markConversationAsReadLocally: MarkConversationAsReadLocallyUseCase
    val updateConversationAccess: UpdateConversationAccessRoleUseCase
    val changeAccessForAppsInConversation: ChangeAccessForAppsInConversationUseCase
    val updateConversationMemberRole: UpdateConversationMemberRoleUseCase
    val removeMemberFromConversation: RemoveMemberFromConversationUseCase
    val leaveConversation: LeaveConversationUseCase
    val promoteAdminAndLeaveConversation: PromoteAdminAndLeaveConversationUseCase
    val checkConversationLeaveConditions: CheckConversationLeaveConditionsUseCase
    val renameConversation: RenameConversationUseCase
    val clearConversationContent: ClearConversationContentUseCase
    val markConversationAsDeletedLocallyUseCase: MarkConversationAsDeletedLocallyUseCase
    val getLocallyDeletedConversationIdsUseCase: GetLocallyDeletedConversationIdsUseCase
    val deleteConversationLocallyUseCase: DeleteConversationLocallyUseCase
    val joinConversationViaCode: JoinConversationViaCodeUseCase
    val checkIConversationInviteCode: CheckConversationInviteCodeUseCase
    val updateConversationReceiptMode: UpdateConversationReceiptModeUseCase
    val generateGuestRoomLink: GenerateGuestRoomLinkUseCase
    val revokeGuestRoomLink: RevokeGuestRoomLinkUseCase
    val observeGuestRoomLink: ObserveGuestRoomLinkUseCase
    val updateMessageTimer: UpdateMessageTimerUseCase
    val getConversationUnreadEventsCountUseCase: GetConversationUnreadEventsCountUseCase
    val refreshConversationsWithoutMetadata: RefreshConversationsWithoutMetadataUseCase
    val canCreatePasswordProtectedLinks: CanCreatePasswordProtectedLinksUseCase
    val observeArchivedUnreadConversationsCount: ObserveArchivedUnreadConversationsCountUseCase
    val observeUnreadConversationBadgeCount: ObserveUnreadConversationBadgeCountUseCase
    val sendTypingEvent: SendTypingEventUseCase
    val observeUsersTyping: ObserveUsersTypingUseCase
    val clearUsersTypingEvents: ClearUsersTypingEventsUseCase
    val setUserInformedAboutVerificationBeforeMessagingUseCase: SetUserInformedAboutVerificationUseCase
    val observeInformAboutVerificationBeforeMessagingFlagUseCase: ObserveDegradedConversationNotifiedUseCase
    val setNotifiedAboutConversationUnderLegalHold: SetNotifiedAboutConversationUnderLegalHoldUseCase
    val observeConversationUnderLegalHoldNotified: ObserveConversationUnderLegalHoldNotifiedUseCase
    val syncConversationCode: SyncConversationCodeUseCase
    val observeConversationsFromFolder: ObserveConversationsFromFolderUseCase
    val getFavoriteFolder: GetFavoriteFolderUseCase
    val addConversationToFavorites: AddConversationToFavoritesUseCase
    val removeConversationFromFavorites: RemoveConversationFromFavoritesUseCase
    val observeUserFolders: ObserveUserFoldersUseCase
    val moveConversationToFolder: MoveConversationToFolderUseCase
    val removeConversationFromFolder: RemoveConversationFromFolderUseCase
    val createConversationFolder: CreateConversationFolderUseCase
    val manageConversationFolder: ManageConversationFolderUseCase
    val isSelfUserViewerOnConversation: IsSelfUserViewerOnConversationUseCase
    val conversationRepository: ConversationRepository
    val getPaginatedFlowOfConversationDetailsWithEventsBySearchQuery: GetPaginatedFlowOfConversationDetailsWithEventsBySearchQueryUseCase
    val getPaginatedFlowOfConversationDetailsWithMembersBySearchQuery: GetPaginatedFlowOfConversationDetailsWithMembersBySearchQueryUseCase
    val observeConversationListItems: ObserveConversationListItemsUseCase
}
