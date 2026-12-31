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

package com.wire.kalium.logic.data.conversation

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.MLSFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.error.wrapApiRequest
import com.wire.kalium.common.error.wrapNetworkMlsFailureIfApplicable
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.flatMapLeft
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.getOrElse
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.common.logger.logStructuredJson
import com.wire.kalium.cryptography.CryptoTransactionContext
import com.wire.kalium.logger.KaliumLogLevel
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.client.wrapInMLSContext
import com.wire.kalium.logic.data.conversation.mls.conversationFailedToAddMembers
import com.wire.kalium.logic.data.conversation.resetMLSConversation.ResetMLSConversationUseCase
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.toApi
import com.wire.kalium.logic.data.mls.MLSPublicKeys
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.isBackendOneOnOne
import com.wire.kalium.logic.featureFlags.FeatureSupport
import com.wire.kalium.logic.sync.receiver.conversation.message.MLSMessageFailureHandler
import com.wire.kalium.logic.sync.receiver.conversation.message.MLSMessageFailureResolution
import com.wire.kalium.network.api.base.authenticated.conversation.ConversationApi
import com.wire.kalium.util.KaliumDispatcher
import com.wire.kalium.util.KaliumDispatcherImpl
import kotlinx.coroutines.withContext

/**
 * Use case for joining or establishing an MLS group for an existing conversation.
 * If the conversation is MLS-capable, it checks if it is already established. If not, it establishes the MLS group, otherwise it sends
 * an external commit to join an MLS conversation for which the user is a member, but has not yet joined the corresponding MLS group.
 */
internal interface JoinExistingMLSConversationUseCase {
    suspend operator fun invoke(
        transactionContext: CryptoTransactionContext,
        conversationId: ConversationId,
        mlsPublicKeys: MLSPublicKeys? = null,
        allowJoinByExternalCommit: Boolean = true,
    ): Either<CoreFailure, Unit>
}

@Suppress("LongParameterList")
internal class JoinExistingMLSConversationUseCaseImpl(
    private val featureSupport: FeatureSupport,
    private val conversationApi: ConversationApi,
    private val clientRepository: ClientRepository,
    private val conversationRepository: ConversationRepository,
    private val mlsConversationRepository: MLSConversationRepository,
    private val fetchMLSOneToOneConversation: FetchMLSOneToOneConversationUseCase,
    private val fetchConversation: FetchConversationUseCase,
    private val resetMLSConversation: ResetMLSConversationUseCase,
    private val selfUserId: UserId,
    private val systemMessagesCreator: NewGroupConversationSystemMessagesCreator,
    kaliumDispatcher: KaliumDispatcher = KaliumDispatcherImpl
) : JoinExistingMLSConversationUseCase {
    private val dispatcher = kaliumDispatcher.io
    private val logger = kaliumLogger.withTextTag("JoinExistingMLSConversationUseCase")

    override suspend operator fun invoke(
        transactionContext: CryptoTransactionContext,
        conversationId: ConversationId,
        mlsPublicKeys: MLSPublicKeys?,
        allowJoinByExternalCommit: Boolean,
    ): Either<CoreFailure, Unit> =
        if (!featureSupport.isMLSSupported ||
            !clientRepository.hasRegisteredMLSClient().getOrElse(false)
        ) {
            logger.d("Skip re-join existing MLS conversation, since MLS is not supported.")
            Either.Right(Unit)
        } else {
            conversationRepository.getNonDeletedConversationById(conversationId).fold({
                Either.Left(StorageFailure.DataNotFound)
            }, { conversation ->
                withContext(dispatcher) {
                    refreshConversationMetadataIfNeeded(
                        transactionContext = transactionContext,
                        conversation = conversation,
                        currentPublicKeys = mlsPublicKeys,
                        allowJoinByExternalCommit = allowJoinByExternalCommit
                    ).flatMap { refreshedConversation ->
                        joinOrEstablishMLSGroupAndRetry(
                            transactionContext,
                            refreshedConversation.conversation,
                            refreshedConversation.publicKeys,
                            allowJoinByExternalCommit
                        )
                    }
                }
            })
        }

    private suspend fun refreshConversationMetadataIfNeeded(
        transactionContext: CryptoTransactionContext,
        conversation: Conversation,
        currentPublicKeys: MLSPublicKeys?,
        allowJoinByExternalCommit: Boolean,
    ): Either<CoreFailure, RefreshedConversation> {
        val protocol = conversation.protocol as? Conversation.ProtocolInfo.MLSCapable
            ?: return Either.Right(RefreshedConversation(conversation, currentPublicKeys))
        val needsRefresh = when (protocol.groupState) {
            Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_AFTER_RESET -> true
            // The local epoch still comes from the event that created the conversation (usually 0),
            // which would establish a new group instead of joining the existing one.
            Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_WELCOME_MESSAGE -> allowJoinByExternalCommit
            else -> false
        }

        return when {
            !needsRefresh ->
                Either.Right(RefreshedConversation(conversation, currentPublicKeys))

            conversation.isBackendOneOnOne() -> {
                logger.d("Refreshing oneOnOne conversation metadata before rejoining ${conversation.id.toLogString()}")
                conversationRepository.getConversationMembers(conversation.id).flatMap { members ->
                    fetchMLSOneToOneConversation(transactionContext, members.otherThanSelf()).map { refreshedConversation ->
                        RefreshedConversation(
                            conversation = refreshedConversation,
                            publicKeys = refreshedConversation.mlsPublicKeys ?: currentPublicKeys
                        )
                    }
                }
            }

            else -> {
                logger.d("Refreshing conversation metadata before rejoining ${conversation.id.toLogString()}")
                fetchConversation(transactionContext, conversation.id).flatMap {
                    conversationRepository.getNonDeletedConversationById(conversation.id).map { refreshedConversation ->
                        RefreshedConversation(
                            conversation = refreshedConversation,
                            publicKeys = currentPublicKeys
                        )
                    }
                }
            }
        }
    }

    private suspend fun joinOrEstablishMLSGroupAndRetry(
        transactionContext: CryptoTransactionContext,
        conversation: Conversation,
        mlsPublicKeys: MLSPublicKeys?,
        allowJoinByExternalCommit: Boolean,
    ): Either<CoreFailure, Unit> =
        joinOrEstablishMLSGroup(
            transactionContext = transactionContext,
            conversation = conversation,
            publicKeys = mlsPublicKeys,
            allowJoinByExternalCommit = allowJoinByExternalCommit
        )
            .flatMapLeft { failure ->
                val failure = failure.wrapNetworkMlsFailureIfApplicable()
                if (failure !is MLSFailure.MessageRejected) return@flatMapLeft Either.Left(failure)
                when (failure.cause) {
                    is NetworkFailure.MlsMessageRejectedFailure.MissingGroupInfo -> {
                        logger.w("Conversation has no group info, ignoring...")
                        Either.Right(Unit)
                    }

                    is NetworkFailure.MlsMessageRejectedFailure.StaleMessage -> {
                        logger.logStructuredJson(
                            level = KaliumLogLevel.WARN,
                            leadingMessage = "Join-Establish MLS Group Stale",
                            jsonStringKeyValues = conversation.logData()
                        )
                        // Re-fetch the current epoch and try again
                        if (conversation.isBackendOneOnOne()) {
                            conversationRepository.getConversationMembers(conversation.id).flatMap {
                                fetchMLSOneToOneConversation(transactionContext, it.otherThanSelf()).map {
                                    it.mlsPublicKeys
                                }
                            }
                        } else {
                            fetchConversation(transactionContext, conversation.id).map { null }
                        }.flatMap { refreshedPublicKeys ->
                            conversationRepository.getNonDeletedConversationById(conversation.id).flatMap { conversation ->
                                joinOrEstablishMLSGroup(
                                    transactionContext = transactionContext,
                                    conversation = conversation,
                                    // A 1:1 must keep the hosting backend's keys, not fall back to the self backend's.
                                    publicKeys = refreshedPublicKeys,
                                    allowJoinByExternalCommit = allowJoinByExternalCommit
                                )
                            }
                        }
                    }

                    else -> {
                        Either.Left(failure)
                    }
                }
            }

    @Suppress("LongMethod")
    private suspend fun joinOrEstablishMLSGroup(
        transactionContext: CryptoTransactionContext,
        conversation: Conversation,
        publicKeys: MLSPublicKeys?,
        allowJoinByExternalCommit: Boolean,
    ): Either<CoreFailure, Unit> {
        val protocol = conversation.protocol
        val type = conversation.type
        return when {
            protocol !is Conversation.ProtocolInfo.MLSCapable -> Either.Right(Unit)

            protocol.epoch != 0UL && !allowJoinByExternalCommit -> {
                logger.d(
                    "Skipping external commit join for ${conversation.id.toLogString()} because pending events may still establish it"
                )
                Either.Right(Unit)
            }

            protocol.epoch != 0UL -> {
                // TODO(refactor): don't use conversationAPI directly
                //                 we could use mlsConversationRepository to solve this
                logger.d("Joining group by external commit ${conversation.id.toLogString()}")
                wrapApiRequest {
                    conversationApi.fetchGroupInfo(conversation.id.toApi())
                }.flatMap { groupInfo ->
                    transactionContext.wrapInMLSContext { mlsContext ->
                        mlsConversationRepository.joinGroupByExternalCommit(
                            mlsContext,
                            protocol.groupId,
                            groupInfo
                        )
                    }.flatMapLeft { failure ->
                        when (MLSMessageFailureHandler.handleFailure(failure)) {
                            is MLSMessageFailureResolution.Ignore -> {
                                logger.logStructuredJson(
                                    level = KaliumLogLevel.WARN,
                                    leadingMessage = "Join Group external commit Ignored",
                                    jsonStringKeyValues = conversation.logData(failure)
                                )
                                Either.Right(Unit)
                            }
                            is MLSMessageFailureResolution.ResetConversation -> {
                                logger.logStructuredJson(
                                    level = KaliumLogLevel.WARN,
                                    leadingMessage = "Reset Conversation after join group failure",
                                    jsonStringKeyValues = conversation.logData(failure)
                                )
                                resetMLSConversation(conversation.id, transactionContext).toEither()
                            }
                            else -> {
                                logger.logStructuredJson(
                                    level = KaliumLogLevel.ERROR,
                                    leadingMessage = "Join Group external commit Failure",
                                    jsonStringKeyValues = conversation.logData(failure)
                                )
                                Either.Left(failure)
                            }
                        }
                    }
                }.onSuccess {
                    logger.logStructuredJson(
                        level = KaliumLogLevel.INFO,
                        leadingMessage = "Join Group external commit Success",
                        jsonStringKeyValues = conversation.logData()
                    )
                }
            }

            type == Conversation.Type.Self -> {
                logger.d("Establish Self MLS Conversation ${conversation.id.toLogString()}")
                transactionContext.wrapInMLSContext { mlsContext ->
                    mlsConversationRepository.establishMLSGroup(
                        mlsContext,
                        protocol.groupId,
                        listOf(selfUserId)
                    )
                }
                    .onSuccess {
                        logger.logStructuredJson(
                            level = KaliumLogLevel.INFO,
                            leadingMessage = "Establish Group",
                            jsonStringKeyValues = conversation.logData()
                        )
                    }.map {}
            }

            conversation.isHostedElsewhereWithoutItsKeys(publicKeys) -> {
                logger.i("Skipping establishing ${conversation.id.toLogString()} hosted on another backend")
                Either.Right(Unit)
            }

            type == Conversation.Type.OneOnOne || type is Conversation.Type.Group -> {
                logger.d("Establish Group/1:1 MLS Conversation ${conversation.id.toLogString()}")
                conversationRepository.getConversationMembers(conversation.id).flatMap { members ->
                    transactionContext.wrapInMLSContext { mlsContext ->
                        mlsConversationRepository.establishMLSGroup(
                            mlsContext,
                            protocol.groupId,
                            members,
                            publicKeys,
                            // One member without key packages must not block the group for the others; it joins later by
                            // external commit. A 1:1 waits for the other user instead, see isRetryableOnForeground.
                            allowSkippingUsersWithoutKeyPackages = type is Conversation.Type.Group ||
                                protocol.groupState == Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_CREATION,
                            // Nothing makes a user skipped over a server error join later, so fail and retry instead.
                            failOnRetryableClaimFailure =
                                protocol.groupState != Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_CREATION,
                        )
                    }
                }.onSuccess { additionResult ->
                    systemMessagesCreator.conversationFailedToAddMembers(conversation.id, additionResult)
                    logger.logStructuredJson(
                        level = KaliumLogLevel.INFO,
                        leadingMessage = "Establish Group",
                        jsonStringKeyValues = conversation.logData()
                    )
                }.map {}
            }

            else -> {
                logger.w("SKIPPING due to unknown conversation type $type")
                Either.Right(Unit)
            }
        }
    }

    // Establishing would use the self backend's removal key as external sender, and the hosting backend's proposals
    // would then fail for every member. A client of the hosting domain establishes it and welcomes us.
    // A 1:1 is still established with the hosting backend's keys when they are passed, as the 1:1 resolver does.
    private fun Conversation.isHostedElsewhereWithoutItsKeys(publicKeys: MLSPublicKeys?): Boolean =
        id.domain != selfUserId.domain &&
            (type is Conversation.Type.Group || (type == Conversation.Type.OneOnOne && publicKeys == null))

    // One-on-one members include the self user, but the conversation must be fetched with the other user.
    private fun List<UserId>.otherThanSelf(): UserId = firstOrNull { it != selfUserId } ?: first()

    private fun Conversation.logData(
        failure: CoreFailure? = null
    ): Map<String, Any> = buildMap {
        put("conversationId", id.toLogString())
        put("conversationType", type)
        put("protocol", CreateConversationParam.Protocol.MLS.name)
        put("protocolInfo", protocol.toLogMap())
        failure?.let { put("errorInfo", "$it") }
    }

    private data class RefreshedConversation(
        val conversation: Conversation,
        val publicKeys: MLSPublicKeys?
    )
}
