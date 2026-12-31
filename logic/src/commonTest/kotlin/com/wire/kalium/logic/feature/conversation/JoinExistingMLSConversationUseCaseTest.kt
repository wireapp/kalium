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

package com.wire.kalium.logic.feature.conversation

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.ConversationSyncReason
import com.wire.kalium.logic.data.conversation.FetchConversationUseCase
import com.wire.kalium.logic.data.conversation.FetchMLSOneToOneConversationUseCase
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationUseCaseImpl
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.conversation.NewGroupConversationSystemMessagesCreator
import com.wire.kalium.logic.data.conversation.resetMLSConversation.ResetMLSConversationResult
import com.wire.kalium.logic.data.conversation.resetMLSConversation.ResetMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.mls.MLSAdditionResult
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.GroupID
import com.wire.kalium.logic.data.message.MessageContent.MemberChange.FailedToAdd
import com.wire.kalium.logic.data.mls.CipherSuite
import com.wire.kalium.logic.data.mls.MLSPublicKeys
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.featureFlags.FeatureSupport
import com.wire.kalium.logic.framework.TestTeam
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.test_util.TestKaliumDispatcher
import com.wire.kalium.logic.test_util.testKaliumDispatcher
import dev.mokkery.MockMode
import dev.mokkery.answering.sequentiallyReturns
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementImpl
import com.wire.kalium.logic.util.shouldFail
import com.wire.kalium.logic.util.shouldSucceed
import com.wire.kalium.network.api.base.authenticated.conversation.ConversationApi
import com.wire.kalium.network.api.model.GenericAPIErrorResponse
import com.wire.kalium.network.exceptions.KaliumException
import com.wire.kalium.network.utils.NetworkResponse
import com.wire.kalium.util.DateTimeUtil
import com.wire.kalium.util.KaliumDispatcher
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.matcher.matches
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class JoinExistingMLSConversationUseCaseTest {

    @Test
    fun givenMLSSupportIsDisabled_whenInvokingUseCase_ThenRequestToJoinConversationIsNotCalled() =
        runTest {
            val (arrangement, joinExistingMLSConversationUseCase) = Arrangement(testKaliumDispatcher)
                .withIsMLSSupported(false)
                .withGetConversationsByIdSuccessful()
                .withJoinByExternalCommitSuccessful()
                .arrange()

            joinExistingMLSConversationUseCase(arrangement.transactionContext, Arrangement.MLS_CONVERSATION1.id).shouldSucceed()

            verifySuspend(VerifyMode.not) {
                arrangement.mlsConversationRepository.joinGroupByExternalCommit(
                    groupID = any(),
                    groupInfo = any(),
                    mlsContext = any()
                )
            }
        }

    @Test
    fun givenNoMLSClientIsRegistered_whenInvokingUseCase_ThenRequestToJoinConversationIsNotCalled() =
        runTest {
            val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement(testKaliumDispatcher)
                .withIsMLSSupported(true)
                .withHasRegisteredMLSClient(false)
                .withGetConversationsByIdSuccessful()
                .withJoinByExternalCommitSuccessful()
                .arrange()

            joinExistingMLSConversationsUseCase(arrangement.transactionContext, Arrangement.MLS_CONVERSATION1.id).shouldSucceed()

            verifySuspend(VerifyMode.not) {
                arrangement.mlsConversationRepository.joinGroupByExternalCommit(
                    any(),
                    any(),
                    any()
                )
            }
        }

    @Test
    fun givenGroupConversationWithNonZeroEpoch_whenInvokingUseCase_ThenJoinViaExternalCommit() = runTest {
        val conversation = Arrangement.MLS_CONVERSATION1
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement(testKaliumDispatcher)
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByIdSuccessful(conversation)
            .withFetchingGroupInfoSuccessful()
            .withJoinByExternalCommitSuccessful()
            .arrange()

        joinExistingMLSConversationsUseCase(arrangement.transactionContext, conversation.id).shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.mlsConversationRepository.joinGroupByExternalCommit(
                any(), (conversation.protocol as Conversation.ProtocolInfo.MLS).groupId, any()
            )
        }
    }

    @Test
    fun givenConversationIsDeletedLocally_whenInvokingUseCase_thenDoNotJoinConversation() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement(testKaliumDispatcher)
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetNonDeletedConversationByIdFailure(StorageFailure.DataNotFound)
            .arrange()

        joinExistingMLSConversationsUseCase(arrangement.transactionContext, Arrangement.MLS_CONVERSATION1.id).shouldFail()

        verifySuspend(VerifyMode.not) {
            arrangement.conversationApi.fetchGroupInfo(any())
        }
        verifySuspend(VerifyMode.not) {
            arrangement.mlsConversationRepository.joinGroupByExternalCommit(any(), any(), any())
        }
        verifySuspend(VerifyMode.not) {
            arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun givenGroupConversationWithZeroEpoch_whenInvokingUseCase_ThenEstablishMlsGroup() =
        runTest {
            val members = listOf(TestUser.USER_ID, TestUser.OTHER_USER_ID)
            val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement(testKaliumDispatcher)
                .withIsMLSSupported(true)
                .withHasRegisteredMLSClient(true)
                .withGetConversationsByIdSuccessful(Arrangement.MLS_UNESTABLISHED_GROUP_CONVERSATION)
                .withGetConversationMembersSuccessful(members)
                .withEstablishMLSGroupSuccessful(MLSAdditionResult(emptySet(), emptySet(), emptySet()))
                .arrange()

            joinExistingMLSConversationsUseCase(
                arrangement.transactionContext,
                Arrangement.MLS_UNESTABLISHED_GROUP_CONVERSATION.id
            ).shouldSucceed()

            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.mlsConversationRepository.establishMLSGroup(
                    mlsContext = any(),
                    groupID = Arrangement.GROUP_ID3,
                    members = members,
                    publicKeys = any(),
                    allowSkippingUsersWithoutKeyPackages = true,
                    failOnRetryableClaimFailure = true
                )
            }
        }

    @Test
    fun givenGroupHostedOnAnotherBackendWithZeroEpoch_whenInvokingUseCase_ThenDoNotEstablishMlsGroup() =
        runTest {
            val remoteGroup = Arrangement.MLS_UNESTABLISHED_GROUP_CONVERSATION.copy(id = ConversationId("id3", "other.domain"))
            val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement(testKaliumDispatcher)
                .withIsMLSSupported(true)
                .withHasRegisteredMLSClient(true)
                .withGetConversationsByIdSuccessful(remoteGroup)
                .arrange()

            joinExistingMLSConversationsUseCase(arrangement.transactionContext, remoteGroup.id).shouldSucceed()

            verifySuspend(VerifyMode.not) {
                arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any(), any())
            }
        }

    @Test
    fun givenOneOnOneHostedOnAnotherBackendWithZeroEpochAndNoKeys_whenInvokingUseCase_ThenDoNotEstablishMlsGroup() =
        runTest {
            val remoteOneOnOne = Arrangement.MLS_UNESTABLISHED_ONE_ONE_ONE_CONVERSATION.copy(
                id = ConversationId("one-on-one", "other.domain")
            )
            val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement(testKaliumDispatcher)
                .withIsMLSSupported(true)
                .withHasRegisteredMLSClient(true)
                .withGetConversationsByIdSuccessful(remoteOneOnOne)
                .arrange()

            joinExistingMLSConversationsUseCase(arrangement.transactionContext, remoteOneOnOne.id).shouldSucceed()

            verifySuspend(VerifyMode.not) {
                arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any(), any())
            }
        }

    @Test
    fun givenOneOnOneHostedOnAnotherBackendWithZeroEpochAndKeys_whenInvokingUseCase_ThenEstablishWithTheseKeys() =
        runTest {
            val members = listOf(TestUser.USER_ID, TestUser.OTHER_USER_ID)
            val remoteOneOnOne = Arrangement.MLS_UNESTABLISHED_ONE_ONE_ONE_CONVERSATION.copy(
                id = ConversationId("one-on-one", "other.domain")
            )
            val hostingBackendKeys = MLSPublicKeys(removal = mapOf("ed25519" to "hosting-key"))
            val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement(testKaliumDispatcher)
                .withIsMLSSupported(true)
                .withHasRegisteredMLSClient(true)
                .withGetConversationsByIdSuccessful(remoteOneOnOne)
                .withGetConversationMembersSuccessful(members)
                .withEstablishMLSGroupSuccessful(MLSAdditionResult(emptySet(), emptySet(), emptySet()))
                .arrange()

            joinExistingMLSConversationsUseCase(
                arrangement.transactionContext,
                remoteOneOnOne.id,
                hostingBackendKeys
            ).shouldSucceed()

            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.mlsConversationRepository.establishMLSGroup(
                    mlsContext = any(),
                    groupID = Arrangement.GROUP_ID_ONE_ON_ONE,
                    members = members,
                    publicKeys = hostingBackendKeys,
                    allowSkippingUsersWithoutKeyPackages = false,
                    failOnRetryableClaimFailure = true
                )
            }
        }

    @Test
    fun givenSelfConversationWithZeroEpoch_whenInvokingUseCase_ThenEstablishMlsGroup() = runTest {
        val (arrangement, joinExistingMLSConversationUseCase) = Arrangement(testKaliumDispatcher)
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByIdSuccessful(Arrangement.MLS_UNESTABLISHED_SELF_CONVERSATION)
            .withEstablishMLSGroupSuccessful(MLSAdditionResult(emptySet(), emptySet(), emptySet()))
            .arrange()

        val result = joinExistingMLSConversationUseCase(arrangement.transactionContext, Arrangement.MLS_UNESTABLISHED_SELF_CONVERSATION.id)

        result.shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.mlsConversationRepository.establishMLSGroup(
                any(),
                Arrangement.GROUP_ID_SELF,
                listOf(arrangement.selfUserId),
                any(),
                false
            )
        }
    }

    @Test
    fun givenOneOnOneConversationWithZeroEpoch_whenInvokingUseCase_ThenEstablishMlsGroup() =
        runTest {
            val members = listOf(TestUser.USER_ID, TestUser.OTHER_USER_ID)
            val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement(testKaliumDispatcher)
                .withIsMLSSupported(true)
                .withHasRegisteredMLSClient(true)
                .withGetConversationsByIdSuccessful(Arrangement.MLS_UNESTABLISHED_ONE_ONE_ONE_CONVERSATION)
                .withGetConversationMembersSuccessful(members)
                .withEstablishMLSGroupSuccessful(MLSAdditionResult(emptySet(), emptySet(), emptySet()))
                .arrange()

            joinExistingMLSConversationsUseCase(
                arrangement.transactionContext,
                Arrangement.MLS_UNESTABLISHED_ONE_ONE_ONE_CONVERSATION.id
            ).shouldSucceed()

            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.mlsConversationRepository.establishMLSGroup(
                    mlsContext = any(),
                    groupID = Arrangement.GROUP_ID_ONE_ON_ONE,
                    members = members,
                    publicKeys = any(),
                    allowSkippingUsersWithoutKeyPackages = false,
                    failOnRetryableClaimFailure = true
                )
            }
        }

    @Test
    fun givenOutOfDateEpochFailure_whenInvokingUseCase_ThenRetryWithNewEpoch() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement(testKaliumDispatcher)
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByIdSuccessful(Arrangement.MLS_CONVERSATION1)
            .withJoinByExternalCommitSuccessful()
            .withJoinByExternalCommitGroupFailing(Arrangement.MLS_STALE_MESSAGE_FAILURE, times = 1)
            .withFetchConversationSuccessful()
            .withFetchingGroupInfoSuccessful()
            .arrange()

        joinExistingMLSConversationsUseCase(arrangement.transactionContext, Arrangement.MLS_CONVERSATION1.id).shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.fetchConversation(
                any(),
                Arrangement.MLS_CONVERSATION1.id,
                ConversationSyncReason.Other
            )
        }

        verifySuspend(VerifyMode.exactly(2)) {
            arrangement.mlsConversationRepository.joinGroupByExternalCommit(any(), Arrangement.GROUP_ID1, any())
        }

    }

    @Test
    fun givenPendingAfterResetConversation_whenInvokingUseCase_thenRefreshMetadataBeforeChoosingRejoinStrategy() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement(testKaliumDispatcher)
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByIdSequentially(
                Arrangement.MLS_PENDING_AFTER_RESET_GROUP_CONVERSATION,
                Arrangement.MLS_RESET_REJOINED_GROUP_CONVERSATION
            )
            .withFetchConversationSuccessful()
            .withFetchingGroupInfoSuccessful()
            .withJoinByExternalCommitSuccessful()
            .arrange()

        joinExistingMLSConversationsUseCase(
            arrangement.transactionContext,
            Arrangement.MLS_PENDING_AFTER_RESET_GROUP_CONVERSATION.id
        ).shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.fetchConversation(
                any(),
                Arrangement.MLS_PENDING_AFTER_RESET_GROUP_CONVERSATION.id,
                ConversationSyncReason.Other
            )
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.mlsConversationRepository.joinGroupByExternalCommit(
                any(),
                Arrangement.GROUP_ID3,
                any()
            )
        }

        verifySuspend(VerifyMode.not) {
            arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun givenGroupIsPendingAfterReset_whenEstablishedWithoutAMember_thenAddsSystemMessageForThatMember() = runTest {
        val members = listOf(TestUser.USER_ID, TestUser.OTHER_USER_ID)
        val conversation = Arrangement.MLS_PENDING_AFTER_RESET_GROUP_CONVERSATION
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement(testKaliumDispatcher)
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByIdSuccessful(conversation)
            .withFetchConversationSuccessful()
            .withGetConversationMembersSuccessful(members)
            .withEstablishMLSGroupSuccessful(MLSAdditionResult(emptySet(), setOf(TestUser.OTHER_USER_ID), emptySet()))
            .arrange()

        joinExistingMLSConversationsUseCase(arrangement.transactionContext, conversation.id).shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.mlsConversationRepository.establishMLSGroup(
                mlsContext = any(),
                groupID = Arrangement.GROUP_ID3,
                members = members,
                publicKeys = any(),
                allowSkippingUsersWithoutKeyPackages = true,
                failOnRetryableClaimFailure = true
            )
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.systemMessagesCreator.conversationFailedToAddMembers(
                conversation.id,
                listOf(TestUser.OTHER_USER_ID),
                FailedToAdd.Type.MissingKeyPackages
            )
        }
    }

    @Test
    fun givenPendingWelcomeConversation_whenJoiningByExternalCommit_thenRefreshMetadataInsteadOfEstablishingNewGroup() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement(testKaliumDispatcher)
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByIdSequentially(
                Arrangement.MLS_PENDING_WELCOME_GROUP_CONVERSATION,
                Arrangement.MLS_PENDING_WELCOME_REFRESHED_GROUP_CONVERSATION
            )
            .withFetchConversationSuccessful()
            .withFetchingGroupInfoSuccessful()
            .withJoinByExternalCommitSuccessful()
            .arrange()

        joinExistingMLSConversationsUseCase(
            arrangement.transactionContext,
            Arrangement.MLS_PENDING_WELCOME_GROUP_CONVERSATION.id
        ).shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.fetchConversation(any(), Arrangement.MLS_PENDING_WELCOME_GROUP_CONVERSATION.id, any())
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.mlsConversationRepository.joinGroupByExternalCommit(any(), Arrangement.GROUP_ID3, any())
        }
        verifySuspend(VerifyMode.not) {
            arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun givenPendingWelcomeTeamOneOnOne_whenJoiningByExternalCommit_thenJoinItsOwnGroupNotThePeersOneOnOne() = runTest {
        val teamOneOnOne = Arrangement.MLS_PENDING_WELCOME_GROUP_CONVERSATION.copy(type = Conversation.Type.OneOnOne)
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement(testKaliumDispatcher)
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByIdSequentially(
                teamOneOnOne,
                Arrangement.MLS_PENDING_WELCOME_REFRESHED_GROUP_CONVERSATION.copy(type = Conversation.Type.OneOnOne)
            )
            .withFetchConversationSuccessful()
            .withFetchingGroupInfoSuccessful()
            .withJoinByExternalCommitSuccessful()
            .arrange()

        joinExistingMLSConversationsUseCase(arrangement.transactionContext, teamOneOnOne.id).shouldSucceed()

        verifySuspend(VerifyMode.not) { arrangement.fetchMLSOneToOneConversation(any(), any()) }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.mlsConversationRepository.joinGroupByExternalCommit(any(), Arrangement.GROUP_ID3, any())
        }
    }

    @Test
    fun givenPendingWelcomeConversation_whenExternalCommitIsNotAllowed_thenMetadataIsNotRefreshed() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement(testKaliumDispatcher)
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByIdSuccessful(Arrangement.MLS_PENDING_WELCOME_REFRESHED_GROUP_CONVERSATION)
            .arrange()

        joinExistingMLSConversationsUseCase(
            arrangement.transactionContext,
            Arrangement.MLS_PENDING_WELCOME_REFRESHED_GROUP_CONVERSATION.id,
            allowJoinByExternalCommit = false
        ).shouldSucceed()

        verifySuspend(VerifyMode.not) {
            arrangement.fetchConversation(any(), any(), any())
            arrangement.mlsConversationRepository.joinGroupByExternalCommit(any(), any(), any())
        }
    }

    @Test
    fun givenNonRecoverableFailure_whenInvokingUseCase_ThenFailureIsReported() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement(testKaliumDispatcher)
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByIdSuccessful()
            .withFetchingGroupInfoSuccessful()
            .withJoinByExternalCommitGroupFailing(Arrangement.MLS_UNSUPPORTED_PROPOSAL_FAILURE)
            .arrange()

        joinExistingMLSConversationsUseCase(arrangement.transactionContext, Arrangement.MLS_CONVERSATION1.id).shouldFail()
    }

    private class Arrangement(var dispatcher: KaliumDispatcher = TestKaliumDispatcher) :
        CryptoTransactionProviderArrangement by CryptoTransactionProviderArrangementImpl() {
        val featureSupport = mock<FeatureSupport>(mode = MockMode.autoUnit)
        val conversationApi = mock<ConversationApi>(mode = MockMode.autoUnit)
        val clientRepository = mock<ClientRepository>(mode = MockMode.autoUnit)
        val conversationRepository = mock<ConversationRepository>(mode = MockMode.autoUnit)
        val mlsConversationRepository = mock<MLSConversationRepository>(mode = MockMode.autoUnit)
        val fetchMLSOneToOneConversation = mock<FetchMLSOneToOneConversationUseCase>(mode = MockMode.autoUnit)
        val fetchConversation = mock<FetchConversationUseCase>(mode = MockMode.autoUnit)
        val resetMlsConversation = mock<ResetMLSConversationUseCase>(mode = MockMode.autoUnit)
        val systemMessagesCreator = mock<NewGroupConversationSystemMessagesCreator>(mode = MockMode.autoUnit)

        val selfUserId = TestUser.USER_ID

        suspend fun arrange() = this to JoinExistingMLSConversationUseCaseImpl(
            featureSupport,
            conversationApi,
            clientRepository,
            conversationRepository,
            mlsConversationRepository,
            fetchMLSOneToOneConversation,
            fetchConversation,
            resetMlsConversation,
            selfUserId,
            systemMessagesCreator,
            dispatcher
        ).also {
            withTransactionReturning(Either.Right(Unit))
            everySuspend {
                systemMessagesCreator.conversationFailedToAddMembers(any(), any(), any())
            } returns Either.Right(Unit)
            everySuspend {
                resetMlsConversation.invoke(any())
            } returns ResetMLSConversationResult.Success
        }

        @Suppress("MaxLineLength")
        suspend fun withGetConversationsByIdSuccessful(conversation: Conversation = MLS_CONVERSATION1) =
            apply {
                everySuspend {
                    conversationRepository.getNonDeletedConversationById(any())
                } returns Either.Right(conversation)
            }

        suspend fun withGetConversationsByIdSequentially(vararg conversations: Conversation) = apply {
            everySuspend {
                conversationRepository.getNonDeletedConversationById(any())
            } sequentiallyReturns conversations.map { Either.Right(it) }
        }

        suspend fun withGetNonDeletedConversationByIdFailure(failure: StorageFailure) = apply {
            everySuspend {
                conversationRepository.getNonDeletedConversationById(any())
            } returns Either.Left(failure)
        }

        suspend fun withFetchConversationSuccessful() = apply {
            everySuspend {
                fetchConversation.invoke(any(), any(), ConversationSyncReason.Other)
            } returns Either.Right(Unit)
        }

        suspend fun withGetConversationMembersSuccessful(members: List<UserId>) = apply {
            everySuspend {
                conversationRepository.getConversationMembers(any())
            } returns Either.Right(members)
        }

        suspend fun withEstablishMLSGroupSuccessful(additionResult: MLSAdditionResult) = apply {
            everySuspend {
                mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any(), any())
            } returns Either.Right(additionResult)
        }

        suspend fun withJoinByExternalCommitSuccessful() = apply {
            everySuspend {
                mlsConversationRepository.joinGroupByExternalCommit(any(), any(), any())
            } returns Either.Right(Unit)
        }

        suspend fun withJoinByExternalCommitGroupFailing(failure: CoreFailure, times: Int = Int.MAX_VALUE) = apply {
            var invocationCounter = 0
            everySuspend {
                mlsConversationRepository.joinGroupByExternalCommit(
                    any(), matches {
                        invocationCounter += 1
                        invocationCounter <= times
                    }, any()
                )
            } returns Either.Left(failure)
        }

        suspend fun withFetchingGroupInfoSuccessful() = apply {
            everySuspend {
                conversationApi.fetchGroupInfo(any())
            } returns NetworkResponse.Success(PUBLIC_GROUP_STATE, mapOf(), 200)
        }

        fun withIsMLSSupported(supported: Boolean) = apply {
            every {
                featureSupport.isMLSSupported
            } returns supported
        }

        suspend fun withHasRegisteredMLSClient(result: Boolean) = apply {
            everySuspend {
                clientRepository.hasRegisteredMLSClient()
            } returns Either.Right(result)
        }

        companion object {
            val PUBLIC_GROUP_STATE = "public_group_state".encodeToByteArray()

            val MLS_UNSUPPORTED_PROPOSAL_FAILURE = NetworkFailure.ServerMiscommunication(
                KaliumException.InvalidRequestError(
                    GenericAPIErrorResponse(
                        422,
                        "Unsupported proposal type",
                        "mls-unsupported-proposal"
                    )
                )
            )

            val MLS_STALE_MESSAGE_FAILURE = NetworkFailure.MlsMessageRejectedFailure.StaleMessage

            val GROUP_ID1 = GroupID("group1")
            val GROUP_ID3 = GroupID("group3")
            val GROUP_ID_ONE_ON_ONE = GroupID("group-one-on-ne")
            val GROUP_ID_SELF = GroupID("group-self")

            val MLS_CONVERSATION1 = MockConversation.group(
                teamId = TestTeam.TEAM_ID,
                protocolInfo = Conversation.ProtocolInfo.MLS(
                    GROUP_ID1,
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_JOIN,
                    epoch = 1UL,
                    keyingMaterialLastUpdate = DateTimeUtil.currentInstant(),
                    cipherSuite = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
                ),
            ).copy(id = ConversationId("id1", "domain"))

            val MLS_UNESTABLISHED_GROUP_CONVERSATION = MockConversation.group(
                teamId = TestTeam.TEAM_ID,
                protocolInfo = Conversation.ProtocolInfo.MLS(
                    GROUP_ID3,
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_JOIN,
                    epoch = 0UL,
                    keyingMaterialLastUpdate = DateTimeUtil.currentInstant(),
                    cipherSuite = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
                ),
            ).copy(id = ConversationId("id3", "domain"))

            val MLS_PENDING_AFTER_RESET_GROUP_CONVERSATION = MockConversation.group(
                teamId = TestTeam.TEAM_ID,
                protocolInfo = Conversation.ProtocolInfo.MLS(
                    GROUP_ID3,
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_AFTER_RESET,
                    epoch = 0UL,
                    keyingMaterialLastUpdate = DateTimeUtil.currentInstant(),
                    cipherSuite = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
                ),
            ).copy(id = ConversationId("id-pending-after-reset", "domain"))

            val MLS_RESET_REJOINED_GROUP_CONVERSATION = MockConversation.group(
                teamId = TestTeam.TEAM_ID,
                protocolInfo = Conversation.ProtocolInfo.MLS(
                    GROUP_ID3,
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_AFTER_RESET,
                    epoch = 2UL,
                    keyingMaterialLastUpdate = DateTimeUtil.currentInstant(),
                    cipherSuite = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
                ),
            ).copy(id = ConversationId("id-pending-after-reset", "domain"))

            val MLS_PENDING_WELCOME_GROUP_CONVERSATION = MockConversation.group(
                teamId = TestTeam.TEAM_ID,
                protocolInfo = Conversation.ProtocolInfo.MLS(
                    GROUP_ID3,
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_WELCOME_MESSAGE,
                    epoch = 0UL,
                    keyingMaterialLastUpdate = DateTimeUtil.currentInstant(),
                    cipherSuite = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
                ),
            ).copy(id = ConversationId("id-pending-welcome", "domain"))

            val MLS_PENDING_WELCOME_REFRESHED_GROUP_CONVERSATION = MockConversation.group(
                teamId = TestTeam.TEAM_ID,
                protocolInfo = Conversation.ProtocolInfo.MLS(
                    GROUP_ID3,
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_WELCOME_MESSAGE,
                    epoch = 2UL,
                    keyingMaterialLastUpdate = DateTimeUtil.currentInstant(),
                    cipherSuite = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
                ),
            ).copy(id = ConversationId("id-pending-welcome", "domain"))

            val MLS_UNESTABLISHED_SELF_CONVERSATION = MockConversation.self(
                teamId = TestTeam.TEAM_ID,
                protocolInfo = Conversation.ProtocolInfo.MLS(
                    GROUP_ID_SELF,
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_JOIN,
                    epoch = 0UL,
                    keyingMaterialLastUpdate = DateTimeUtil.currentInstant(),
                    cipherSuite = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
                ),
            ).copy(id = ConversationId("self", "domain"))

            val MLS_UNESTABLISHED_ONE_ONE_ONE_CONVERSATION = MockConversation.oneOnOne(
                teamId = TestTeam.TEAM_ID,
                protocolInfo = Conversation.ProtocolInfo.MLS(
                    GROUP_ID_ONE_ON_ONE,
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_JOIN,
                    epoch = 0UL,
                    keyingMaterialLastUpdate = DateTimeUtil.currentInstant(),
                    cipherSuite = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
                ),
            ).copy(id = ConversationId("one-on-one", "domain"))
        }
    }
}
