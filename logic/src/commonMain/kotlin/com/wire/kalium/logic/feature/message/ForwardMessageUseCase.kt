/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.logic.feature.message

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationDetails
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.data.message.isSuccessfullySent
import com.wire.kalium.logic.data.message.isValidForwardMentionRange
import com.wire.kalium.logic.data.properties.UserPropertyRepository
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.data.sync.SlowSyncStatus
import com.wire.kalium.logic.util.MessageContentEncoder
import com.wire.kalium.messaging.sending.MessageSendFailureHandler
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.util.KaliumDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlin.time.Clock
import kotlin.uuid.Uuid

/** Sends a durable copy of a text message to one conversation. Delivery runs in the session scope. */
@Suppress("LongParameterList")
public class ForwardMessageUseCase internal constructor(
    private val messageRepository: MessageRepository,
    private val validateTarget: ValidateForwardTarget,
    private val messageContentEncoder: MessageContentEncoder,
    private val persistMessage: PersistMessageUseCase,
    private val selfUserId: UserId,
    private val currentClientIdProvider: CurrentClientIdProvider,
    private val slowSyncRepository: SlowSyncRepository,
    private val userPropertyRepository: UserPropertyRepository,
    private val messageSender: MessageSender,
    private val failureHandler: MessageSendFailureHandler,
    private val dispatcher: KaliumDispatcher,
    private val scope: CoroutineScope,
) {
    /** Use the current message ID when forwarding an edited message. */
    @Suppress("ReturnCount")
    public suspend operator fun invoke(
        sourceConversationId: ConversationId,
        sourceMessageId: String,
        targetConversationId: ConversationId,
    ): ForwardMessageResult = scope.async(dispatcher.io) {
        if (sourceConversationId == targetConversationId) {
            return@async ForwardMessageResult.Rejected(ForwardMessageResult.Rejection.SAME_CONVERSATION)
        }

        slowSyncRepository.slowSyncStatus.first { it is SlowSyncStatus.Complete }
        val source = when (val result = messageRepository.getMessageById(sourceConversationId, sourceMessageId)) {
            is Either.Left -> return@async if (result.value == StorageFailure.DataNotFound) {
                ForwardMessageResult.Rejected(ForwardMessageResult.Rejection.SOURCE_UNAVAILABLE)
            } else {
                ForwardMessageResult.Failed(result.value)
            }

            is Either.Right -> result.value
        }
        val content = source.toTextForward()
            ?: return@async ForwardMessageResult.Rejected(ForwardMessageResult.Rejection.SOURCE_NOT_FORWARDABLE)

        when (val target = validateTarget(targetConversationId)) {
            is Either.Left -> ForwardMessageResult.Failed(target.value)
            is Either.Right -> when (val eligibility = target.value) {
                is ForwardTarget.Rejected -> ForwardMessageResult.Rejected(eligibility.reason)
                is ForwardTarget.Allowed -> send(content, eligibility.details)
            }
        }
    }.await()

    @Suppress("ReturnCount")
    private fun Message.toTextForward(): MessageContent.Forward? {
        if (this !is Message.Regular || visibility != Message.Visibility.VISIBLE || expirationData != null ||
            !status.isSuccessfullySent()
        ) return null

        val previousForward = content as? MessageContent.Forward
        val text = (previousForward?.body ?: content) as? MessageContent.Text ?: return null
        if (text.value.isEmpty()) return null

        val origin = if (previousForward != null) {
            previousForward.origin
        } else {
            MessageContent.QuoteReference(
                quotedMessageId = id,
                quotedMessageSha256 = messageContentEncoder.encodeMessageContent(date, text)?.sha256Digest,
                isVerified = false,
            )
        }
        return MessageContent.Forward(
            body = MessageContent.Text(text.value),
            origin = origin,
            displayMentions = (previousForward?.displayMentions ?: text.mentions).filter {
                text.value.isValidForwardMentionRange(it.start, it.length)
            },
        )
    }

    private suspend fun send(content: MessageContent.Forward, target: ConversationDetails): ForwardMessageResult {
        val receipts = if (target is ConversationDetails.Group) {
            target.conversation.receiptMode == Conversation.ReceiptMode.ENABLED
        } else {
            userPropertyRepository.getReadReceiptsStatus()
        }
        val clientId = when (val result = currentClientIdProvider()) {
            is Either.Left -> return ForwardMessageResult.Failed(result.value)
            is Either.Right -> result.value
        }
        val now = Clock.System.now()
        val message = Message.Regular(
            id = Uuid.random().toString(),
            content = content,
            conversationId = target.conversation.id,
            date = now,
            clientCreatedAtMillis = now.toEpochMilliseconds(),
            senderUserId = selfUserId,
            senderClientId = clientId,
            status = Message.Status.Pending,
            editStatus = Message.EditStatus.NotEdited,
            isSelfMessage = true,
            expectsReadConfirmation = receipts,
        )
        return persistMessage(message).fold({ ForwardMessageResult.Failed(it) }, { deliver(message) })
    }

    private suspend fun deliver(message: Message.Regular): ForwardMessageResult =
        messageSender.sendMessageWithOutcome(message).fold(
            { error ->
                failureHandler.handleFailureAndUpdateMessageStatus(
                    failure = error,
                    conversationId = message.conversationId,
                    messageId = message.id,
                    messageType = "Forward",
                    scheduleResendIfNoNetwork = true,
                )
                if (error is NetworkFailure.NoNetworkConnection) ForwardMessageResult.Queued(message.id)
                else ForwardMessageResult.Failed(error, message.id)
            },
            { sent ->
                // Pending recovery may have sent the same persisted copy while this call was waiting.
                val alreadySent = !sent && messageRepository.getMessageById(message.conversationId, message.id)
                    .getOrNull()?.status?.isSuccessfullySent() == true
                if (sent || alreadySent) ForwardMessageResult.Sent(message.id)
                else ForwardMessageResult.Failed(StorageFailure.DataNotFound, message.id)
            }
        )
}

public sealed interface ForwardMessageResult {
    public data class Sent(val messageId: String) : ForwardMessageResult
    public data class Queued(val messageId: String) : ForwardMessageResult
    public data class Rejected(val reason: Rejection) : ForwardMessageResult

    /** [messageId] identifies the persisted copy to retry, when one was created. */
    public data class Failed(val error: CoreFailure, val messageId: String? = null) : ForwardMessageResult

    public enum class Rejection {
        SOURCE_UNAVAILABLE,
        SOURCE_NOT_FORWARDABLE,
        SAME_CONVERSATION,
        TARGET_UNAVAILABLE,
        TARGET_CANNOT_POST,
        TARGET_REQUIRES_SELF_DELETION,
    }
}
