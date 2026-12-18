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

package com.wire.kalium.logic.sync.receiver.conversation.message

import com.wire.kalium.common.error.ProteusFailure
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.common.error.MLSFailure
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.analytics.MetricEvent
import com.wire.kalium.logic.data.analytics.SessionMetricObserver
import com.wire.kalium.logic.data.analytics.toMlsResetCause
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.event.Event
import com.wire.kalium.logic.data.event.EventDeliveryInfo
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.message.decryptionFailureContent
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.getType
import com.wire.kalium.logic.data.message.typeDescription
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.message.StaleEpochVerifier
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.cryptography.CryptoTransactionContext
import com.wire.kalium.logic.data.client.wrapInMLSContext
import com.wire.kalium.logic.data.conversation.HandleWrongExternalSenderUseCase
import com.wire.kalium.logic.data.conversation.resetMLSConversation.ResetMLSConversationUseCase
import com.wire.kalium.logic.sync.incremental.EventSource
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldHandler
import com.wire.kalium.logic.util.EventProcessingLogger
import com.wire.kalium.logic.util.createEventProcessingLogger
import com.wire.kalium.util.serialization.toJsonElement

internal interface NewMessageEventHandler {
    suspend fun handleNewProteusMessage(
        transactionContext: CryptoTransactionContext,
        event: Event.Conversation.NewMessage,
        deliveryInfo: EventDeliveryInfo
    )

    suspend fun handleNewMLSMessage(
        transactionContext: CryptoTransactionContext,
        event: Event.Conversation.NewMLSMessage,
        deliveryInfo: EventDeliveryInfo
    ): Either<CoreFailure, Unit>

    suspend fun flushPendingSideEffects()
}

@Suppress("LongParameterList")
internal class NewMessageEventHandlerImpl(
    private val proteusMessageUnpacker: ProteusMessageUnpacker,
    private val mlsMessageUnpacker: MLSMessageUnpacker,
    private val applicationMessageHandler: ApplicationMessageHandler,
    private val legalHoldHandler: LegalHoldHandler,
    private val enqueueSelfDeletion: (conversationId: ConversationId, messageId: String) -> Unit,
    private val enqueueConfirmationDelivery: suspend (conversationId: ConversationId, messageId: String) -> Unit,
    private val selfUserId: UserId,
    private val staleEpochVerifier: StaleEpochVerifier,
    private val resetMLSConversation: ResetMLSConversationUseCase,
    private val handleWrongExternalSender: HandleWrongExternalSenderUseCase,
    private val rejoinQueue: MLSRejoinQueue,
    private val bufferedMLSMessageRecoveryTracker: BufferedMLSMessageRecoveryTracker = BufferedMLSMessageRecoveryTracker(),
    private val metricObserver: SessionMetricObserver = SessionMetricObserver.None,
) : NewMessageEventHandler {

    private val logger by lazy { kaliumLogger.withFeatureId(KaliumLogger.Companion.ApplicationFlow.EVENT_RECEIVER) }

    override suspend fun handleNewProteusMessage(
        transactionContext: CryptoTransactionContext,
        event: Event.Conversation.NewMessage,
        deliveryInfo: EventDeliveryInfo
    ) {
        val eventLogger = logger.createEventProcessingLogger(event)
        proteusMessageUnpacker.unpackProteusMessage(transactionContext.proteus, event) {
            processApplicationMessage(transactionContext, it, deliveryInfo)
            it
        }.onSuccess {
            eventLogger.logSuccess(
                "protocol" to "Proteus",
                "messageType" to it.messageTypeDescription,
            )
        }.onFailure {
            if (it is ProteusFailure) {
                metricObserver.onMetricEvent(MetricEvent.ProteusDecryptionFailed(it.proteusException.code.name.lowercase()))
            }
            val logMap = mapOf(
                "event" to event.toLogMap(),
                "errorInfo" to "$it",
                "protocol" to "Proteus"
            )

            when (ProteusMessageFailureHandler.handleFailure(it)) {
                ProteusMessageFailureResolution.Ignore -> {
                    logger.i("Ignoring event: ${logMap.toJsonElement()}")
                    eventLogger.logFailure(it, "protocol" to "Proteus", "proteusOutcome" to "IGNORE")
                }

                ProteusMessageFailureResolution.RecoverSession -> {
                    logger.e("Proteus failure requires session recovery: ${logMap.toJsonElement()}")
                    eventLogger.logFailure(it, "protocol" to "Proteus", "proteusOutcome" to "RECOVER_SESSION")
                    persistProteusDecryptionFailure(
                        failure = it,
                        event = event,
                        isDecryptionResolved = false
                    )
                }

                ProteusMessageFailureResolution.InformUser -> {
                    logger.e("Failed to decrypt event: ${logMap.toJsonElement()}")
                    persistProteusDecryptionFailure(
                        failure = it,
                        event = event,
                        isDecryptionResolved = true
                    )
                    eventLogger.logFailure(it, "protocol" to "Proteus")
                }
            }
        }
    }

    private suspend fun persistProteusDecryptionFailure(
        failure: CoreFailure,
        event: Event.Conversation.NewMessage,
        isDecryptionResolved: Boolean
    ) {
        applicationMessageHandler.handleDecryptionError(
            eventId = event.id,
            conversationId = event.conversationId,
            messageInstant = event.messageInstant,
            senderUserId = event.senderUserId,
            senderClientId = event.senderClientId,
            content = event.decryptionFailureContent(failure, isDecryptionResolved)
        )
    }

    @Suppress("LongMethod", "CyclomaticComplexMethod")
    override suspend fun handleNewMLSMessage(
        transactionContext: CryptoTransactionContext,
        event: Event.Conversation.NewMLSMessage,
        deliveryInfo: EventDeliveryInfo
    ): Either<CoreFailure, Unit> {
        var eventLogger = logger.createEventProcessingLogger(event)
        when (val unpackResult = transactionContext.wrapInMLSContext { mlsMessageUnpacker.unpackMlsMessage(it, event) }) {
            is Either.Left -> {
                val failure = unpackResult.value
                val needsRejoin = failure is MLSFailure.WrongEpoch || failure is MLSFailure.ConversationNotFound
                if (needsRejoin && event.subconversationId == null) return queueRejoin(event, failure, eventLogger)
                when (MLSMessageFailureHandler.handleFailure(failure)) {
                    is MLSMessageFailureResolution.Ignore ->
                        eventLogger.logFailure(failure, "protocol" to "MLS", "mlsOutcome" to "IGNORE")

                    is MLSMessageFailureResolution.Buffered ->
                        handleBufferedMLSMessage(transactionContext, event, failure, eventLogger)

                    is MLSMessageFailureResolution.InformUser -> {
                        if (failure.isInvalidSignature() && event.subconversationId == null &&
                            handleWrongExternalSender(transactionContext, event.conversationId)
                        ) {
                            // A proposal of the hosting backend, not a message the user missed.
                            eventLogger.logFailure(failure, "protocol" to "MLS", "mlsOutcome" to "WRONG_EXTERNAL_SENDER")
                        } else {
                            eventLogger.logFailure(failure, "protocol" to "MLS", "mlsOutcome" to "INFORM_USER")
                            persistMLSDecryptionFailure(event)
                        }
                    }

                    is MLSMessageFailureResolution.OutOfSync -> {
                        bufferedMLSMessageRecoveryTracker.clear(event.conversationId, event.subconversationId)
                        eventLogger.logFailure(failure, "protocol" to "MLS", "mlsOutcome" to "OUT_OF_SYNC")
                        staleEpochVerifier.verifyEpoch(
                            transactionContext,
                            event.conversationId,
                            event.subconversationId,
                            event.messageInstant
                        )
                    }

                    MLSMessageFailureResolution.ResetConversation -> {
                        bufferedMLSMessageRecoveryTracker.clear(event.conversationId, event.subconversationId)
                        eventLogger.logFailure(failure, "protocol" to "MLS", "mlsOutcome" to "OUT_OF_SYNC")
                        resetMLSConversation(event.conversationId, transactionContext, failure.toMlsResetCause())
                    }
                }
            }
            is Either.Right -> {
                val batchResult = unpackResult.value
                bufferedMLSMessageRecoveryTracker.clear(event.conversationId, event.subconversationId)
                batchResult.forEach { message ->
                    if (message is MessageUnpackResult.ApplicationMessage) {
                        processApplicationMessage(transactionContext, message, deliveryInfo)
                    }
                    eventLogger.logSuccess(
                        "protocol" to "MLS",
                        "isPartOfMLSBatch" to (batchResult.size > 1),
                        "messageType" to message.messageTypeDescription
                    )
                    // reset the time for next messages, if this is a batch
                    eventLogger = logger.createEventProcessingLogger(event)
                }
            }
        }
        return Either.Right(Unit)
    }

    private suspend fun queueRejoin(
        event: Event.Conversation.NewMLSMessage,
        failure: CoreFailure,
        eventLogger: EventProcessingLogger
    ): Either<CoreFailure, Unit> {
        bufferedMLSMessageRecoveryTracker.clear(event.conversationId, event.subconversationId)
        rejoinQueue.request(event.conversationId, event.messageInstant)
        eventLogger.logFailure(failure, "protocol" to "MLS", "mlsOutcome" to "REJOIN_QUEUED")
        return Either.Right(Unit)
    }

    private suspend fun persistMLSDecryptionFailure(event: Event.Conversation.NewMLSMessage) {
        // Messages from subconversations should not send a system message.
        if (event.subconversationId == null) {
            applicationMessageHandler.handleDecryptionError(
                eventId = event.id,
                conversationId = event.conversationId,
                messageInstant = event.messageInstant,
                senderUserId = event.senderUserId,
                senderClientId = ClientId(""), // TODO(mls): client ID not available for MLS messages
                content = MessageContent.FailedDecryption(
                    isDecryptionResolved = false,
                    senderUserId = event.senderUserId
                )
            )
        }
    }

    private suspend fun handleBufferedMLSMessage(
        transactionContext: CryptoTransactionContext,
        event: Event.Conversation.NewMLSMessage,
        failure: CoreFailure,
        eventLogger: EventProcessingLogger
    ) {
        val shouldRecover = bufferedMLSMessageRecoveryTracker.observeBufferedMessage(
            event.conversationId,
            event.subconversationId,
            event.messageInstant
        )
        if (shouldRecover && event.subconversationId == null) {
            // Like WrongEpoch: a main conversation rejoins after the batch, never inside its transaction.
            bufferedMLSMessageRecoveryTracker.clear(event.conversationId, event.subconversationId)
            rejoinQueue.request(event.conversationId, event.messageInstant)
            eventLogger.logFailure(failure, "protocol" to "MLS", "mlsOutcome" to "BUFFERED_REJOIN_QUEUED")
        } else if (shouldRecover) {
            eventLogger.logFailure(failure, "protocol" to "MLS", "mlsOutcome" to "BUFFERED_RECOVERY")
            staleEpochVerifier.verifyEpoch(
                transactionContext,
                event.conversationId,
                event.subconversationId,
                event.messageInstant
            ).onSuccess {
                bufferedMLSMessageRecoveryTracker.clear(event.conversationId, event.subconversationId)
            }.onFailure { recoveryFailure ->
                // Tracking window is kept, so the next buffered message retries the recovery.
                logger.w(
                    "Buffered MLS message recovery failed for conversation ${event.conversationId.toLogString()}, " +
                        "will retry on next buffered message: $recoveryFailure"
                )
            }
        } else {
            eventLogger.logFailure(failure, "protocol" to "MLS", "mlsOutcome" to "BUFFERED")
        }
    }

    private suspend fun processApplicationMessage(
        transactionContext: CryptoTransactionContext,
        message: MessageUnpackResult.ApplicationMessage,
        deliveryInfo: EventDeliveryInfo,
    ) {
        if (!message.isAcceptedDelivery()) {
            logger.w(
                "Rejected ${message.content.messageContent.getType()} message received as " +
                    "targeted = ${message.targeted}, transient = ${message.transient}"
            )
            return
        }
        if (message.content.legalHoldStatus != Conversation.LegalHoldStatus.UNKNOWN) {
            legalHoldHandler.handleNewMessage(message, isLive = deliveryInfo.source == EventSource.LIVE)
        }
        handleSuccessfulResult(transactionContext, message)
        onMessageInserted(message)
    }

    private val MessageUnpackResult.messageTypeDescription
        get() = when (this) {
            is MessageUnpackResult.ApplicationMessage -> content.messageContent.typeDescription()
            MessageUnpackResult.InvalidMessage -> "Invalid"
            MessageUnpackResult.HandshakeMessage -> "Handshake"
        }

    private suspend fun onMessageInserted(result: MessageUnpackResult.ApplicationMessage) {
        if (result.senderUserId != selfUserId && result.content.messageContent is MessageContent.Regular) {
            enqueueConfirmationDelivery(result.conversationId, result.content.messageUid)
        }

        if (result.senderUserId == selfUserId && result.content.expiresAfterMillis != null) {
            enqueueSelfDeletion(
                result.conversationId,
                result.content.messageUid
            )
        }
    }

    private suspend fun handleSuccessfulResult(
        transactionContext: CryptoTransactionContext,
        result: MessageUnpackResult.ApplicationMessage
    ) {
        applicationMessageHandler.handleContent(
            transactionContext = transactionContext,
            conversationId = result.conversationId,
            messageInstant = result.instant,
            senderUserId = result.senderUserId,
            senderClientId = result.senderClientId,
            content = result.content
        )
    }

    override suspend fun flushPendingSideEffects() {
        applicationMessageHandler.flushPendingSideEffects()
    }
}
