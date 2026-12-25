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

import com.wire.kalium.logic.data.conversation.ConversationDataSource
import com.wire.kalium.logic.data.conversation.ConversationGroupRepository
import com.wire.kalium.logic.data.conversation.ConversationGroupRepositoryImpl
import com.wire.kalium.logic.data.conversation.ConversationMetaDataDataSource
import com.wire.kalium.logic.data.conversation.ConversationMetaDataRepository
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.FetchConversationIfUnknownUseCase
import com.wire.kalium.logic.data.conversation.FetchConversationIfUnknownUseCaseImpl
import com.wire.kalium.logic.data.conversation.FetchConversationUseCase
import com.wire.kalium.logic.data.conversation.FetchConversationUseCaseImpl
import com.wire.kalium.logic.data.conversation.FetchConversationsUseCase
import com.wire.kalium.logic.data.conversation.FetchConversationsUseCaseImpl
import com.wire.kalium.logic.data.conversation.FetchMLSOneToOneConversationUseCase
import com.wire.kalium.logic.data.conversation.FetchMLSOneToOneConversationUseCaseImpl
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationUseCaseImpl
import com.wire.kalium.logic.data.conversation.MLSConversationDataSource
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.conversation.NewConversationMembersRepository
import com.wire.kalium.logic.data.conversation.NewConversationMembersRepositoryImpl
import com.wire.kalium.logic.data.conversation.NewGroupConversationSystemMessagesCreator
import com.wire.kalium.logic.data.conversation.NewGroupConversationSystemMessagesCreatorImpl
import com.wire.kalium.logic.data.conversation.PersistConversationUseCase
import com.wire.kalium.logic.data.conversation.PersistConversationUseCaseImpl
import com.wire.kalium.logic.data.conversation.PersistConversationsUseCase
import com.wire.kalium.logic.data.conversation.PersistConversationsUseCaseImpl
import com.wire.kalium.logic.data.conversation.SubconversationRepository
import com.wire.kalium.logic.data.conversation.SubconversationRepositoryImpl
import com.wire.kalium.logic.data.conversation.TypingIndicatorIncomingRepository
import com.wire.kalium.logic.data.conversation.TypingIndicatorIncomingRepositoryImpl
import com.wire.kalium.logic.data.conversation.UpdateConversationProtocolUseCase
import com.wire.kalium.logic.data.conversation.UpdateConversationProtocolUseCaseImpl
import com.wire.kalium.logic.data.conversation.folders.ConversationFolderDataSource
import com.wire.kalium.logic.data.conversation.folders.ConversationFolderRepository
import com.wire.kalium.logic.data.conversation.mls.PendingActionsRepository
import com.wire.kalium.logic.data.conversation.mls.PersistentPendingActionsRepository
import com.wire.kalium.logic.data.conversation.resetMLSConversation.ResetMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.resetMLSConversation.ResetMLSConversationUseCaseImpl
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.logic.data.meeting.MeetingDataSource
import com.wire.kalium.logic.data.meeting.MeetingRepository
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.conversation.delete.DeleteConversationUseCase
import com.wire.kalium.logic.feature.conversation.delete.DeleteConversationUseCaseImpl
import com.wire.kalium.logic.feature.conversation.mls.MLSOneOnOneConversationResolver
import com.wire.kalium.logic.feature.conversation.mls.MLSOneOnOneConversationResolverImpl
import com.wire.kalium.logic.feature.conversation.mls.OneOnOneMigrator
import com.wire.kalium.logic.feature.conversation.mls.OneOnOneMigratorImpl
import com.wire.kalium.logic.feature.conversation.mls.OneOnOneResolver
import com.wire.kalium.logic.feature.conversation.mls.OneOnOneResolverImpl
import com.wire.kalium.logic.feature.protocol.OneOnOneProtocolSelector
import com.wire.kalium.logic.feature.protocol.OneOnOneProtocolSelectorImpl
import com.wire.kalium.logic.feature.user.UpdateSupportedProtocolsAndResolveOneOnOnesUseCase
import com.wire.kalium.logic.feature.user.UpdateSupportedProtocolsAndResolveOneOnOnesUseCaseImpl
import com.wire.kalium.logic.sync.receiver.conversation.ConversationMessageTimerEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.ConversationMessageTimerEventHandlerImpl
import com.wire.kalium.persistence.dao.conversation.ConversationDAO
import com.wire.kalium.persistence.dao.message.MessageDAO
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@BindingContainer
internal interface ConversationBindings {
    @Binds val ConversationDataSource.bind: ConversationRepository
    @Binds val ConversationMetaDataDataSource.bind: ConversationMetaDataRepository
    @Binds val ConversationFolderDataSource.bind: ConversationFolderRepository
    @Binds val ConversationGroupRepositoryImpl.bind: ConversationGroupRepository
    @Binds val NewConversationMembersRepositoryImpl.bind: NewConversationMembersRepository
    @Binds val MLSConversationDataSource.bind: MLSConversationRepository
    @Binds val SubconversationRepositoryImpl.bind: SubconversationRepository
    @Binds val PersistentPendingActionsRepository.bind: PendingActionsRepository

    @Binds val PersistConversationsUseCaseImpl.bind: PersistConversationsUseCase
    @Binds val PersistConversationUseCaseImpl.bind: PersistConversationUseCase
    @Binds val FetchConversationUseCaseImpl.bind: FetchConversationUseCase
    @Binds val FetchConversationIfUnknownUseCaseImpl.bind: FetchConversationIfUnknownUseCase
    @Binds val FetchConversationsUseCaseImpl.bind: FetchConversationsUseCase
    @Binds val FetchMLSOneToOneConversationUseCaseImpl.bind: FetchMLSOneToOneConversationUseCase
    @Binds val JoinExistingMLSConversationUseCaseImpl.bind: JoinExistingMLSConversationUseCase
    @Binds val ResetMLSConversationUseCaseImpl.bind: ResetMLSConversationUseCase
    @Binds val DeleteConversationUseCaseImpl.bind: DeleteConversationUseCase

    @Binds val MLSOneOnOneConversationResolverImpl.bind: MLSOneOnOneConversationResolver
    @Binds val OneOnOneProtocolSelectorImpl.bind: OneOnOneProtocolSelector
    @Binds val OneOnOneMigratorImpl.bind: OneOnOneMigrator
    @Binds val OneOnOneResolverImpl.bind: OneOnOneResolver
    @Binds val UpdateSupportedProtocolsAndResolveOneOnOnesUseCaseImpl.bind: UpdateSupportedProtocolsAndResolveOneOnOnesUseCase
    @Binds val MeetingDataSource.bind: MeetingRepository
    @Binds val TypingIndicatorIncomingRepositoryImpl.bind: TypingIndicatorIncomingRepository
    @Binds val UpdateConversationProtocolUseCaseImpl.bind: UpdateConversationProtocolUseCase

    companion object {
        @Provides
        @SingleIn(AccountScope::class)
        fun newGroupConversationSystemMessagesCreator(
            persistMessage: PersistMessageUseCase,
            selfTeamIdProvider: SelfTeamIdProvider,
            qualifiedIdMapper: QualifiedIdMapper,
            @SelfUserId selfUserId: UserId,
        ): NewGroupConversationSystemMessagesCreator =
            NewGroupConversationSystemMessagesCreatorImpl(persistMessage, selfTeamIdProvider, qualifiedIdMapper, selfUserId)

        @Provides
        @SingleIn(AccountScope::class)
        fun conversationMessageTimerEventHandler(
            conversationDAO: ConversationDAO,
            messageDAO: MessageDAO,
            persistMessage: PersistMessageUseCase,
        ): ConversationMessageTimerEventHandler = ConversationMessageTimerEventHandlerImpl(conversationDAO, messageDAO, persistMessage)
    }
}
