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
import com.wire.kalium.logic.cache.SelfConversationIdProvider
import com.wire.kalium.logic.configuration.ChannelsConfigurationStorage
import com.wire.kalium.logic.configuration.server.ServerConfigRepository
import com.wire.kalium.logic.data.client.CryptoTransactionProvider
import com.wire.kalium.logic.data.conversation.ConversationGroupRepository
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationsUseCase
import com.wire.kalium.logic.data.conversation.LocalDeletionRepository
import com.wire.kalium.logic.data.conversation.LocalDeletionRepositoryImpl
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.conversation.TypingIndicatorOutgoingRepository
import com.wire.kalium.logic.data.conversation.TypingIndicatorOutgoingRepositoryImpl
import com.wire.kalium.logic.data.conversation.TypingIndicatorSenderHandler
import com.wire.kalium.logic.data.conversation.TypingIndicatorSenderHandlerImpl
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.logic.data.message.SystemMessageInserter
import com.wire.kalium.logic.data.user.SelfUserObservationProvider
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.channels.ObserveChannelsCreationPermissionUseCase
import com.wire.kalium.logic.feature.conversation.AddMemberToConversationUseCase
import com.wire.kalium.logic.feature.conversation.AddMemberToConversationUseCaseImpl
import com.wire.kalium.logic.feature.conversation.AddServiceToConversationUseCase
import com.wire.kalium.logic.feature.conversation.CheckConversationInviteCodeUseCase
import com.wire.kalium.logic.feature.conversation.CheckConversationLeaveConditionsUseCase
import com.wire.kalium.logic.feature.conversation.CheckConversationLeaveConditionsUseCaseImpl
import com.wire.kalium.logic.feature.conversation.CheckOneToOneConversationIsReadyUseCase
import com.wire.kalium.logic.feature.conversation.CheckOneToOneConversationIsReadyUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ClearConversationContentUseCase
import com.wire.kalium.logic.feature.conversation.ClearConversationContentUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ClearUsersTypingEventsUseCase
import com.wire.kalium.logic.feature.conversation.ClearUsersTypingEventsUseCaseImpl
import com.wire.kalium.logic.feature.conversation.GetConversationMemberCountUseCase
import com.wire.kalium.logic.feature.conversation.GetConversationMemberCountUseCaseImpl
import com.wire.kalium.logic.feature.conversation.GetConversationProtocolInfoUseCase
import com.wire.kalium.logic.feature.conversation.GetConversationUnreadEventsCountUseCase
import com.wire.kalium.logic.feature.conversation.GetConversationUnreadEventsCountUseCaseImpl
import com.wire.kalium.logic.feature.conversation.GetConversationsUseCase
import com.wire.kalium.logic.feature.conversation.GetOneToOneConversationDetailsUseCase
import com.wire.kalium.logic.feature.conversation.GetOrCreateOneToOneConversationUseCase
import com.wire.kalium.logic.feature.conversation.GetOrCreateOneToOneConversationUseCaseImpl
import com.wire.kalium.logic.feature.conversation.IsOneToOneConversationCreatedUseCase
import com.wire.kalium.logic.feature.conversation.IsOneToOneConversationCreatedUseCaseImpl
import com.wire.kalium.logic.feature.conversation.IsSelfUserViewerOnConversationUseCase
import com.wire.kalium.logic.feature.conversation.JoinConversationViaCodeUseCase
import com.wire.kalium.logic.feature.conversation.LeaveConversationUseCase
import com.wire.kalium.logic.feature.conversation.LeaveConversationUseCaseImpl
import com.wire.kalium.logic.feature.conversation.MarkConversationAsReadLocallyUseCase
import com.wire.kalium.logic.feature.conversation.MarkConversationAsReadLocallyUseCaseImpl
import com.wire.kalium.logic.feature.conversation.MembersToMentionUseCase
import com.wire.kalium.logic.feature.conversation.MigrateConversationToMLSUseCase
import com.wire.kalium.logic.feature.conversation.MigrateConversationToMLSUseCaseImpl
import com.wire.kalium.logic.feature.conversation.NotifyConversationIsOpenUseCase
import com.wire.kalium.logic.feature.conversation.NotifyConversationIsOpenUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ObserveArchivedUnreadConversationsCountUseCase
import com.wire.kalium.logic.feature.conversation.ObserveArchivedUnreadConversationsCountUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ObserveConversationDetailsUseCase
import com.wire.kalium.logic.feature.conversation.ObserveConversationInteractionAvailabilityUseCase
import com.wire.kalium.logic.feature.conversation.ObserveConversationListDetailsUseCase
import com.wire.kalium.logic.feature.conversation.ObserveConversationListDetailsUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ObserveConversationListDetailsWithEventsUseCase
import com.wire.kalium.logic.feature.conversation.ObserveConversationListDetailsWithEventsUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ObserveConversationMembersUseCase
import com.wire.kalium.logic.feature.conversation.ObserveConversationMembersUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ObserveConversationRoleForUserUseCase
import com.wire.kalium.logic.feature.conversation.ObserveConversationUnderLegalHoldNotifiedUseCase
import com.wire.kalium.logic.feature.conversation.ObserveConversationUnderLegalHoldNotifiedUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ObserveDegradedConversationNotifiedUseCase
import com.wire.kalium.logic.feature.conversation.ObserveDegradedConversationNotifiedUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ObserveEligibleMembersForConversationAdminRoleUseCase
import com.wire.kalium.logic.feature.conversation.ObserveEligibleMembersForConversationAdminRoleUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ObserveIsSelfUserMemberUseCase
import com.wire.kalium.logic.feature.conversation.ObserveIsSelfUserMemberUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ObserveOtherUserSecurityClassificationLabelUseCase
import com.wire.kalium.logic.feature.conversation.ObserveOtherUserSecurityClassificationLabelUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ObserveSecurityClassificationLabelUseCase
import com.wire.kalium.logic.feature.conversation.ObserveSecurityClassificationLabelUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ObserveUnreadConversationBadgeCountUseCase
import com.wire.kalium.logic.feature.conversation.ObserveUnreadConversationBadgeCountUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ObserveUserListByIdUseCase
import com.wire.kalium.logic.feature.conversation.ObserveUsersTypingUseCase
import com.wire.kalium.logic.feature.conversation.ObserveUsersTypingUseCaseImpl
import com.wire.kalium.logic.feature.conversation.PromoteAdminAndLeaveConversationUseCase
import com.wire.kalium.logic.feature.conversation.PromoteAdminAndLeaveConversationUseCaseImpl
import com.wire.kalium.logic.feature.conversation.RecoverMLSConversationsForUserUseCase
import com.wire.kalium.logic.feature.conversation.RecoverMLSConversationsForUserUseCaseImpl
import com.wire.kalium.logic.feature.conversation.RecoverMLSConversationsUseCase
import com.wire.kalium.logic.feature.conversation.RefreshConversationsWithoutMetadataUseCase
import com.wire.kalium.logic.feature.conversation.RefreshConversationsWithoutMetadataUseCaseImpl
import com.wire.kalium.logic.feature.conversation.RemoveMemberFromConversationUseCase
import com.wire.kalium.logic.feature.conversation.RemoveMemberFromConversationUseCaseImpl
import com.wire.kalium.logic.feature.conversation.RenameConversationUseCase
import com.wire.kalium.logic.feature.conversation.RenameConversationUseCaseImpl
import com.wire.kalium.logic.feature.conversation.SendTypingEventUseCase
import com.wire.kalium.logic.feature.conversation.SendTypingEventUseCaseImpl
import com.wire.kalium.logic.feature.conversation.SetNotifiedAboutConversationUnderLegalHoldUseCase
import com.wire.kalium.logic.feature.conversation.SetNotifiedAboutConversationUnderLegalHoldUseCaseImpl
import com.wire.kalium.logic.feature.conversation.SetUserInformedAboutVerificationUseCase
import com.wire.kalium.logic.feature.conversation.SetUserInformedAboutVerificationUseCaseImpl
import com.wire.kalium.logic.feature.conversation.SyncConversationCodeUseCase
import com.wire.kalium.logic.feature.conversation.UpdateConversationAccessRoleUseCase
import com.wire.kalium.logic.feature.conversation.UpdateConversationAccessRoleUseCaseImpl
import com.wire.kalium.logic.feature.conversation.UpdateConversationArchivedStatusUseCase
import com.wire.kalium.logic.feature.conversation.UpdateConversationArchivedStatusUseCaseImpl
import com.wire.kalium.logic.feature.conversation.UpdateConversationMemberRoleUseCase
import com.wire.kalium.logic.feature.conversation.UpdateConversationMemberRoleUseCaseImpl
import com.wire.kalium.logic.feature.conversation.UpdateConversationMutedStatusUseCase
import com.wire.kalium.logic.feature.conversation.UpdateConversationMutedStatusUseCaseImpl
import com.wire.kalium.logic.feature.conversation.UpdateConversationReadDateUseCase
import com.wire.kalium.logic.feature.conversation.UpdateConversationReceiptModeUseCase
import com.wire.kalium.logic.feature.conversation.UpdateConversationReceiptModeUseCaseImpl
import com.wire.kalium.logic.feature.conversation.apps.ChangeAccessForAppsInConversationUseCase
import com.wire.kalium.logic.feature.conversation.channel.UpdateChannelAddPermissionUseCase
import com.wire.kalium.logic.feature.conversation.channel.UpdateChannelAddPermissionUseCaseImpl
import com.wire.kalium.logic.feature.conversation.createconversation.CreateChannelUseCase
import com.wire.kalium.logic.feature.conversation.createconversation.CreateRegularGroupUseCase
import com.wire.kalium.logic.feature.conversation.createconversation.CreateRegularGroupUseCaseImpl
import com.wire.kalium.logic.feature.conversation.createconversation.GroupConversationCreator
import com.wire.kalium.logic.feature.conversation.createconversation.GroupConversationCreatorImpl
import com.wire.kalium.logic.feature.conversation.delete.DeleteConversationLocallyUseCase
import com.wire.kalium.logic.feature.conversation.delete.DeleteConversationLocallyUseCaseImpl
import com.wire.kalium.logic.feature.conversation.delete.GetLocallyDeletedConversationIdsUseCase
import com.wire.kalium.logic.feature.conversation.delete.GetLocallyDeletedConversationIdsUseCaseImpl
import com.wire.kalium.logic.feature.conversation.delete.MarkConversationAsDeletedLocallyUseCase
import com.wire.kalium.logic.feature.conversation.delete.MarkConversationAsDeletedLocallyUseCaseImpl
import com.wire.kalium.logic.feature.conversation.guestroomlink.CanCreatePasswordProtectedLinksUseCase
import com.wire.kalium.logic.feature.conversation.guestroomlink.GenerateGuestRoomLinkUseCase
import com.wire.kalium.logic.feature.conversation.guestroomlink.GenerateGuestRoomLinkUseCaseImpl
import com.wire.kalium.logic.feature.conversation.guestroomlink.ObserveGuestRoomLinkUseCase
import com.wire.kalium.logic.feature.conversation.guestroomlink.ObserveGuestRoomLinkUseCaseImpl
import com.wire.kalium.logic.feature.conversation.guestroomlink.RevokeGuestRoomLinkUseCase
import com.wire.kalium.logic.feature.conversation.guestroomlink.RevokeGuestRoomLinkUseCaseImpl
import com.wire.kalium.logic.feature.conversation.messagetimer.UpdateMessageTimerUseCase
import com.wire.kalium.logic.feature.conversation.messagetimer.UpdateMessageTimerUseCaseImpl
import com.wire.kalium.logic.feature.getServerConfig
import com.wire.kalium.logic.feature.message.receipt.ConversationWorkQueue
import com.wire.kalium.logic.feature.message.receipt.ParallelConversationWorkQueue
import com.wire.kalium.logic.feature.message.receipt.SendConfirmationUseCase
import com.wire.kalium.logic.feature.selfDeletingMessages.PersistNewSelfDeletionTimerUseCase
import com.wire.kalium.logic.feature.selfDeletingMessages.PersistNewSelfDeletionTimerUseCaseImpl
import com.wire.kalium.logic.feature.team.DeleteTeamConversationUseCase
import com.wire.kalium.logic.feature.team.DeleteTeamConversationUseCaseImpl
import com.wire.kalium.logic.feature.user.ObserveSelfUserUseCase
import com.wire.kalium.logic.sync.receiver.conversation.MemberJoinEventHandler
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.network.session.SessionManager
import com.wire.kalium.util.KaliumDispatcher
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope

/** The use cases of `ConversationScope` and `ChannelsScope`. */
@BindingContainer
internal interface ConversationUseCaseBindings {
    @Binds val ObserveConversationListDetailsUseCaseImpl.bind: ObserveConversationListDetailsUseCase
    @Binds val ObserveConversationListDetailsWithEventsUseCaseImpl.bind: ObserveConversationListDetailsWithEventsUseCase
    @Binds val ObserveConversationMembersUseCaseImpl.bind: ObserveConversationMembersUseCase
    @Binds val GetConversationMemberCountUseCaseImpl.bind: GetConversationMemberCountUseCase
    @Binds val ObserveEligibleMembersForConversationAdminRoleUseCaseImpl.bind: ObserveEligibleMembersForConversationAdminRoleUseCase
    @Binds val NotifyConversationIsOpenUseCaseImpl.bind: NotifyConversationIsOpenUseCase
    @Binds val ObserveIsSelfUserMemberUseCaseImpl.bind: ObserveIsSelfUserMemberUseCase
    @Binds val DeleteTeamConversationUseCaseImpl.bind: DeleteTeamConversationUseCase
    @Binds val GroupConversationCreatorImpl.bind: GroupConversationCreator
    @Binds val CreateRegularGroupUseCaseImpl.bind: CreateRegularGroupUseCase
    @Binds val AddMemberToConversationUseCaseImpl.bind: AddMemberToConversationUseCase
    @Binds val GetOrCreateOneToOneConversationUseCaseImpl.bind: GetOrCreateOneToOneConversationUseCase
    @Binds val CheckOneToOneConversationIsReadyUseCaseImpl.bind: CheckOneToOneConversationIsReadyUseCase
    @Binds val IsOneToOneConversationCreatedUseCaseImpl.bind: IsOneToOneConversationCreatedUseCase
    @Binds val UpdateConversationMutedStatusUseCaseImpl.bind: UpdateConversationMutedStatusUseCase
    @Binds val UpdateConversationArchivedStatusUseCaseImpl.bind: UpdateConversationArchivedStatusUseCase
    @Binds val MarkConversationAsReadLocallyUseCaseImpl.bind: MarkConversationAsReadLocallyUseCase
    @Binds val UpdateConversationAccessRoleUseCaseImpl.bind: UpdateConversationAccessRoleUseCase
    @Binds val UpdateConversationMemberRoleUseCaseImpl.bind: UpdateConversationMemberRoleUseCase
    @Binds val RemoveMemberFromConversationUseCaseImpl.bind: RemoveMemberFromConversationUseCase
    @Binds val LeaveConversationUseCaseImpl.bind: LeaveConversationUseCase
    @Binds val PromoteAdminAndLeaveConversationUseCaseImpl.bind: PromoteAdminAndLeaveConversationUseCase
    @Binds val CheckConversationLeaveConditionsUseCaseImpl.bind: CheckConversationLeaveConditionsUseCase
    @Binds val RenameConversationUseCaseImpl.bind: RenameConversationUseCase
    @Binds val ClearConversationContentUseCaseImpl.bind: ClearConversationContentUseCase
    @Binds val MarkConversationAsDeletedLocallyUseCaseImpl.bind: MarkConversationAsDeletedLocallyUseCase
    @Binds val GetLocallyDeletedConversationIdsUseCaseImpl.bind: GetLocallyDeletedConversationIdsUseCase
    @Binds val DeleteConversationLocallyUseCaseImpl.bind: DeleteConversationLocallyUseCase
    @Binds val LocalDeletionRepositoryImpl.bind: LocalDeletionRepository
    @Binds val UpdateConversationReceiptModeUseCaseImpl.bind: UpdateConversationReceiptModeUseCase
    @Binds val GenerateGuestRoomLinkUseCaseImpl.bind: GenerateGuestRoomLinkUseCase
    @Binds val RevokeGuestRoomLinkUseCaseImpl.bind: RevokeGuestRoomLinkUseCase
    @Binds val ObserveGuestRoomLinkUseCaseImpl.bind: ObserveGuestRoomLinkUseCase
    @Binds val UpdateMessageTimerUseCaseImpl.bind: UpdateMessageTimerUseCase
    @Binds val GetConversationUnreadEventsCountUseCaseImpl.bind: GetConversationUnreadEventsCountUseCase
    @Binds val RefreshConversationsWithoutMetadataUseCaseImpl.bind: RefreshConversationsWithoutMetadataUseCase
    @Binds val ObserveArchivedUnreadConversationsCountUseCaseImpl.bind: ObserveArchivedUnreadConversationsCountUseCase
    @Binds val ObserveUnreadConversationBadgeCountUseCaseImpl.bind: ObserveUnreadConversationBadgeCountUseCase
    @Binds val TypingIndicatorSenderHandlerImpl.bind: TypingIndicatorSenderHandler
    @Binds val TypingIndicatorOutgoingRepositoryImpl.bind: TypingIndicatorOutgoingRepository
    @Binds val SendTypingEventUseCaseImpl.bind: SendTypingEventUseCase
    @Binds val ObserveUsersTypingUseCaseImpl.bind: ObserveUsersTypingUseCase
    @Binds val ClearUsersTypingEventsUseCaseImpl.bind: ClearUsersTypingEventsUseCase
    @Binds val SetUserInformedAboutVerificationUseCaseImpl.bind: SetUserInformedAboutVerificationUseCase
    @Binds val ObserveDegradedConversationNotifiedUseCaseImpl.bind: ObserveDegradedConversationNotifiedUseCase
    @Binds val SetNotifiedAboutConversationUnderLegalHoldUseCaseImpl.bind: SetNotifiedAboutConversationUnderLegalHoldUseCase
    @Binds val ObserveConversationUnderLegalHoldNotifiedUseCaseImpl.bind: ObserveConversationUnderLegalHoldNotifiedUseCase
    @Binds val MigrateConversationToMLSUseCaseImpl.bind: MigrateConversationToMLSUseCase
    @Binds val UpdateChannelAddPermissionUseCaseImpl.bind: UpdateChannelAddPermissionUseCase
    @Binds val PersistNewSelfDeletionTimerUseCaseImpl.bind: PersistNewSelfDeletionTimerUseCase
    @Binds val ObserveSecurityClassificationLabelUseCaseImpl.bind: ObserveSecurityClassificationLabelUseCase
    @Binds val ObserveOtherUserSecurityClassificationLabelUseCaseImpl.bind: ObserveOtherUserSecurityClassificationLabelUseCase

    companion object {
        @Provides
        fun getConversations(conversationRepository: ConversationRepository): GetConversationsUseCase =
            GetConversationsUseCase(conversationRepository)

        @Provides
        fun getOneToOneConversationDetails(conversationRepository: ConversationRepository): GetOneToOneConversationDetailsUseCase =
            GetOneToOneConversationDetailsUseCase(conversationRepository)

        @Provides
        fun membersToMention(
            observeConversationMembers: ObserveConversationMembersUseCase,
            @SelfUserId selfUserId: UserId,
        ): MembersToMentionUseCase = MembersToMentionUseCase(observeConversationMembers, selfUserId)

        @Provides
        fun observeUserListById(userRepository: UserRepository): ObserveUserListByIdUseCase = ObserveUserListByIdUseCase(userRepository)

        @Provides
        fun observeConversationDetails(conversationRepository: ConversationRepository): ObserveConversationDetailsUseCase =
            ObserveConversationDetailsUseCase(conversationRepository)

        @Provides
        fun observeConversationRoleForUser(
            observeConversationMembers: ObserveConversationMembersUseCase,
            observeConversationDetails: ObserveConversationDetailsUseCase,
            observeSelfUser: ObserveSelfUserUseCase,
        ): ObserveConversationRoleForUserUseCase = ObserveConversationRoleForUserUseCase(
            observeConversationMembers,
            observeConversationDetails,
            observeSelfUser,
        )

        @Provides
        fun observeConversationInteractionAvailability(
            conversationRepository: ConversationRepository,
            userRepository: UserRepository,
            @SelfUserId selfUserId: UserId,
            selfClientIdProvider: CurrentClientIdProvider,
        ): ObserveConversationInteractionAvailabilityUseCase = ObserveConversationInteractionAvailabilityUseCase(
            conversationRepository,
            userRepository,
            selfUserId,
            selfClientIdProvider,
        )

        @Provides
        fun createChannel(createGroupConversation: GroupConversationCreator): CreateChannelUseCase =
            CreateChannelUseCase(createGroupConversation)

        @Provides
        fun addServiceToConversation(groupRepository: ConversationGroupRepository): AddServiceToConversationUseCase =
            AddServiceToConversationUseCase(groupRepository)

        @Provides
        fun updateConversationReadDate(
            conversationRepository: ConversationRepository,
            messageSender: MessageSender,
            currentClientIdProvider: CurrentClientIdProvider,
            @SelfUserId selfUserId: UserId,
            selfConversationIdProvider: SelfConversationIdProvider,
            sendConfirmation: SendConfirmationUseCase,
            workQueue: ConversationWorkQueue,
            logger: KaliumLogger,
        ): UpdateConversationReadDateUseCase = UpdateConversationReadDateUseCase(
            conversationRepository,
            messageSender,
            currentClientIdProvider,
            selfUserId,
            selfConversationIdProvider,
            sendConfirmation,
            workQueue,
            logger,
        )

        @Provides
        fun changeAccessForAppsInConversation(
            updateConversationAccessRole: UpdateConversationAccessRoleUseCase,
            systemMessageInserter: SystemMessageInserter,
            @SelfUserId selfUserId: UserId,
        ): ChangeAccessForAppsInConversationUseCase = ChangeAccessForAppsInConversationUseCase(
            updateConversationAccessRole,
            systemMessageInserter,
            selfUserId,
        )

        @Provides
        fun joinConversationViaCode(
            conversionsGroupRepository: ConversationGroupRepository,
            conversationRepository: ConversationRepository,
            memberJoinEventHandler: MemberJoinEventHandler,
            joinExistingMLSConversation: JoinExistingMLSConversationUseCase,
            mlsConversationRepository: MLSConversationRepository,
            transactionProvider: CryptoTransactionProvider,
            @SelfUserId selfUserId: UserId,
        ): JoinConversationViaCodeUseCase = JoinConversationViaCodeUseCase(
            conversionsGroupRepository,
            conversationRepository,
            memberJoinEventHandler,
            joinExistingMLSConversation,
            mlsConversationRepository,
            transactionProvider,
            selfUserId,
        )

        @Provides
        fun checkConversationInviteCode(
            conversationGroupRepository: ConversationGroupRepository,
            conversationRepository: ConversationRepository,
            @SelfUserId selfUserId: UserId,
        ): CheckConversationInviteCodeUseCase = CheckConversationInviteCodeUseCase(
            conversationGroupRepository,
            conversationRepository,
            selfUserId,
        )

        @Provides
        fun canCreatePasswordProtectedLinks(
            serverConfigRepository: ServerConfigRepository,
            @SelfUserId selfUserId: UserId,
        ): CanCreatePasswordProtectedLinksUseCase = CanCreatePasswordProtectedLinksUseCase(serverConfigRepository, selfUserId)

        @Provides
        fun isSelfUserViewerOnConversation(
            conversationRepository: ConversationRepository,
            selfTeamIdProvider: SelfTeamIdProvider,
        ): IsSelfUserViewerOnConversationUseCase = IsSelfUserViewerOnConversationUseCase(conversationRepository, selfTeamIdProvider)

        @Provides
        fun observeChannelsCreationPermission(
            channelsConfigStorage: ChannelsConfigurationStorage,
            selfUserObservationProvider: SelfUserObservationProvider,
        ): ObserveChannelsCreationPermissionUseCase = ObserveChannelsCreationPermissionUseCase(
            channelsConfigStorage,
            selfUserObservationProvider,
        )

        @Provides
        fun getConversationProtocolInfo(conversationRepository: ConversationRepository): GetConversationProtocolInfoUseCase =
            GetConversationProtocolInfoUseCase(conversationRepository)

        @Provides
        fun syncConversationCode(
            conversationGroupRepository: ConversationGroupRepository,
            sessionManager: SessionManager,
        ): SyncConversationCodeUseCase = SyncConversationCodeUseCase(conversationGroupRepository, sessionManager.getServerConfig().links)

        @Provides
        @SingleIn(AccountScope::class)
        fun conversationWorkQueue(
            @AccountCoroutineScope scope: CoroutineScope,
            logger: KaliumLogger,
            dispatcher: KaliumDispatcher,
        ): ConversationWorkQueue = ParallelConversationWorkQueue(scope, logger, dispatcher.default)

        @Provides
        fun recoverMLSConversationsForUser(
            recoverMLSConversations: RecoverMLSConversationsUseCase,
            joinExistingMLSConversations: JoinExistingMLSConversationsUseCase,
            transactionProvider: CryptoTransactionProvider,
        ): RecoverMLSConversationsForUserUseCase =
            RecoverMLSConversationsForUserUseCaseImpl(recoverMLSConversations, joinExistingMLSConversations, transactionProvider)
    }
}
