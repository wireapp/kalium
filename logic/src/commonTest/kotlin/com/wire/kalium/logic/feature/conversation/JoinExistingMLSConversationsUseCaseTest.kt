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
import com.wire.kalium.common.error.MLSFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationsUseCaseImpl
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.conversation.mls.PendingActionsRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.GroupID
import com.wire.kalium.logic.data.mls.CipherSuite
import com.wire.kalium.logic.data.sync.SlowSyncProgress
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.featureFlags.FeatureSupport
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.framework.TestTeam
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementImpl
import com.wire.kalium.logic.util.shouldFail
import com.wire.kalium.logic.util.shouldSucceed
import com.wire.kalium.network.api.model.GenericAPIErrorResponse
import com.wire.kalium.network.exceptions.KaliumException
import com.wire.kalium.util.DateTimeUtil
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class JoinExistingMLSConversationsUseCaseTest {

    @Test
    fun givenMLSSupportIsDisabled_whenInvokingUseCase_ThenRequestToJoinConversationIsNotCalled() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement().withIsMLSSupported(false)
            .withJoinExistingMLSConversationSuccessful().withGetConversationsByGroupStateSuccessful().arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        verifySuspend(VerifyMode.not) {
            arrangement.mlsConversationRepository.joinGroupByExternalCommit(any(), any(), any())
        }

        verifySuspend(VerifyMode.not) {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }
    }

    @Test
    fun givenNoMLSClientIsRegistered_whenInvokingUseCase_ThenRequestToJoinConversationIsNotCalled() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement().withIsMLSSupported(true).withHasRegisteredMLSClient(false)
            .withJoinExistingMLSConversationSuccessful().withGetConversationsByGroupStateSuccessful().arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        verifySuspend(VerifyMode.not) {
            arrangement.mlsConversationRepository.joinGroupByExternalCommit(any(), any(), any())
        }

        verifySuspend(VerifyMode.not) {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }
    }

    @Test
    fun givenExistingConversations_whenInvokingUseCase_ThenRequestToJoinConversationIsCalledForAllConversations() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement().withIsMLSSupported(true).withHasRegisteredMLSClient(true)
            .withJoinExistingMLSConversationSuccessful().withGetConversationsByGroupStateSuccessful().arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        verifySuspend(VerifyMode.exactly(2)) {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }
    }

    @Test
    fun givenPendingAfterResetConversation_whenInvokingUseCase_thenRequestToJoinConversationIsCalled() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful(emptyList())
            .withPendingAfterResetConversations(listOf(Arrangement.MLS_PENDING_AFTER_RESET_CONVERSATION))
            .withJoinExistingMLSConversationSuccessful()
            .arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.joinExistingMLSConversationUseCase.invoke(
                any(),
                Arrangement.MLS_PENDING_AFTER_RESET_CONVERSATION.id,
                any(),
                any(),
            )
        }
    }

    @Test
    fun givenPendingCreationConversation_whenInvokingUseCase_thenRequestToJoinConversationIsCalled() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful(emptyList())
            .withPendingCreationConversations(listOf(Arrangement.MLS_PENDING_CREATION_CONVERSATION))
            .withJoinExistingMLSConversationSuccessful()
            .arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.joinExistingMLSConversationUseCase.invoke(
                any(),
                Arrangement.MLS_PENDING_CREATION_CONVERSATION.id,
                any(),
                any(),
            )
        }
    }

    @Test
    fun givenPendingConversationWithoutSelfMembership_whenInvokingUseCase_thenConversationIsSkipped() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful(emptyList())
            .withPendingAfterResetConversations(listOf(Arrangement.MLS_PENDING_AFTER_RESET_CONVERSATION))
            .withConversationMembers(Arrangement.MLS_PENDING_AFTER_RESET_CONVERSATION.id, emptyList())
            .withJoinExistingMLSConversationSuccessful()
            .arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        verifySuspend(VerifyMode.not) {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }
    }

    @Test
    fun givenNoKeyPackagesAvailable_WhenJoinExistingMLSConversationUseCase_ThenReturnUnit() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement().withIsMLSSupported(true).withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful().withNoKeyPackagesAvailable().arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        verifySuspend(VerifyMode.exactly(2)) {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }

        verifySuspend(VerifyMode.exactly(2)) {
            arrangement.pendingActionsRepository.enqueuePendingMLSGroupJoin(any())
        }
    }

    @Test
    fun givenRetryableFederatedFailure_WhenJoinExistingMLSConversationUseCase_ThenEnqueueForegroundRecovery() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful(listOf(Arrangement.MLS_CONVERSATION1))
            .withJoinExistingMLSConversationFailure(
                NetworkFailure.FederatedBackendFailure.FailedDomains(listOf(Arrangement.MLS_CONVERSATION1.id.domain))
            )
            .arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.pendingActionsRepository.enqueuePendingMLSGroupJoin(Arrangement.MLS_CONVERSATION1.id)
        }
    }

    @Test
    fun givenStaleMessageFailure_WhenJoinExistingMLSConversationUseCase_ThenEnqueueForegroundRecovery() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful(listOf(Arrangement.MLS_CONVERSATION1))
            .withJoinExistingMLSConversationFailure(
                MLSFailure.MessageRejected(NetworkFailure.MlsMessageRejectedFailure.StaleMessage)
            )
            .arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.pendingActionsRepository.enqueuePendingMLSGroupJoin(Arrangement.MLS_CONVERSATION1.id)
        }
    }

    @Test
    fun givenPendingGroupFailure_WhenJoinExistingMLSConversationUseCase_ThenEnqueueForegroundRecovery() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful(listOf(Arrangement.MLS_CONVERSATION1))
            .withJoinExistingMLSConversationFailure(MLSFailure.Other("The conversation with the specified id is pending"))
            .arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.pendingActionsRepository.enqueuePendingMLSGroupJoin(Arrangement.MLS_CONVERSATION1.id)
        }
    }

    @Test
    fun givenNetworkFailure_WhenJoinExistingMLSConversationUseCase_ThenPropagateFailure() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement().withIsMLSSupported(true).withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful(listOf(Arrangement.MLS_CONVERSATION1))
            .withJoinExistingMLSConversationNetworkFailure().arrange()

        joinExistingMLSConversationsUseCase().shouldFail {
            assertIs<NetworkFailure>(it)
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }
    }

    @Test
    fun givenConversationDataNotFound_WhenJoinExistingMLSConversationUseCase_ThenSkipWithoutQueueing() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement().withIsMLSSupported(true).withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful().withJoinExistingMLSConversationFailure(StorageFailure.DataNotFound).arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        verifySuspend(VerifyMode.exactly(2)) {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }
        verifySuspend(VerifyMode.not) {
            arrangement.pendingActionsRepository.enqueuePendingMLSGroupJoin(any())
        }
    }

    @Test
    fun givenServerMiscommunicationWithNonThrottleInvalidRequestError_WhenJoiningMLSConversation_ThenSkipConversation() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful()
            .withJoinExistingMLSConversationReturningInvalidRequestServerMiscommunication()
            .arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        verifySuspend(VerifyMode.exactly(2)) {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }

        verifySuspend(VerifyMode.not) {
            arrangement.mlsConversationRepository.joinGroupByExternalCommit(any(), any(), any())
        }
    }

    @Test
    fun givenThrottleInvalidRequestErrorWithoutRetry_WhenJoiningMLSConversation_ThenPropagateFailure() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful(listOf(Arrangement.MLS_CONVERSATION1))
            .withJoinExistingMLSConversationReturningThrottleServerMiscommunication()
            .arrange()

        joinExistingMLSConversationsUseCase(keepRetryingOnFailure = false).shouldFail {
            assertIs<NetworkFailure.ServerMiscommunication>(it)
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }
    }

    @Test
    fun givenThrottleInvalidRequestErrorWithRetry_WhenJoiningMLSConversation_ThenRetryBeforePropagatingFailure() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement(
            maxThrottleRetries = 2,
            throttleRetryDelayMs = 1,
        )
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful(listOf(Arrangement.MLS_CONVERSATION1))
            .withJoinExistingMLSConversationReturningThrottleServerMiscommunication()
            .arrange()

        joinExistingMLSConversationsUseCase().shouldFail {
            assertIs<NetworkFailure.ServerMiscommunication>(it)
        }

        verifySuspend(VerifyMode.exactly(3)) {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }
    }

    @Test
    fun givenExternalCommitJoinDisabled_whenInvokingUseCase_thenForwardFlagToPerConversationJoin() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful(listOf(Arrangement.MLS_CONVERSATION1))
            .withJoinExistingMLSConversationSuccessful()
            .arrange()

        joinExistingMLSConversationsUseCase(allowJoinByExternalCommit = false).shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), false)
        }
    }

    @Test
    fun givenPendingWelcomeConversation_whenInvokingUseCaseWithoutIncludingThem_thenConversationIsNotJoined() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful(emptyList())
            .withPendingWelcomeConversations(listOf(Arrangement.MLS_PENDING_WELCOME_CONVERSATION))
            .withJoinExistingMLSConversationSuccessful()
            .arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        verifySuspend(VerifyMode.not) {
            arrangement.conversationRepository.getConversationsByGroupState(
                Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_WELCOME_MESSAGE
            )
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }
    }

    @Test
    fun givenPendingWelcomeConversation_whenInvokingUseCaseIncludingThem_thenConversationIsJoined() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful(listOf(Arrangement.MLS_CONVERSATION1))
            .withPendingWelcomeConversations(listOf(Arrangement.MLS_PENDING_WELCOME_CONVERSATION))
            .withJoinExistingMLSConversationSuccessful()
            .arrange()

        joinExistingMLSConversationsUseCase(includePendingWelcome = true).shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.joinExistingMLSConversationUseCase.invoke(
                any(),
                Arrangement.MLS_PENDING_WELCOME_CONVERSATION.id,
                any(),
                true,
            )
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), Arrangement.MLS_CONVERSATION1.id, any(), any())
        }
    }

    @Test
    fun givenConversations_whenJoining_thenReportsProcessedCountsOncePerConversation() = runTest {
        val (_, useCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful()
            .withJoinExistingMLSConversationSuccessful()
            .arrange()
        val progress = mutableListOf<SlowSyncProgress>()

        useCase(onProgress = { progress += it }).shouldSucceed()

        assertEquals(listOf(0, 1, 2), progress.map { it.completed })
        assertEquals(listOf(2, 2, 2), progress.map { it.total })
    }

    @Test
    fun givenDeferredConversations_whenJoining_thenCountsProcessedWorkWithoutExtraRetries() = runTest {
        val (_, useCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful()
            .withNoKeyPackagesAvailable()
            .arrange()
        val progress = mutableListOf<SlowSyncProgress>()

        useCase(onProgress = { progress += it }).shouldSucceed()

        assertEquals(listOf(0, 1, 2), progress.map { it.completed })
    }

    @Test
    fun givenNoConversations_whenJoining_thenReportsEmptyWork() = runTest {
        val (_, useCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful(emptyList())
            .arrange()
        val progress = mutableListOf<SlowSyncProgress>()

        useCase(onProgress = { progress += it }).shouldSucceed()

        assertEquals(listOf(SlowSyncProgress(0, 0)), progress)
    }

    @Test
    fun givenNetworkFailure_whenJoining_thenDoesNotCountFailedConversations() = runTest {
        val (_, useCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful()
            .withJoinExistingMLSConversationNetworkFailure()
            .arrange()
        val progress = mutableListOf<SlowSyncProgress>()

        useCase(onProgress = { progress += it }).shouldFail()

        assertEquals(listOf(SlowSyncProgress(0, 2)), progress)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun givenMoreConversationsThanLimit_whenJoinCompletes_thenNextJoinStartsWithoutWaitingForOthers() = runTest {
        val conversations = List(4) { index ->
            Arrangement.MLS_CONVERSATION1.copy(id = ConversationId("id$index", "domain"))
        }
        val started = mutableListOf<ConversationId>()
        val releaseJoin = conversations.associate { it.id to CompletableDeferred<Unit>() }
        val (_, useCase) = Arrangement(maxConcurrentJoins = 2)
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful(conversations)
            .withJoinExistingMLSConversationAnswer { conversationId ->
                started += conversationId
                releaseJoin.getValue(conversationId).await()
                Either.Right(Unit)
            }
            .arrange()
        val progress = mutableListOf<SlowSyncProgress>()

        val result = async { useCase(onProgress = { progress += it }) }
        runCurrent()

        assertEquals(conversations.take(2).map { it.id }, started)

        releaseJoin.getValue(conversations[1].id).complete(Unit)
        runCurrent()

        assertEquals(conversations.take(3).map { it.id }, started)
        assertFalse(result.isCompleted)

        releaseJoin.getValue(conversations[2].id).complete(Unit)
        runCurrent()

        assertEquals(conversations.map { it.id }, started)
        assertEquals(listOf(0, 1, 2), progress.map { it.completed })

        releaseJoin.getValue(conversations[0].id).complete(Unit)
        releaseJoin.getValue(conversations[3].id).complete(Unit)
        result.await().shouldSucceed()
        assertEquals(listOf(0, 1, 2, 3, 4), progress.map { it.completed })
        assertEquals(List(5) { conversations.size }, progress.map { it.total })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun givenFatalFailure_whenJoining_thenActiveJoinsFinishButWaitingJoinsDoNotStart() = runTest {
        val conversations = listOf(
            Arrangement.MLS_CONVERSATION1,
            Arrangement.MLS_CONVERSATION2,
            Arrangement.MLS_PENDING_AFTER_RESET_CONVERSATION,
        )
        val started = mutableListOf<ConversationId>()
        val activeJoinStarted = CompletableDeferred<Unit>()
        val releaseActiveJoin = CompletableDeferred<Unit>()
        val failure = NetworkFailure.NoNetworkConnection(null)
        val (_, useCase) = Arrangement(maxConcurrentJoins = 2)
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful(conversations)
            .withJoinExistingMLSConversationAnswer { conversationId ->
                started += conversationId
                if (conversationId == conversations[0].id) {
                    activeJoinStarted.await()
                    Either.Left(failure)
                } else {
                    activeJoinStarted.complete(Unit)
                    releaseActiveJoin.await()
                    Either.Right(Unit)
                }
            }
            .arrange()
        val progress = mutableListOf<SlowSyncProgress>()

        val result = async { useCase(onProgress = { progress += it }) }
        runCurrent()

        assertEquals(conversations.take(2).map { it.id }, started)
        assertFalse(result.isCompleted)
        assertEquals(listOf(SlowSyncProgress(0, conversations.size)), progress)

        releaseActiveJoin.complete(Unit)
        result.await().shouldFail { assertEquals(failure, it) }

        assertEquals(conversations.take(2).map { it.id }, started)
        assertEquals(listOf(0, 1), progress.map { it.completed })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun givenActiveJoins_whenCancelled_thenAllWorkersStopWithoutStartingWaitingJoins() = runTest {
        val conversations = listOf(
            Arrangement.MLS_CONVERSATION1,
            Arrangement.MLS_CONVERSATION2,
            Arrangement.MLS_PENDING_AFTER_RESET_CONVERSATION,
        )
        val started = mutableListOf<ConversationId>()
        val cancelled = mutableListOf<ConversationId>()
        val (_, useCase) = Arrangement(maxConcurrentJoins = 2)
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful(conversations)
            .withJoinExistingMLSConversationAnswer { conversationId ->
                started += conversationId
                try {
                    awaitCancellation()
                } finally {
                    cancelled += conversationId
                }
            }
            .arrange()
        val progress = mutableListOf<SlowSyncProgress>()

        val result = async { useCase(onProgress = { progress += it }) }
        runCurrent()
        assertEquals(conversations.take(2).map { it.id }, started)

        result.cancelAndJoin()

        assertTrue(result.isCancelled)
        assertEquals(conversations.take(2).map { it.id }.toSet(), cancelled.toSet())
        assertEquals(conversations.take(2).map { it.id }, started)
        assertEquals(listOf(SlowSyncProgress(0, conversations.size)), progress)
    }

    private class Arrangement(
        private val maxConcurrentJoins: Int = 4,
        private val maxThrottleRetries: Int = 3,
        private val throttleRetryDelayMs: Long = 250L,
    ) : CryptoTransactionProviderArrangement by CryptoTransactionProviderArrangementImpl() {
        private val memberOverrides = mutableMapOf<ConversationId, List<UserId>>()
        val featureSupport = mock<FeatureSupport>(mode = MockMode.autoUnit)
        val clientRepository = mock<ClientRepository>(mode = MockMode.autoUnit)
        val conversationRepository = mock<ConversationRepository>(mode = MockMode.autoUnit)
        val mlsConversationRepository = mock<MLSConversationRepository>(mode = MockMode.autoUnit)
        val joinExistingMLSConversationUseCase = mock<JoinExistingMLSConversationUseCase>(mode = MockMode.autoUnit)
        val pendingActionsRepository = mock<PendingActionsRepository>(mode = MockMode.autoUnit)

        suspend fun arrange() = this to JoinExistingMLSConversationsUseCaseImpl(
            featureSupport = featureSupport,
            clientRepository = clientRepository,
            conversationRepository = conversationRepository,
            joinExistingMLSConversationUseCase = joinExistingMLSConversationUseCase,
            transactionProvider = cryptoTransactionProvider,
            pendingActionsRepository = pendingActionsRepository,
            selfUserId = SELF_USER_ID,
            maxConcurrentJoins = maxConcurrentJoins,
            maxThrottleRetries = maxThrottleRetries,
            throttleRetryDelayMs = throttleRetryDelayMs,
        ).also {
            withTransactionReturning(Either.Right(Unit))
            everySuspend { pendingActionsRepository.enqueuePendingMLSGroupJoin(any()) } returns Unit
            everySuspend { conversationRepository.getConversationMembers(any()) } returns Either.Right(listOf(SELF_USER_ID))
            memberOverrides.forEach { (conversationId, members) ->
                everySuspend { conversationRepository.getConversationMembers(conversationId) } returns Either.Right(members)
            }
        }

        @Suppress("MaxLineLength")
        suspend fun withGetConversationsByGroupStateSuccessful(
            conversations: List<Conversation> = listOf(MLS_CONVERSATION1, MLS_CONVERSATION2)
        ) = apply {
            everySuspend {
                conversationRepository.getConversationsByGroupState(Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_JOIN)
            } returns Either.Right(conversations)
            withPendingAfterResetConversations(emptyList())
            withPendingCreationConversations(emptyList())
        }

        suspend fun withPendingAfterResetConversations(conversations: List<Conversation>) = apply {
            everySuspend {
                conversationRepository.getConversationsByGroupState(
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_AFTER_RESET
                )
            } returns Either.Right(conversations)
        }

        suspend fun withPendingCreationConversations(conversations: List<Conversation>) = apply {
            everySuspend {
                conversationRepository.getConversationsByGroupState(
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_CREATION
                )
            } returns Either.Right(conversations)
        }

        suspend fun withPendingWelcomeConversations(conversations: List<Conversation>) = apply {
            everySuspend {
                conversationRepository.getConversationsByGroupState(
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_WELCOME_MESSAGE
                )
            } returns Either.Right(conversations)
        }

        fun withConversationMembers(conversationId: ConversationId, members: List<UserId>) = apply {
            memberOverrides[conversationId] = members
        }

        suspend fun withJoinExistingMLSConversationSuccessful() = apply {
            everySuspend {
                joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
            } returns Either.Right(Unit)
        }

        suspend fun withJoinExistingMLSConversationAnswer(
            answer: suspend (ConversationId) -> Either<CoreFailure, Unit>,
        ) = apply {
            everySuspend {
                joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
            } calls { answer(it.args[1] as ConversationId) }
        }

        suspend fun withJoinExistingMLSConversationNetworkFailure() = apply {
            everySuspend {
                joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
            } returns Either.Left(NetworkFailure.NoNetworkConnection(null))
        }

        suspend fun withJoinExistingMLSConversationFailure(
            failure: CoreFailure = CoreFailure.NotSupportedByProteus
        ) = apply {
            everySuspend {
                joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
            } returns Either.Left(failure)
        }

        suspend fun withNoKeyPackagesAvailable() = apply {
            everySuspend {
                joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
            } returns Either.Left(CoreFailure.MissingKeyPackages(setOf()))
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

        suspend fun withJoinExistingMLSConversationReturningInvalidRequestServerMiscommunication() = apply {
            everySuspend {
                joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
            } returns(
                Either.Left(
                    NetworkFailure.ServerMiscommunication(
                        KaliumException.InvalidRequestError(
                            errorResponse = GenericAPIErrorResponse(400, "Invalid LeafNode signature", "mls-protocol-error")
                        )
                    )
                )
            )
        }

        suspend fun withJoinExistingMLSConversationReturningThrottleServerMiscommunication() = apply {
            everySuspend {
                joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
            } returns(
                Either.Left(
                    NetworkFailure.ServerMiscommunication(
                        KaliumException.InvalidRequestError(
                            errorResponse = GenericAPIErrorResponse(420, "unknown status code", "throttled by ingress")
                        )
                    )
                )
            )
        }

        companion object {
            val SELF_USER_ID = UserId("self", "domain")
            val GROUP_ID1 = GroupID("group1")
            val GROUP_ID2 = GroupID("group2")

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

            val MLS_CONVERSATION2 = MockConversation.group(
                teamId = TestTeam.TEAM_ID,
                protocolInfo = Conversation.ProtocolInfo.MLS(
                    GROUP_ID2,
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_JOIN,
                    epoch = 1UL,
                    keyingMaterialLastUpdate = DateTimeUtil.currentInstant(),
                    cipherSuite = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
                ),
            ).copy(id = ConversationId("id2", "domain"))

            val MLS_PENDING_AFTER_RESET_CONVERSATION = MockConversation.group(
                teamId = TestTeam.TEAM_ID,
                protocolInfo = Conversation.ProtocolInfo.MLS(
                    GroupID("group-after-reset"),
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_AFTER_RESET,
                    epoch = 1UL,
                    keyingMaterialLastUpdate = DateTimeUtil.currentInstant(),
                    cipherSuite = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
                ),
            ).copy(id = ConversationId("id-after-reset", "domain"))

            val MLS_PENDING_CREATION_CONVERSATION = MockConversation.group(
                teamId = TestTeam.TEAM_ID,
                protocolInfo = Conversation.ProtocolInfo.MLS(
                    GroupID("group-pending-creation"),
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_CREATION,
                    epoch = 0UL,
                    keyingMaterialLastUpdate = DateTimeUtil.currentInstant(),
                    cipherSuite = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
                ),
            ).copy(id = ConversationId("id-pending-creation", "domain"))

            val MLS_PENDING_WELCOME_CONVERSATION = MockConversation.group(
                teamId = TestTeam.TEAM_ID,
                protocolInfo = Conversation.ProtocolInfo.MLS(
                    GroupID("group-pending-welcome"),
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_WELCOME_MESSAGE,
                    epoch = 0UL,
                    keyingMaterialLastUpdate = DateTimeUtil.currentInstant(),
                    cipherSuite = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
                ),
            ).copy(id = ConversationId("id-pending-welcome", "domain"))
        }
    }
}
