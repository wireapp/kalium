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
package com.wire.kalium.logic.feature.conversation.mls

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.foldToEitherWhileRight
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.cryptography.CryptoTransactionContext
import com.wire.kalium.logic.data.client.CryptoTransactionProvider
import com.wire.kalium.logic.data.client.wrapInMLSContext
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.Conversation.ProtocolInfo.MLSCapable.GroupState
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.network.exceptions.KaliumException
import com.wire.kalium.network.exceptions.isAccessDenied
import com.wire.kalium.network.exceptions.isNotFound
import io.mockative.Mockable

/**
 * Joins the MLS groups this client is still waiting for: [GroupState.PENDING_JOIN] and [GroupState.PENDING_WELCOME_MESSAGE].
 *
 * Each conversation gets its own CoreCrypto transaction, so being killed half way keeps the joins already done.
 *
 * @return true when nothing is left to retry.
 */
@Mockable
internal interface RecoverPendingMLSGroupJoinsUseCase {
    suspend operator fun invoke(): Either<CoreFailure, Boolean>
}

internal class RecoverPendingMLSGroupJoinsUseCaseImpl(
    private val transactionProvider: CryptoTransactionProvider,
    private val joinExistingMLSConversation: JoinExistingMLSConversationUseCase,
    private val conversationRepository: ConversationRepository,
    private val mlsConversationRepository: MLSConversationRepository,
) : RecoverPendingMLSGroupJoinsUseCase {

    override suspend fun invoke(): Either<CoreFailure, Boolean> =
        listOf(GroupState.PENDING_JOIN, GroupState.PENDING_WELCOME_MESSAGE)
            .foldToEitherWhileRight(emptyList<Conversation>()) { groupState, conversations ->
                conversationRepository.getConversationsByGroupState(groupState).map { conversations + it }
            }.map { conversations ->
                kaliumLogger.i("Recovering ${conversations.size} pending MLS group join(s)")
                conversations.distinctBy { it.id }
                    .map { conversation ->
                        transactionProvider.transaction("recoverPendingMLSGroupJoin") { transactionContext ->
                            recoverPendingConversation(transactionContext, conversation)
                        }.let { it is Either.Right && it.value }
                    }
                    .all { it }
            }

    private suspend fun recoverPendingConversation(
        transactionContext: CryptoTransactionContext,
        conversation: Conversation
    ): Either<CoreFailure, Boolean> = markEstablishedIfGroupExists(transactionContext, conversation).map { groupExists ->
        groupExists || joinPendingConversation(transactionContext, conversation)
    }

    // CoreCrypto may already have the group while the conversation still waits; don't send an external commit for it.
    // A group behind the recorded epoch is stale: join it instead.
    private suspend fun markEstablishedIfGroupExists(
        transactionContext: CryptoTransactionContext,
        conversation: Conversation
    ): Either<CoreFailure, Boolean> {
        val protocol = conversation.protocol as? Conversation.ProtocolInfo.MLSCapable ?: return Either.Right(false)
        val groupId = protocol.groupId
        return transactionContext.wrapInMLSContext { mlsContext ->
            mlsConversationRepository.hasEstablishedMLSGroup(mlsContext, groupId).flatMap { groupExists ->
                if (!groupExists) return@flatMap Either.Right(false)
                mlsConversationRepository.getLocalGroupEpoch(mlsContext, groupId).flatMap { epoch ->
                    if (epoch < protocol.epoch) return@flatMap Either.Right(false)
                    conversationRepository.updateMLSGroupIdAndState(
                        conversation.id,
                        groupId,
                        epoch,
                        GroupState.ESTABLISHED
                    ).map { true }
                }
            }
        }
    }

    private suspend fun joinPendingConversation(
        transactionContext: CryptoTransactionContext,
        conversation: Conversation
    ): Boolean {
        val conversationId = conversation.id
        val recoveryResult = joinExistingMLSConversation(
            transactionContext = transactionContext,
            conversationId = conversationId,
            allowJoinByExternalCommit = true
        ).flatMap { conversationRepository.getConversationById(conversationId) }

        return when (recoveryResult) {
            is Either.Left -> {
                val failure = recoveryResult.value
                kaliumLogger.w("Failed to recover pending MLS group join for ${conversationId.toLogString()}: $failure")
                val requestError = (failure as? NetworkFailure.ServerMiscommunication)?.kaliumException
                    as? KaliumException.InvalidRequestError
                when {
                    // Gone or no longer ours (e.g. we left): retrying can't succeed.
                    requestError != null && (requestError.isNotFound() || requestError.isAccessDenied()) -> true
                    failure is StorageFailure.DataNotFound -> true
                    else -> false
                }
            }

            is Either.Right -> {
                val established = (recoveryResult.value.protocol as? Conversation.ProtocolInfo.MLSCapable)
                    ?.groupState == GroupState.ESTABLISHED
                if (!established) {
                    kaliumLogger.w(
                        "Pending MLS group join for ${conversationId.toLogString()} completed without establishing the group"
                    )
                }
                established
            }
        }
    }
}
