/*
 * Wire
 * Copyright (C) 2025 Wire Swiss GmbH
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
package com.wire.kalium.messaging.sending

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.message.Message

/**
 * Sends messages: encrypts them, does the set-up this needs, and updates the status of persisted messages.
 *
 * @see MessageSenderImpl
 */
interface MessageSender {
    /**
     * Waits until sync is live, then sends the message that was persisted before with this [messageUuid].
     *
     * Without a network connection the message stays pending. Any other failure is stored in the message status.
     * Neither schedules a retry.
     */
    suspend fun sendPendingMessage(
        conversationId: ConversationId,
        messageUuid: String,
    ): Either<CoreFailure, Unit>

    /**
     * Removes an own, unedited Pending message from the persisted sending queue, serialized with sending.
     * Returns false for pending edits of delivered messages and messages that are no longer eligible for cancellation.
     * A missing message is already cancelled. Storage and transaction failures are propagated.
     */
    suspend fun cancelPendingMessage(conversationId: ConversationId, messageUuid: String): Either<CoreFailure, Boolean>

    /**
     * Sends the given [message].
     *
     * Unlike [sendPendingMessage], does **not** store a failure in the message status. It schedules no retry either.
     * Suitable for fire-and-forget messages, like real-time calling signaling,
     * or messages where retrying later is useless or would lead to unwanted behaviour.
     *
     * User content (regular messages, edits and reactions) waits until sync is live, and fails as offline
     * instead of sending while sync has failed, stopped or not started.
     *
     * @param message that will be sent
     * @param messageTarget recipients of the message. In MLS conversations, targeting specific users or clients, or
     * ignoring some users, sends targeted messages, which have weaker security guarantees than messages to the whole
     * conversation.
     * @param transient in MLS conversations, true if the backend shouldn't persist the message, so only clients
     * that are online receive it. Ignored in Proteus conversations, as Proteus has no transient messages.
     *
     * Targeted and transient MLS messages are only sent when enabled in the Kalium configs; otherwise the message is
     * sent as a persistent application message to the whole conversation.
     * @see [sendPendingMessage]
     */
    suspend fun sendMessage(
        message: Message.Sendable,
        messageTarget: MessageTarget = MessageTarget.Conversation(),
        transient: Boolean = false
    ): Either<CoreFailure, Unit>

    /**
     * Returns true only when this attempt sent the message; false when the persisted message is no longer eligible.
     * Like [sendMessage], propagates failures without scheduling retries. Uses the same storage check.
     */
    suspend fun sendMessageWithOutcome(
        message: Message.Sendable,
        messageTarget: MessageTarget = MessageTarget.Conversation(),
        transient: Boolean = false
    ): Either<CoreFailure, Boolean>

    /**
     * Sends the given [message] to the [target], without scheduling retries.
     * Suitable for fire-and-forget messages that do not belong to a conversation, like a change of availability status.
     */
    suspend fun broadcastMessage(
        message: BroadcastMessage,
        target: BroadcastMessageTarget,
        shouldRetry: suspend () -> Boolean = { true },
    ): Either<CoreFailure, Unit>

}
