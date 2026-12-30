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

package com.wire.kalium.logic.sync.receiver.conversation

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMapLeft
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.cryptography.CryptoTransactionContext
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.UpdateConversationProtocolUseCase
import com.wire.kalium.logic.data.event.Event
import com.wire.kalium.logic.data.message.SystemMessageInserter
import com.wire.kalium.logic.util.createEventProcessingLogger
import com.wire.kalium.network.exceptions.KaliumException
import com.wire.kalium.network.exceptions.isAccessDenied
import com.wire.kalium.network.exceptions.isConversationNotFound
import io.ktor.http.HttpStatusCode
import io.mockative.Mockable
import kotlinx.coroutines.flow.first

@Mockable
internal interface ProtocolUpdateEventHandler {
    suspend fun handle(
        transactionContext: CryptoTransactionContext,
        event: Event.Conversation.ConversationProtocol
    ): Either<CoreFailure, Unit>
}

internal class ProtocolUpdateEventHandlerImpl(
    private val systemMessageInserter: SystemMessageInserter,
    private val callRepository: CallRepository,
    private val updateConversationProtocol: UpdateConversationProtocolUseCase
) : ProtocolUpdateEventHandler {

    private val logger by lazy { kaliumLogger.withFeatureId(KaliumLogger.Companion.ApplicationFlow.EVENT_RECEIVER) }

    override suspend fun handle(
        transactionContext: CryptoTransactionContext,
        event: Event.Conversation.ConversationProtocol
    ): Either<CoreFailure, Unit> {
        val eventLogger = logger.createEventProcessingLogger(event)
        return updateConversationProtocol(transactionContext, event.conversationId, event.protocol, localOnly = true)
            .flatMapLeft { failure ->
                if (failure.isConversationUnavailable()) {
                    logger.i("Ignoring protocol update event for a conversation that is gone or no longer accessible")
                    Either.Right(false)
                } else {
                    Either.Left(failure)
                }
            }
            .onSuccess { updated ->
                if (updated) {
                    systemMessageInserter.insertProtocolChangedSystemMessage(
                        event.conversationId,
                        event.senderUserId,
                        event.protocol
                    )
                    if (callRepository.establishedCallsFlow().first().isNotEmpty() &&
                        event.protocol == Conversation.Protocol.MIXED
                    ) {
                        systemMessageInserter.insertProtocolChangedDuringACallSystemMessage(
                            event.conversationId,
                            event.senderUserId
                        )
                    }
                }
                eventLogger.logSuccess()
            }
            .onFailure { eventLogger.logFailure(it) }
            .map { }
    }
}

/**
 * `404 no-conversation` or `403 access-denied`: this account can no longer read the conversation.
 * A queued event for it can never succeed, so it is skipped instead of failing the whole batch.
 */
private fun CoreFailure.isConversationUnavailable(): Boolean {
    val error = (this as? NetworkFailure.ServerMiscommunication)?.kaliumException as? KaliumException.InvalidRequestError
        ?: return false
    return error.errorResponse.code == HttpStatusCode.NotFound.value && error.isConversationNotFound() ||
        error.errorResponse.code == HttpStatusCode.Forbidden.value && error.isAccessDenied()
}
