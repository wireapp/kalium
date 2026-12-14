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
package com.wire.kalium.logic.data.conversation.resetMLSConversation

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.wrapMLSRequest
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.flatMapLeft
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.getOrFail
import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.common.functional.left
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.common.functional.right
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.cryptography.CryptoTransactionContext
import com.wire.kalium.cryptography.MlsCoreCryptoContext
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.analytics.MetricEvent
import com.wire.kalium.logic.data.analytics.MetricEvent.MlsResetCause
import com.wire.kalium.logic.data.analytics.SessionMetricObserver
import com.wire.kalium.logic.data.call.EndCallOnMLSResetUseCase
import com.wire.kalium.logic.data.client.CryptoTransactionProvider
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.ConversationSyncReason
import com.wire.kalium.logic.data.conversation.FetchConversationUseCase
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.GroupID
import com.wire.kalium.logic.data.id.toCrypto
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.network.api.authenticated.conversation.ConvProtocol
import com.wire.kalium.network.api.authenticated.conversation.ConversationResponse as NetworkConversationResponse
import com.wire.kalium.network.exceptions.KaliumException
import com.wire.kalium.network.exceptions.isMlsStaleMessage
import com.wire.kalium.util.ConversationPersistenceApi

/**
 * Reset an MLS conversation which cannot be recovered by any other means.
 *
 * This use case will reset the MLS conversation by:
 *  - Calling /mls/reset-conversation API endpoint
 *  - Leaving the MLS group (wipeConversation)
 *  - Fetching the conversation to update group ID
 *  - Re-establishing the MLS group with the updated group ID and current members.
 *
 * Pass a recovery cause to report a metric when the backend accepts the reset.
 */
public interface ResetMLSConversationUseCase {
    // TODO(refactor): transactionProvider should be always required to avoid deadlocks.
    //                 Callers of this function should get one if needed.
    @Deprecated("Transaction provider should be provided")
    public suspend operator fun invoke(
        conversationId: ConversationId,
        recoveryCause: MlsResetCause? = null,
    ): ResetMLSConversationResult

    public suspend operator fun invoke(
        conversationId: ConversationId,
        transactionContext: CryptoTransactionContext,
        recoveryCause: MlsResetCause? = null,
    ): ResetMLSConversationResult
}

@Suppress("ReturnCount", "LongParameterList")
internal class ResetMLSConversationUseCaseImpl(
    private val selfUserId: UserId,
    private val userConfig: UserConfigRepository,
    private val transactionProvider: CryptoTransactionProvider,
    private val conversationRepository: ConversationRepository,
    private val mlsConversationRepository: MLSConversationRepository,
    private val fetchConversationUseCase: FetchConversationUseCase,
    private val endCallOnMLSReset: EndCallOnMLSResetUseCase,
    private val kaliumConfigs: KaliumConfigs,
    private val metricObserver: SessionMetricObserver = SessionMetricObserver.None,
) : ResetMLSConversationUseCase {

    private val logger by lazy { kaliumLogger.withTextTag("ResetMLSConversationUseCase") }

    override suspend fun invoke(conversationId: ConversationId, recoveryCause: MlsResetCause?): ResetMLSConversationResult {
        return transactionProvider.transaction("ResetMLSConversation") {
            invoke(conversationId, it, recoveryCause).toEither()
        }.fold(
            { ResetMLSConversationResult.Failure(it) },
            { ResetMLSConversationResult.Success }
        )
    }

    override suspend fun invoke(
        conversationId: ConversationId,
        transactionContext: CryptoTransactionContext,
        recoveryCause: MlsResetCause?,
    ): ResetMLSConversationResult {
        if (!kaliumConfigs.isMlsResetEnabled) {
            logger.i("MLS conversation reset feature is disabled via compile time flag.")
            return ResetMLSConversationResult.Success
        }

        if (!userConfig.isMlsConversationsResetEnabled()) {
            logger.i("MLS conversation reset feature is disabled.")
            return ResetMLSConversationResult.Success
        }

        if (selfUserId.domain != conversationId.domain) {
            logger.i("Federated conversation. Do not reset conversation for another backend.")
            return ResetMLSConversationResult.Success
        }

        return transactionContext.resetConversation(conversationId, recoveryCause)
            .fold(
                { ResetMLSConversationResult.Failure(it) },
                { ResetMLSConversationResult.Success }
            )
    }

    private suspend fun CryptoTransactionContext.resetConversation(
        conversationId: ConversationId,
        recoveryCause: MlsResetCause?,
    ): Either<CoreFailure, Unit> {
        val mlsContext = mls ?: return errorNotMlsConversation()

        return getMlsProtocolInfo(conversationId)
            .map { it.groupId }
            .flatMap { groupId ->
                val localEpoch = wrapMLSRequest {
                    mlsContext.conversationEpoch(groupId.toCrypto())
                }.onFailure {
                    logger.w("Failed to get local epoch for reset conversation: $it. Using the remote epoch.")
                }.getOrNull()

                resetConversationWithRetryOnMlsStaleMessage(
                    conversationId = conversationId,
                    mlsContext = mlsContext,
                    localGroupId = groupId,
                    epoch = localEpoch,
                    recoveryCause = recoveryCause,
                )
            }
            .flatMap {
                fetchConversation(this, conversationId)
            }
            .flatMap { getMlsProtocolInfo(conversationId) }
            .map { updatedProtocolInfo ->
                val members = conversationRepository.getConversationMembers(conversationId).getOrFail {
                    logger.e("Failed to get members for conversation: $it")
                    return it.left()
                }
                mlsConversationRepository.establishMLSGroup(
                    mlsContext = mlsContext,
                    groupID = updatedProtocolInfo.groupId,
                    members = members,
                    // Left unestablished, the group would wait for any member to establish it. Members without key
                    // packages or on unreachable backends join later by external commit, like after creation.
                    allowSkippingUsersWithoutKeyPackages = true,
                ).onFailure {
                    logger.e("Failed to establish ${updatedProtocolInfo.groupId.toLogString()} after reset: $it")
                }
            }.map {}
    }

    private suspend fun fetchConversation(
        transaction: CryptoTransactionContext,
        conversationId: ConversationId
    ): Either<CoreFailure, Unit> = fetchConversationUseCase(transaction, conversationId, ConversationSyncReason.ConversationReset)

    private suspend fun getMlsProtocolInfo(conversationId: ConversationId): Either<CoreFailure, Conversation.ProtocolInfo.MLSCapable> {
        return conversationRepository.getConversationById(conversationId)
            .map {
                it.mlsProtocolInfo() ?: return errorNotMlsConversation()
            }
    }

    private suspend fun resetConversationWithRetryOnMlsStaleMessage(
        conversationId: ConversationId,
        mlsContext: MlsCoreCryptoContext,
        localGroupId: GroupID,
        epoch: ULong?,
        recoveryCause: MlsResetCause?,
    ): Either<CoreFailure, Unit> {
        if (epoch == null) return resetWithRemoteInfo(conversationId, mlsContext, localGroupId, null, recoveryCause)

        return performReset(conversationId, mlsContext, localGroupId, epoch, recoveryCause)
            .flatMapLeft { failure ->
                if (!failure.isMlsStaleMessageConflict()) return@flatMapLeft failure.left()

                logger.w("MLS stale message during reset for ${conversationId.toLogString()}, refetching conversation and retrying.")
                resetWithRemoteInfo(
                    conversationId = conversationId,
                    mlsContext = mlsContext,
                    localGroupId = localGroupId,
                    previousEpoch = epoch,
                    recoveryCause = recoveryCause,
                )
            }
    }

    /** [previousEpoch] is the epoch the backend already rejected as stale, or null if no reset was attempted yet. */
    private suspend fun resetWithRemoteInfo(
        conversationId: ConversationId,
        mlsContext: MlsCoreCryptoContext,
        localGroupId: GroupID,
        previousEpoch: ULong?,
        recoveryCause: MlsResetCause?,
    ): Either<CoreFailure, Unit> =
        fetchResetInfo(conversationId)
            .flatMap { remoteInfo ->
                if (remoteInfo.groupId != localGroupId) {
                    logger.i(
                        "MLS group id changed during reset for ${conversationId.toLogString()}, " +
                            "cancelling retry and continuing with conversation sync."
                    )
                    return@flatMap Unit.right()
                }

                if (remoteInfo.epoch == previousEpoch) {
                    logger.w(
                        "MLS reset retry for ${conversationId.toLogString()} fetched unchanged epoch ${remoteInfo.epoch}, " +
                            "aborting to avoid retry loop."
                    )
                    return@flatMap CoreFailure.Unknown(
                        IllegalStateException("Remote conversation epoch did not advance after MLS stale message.")
                    ).left()
                }

                performReset(conversationId, mlsContext, localGroupId, remoteInfo.epoch, recoveryCause)
                    .flatMapLeft { retryFailure ->
                        if (!retryFailure.isMlsStaleMessageConflict()) return@flatMapLeft retryFailure.left()
                        resetWithRemoteInfo(
                            conversationId = conversationId,
                            mlsContext = mlsContext,
                            localGroupId = localGroupId,
                            previousEpoch = remoteInfo.epoch,
                            recoveryCause = recoveryCause,
                        )
                    }
            }

    private suspend fun performReset(
        conversationId: ConversationId,
        mlsContext: MlsCoreCryptoContext,
        localGroupId: GroupID,
        epoch: ULong,
        recoveryCause: MlsResetCause?,
    ): Either<CoreFailure, Unit> =
        conversationRepository.resetMlsConversation(localGroupId, epoch)
            .onSuccess {
                recoveryCause?.let { metricObserver.onMetricEvent(MetricEvent.MlsResetGroup(it)) }
                endCallOnMLSReset(conversationId)
                // the result of the leave can be ignored
                mlsConversationRepository.leaveGroup(mlsContext, localGroupId)
            }

    @OptIn(ConversationPersistenceApi::class)
    private suspend fun fetchResetInfo(conversationId: ConversationId): Either<CoreFailure, ResetInfo> =
        conversationRepository.fetchConversation(conversationId)
            .flatMap { it.mlsResetInfo() }

    private fun errorNotMlsConversation() =
        CoreFailure.Unknown(IllegalStateException("Conversation is not an MLS conversation.")).left()
}

private fun Conversation.mlsProtocolInfo(): Conversation.ProtocolInfo.MLSCapable? {
    return when (this.protocol) {
        is Conversation.ProtocolInfo.MLSCapable -> this.protocol as Conversation.ProtocolInfo.MLSCapable
        else -> null
    }
}

private data class ResetInfo(
    val groupId: GroupID,
    val epoch: ULong
)

private fun NetworkConversationResponse.mlsResetInfo(): Either<CoreFailure, ResetInfo> = when (protocol) {
    ConvProtocol.MLS, ConvProtocol.MIXED -> {
        val remoteEpoch = epoch ?: return CoreFailure.Unknown(
            IllegalStateException("Remote conversation is missing MLS epoch.")
        ).left()
        val remoteGroupId = groupId ?: return CoreFailure.Unknown(
            IllegalStateException("Remote conversation is missing MLS group id.")
        ).left()
        ResetInfo(
            groupId = GroupID(remoteGroupId),
            epoch = remoteEpoch
        ).right()
    }

    ConvProtocol.PROTEUS -> CoreFailure.Unknown(
        IllegalStateException("Conversation is not an MLS conversation.")
    ).left()
}

private fun CoreFailure.isMlsStaleMessageConflict(): Boolean =
    this is NetworkFailure.ServerMiscommunication && run {
        val exception = kaliumException
        exception is KaliumException.InvalidRequestError && exception.isMlsStaleMessage()
    }
