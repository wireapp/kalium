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

package com.wire.kalium.logic.feature.message.receipt

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.nullableFold
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logger.obfuscateId
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.data.message.receipt.ReceiptType
import com.wire.kalium.logic.data.properties.UserPropertyRepository
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.message.MessageOperationResult
import com.wire.kalium.logic.featureFlags.FeatureSupport
import com.wire.kalium.logic.sync.SyncStateObserver
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.messaging.sending.MessageTarget
import com.wire.kalium.util.serialization.toJsonElement
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlin.uuid.Uuid

/**
 * This use case allows to send a confirmation type [ReceiptType.READ]
 *
 * - For 1:1 we take into consideration [UserPropertyRepository.getReadReceiptsStatus]
 * - For group conversations we have to look for each group conversation configuration.
 * - For MLS group conversations, receipts are only sent when [FeatureSupport.isTargetedAndTransientMessagesSupported]
 *   is true. Receipts are targeted to the original sender, and without targeted MLS messages they would be sent to the whole group.
 */
internal interface SendConfirmationUseCase {
    suspend operator fun invoke(
        conversationId: ConversationId,
        afterDateTime: Instant,
        untilDateTime: Instant
    ): MessageOperationResult
}

@Suppress("LongParameterList", "FunctionNaming")
internal fun SendConfirmationUseCase(
    currentClientIdProvider: CurrentClientIdProvider,
    syncManager: SyncStateObserver,
    messageSender: MessageSender,
    selfUserId: UserId,
    conversationRepository: ConversationRepository,
    messageRepository: MessageRepository,
    userPropertyRepository: UserPropertyRepository,
    featureSupport: FeatureSupport,
) = object : SendConfirmationUseCase {
    val TAG = "SendConfirmation"
    val conversationIdKey = "conversationId"
    val messageIdsKey = "messageIds"
    val statusKey = "status"

    private val logger by lazy { kaliumLogger.withFeatureId(KaliumLogger.Companion.ApplicationFlow.MESSAGES) }

    override suspend operator fun invoke(
        conversationId: ConversationId,
        afterDateTime: Instant,
        untilDateTime: Instant
    ): MessageOperationResult {
        syncManager.waitUntilLive()

        val messageIdsBySender = getPendingUnreadMessagesIds(
            conversationId,
            afterDateTime,
            untilDateTime
        )
        if (messageIdsBySender.isEmpty()) {
            logConfirmationNothingToSend(conversationId)
            return MessageOperationResult.Success
        }

        return currentClientIdProvider().fold(
            { failure ->
                logConfirmationError(conversationId, messageIdsBySender.values.flatten(), failure)
                MessageOperationResult.Failure(failure)
            },
            { currentClientId ->
                // Receipts are only sent to the original sender of the messages, so one receipt is sent per sender.
                val failures = messageIdsBySender.mapNotNull { (senderUserId, messageIds) ->
                    sendReceipt(conversationId, currentClientId, senderUserId, messageIds)
                }
                failures.firstOrNull()?.let { MessageOperationResult.Failure(it) } ?: MessageOperationResult.Success
            }
        )
    }

    /**
     * Sends a [ReceiptType.READ] receipt for [messageIds] to [senderUserId] only.
     * @return the failure, or null if the receipt was sent successfully.
     */
    private suspend fun sendReceipt(
        conversationId: ConversationId,
        currentClientId: ClientId,
        senderUserId: UserId,
        messageIds: List<String>
    ): CoreFailure? {
        val message = Message.Signaling(
            id = Uuid.random().toString(),
            content = MessageContent.Receipt(ReceiptType.READ, messageIds),
            conversationId = conversationId,
            date = Clock.System.now(),
            senderUserId = selfUserId,
            senderClientId = currentClientId,
            status = Message.Status.Pending,
            isSelfMessage = true,
            expirationData = null
        )

        return messageSender.sendMessage(message, messageTarget = MessageTarget.Users(senderUserId)).nullableFold(
            {
                logConfirmationError(conversationId, messageIds, it)
                it
            },
            {
                logConfirmationSuccess(conversationId, messageIds)
                null
            }
        )
    }

    private suspend fun getPendingUnreadMessagesIds(
        conversationId: ConversationId,
        afterDateTime: Instant,
        untilDateTime: Instant
    ): Map<UserId, List<String>> =
        if (isReceiptsEnabledForConversation(conversationId)) {
            messageRepository.getPendingConfirmationMessagesByConversationAfterDate(
                conversationId,
                afterDateTime,
                untilDateTime,
            ).fold({
                logger.e("$TAG There was an unknown error trying to get messages pending read confirmation $it")
                emptyMap()
            }, { it })
        } else emptyMap()

    private suspend fun isReceiptsEnabledForConversation(conversationId: ConversationId) =
        conversationRepository.getConversationById(conversationId).fold({
            false
        }, { conversation ->
            when (conversation.type) {
                Conversation.Type.OneOnOne -> userPropertyRepository.getReadReceiptsStatus()
                else ->
                    (featureSupport.isTargetedAndTransientMessagesSupported || conversation.protocol !is Conversation.ProtocolInfo.MLS) &&
                        conversation.receiptMode == Conversation.ReceiptMode.ENABLED
            }
        })

    private fun logConfirmationNothingToSend(conversationId: ConversationId) {
        val properties = mapOf(
            conversationIdKey to conversationId.toLogString(),
            statusKey to "NOTHING_TO_CONFIRM"
        )
        val jsonLogString = Json.encodeToString(properties.toMap())
        val logMessage = "$TAG: $jsonLogString"

        logger.d(logMessage)
    }

    private fun logConfirmationError(conversationId: ConversationId, messageIds: List<String>, failure: CoreFailure) {

        val properties = mapOf(
            conversationIdKey to conversationId.toLogString(),
            messageIdsKey to messageIds.map { it.obfuscateId() },
            statusKey to "ERROR",
            "errorInfo" to "$failure"
        )

        val jsonLogString = "${properties.toJsonElement()}"
        val logMessage = "$TAG: $jsonLogString"

        logger.e(logMessage)
    }

    private fun logConfirmationSuccess(conversationId: ConversationId, messageIds: List<String>) {

        val properties = mapOf(
            conversationIdKey to conversationId.toLogString(),
            messageIdsKey to messageIds.map { it.obfuscateId() },
            statusKey to "CONFIRMED"
        )
        val jsonLogString = "${properties.toJsonElement()}"
        val logMessage = "$TAG: $jsonLogString"

        logger.i(logMessage)
    }
}
