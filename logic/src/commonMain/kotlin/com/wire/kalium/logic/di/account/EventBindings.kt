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

import com.wire.kalium.logic.data.conversation.ConversationMapper
import com.wire.kalium.logic.data.conversation.ReceiptModeMapper
import com.wire.kalium.logic.data.event.EventDataSource
import com.wire.kalium.logic.data.event.EventRepository
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.data.message.SystemMessageInserter
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.getServerConfig
import com.wire.kalium.logic.sync.incremental.EventProcessor
import com.wire.kalium.logic.sync.incremental.EventProcessorImpl
import com.wire.kalium.logic.sync.receiver.ConversationEventReceiver
import com.wire.kalium.logic.sync.receiver.ConversationEventReceiverImpl
import com.wire.kalium.logic.sync.receiver.FeatureConfigEventReceiver
import com.wire.kalium.logic.sync.receiver.FeatureConfigEventReceiverImpl
import com.wire.kalium.logic.sync.receiver.FederationEventReceiver
import com.wire.kalium.logic.sync.receiver.FederationEventReceiverImpl
import com.wire.kalium.logic.sync.receiver.MeetingEventReceiver
import com.wire.kalium.logic.sync.receiver.MeetingEventReceiverImpl
import com.wire.kalium.logic.sync.receiver.TeamEventReceiver
import com.wire.kalium.logic.sync.receiver.TeamEventReceiverImpl
import com.wire.kalium.logic.sync.receiver.UserEventReceiver
import com.wire.kalium.logic.sync.receiver.UserEventReceiverImpl
import com.wire.kalium.logic.sync.receiver.UserPropertiesEventReceiver
import com.wire.kalium.logic.sync.receiver.UserPropertiesEventReceiverImpl
import com.wire.kalium.logic.sync.receiver.conversation.AccessUpdateEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.ChannelAddPermissionUpdateEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.ChannelAddPermissionUpdateEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.conversation.DeleteConversationReminderEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.DeleteConversationReminderEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.conversation.DeletedConversationEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.DeletedConversationEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.conversation.MLSResetConversationEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.MLSResetConversationEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.conversation.MLSWelcomeEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.MLSWelcomeEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.conversation.MemberChangeEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.MemberChangeEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.conversation.MemberJoinEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.MemberJoinEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.conversation.MemberLeaveEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.MemberLeaveEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.conversation.NewConversationEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.NewConversationEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.conversation.ProtocolUpdateEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.ProtocolUpdateEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.conversation.ReceiptModeUpdateEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.ReceiptModeUpdateEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.conversation.RenamedConversationEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.RenamedConversationEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.conversation.message.NewMessageEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.message.NewMessageEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.CodeDeletedHandler
import com.wire.kalium.logic.sync.receiver.handler.CodeDeletedHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.CodeUpdateHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.CodeUpdatedHandler
import com.wire.kalium.logic.sync.receiver.handler.SessionRefreshSuggestedEventHandler
import com.wire.kalium.logic.sync.receiver.handler.SessionRefreshSuggestedEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.TypingIndicatorHandler
import com.wire.kalium.logic.sync.receiver.handler.TypingIndicatorHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.UserPropertiesEventHandler
import com.wire.kalium.logic.sync.receiver.meeting.MeetingCreateEventHandler
import com.wire.kalium.logic.sync.receiver.meeting.MeetingCreateEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.meeting.MeetingDeleteEventHandler
import com.wire.kalium.logic.sync.receiver.meeting.MeetingDeleteEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.meeting.MeetingMemberAddEventHandler
import com.wire.kalium.logic.sync.receiver.meeting.MeetingMemberAddEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.meeting.MeetingUpdateEventHandler
import com.wire.kalium.logic.sync.receiver.meeting.MeetingUpdateEventHandlerImpl
import com.wire.kalium.network.networkContainer.AuthenticatedNetworkContainer
import com.wire.kalium.network.session.SessionManager
import com.wire.kalium.persistence.config.UserConfigStorage
import com.wire.kalium.persistence.dao.conversation.ConversationDAO
import com.wire.kalium.persistence.dao.conversation.folder.ConversationFolderDAO
import com.wire.kalium.persistence.dao.message.MessageDAO
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** Receiving events: the repository, the processor, and one handler per event type. */
@BindingContainer
internal interface EventBindings {
    @Binds val EventDataSource.bind: EventRepository
    @Binds val EventProcessorImpl.bind: EventProcessor
    @Binds val ConversationEventReceiverImpl.bind: ConversationEventReceiver
    @Binds val UserEventReceiverImpl.bind: UserEventReceiver
    @Binds val TeamEventReceiverImpl.bind: TeamEventReceiver
    @Binds val FeatureConfigEventReceiverImpl.bind: FeatureConfigEventReceiver
    @Binds val UserPropertiesEventReceiverImpl.bind: UserPropertiesEventReceiver
    @Binds val FederationEventReceiverImpl.bind: FederationEventReceiver
    @Binds val MeetingEventReceiverImpl.bind: MeetingEventReceiver
    @Binds val NewMessageEventHandlerImpl.bind: NewMessageEventHandler
    @Binds val NewConversationEventHandlerImpl.bind: NewConversationEventHandler
    @Binds val DeletedConversationEventHandlerImpl.bind: DeletedConversationEventHandler
    @Binds val DeleteConversationReminderEventHandlerImpl.bind: DeleteConversationReminderEventHandler
    @Binds val MemberJoinEventHandlerImpl.bind: MemberJoinEventHandler
    @Binds val MemberLeaveEventHandlerImpl.bind: MemberLeaveEventHandler
    @Binds val MemberChangeEventHandlerImpl.bind: MemberChangeEventHandler
    @Binds val MLSWelcomeEventHandlerImpl.bind: MLSWelcomeEventHandler
    @Binds val TypingIndicatorHandlerImpl.bind: TypingIndicatorHandler
    @Binds val ProtocolUpdateEventHandlerImpl.bind: ProtocolUpdateEventHandler
    @Binds val ChannelAddPermissionUpdateEventHandlerImpl.bind: ChannelAddPermissionUpdateEventHandler
    @Binds val MLSResetConversationEventHandlerImpl.bind: MLSResetConversationEventHandler
    @Binds val MeetingCreateEventHandlerImpl.bind: MeetingCreateEventHandler
    @Binds val MeetingDeleteEventHandlerImpl.bind: MeetingDeleteEventHandler
    @Binds val MeetingUpdateEventHandlerImpl.bind: MeetingUpdateEventHandler
    @Binds val MeetingMemberAddEventHandlerImpl.bind: MeetingMemberAddEventHandler

    companion object {
        @Provides
        fun userPropertiesEventHandler(
            userConfigStorage: UserConfigStorage,
            conversationFolderDAO: ConversationFolderDAO,
        ): UserPropertiesEventHandler = UserPropertiesEventHandler(userConfigStorage, conversationFolderDAO)

        @Provides
        @SingleIn(AccountScope::class)
        fun renamedConversationEventHandler(
            conversationDAO: ConversationDAO,
            messageDAO: MessageDAO,
            persistMessage: PersistMessageUseCase,
        ): RenamedConversationEventHandler = RenamedConversationEventHandlerImpl(conversationDAO, messageDAO, persistMessage)

        @Provides
        fun receiptModeUpdateEventHandler(
            conversationDAO: ConversationDAO,
            messageDAO: MessageDAO,
            persistMessage: PersistMessageUseCase,
            receiptModeMapper: ReceiptModeMapper,
        ): ReceiptModeUpdateEventHandler =
            ReceiptModeUpdateEventHandlerImpl(conversationDAO, messageDAO, persistMessage, receiptModeMapper)

        @Provides
        @SingleIn(AccountScope::class)
        fun codeUpdatedHandler(conversationDAO: ConversationDAO, sessionManager: SessionManager): CodeUpdatedHandler =
            CodeUpdateHandlerImpl(conversationDAO, sessionManager.getServerConfig().links)

        @Provides
        fun codeDeletedHandler(conversationDAO: ConversationDAO): CodeDeletedHandler = CodeDeletedHandlerImpl(conversationDAO)

        @Provides
        fun accessUpdateEventHandler(
            @SelfUserId selfUserId: UserId,
            conversationDAO: ConversationDAO,
            systemMessageInserter: SystemMessageInserter,
            conversationMapper: ConversationMapper,
        ): AccessUpdateEventHandler = AccessUpdateEventHandler(selfUserId, conversationDAO, systemMessageInserter, conversationMapper)

        @Provides
        fun sessionRefreshSuggestedEventHandler(
            networkContainer: AuthenticatedNetworkContainer,
            sessionManager: SessionManager,
        ): SessionRefreshSuggestedEventHandler = SessionRefreshSuggestedEventHandlerImpl(networkContainer, sessionManager)
    }
}
