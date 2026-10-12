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

import com.wire.kalium.logic.data.conversation.Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_JOIN
import com.wire.kalium.logic.data.conversation.Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_WELCOME_MESSAGE
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationsUseCaseImpl
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.GroupID
import com.wire.kalium.logic.data.mls.CipherSuite
import com.wire.kalium.logic.featureFlags.FeatureSupport
import com.wire.kalium.logic.framework.TestConversation
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementImpl
import com.wire.kalium.logic.util.shouldFail
import com.wire.kalium.logic.util.shouldSucceed
import com.wire.kalium.network.api.model.ErrorResponse
import com.wire.kalium.network.exceptions.KaliumException
import com.wire.kalium.util.DateTimeUtil
import io.mockative.any
import io.mockative.coEvery
import io.mockative.coVerify
import io.mockative.eq
import io.mockative.every
import io.mockative.mock
import io.mockative.once
import io.mockative.twice
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertIs

class JoinExistingMLSConversationsUseCaseTest {

    @Test
    fun givenMLSSupportIsDisabled_whenInvokingUseCase_ThenRequestToJoinConversationIsNotCalled() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement().withIsMLSSupported(false)
            .withJoinExistingMLSConversationSuccessful().withGetConversationsByGroupStateSuccessful().arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        coVerify {
            arrangement.mlsConversationRepository.joinGroupByExternalCommit(any(), any(), any())
        }.wasNotInvoked()

        coVerify {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }.wasNotInvoked()
    }

    @Test
    fun givenNoMLSClientIsRegistered_whenInvokingUseCase_ThenRequestToJoinConversationIsNotCalled() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement().withIsMLSSupported(true).withHasRegisteredMLSClient(false)
            .withJoinExistingMLSConversationSuccessful().withGetConversationsByGroupStateSuccessful().arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        coVerify {
            arrangement.mlsConversationRepository.joinGroupByExternalCommit(any(), any(), any())
        }.wasNotInvoked()

        coVerify {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }.wasNotInvoked()
    }

    @Test
    fun givenExistingConversations_whenInvokingUseCase_ThenRequestToJoinConversationIsCalledForAllConversations() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement().withIsMLSSupported(true).withHasRegisteredMLSClient(true)
            .withJoinExistingMLSConversationSuccessful().withGetConversationsByGroupStateSuccessful().arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        coVerify {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }.wasInvoked(twice)
    }

    @Test
    fun givenNoKeyPackagesAvailable_WhenJoinExistingMLSConversationUseCase_ThenReturnUnit() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement().withIsMLSSupported(true).withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful().withNoKeyPackagesAvailable().arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        coVerify {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }.wasInvoked(twice)
    }

    @Test
    fun givenNetworkFailure_WhenJoinExistingMLSConversationUseCase_ThenPropagateFailure() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement().withIsMLSSupported(true).withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful().withJoinExistingMLSConversationNetworkFailure().arrange()

        joinExistingMLSConversationsUseCase().shouldFail {
            assertIs<NetworkFailure>(it)
        }
        coVerify {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }.wasInvoked(twice)
    }

    @Test
    fun givenOtherFailure_WhenJoinExistingMLSConversationUseCase_ThenReturnUnit() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement().withIsMLSSupported(true).withHasRegisteredMLSClient(true)
            .withGetConversationsByGroupStateSuccessful().withJoinExistingMLSConversationFailure().arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        coVerify {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }.wasInvoked(twice)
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

        coVerify {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }.wasInvoked(twice)

        coVerify {
            arrangement.mlsConversationRepository.joinGroupByExternalCommit(any(), any(), any())
        }.wasNotInvoked()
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

        coVerify {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }.wasInvoked(exactly = once)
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

        coVerify {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }.wasInvoked(exactly = 3)
    }

    @Test
    fun givenPendingWelcomeConversation_whenInvokingUseCaseWithoutIncludingThem_thenConversationIsNotJoined() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withConversationsInGroupState(PENDING_JOIN, emptyList())
            .withConversationsInGroupState(PENDING_WELCOME_MESSAGE, listOf(Arrangement.MLS_PENDING_WELCOME_CONVERSATION))
            .withJoinExistingMLSConversationSuccessful()
            .arrange()

        joinExistingMLSConversationsUseCase().shouldSucceed()

        coVerify {
            arrangement.conversationRepository.getConversationsByGroupState(eq(PENDING_WELCOME_MESSAGE))
        }.wasNotInvoked()
        coVerify {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
        }.wasNotInvoked()
    }

    @Test
    fun givenPendingWelcomeConversation_whenInvokingUseCaseIncludingThem_thenConversationIsJoined() = runTest {
        val (arrangement, joinExistingMLSConversationsUseCase) = Arrangement()
            .withIsMLSSupported(true)
            .withHasRegisteredMLSClient(true)
            .withConversationsInGroupState(PENDING_JOIN, listOf(Arrangement.MLS_CONVERSATION1))
            .withConversationsInGroupState(PENDING_WELCOME_MESSAGE, listOf(Arrangement.MLS_PENDING_WELCOME_CONVERSATION))
            .withJoinExistingMLSConversationSuccessful()
            .arrange()

        joinExistingMLSConversationsUseCase(allowJoinByExternalCommit = true, includePendingWelcome = true).shouldSucceed()

        coVerify {
            arrangement.joinExistingMLSConversationUseCase.invoke(
                any(),
                eq(Arrangement.MLS_PENDING_WELCOME_CONVERSATION.id),
                any(),
                eq(true),
            )
        }.wasInvoked(exactly = once)
        coVerify {
            arrangement.joinExistingMLSConversationUseCase.invoke(any(), eq(Arrangement.MLS_CONVERSATION1.id), any(), any())
        }.wasInvoked(exactly = once)
    }

    private class Arrangement(
        private val maxConcurrentJoins: Int = 4,
        private val maxThrottleRetries: Int = 3,
        private val throttleRetryDelayMs: Long = 250L,
    ) : CryptoTransactionProviderArrangement by CryptoTransactionProviderArrangementImpl() {
        val featureSupport = mock(FeatureSupport::class)
        val clientRepository = mock(ClientRepository::class)
        val conversationRepository = mock(ConversationRepository::class)
        val mlsConversationRepository = mock(MLSConversationRepository::class)
        val joinExistingMLSConversationUseCase = mock(JoinExistingMLSConversationUseCase::class)

        suspend fun arrange() = this to JoinExistingMLSConversationsUseCaseImpl(
            featureSupport = featureSupport,
            clientRepository = clientRepository,
            conversationRepository = conversationRepository,
            joinExistingMLSConversationUseCase = joinExistingMLSConversationUseCase,
            transactionProvider = cryptoTransactionProvider,
            maxConcurrentJoins = maxConcurrentJoins,
            maxThrottleRetries = maxThrottleRetries,
            throttleRetryDelayMs = throttleRetryDelayMs,
        ).also {
            withTransactionReturning(Either.Right(Unit))
        }

        @Suppress("MaxLineLength")
        suspend fun withGetConversationsByGroupStateSuccessful(
            conversations: List<Conversation> = listOf(MLS_CONVERSATION1, MLS_CONVERSATION2)
        ) = apply {
            coEvery {
                conversationRepository.getConversationsByGroupState(any())
            }.returns(Either.Right(conversations))
        }

        suspend fun withConversationsInGroupState(
            groupState: Conversation.ProtocolInfo.MLSCapable.GroupState,
            conversations: List<Conversation>
        ) = apply {
            coEvery {
                conversationRepository.getConversationsByGroupState(eq(groupState))
            }.returns(Either.Right(conversations))
        }

        suspend fun withJoinExistingMLSConversationSuccessful() = apply {
            coEvery {
                joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
            }.returns(Either.Right(Unit))
        }

        suspend fun withJoinExistingMLSConversationNetworkFailure() = apply {
            coEvery {
                joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
            }.returns(Either.Left(NetworkFailure.NoNetworkConnection(null)))
        }

        suspend fun withJoinExistingMLSConversationFailure() = apply {
            coEvery {
                joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
            }.returns(Either.Left(CoreFailure.NotSupportedByProteus))
        }

        suspend fun withNoKeyPackagesAvailable() = apply {
            coEvery {
                joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
            }.returns(Either.Left(CoreFailure.MissingKeyPackages(setOf())))
        }

        fun withIsMLSSupported(supported: Boolean) = apply {
            every {
                featureSupport.isMLSSupported
            }.returns(supported)
        }

        suspend fun withHasRegisteredMLSClient(result: Boolean) = apply {
            coEvery {
                clientRepository.hasRegisteredMLSClient()
            }.returns(Either.Right(result))
        }

        suspend fun withJoinExistingMLSConversationReturningInvalidRequestServerMiscommunication() = apply {
            coEvery {
                joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
            }.returns(
                Either.Left(
                    NetworkFailure.ServerMiscommunication(
                        KaliumException.InvalidRequestError(
                            errorResponse = ErrorResponse(400, "Invalid LeafNode signature", "mls-protocol-error")
                        )
                    )
                )
            )
        }

        suspend fun withJoinExistingMLSConversationReturningThrottleServerMiscommunication() = apply {
            coEvery {
                joinExistingMLSConversationUseCase.invoke(any(), any(), any(), any())
            }.returns(
                Either.Left(
                    NetworkFailure.ServerMiscommunication(
                        KaliumException.InvalidRequestError(
                            errorResponse = ErrorResponse(420, "unknown status code", "throttled by ingress")
                        )
                    )
                )
            )
        }

        companion object {
            val GROUP_ID1 = GroupID("group1")
            val GROUP_ID2 = GroupID("group2")

            val MLS_CONVERSATION1 = TestConversation.GROUP(
                Conversation.ProtocolInfo.MLS(
                    GROUP_ID1,
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_JOIN,
                    epoch = 1UL,
                    keyingMaterialLastUpdate = DateTimeUtil.currentInstant(),
                    cipherSuite = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
                )
            ).copy(id = ConversationId("id1", "domain"))

            val MLS_CONVERSATION2 = TestConversation.GROUP(
                Conversation.ProtocolInfo.MLS(
                    GROUP_ID2,
                    Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_JOIN,
                    epoch = 1UL,
                    keyingMaterialLastUpdate = DateTimeUtil.currentInstant(),
                    cipherSuite = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
                )
            ).copy(id = ConversationId("id2", "domain"))

            val MLS_PENDING_WELCOME_CONVERSATION = TestConversation.GROUP(
                Conversation.ProtocolInfo.MLS(
                    GroupID("group-pending-welcome"),
                    PENDING_WELCOME_MESSAGE,
                    epoch = 0UL,
                    keyingMaterialLastUpdate = DateTimeUtil.currentInstant(),
                    cipherSuite = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
                )
            ).copy(id = ConversationId("id-pending-welcome", "domain"))
        }
    }
}
