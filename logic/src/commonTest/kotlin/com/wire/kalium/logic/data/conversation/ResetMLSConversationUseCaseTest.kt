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
package com.wire.kalium.logic.data.conversation

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.isRight
import com.wire.kalium.common.functional.left
import com.wire.kalium.common.functional.right
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.call.EndCallOnMLSResetUseCase
import com.wire.kalium.logic.data.conversation.mls.MLSAdditionResult
import com.wire.kalium.logic.feature.backup.UserId
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.network.api.authenticated.conversation.ConvProtocol
import com.wire.kalium.util.ConversationPersistenceApi
import com.wire.kalium.logic.framework.TestConversation
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementImpl
import io.mockative.any
import io.mockative.coEvery
import io.mockative.coVerify
import io.mockative.eq
import io.mockative.mock
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ResetMLSConversationUseCaseTest {

    private val TEST_CONVERSATION_ID = UserId("testConversation", "domain")

    @Test
    fun givenCompileTimeFlagDisabled_whenUseCaseCalled_thenResetConversationNotStarted() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withCompileTimeFlagDisabled()
            .withRuntimeFlagEnabled()
            .arrange()

        val result = useCase(TEST_CONVERSATION_ID).toEither()

        assertTrue(result.isRight())

        coVerify {
            arrangement.conversationRepository.resetMlsConversation(any(), any())
        }.wasNotInvoked()

        coVerify { arrangement.endCallOnMLSReset(any()) }.wasNotInvoked()
    }

    @Test
    fun givenCompileTimeFlagEnabledAndRuntimeFlagDisabled_whenUseCaseCalled_thenResetConversationNotStarted() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withCompileTimeFlagEnabled()
            .withRuntimeFlagDisabled()
            .arrange()

        val result = useCase(TEST_CONVERSATION_ID).toEither()

        assertTrue(result.isRight())

        coVerify {
            arrangement.conversationRepository.resetMlsConversation(any(), any())
        }.wasNotInvoked()

        coVerify { arrangement.endCallOnMLSReset(any()) }.wasNotInvoked()
    }

    @Test
    fun givenBothFlagsEnabled_whenUseCaseCalled_thenResetConversationStarted() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withCompileTimeFlagEnabled()
            .withRuntimeFlagEnabled()
            .arrange()

        val result = useCase(TEST_CONVERSATION_ID).toEither()

        assertTrue(result.isRight())

        coVerify {
            arrangement.conversationRepository.resetMlsConversation(any(), any())
        }.wasInvoked()
    }

    @Test
    fun givenFeatureDisabled_whenUseCaseCalled_thenResetConversationNotStarted() = runTest {

        val (arrangement, useCase) = Arrangement()
            .withFeatureDisabled()
            .arrange()

        val result = useCase(TEST_CONVERSATION_ID).toEither()

        assertTrue(result.isRight())

        coVerify {
            arrangement.conversationRepository.resetMlsConversation(any(), any())
        }.wasNotInvoked()

        coVerify { arrangement.endCallOnMLSReset(any()) }.wasNotInvoked()
    }

    @Test
    fun givenRepositorySuccess_whenUseCaseCalled_thenResetMLSConversationCalled() = runTest {

        val (arrangement, useCase) = Arrangement()
            .withFeatureEnabled()
            .arrange()

        useCase(TEST_CONVERSATION_ID)

        coVerify {
            arrangement.conversationRepository.resetMlsConversation(any(), any())
        }.wasInvoked()
    }

    @Test
    fun whenUseCaseSuccess_thenLeaveConversationCalled() = runTest {

        val (arrangement, useCase) = Arrangement()
            .withFeatureEnabled()
            .arrange()

        useCase(TEST_CONVERSATION_ID)

        coVerify {
            arrangement.mlsConversationRepository.leaveGroup(any(), any())
        }.wasInvoked()
    }

    @Test
    fun whenUseCaseInvoked_thenConversationFetchedAfterReset() = runTest {

        val (arrangement, useCase) = Arrangement()
            .withFeatureEnabled()
            .arrange()

        useCase(TEST_CONVERSATION_ID)

        coVerify {
            arrangement.fetchConversationUseCase(
                conversationId = any(),
                transactionContext = any(),
                reason = eq(ConversationSyncReason.ConversationReset)
            )
        }.wasInvoked(exactly = 1)
    }

    @Test
    fun whenUseCaseInvoked_thenConversationEstablishedAfterReset() = runTest {

        val (arrangement, useCase) = Arrangement()
            .withFeatureEnabled()
            .arrange()

        useCase(TEST_CONVERSATION_ID)

        coVerify {
            arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any())
        }.wasInvoked()
    }

    @Test
    fun givenMLSProtocol_whenUseCaseCalled_thenSuccess() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withFeatureEnabled()
            .withConversation(TestConversation.MLS_CONVERSATION)
            .arrange()

        val result = useCase(TEST_CONVERSATION_ID).toEither()

        assertTrue(result.isRight())

        coVerify {
            arrangement.conversationRepository.resetMlsConversation(any(), any())
        }.wasInvoked()
    }

    @Test
    fun givenMixedProtocol_whenUseCaseCalled_thenSuccess() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withFeatureEnabled()
            .withConversation(TestConversation.MIXED_CONVERSATION)
            .arrange()

        val result = useCase(TEST_CONVERSATION_ID).toEither()

        assertTrue(result.isRight())

        coVerify {
            arrangement.conversationRepository.resetMlsConversation(any(), any())
        }.wasInvoked()
    }

    @Test
    fun givenLeaveGroupFails_whenUseCaseCalled_thenStillSucceeds() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withFeatureEnabled()
            .withLeaveGroupFailing()
            .arrange()

        val result = useCase(TEST_CONVERSATION_ID).toEither()

        assertTrue(result.isRight())

        coVerify {
            arrangement.mlsConversationRepository.leaveGroup(any(), any())
        }.wasInvoked()

        coVerify {
            arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any())
        }.wasInvoked()
    }

    @Test
    fun givenLeaveGroupSucceeds_whenUseCaseCalled_thenSuccess() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withFeatureEnabled()
            .arrange()

        val result = useCase(TEST_CONVERSATION_ID).toEither()

        assertTrue(result.isRight())

        coVerify {
            arrangement.mlsConversationRepository.leaveGroup(any(), any())
        }.wasInvoked()

        coVerify {
            arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any())
        }.wasInvoked()
    }

    @Test
    fun givenFederatedConversation_whenUseCaseCalled_thenResetConversationNotStarted() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withCompileTimeFlagEnabled()
            .withRuntimeFlagDisabled()
            .arrange()

        val result = useCase(TEST_CONVERSATION_ID.copy(domain = "domainFederated")).toEither()

        assertTrue(result.isRight())

        coVerify {
            arrangement.conversationRepository.resetMlsConversation(any(), any())
        }.wasNotInvoked()

        coVerify { arrangement.endCallOnMLSReset(any()) }.wasNotInvoked()
    }

    @Test
    fun givenResetIsAccepted_whenUseCaseCalled_thenCallIsEndedBeforeLeavingGroup() = runTest {
        val (arrangement, useCase) = Arrangement().withFeatureEnabled().arrange()

        useCase(TEST_CONVERSATION_ID)

        assertEquals(listOf("reset", "endCall", "leaveGroup"), arrangement.resetSteps)
        coVerify { arrangement.endCallOnMLSReset(eq(TEST_CONVERSATION_ID)) }.wasInvoked(exactly = 1)
    }

    @Test
    fun givenResetFails_whenUseCaseCalled_thenCallIsNotEnded() = runTest {
        val (arrangement, useCase) = Arrangement().withFeatureEnabled().arrange()
        coEvery {
            arrangement.conversationRepository.resetMlsConversation(any(), any())
        } returns NetworkFailure.NoNetworkConnection(null).left()

        useCase(TEST_CONVERSATION_ID)

        coVerify { arrangement.endCallOnMLSReset(any()) }.wasNotInvoked()
    }

    @Test
    fun givenResetIsAcceptedAndConversationSyncFails_whenUseCaseCalled_thenCallIsStillEnded() = runTest {
        val (arrangement, useCase) = Arrangement().withFeatureEnabled().arrange()
        coEvery {
            arrangement.fetchConversationUseCase(any(), any(), eq(ConversationSyncReason.ConversationReset))
        } returns NetworkFailure.NoNetworkConnection(null).left()

        useCase(TEST_CONVERSATION_ID)

        coVerify { arrangement.endCallOnMLSReset(eq(TEST_CONVERSATION_ID)) }.wasInvoked(exactly = 1)
    }

    @Test
    fun givenLocalEpochUnknownBecauseGroupIsPending_whenUseCaseCalled_thenResetsWithBackendEpoch() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withFeatureEnabled()
            .withLocalEpochFailing(RuntimeException("The conversation with the specified id is pending"))
            .withRemoteConversation(groupId = TestConversation.GROUP_ID.value, epoch = REMOTE_EPOCH)
            .arrange()

        val result = useCase(TEST_CONVERSATION_ID)

        assertEquals(ResetMLSConversationResult.Success, result)
        coVerify {
            arrangement.conversationRepository.resetMlsConversation(eq(TestConversation.GROUP_ID), eq(REMOTE_EPOCH))
        }.wasInvoked(exactly = 1)
    }

    @Test
    fun givenLocalGroupMissing_whenUseCaseCalled_thenResetsWithBackendEpochInsteadOfStoredOne() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withFeatureEnabled()
            .withLocalEpochFailing(RuntimeException("Conversation not found"))
            .withRemoteConversation(groupId = TestConversation.GROUP_ID.value, epoch = REMOTE_EPOCH)
            .arrange()

        useCase(TEST_CONVERSATION_ID)

        coVerify {
            arrangement.conversationRepository.resetMlsConversation(eq(TestConversation.GROUP_ID), eq(REMOTE_EPOCH))
        }.wasInvoked(exactly = 1)
    }

    @Test
    fun givenLocalEpochUnknownAndBackendAlreadyMovedToNewGroup_whenUseCaseCalled_thenResetIsSkippedAndConversationSynced() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withFeatureEnabled()
            .withLocalEpochFailing(RuntimeException("The conversation with the specified id is pending"))
            .withRemoteConversation(groupId = "newGroupId", epoch = REMOTE_EPOCH)
            .arrange()

        val result = useCase(TEST_CONVERSATION_ID)

        assertEquals(ResetMLSConversationResult.Success, result)
        coVerify {
            arrangement.conversationRepository.resetMlsConversation(any(), any())
        }.wasNotInvoked()
        coVerify {
            arrangement.fetchConversationUseCase(any(), any(), reason = eq(ConversationSyncReason.ConversationReset))
        }.wasInvoked(exactly = 1)
    }

    @Test
    @OptIn(ConversationPersistenceApi::class)
    fun givenLocalEpochKnown_whenUseCaseCalled_thenResetsWithLocalEpochWithoutAskingTheBackend() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withFeatureEnabled()
            .arrange()

        useCase(TEST_CONVERSATION_ID)

        coVerify {
            arrangement.conversationRepository.resetMlsConversation(eq(TestConversation.GROUP_ID), eq(15UL))
        }.wasInvoked(exactly = 1)
        coVerify {
            arrangement.conversationRepository.fetchConversation(any())
        }.wasNotInvoked()
    }

    private class Arrangement : CryptoTransactionProviderArrangement by CryptoTransactionProviderArrangementImpl() {

        private val TEST_USER_ID = UserId("testUser", "domain")

        val userConfig = mock(UserConfigRepository::class)
        val conversationRepository = mock(ConversationRepository::class)
        val resetSteps = mutableListOf<String>()
        val endCallOnMLSReset = mock(EndCallOnMLSResetUseCase::class)
        val mlsConversationRepository = mock(MLSConversationRepository::class)
        val fetchConversationUseCase = mock(FetchConversationUseCase::class)
        var kaliumConfigs = KaliumConfigs(isMlsResetEnabled = true)
        private var localEpochFailure: Throwable? = null

        fun withLocalEpochFailing(failure: Throwable) = apply {
            localEpochFailure = failure
        }

        @OptIn(ConversationPersistenceApi::class)
        suspend fun withRemoteConversation(groupId: String, epoch: ULong) = apply {
            coEvery {
                conversationRepository.fetchConversation(any())
            } returns TestConversation.CONVERSATION_RESPONSE.copy(
                protocol = ConvProtocol.MLS,
                groupId = groupId,
                epoch = epoch
            ).right()
        }

        fun withCompileTimeFlagDisabled() = apply {
            kaliumConfigs = kaliumConfigs.copy(isMlsResetEnabled = false)
        }

        fun withCompileTimeFlagEnabled() = apply {
            kaliumConfigs = kaliumConfigs.copy(isMlsResetEnabled = true)
        }

        suspend fun withRuntimeFlagDisabled() = apply {
            coEvery { userConfig.isMlsConversationsResetEnabled() } returns false
        }

        suspend fun withRuntimeFlagEnabled() = apply {
            coEvery { userConfig.isMlsConversationsResetEnabled() } returns true
        }

        suspend fun withFeatureDisabled() = apply {
            withCompileTimeFlagEnabled()
            withRuntimeFlagDisabled()
        }

        suspend fun withFeatureEnabled() = apply {
            withCompileTimeFlagEnabled()
            withRuntimeFlagEnabled()
        }

        suspend fun withConversation(conversation: Conversation) = apply {
            coEvery {
                conversationRepository.getConversationById(any())
            } returns conversation.right()
        }

        suspend fun withLeaveGroupFailing() = apply {
            coEvery {
                mlsConversationRepository.leaveGroup(any(), any())
            } returns CoreFailure.Unknown(RuntimeException("Leave group failed")).left()
        }

        suspend fun arrange(): Pair<Arrangement, ResetMLSConversationUseCaseImpl> {

            coEvery { endCallOnMLSReset(any()) }.invokes {
                resetSteps.add("endCall")
                Unit
            }

            withMLSTransactionReturning(Either.Right(Unit))
            withTransactionReturning(Either.Right(Unit))


            localEpochFailure?.let { failure ->
                coEvery { mlsContext.conversationEpoch(any()) }.throws(failure)
            } ?: coEvery {
                mlsContext.conversationEpoch(any())
            }.returns(15UL)

            coEvery {
                conversationRepository.getConversationById(any())
            } returns TestConversation.MLS_CONVERSATION.right()

            coEvery {
                conversationRepository.resetMlsConversation(any(), any())
            }.invokes {
                resetSteps.add("reset")
                Unit.right()
            }

            coEvery {
                mlsConversationRepository.leaveGroup(any(), any())
            }.invokes {
                resetSteps.add("leaveGroup")
                Unit.right()
            }

            coEvery {
                mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any())
            } returns MLSAdditionResult(emptySet(), emptySet(), emptySet()).right()

            coEvery {
                fetchConversationUseCase(any(), any(), reason = eq(ConversationSyncReason.ConversationReset))
            } returns Unit.right()

            coEvery {
                conversationRepository.getConversationMembers(any())
            } returns listOf(UserId("test", "test@user")).right()

            return this to ResetMLSConversationUseCaseImpl(
                endCallOnMLSReset = endCallOnMLSReset,
                selfUserId = TEST_USER_ID,
                userConfig = userConfig,
                transactionProvider = cryptoTransactionProvider,
                conversationRepository = conversationRepository,
                mlsConversationRepository = mlsConversationRepository,
                fetchConversationUseCase = fetchConversationUseCase,
                kaliumConfigs = kaliumConfigs,
            )
        }
    }

    private companion object {
        const val REMOTE_EPOCH = 42UL
    }
}
