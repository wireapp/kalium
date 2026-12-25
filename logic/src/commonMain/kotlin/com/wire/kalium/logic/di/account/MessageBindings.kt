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

import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.logic.data.asset.AssetAuditFeatureHandler
import com.wire.kalium.logic.data.asset.AssetAuditFeatureHandlerImpl
import com.wire.kalium.logic.data.asset.AssetDataSource
import com.wire.kalium.logic.data.asset.AssetRepository
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.id.IdMapper
import com.wire.kalium.logic.data.message.CompositeMessageDataSource
import com.wire.kalium.logic.data.message.CompositeMessageRepository
import com.wire.kalium.logic.data.message.MessageDataSource
import com.wire.kalium.logic.data.message.MessageMetadataRepository
import com.wire.kalium.logic.data.message.MessageMetadataSource
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.data.message.PersistMessageUseCaseImpl
import com.wire.kalium.logic.data.message.PollMessageDataSource
import com.wire.kalium.logic.data.message.PollMessageRepository
import com.wire.kalium.logic.data.message.ProtoContentMapper
import com.wire.kalium.logic.data.message.SessionEstablisher
import com.wire.kalium.logic.data.message.SessionEstablisherImpl
import com.wire.kalium.logic.data.message.SystemMessageInserter
import com.wire.kalium.logic.data.message.SystemMessageInserterImpl
import com.wire.kalium.logic.data.message.reaction.ReactionRepository
import com.wire.kalium.logic.data.message.reaction.ReactionRepositoryImpl
import com.wire.kalium.logic.data.message.receipt.ReceiptRepository
import com.wire.kalium.logic.data.message.receipt.ReceiptRepositoryImpl
import com.wire.kalium.logic.data.mls.MLSMissingUsersMessageRejectionHandler
import com.wire.kalium.logic.data.notification.NotificationEventsManager
import com.wire.kalium.logic.data.notification.NotificationEventsManagerImpl
import com.wire.kalium.logic.data.prekey.PreKeyDataSource
import com.wire.kalium.logic.data.prekey.PreKeyRepository
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.message.MessageSendingInterceptor
import com.wire.kalium.logic.feature.message.MessageSendingInterceptorImpl
import com.wire.kalium.logic.feature.message.ProteusRecipientsDataSource
import com.wire.kalium.logic.feature.message.RefreshPendingTextPolicy
import com.wire.kalium.logic.feature.message.StaleEpochVerifier
import com.wire.kalium.logic.feature.message.SyncedSendingSession
import com.wire.kalium.logic.feature.message.confirmation.ConfirmationDeliveryHandler
import com.wire.kalium.logic.feature.message.confirmation.ConfirmationDeliveryHandlerImpl
import com.wire.kalium.logic.feature.message.confirmation.SendDeliverSignalUseCase
import com.wire.kalium.logic.feature.message.confirmation.SendDeliverSignalUseCaseImpl
import com.wire.kalium.logic.feature.message.ephemeral.DeleteEphemeralMessageForSelfUserAsReceiverUseCase
import com.wire.kalium.logic.feature.message.ephemeral.DeleteEphemeralMessageForSelfUserAsReceiverUseCaseImpl
import com.wire.kalium.logic.feature.message.ephemeral.DeleteEphemeralMessageForSelfUserAsSenderUseCase
import com.wire.kalium.logic.feature.message.ephemeral.DeleteEphemeralMessageForSelfUserAsSenderUseCaseImpl
import com.wire.kalium.logic.feature.message.ephemeral.EphemeralMessageDeletionHandler
import com.wire.kalium.logic.feature.message.ephemeral.EphemeralMessageDeletionHandlerImpl
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveSelfDeletionTimerSettingsForConversationUseCase
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveSelfDeletionTimerSettingsForConversationUseCaseImpl
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.sync.UserSessionWorkScheduler
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldHandler
import com.wire.kalium.messaging.sending.MLSMessageCreator
import com.wire.kalium.messaging.sending.MLSMessageCreatorImpl
import com.wire.kalium.messaging.sending.MessageEnvelopeCreator
import com.wire.kalium.messaging.sending.MessageEnvelopeCreatorImpl
import com.wire.kalium.messaging.sending.MessageSendFailureHandler
import com.wire.kalium.messaging.sending.MessageSendFailureHandlerImpl
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.messaging.sending.MessageSenderImpl
import com.wire.kalium.messaging.sending.ProteusRecipients
import com.wire.kalium.messaging.sending.SendingSession
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first

@BindingContainer
internal interface MessageBindings {
    @Binds val MessageDataSource.bind: MessageRepository
    @Binds val NotificationEventsManagerImpl.bind: NotificationEventsManager
    @Binds val PersistMessageUseCaseImpl.bind: PersistMessageUseCase
    @Binds val SystemMessageInserterImpl.bind: SystemMessageInserter
    @Binds val ReactionRepositoryImpl.bind: ReactionRepository
    @Binds val ReceiptRepositoryImpl.bind: ReceiptRepository
    @Binds val CompositeMessageDataSource.bind: CompositeMessageRepository
    @Binds val MessageMetadataSource.bind: MessageMetadataRepository
    @Binds val PollMessageDataSource.bind: PollMessageRepository
    @Binds val AssetDataSource.bind: AssetRepository
    @Binds val AssetAuditFeatureHandlerImpl.bind: AssetAuditFeatureHandler
    @Binds val PreKeyDataSource.bind: PreKeyRepository
    @Binds val EphemeralMessageDeletionHandlerImpl.bind: EphemeralMessageDeletionHandler
    @Binds val DeleteEphemeralMessageForSelfUserAsReceiverUseCaseImpl.bind: DeleteEphemeralMessageForSelfUserAsReceiverUseCase
    @Binds val DeleteEphemeralMessageForSelfUserAsSenderUseCaseImpl.bind: DeleteEphemeralMessageForSelfUserAsSenderUseCase
    @Binds val ConfirmationDeliveryHandlerImpl.bind: ConfirmationDeliveryHandler
    @Binds val SendDeliverSignalUseCaseImpl.bind: SendDeliverSignalUseCase
    @Binds val MessageSendingInterceptorImpl.bind: MessageSendingInterceptor
    @Binds val ProteusRecipientsDataSource.bind: ProteusRecipients
    @Binds val SyncedSendingSession.bind: SendingSession
    @Binds val ObserveSelfDeletionTimerSettingsForConversationUseCaseImpl.bind: ObserveSelfDeletionTimerSettingsForConversationUseCase

    companion object {
        @Provides
        @SingleIn(AccountScope::class)
        fun sessionEstablisher(preKeyRepository: PreKeyRepository, idMapper: IdMapper): SessionEstablisher =
            SessionEstablisherImpl(preKeyRepository::establishSessions, idMapper)

        @Provides
        @SingleIn(AccountScope::class)
        fun messageSendFailureHandler(
            recipients: ProteusRecipients,
            messageRepository: MessageRepository,
            workScheduler: UserSessionWorkScheduler,
        ): MessageSendFailureHandler = MessageSendFailureHandlerImpl(
            recipients = recipients,
            updateMessageStatus = messageRepository::updateMessageStatus,
            scheduleResend = workScheduler::scheduleSendingOfPendingMessages,
        )

        @Provides
        fun messageEnvelopeCreator(
            @SelfUserId selfUserId: UserId,
            conversationRepository: ConversationRepository,
            protoContentMapper: ProtoContentMapper,
            idMapper: IdMapper,
        ): MessageEnvelopeCreator = MessageEnvelopeCreatorImpl(
            legalHoldStatus = { conversationRepository.observeLegalHoldStatus(it).first() },
            selfUserId = selfUserId,
            protoContentMapper = protoContentMapper,
            idMapper = idMapper,
        )

        @Provides
        fun mlsMessageCreator(
            @SelfUserId selfUserId: UserId,
            conversationRepository: ConversationRepository,
            mlsConversationRepository: MLSConversationRepository,
            joinExistingMLSConversation: JoinExistingMLSConversationUseCase,
            protoContentMapper: ProtoContentMapper,
            idMapper: IdMapper,
        ): MLSMessageCreator = MLSMessageCreatorImpl(
            legalHoldStatus = { conversationRepository.observeLegalHoldStatus(it).first() },
            commitPendingProposals = mlsConversationRepository::commitPendingProposals,
            joinConversation = { context, conversationId -> joinExistingMLSConversation(context, conversationId) },
            encrypt = mlsConversationRepository::encryptMessage,
            encryptTransient = mlsConversationRepository::encryptTransientMessage,
            encryptTargeted = mlsConversationRepository::encryptTargetedMessage,
            selfUserId = selfUserId,
            protoContentMapper = protoContentMapper,
            idMapper = idMapper,
        )

        // Sending can start a self-deletion timer, and the timer's handler sends messages.
        @Provides
        @SingleIn(AccountScope::class)
        fun messageSender(
            messageRepository: MessageRepository,
            conversationRepository: ConversationRepository,
            session: SendingSession,
            messageSendFailureHandler: MessageSendFailureHandler,
            sessionEstablisher: SessionEstablisher,
            messageEnvelopeCreator: MessageEnvelopeCreator,
            mlsMessageCreator: MLSMessageCreator,
            refreshPendingTextPolicy: RefreshPendingTextPolicy,
            interceptor: MessageSendingInterceptor,
            legalHoldHandler: LegalHoldHandler,
            staleEpochVerifier: StaleEpochVerifier,
            missingUsersHandler: MLSMissingUsersMessageRejectionHandler,
            userRepository: UserRepository,
            ephemeralMessageDeletionHandler: Lazy<EphemeralMessageDeletionHandler>,
            @AccountCoroutineScope scope: CoroutineScope,
            kaliumConfigs: KaliumConfigs,
        ): MessageSender = MessageSenderImpl(
            messages = messageRepository,
            transport = messageRepository,
            conversations = conversationRepository,
            session = session,
            messageSendFailureHandler = messageSendFailureHandler,
            sessionEstablisher = sessionEstablisher,
            messageEnvelopeCreator = messageEnvelopeCreator,
            mlsMessageCreator = mlsMessageCreator,
            prepareMessage = { message -> refreshPendingTextPolicy(message).flatMap { interceptor.prepareMessage(it) } },
            legalHoldEnabledAfter = legalHoldHandler::handleMessageSendFailure,
            verifyEpoch = { context, conversationId -> staleEpochVerifier.verifyEpoch(context, conversationId) },
            handleGroupOutOfSync = missingUsersHandler::handle,
            broadcastRecipients = userRepository::getAllRecipients,
            enqueueSelfDeletion = { message, expiration ->
                ephemeralMessageDeletionHandler.value.enqueueSelfDeletion(message, expiration)
            },
            scope = scope,
            targetedAndTransientMLSMessagesEnabled = kaliumConfigs.targetedAndTransientMLSMessagesEnabled,
        )
    }
}
