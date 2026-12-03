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
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.Conversation.ProtocolInfo.MLSCapable.GroupState
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.GroupID
import com.wire.kalium.logic.framework.TestConversation
import com.wire.kalium.logic.test_util.TestNetworkException
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementMokkeryImpl
import com.wire.kalium.logic.util.shouldSucceed
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class RecoverPendingMLSGroupJoinsUseCaseTest {

    @Test
    fun givenPendingConversationsAreJoined_whenInvoked_thenEachJoinsInItsOwnTransactionAndAllAreRecovered() = runTest {
        val first = conversation(TestConversation.id(1), GroupState.PENDING_WELCOME_MESSAGE)
        val second = conversation(TestConversation.id(2), GroupState.PENDING_JOIN)
        val (arrangement, useCase) = Arrangement()
            .withPendingConversations(welcome = listOf(first), join = listOf(second))
            .withJoinResult(Either.Right(Unit))
            .withConversationAfterJoin(GroupState.ESTABLISHED)
            .arrange()

        useCase().shouldSucceed { assertEquals(true, it) }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.joinExistingMLSConversation(any(), first.id, any(), true)
            arrangement.joinExistingMLSConversation(any(), second.id, any(), true)
        }
        verifySuspend(VerifyMode.exactly(2)) { arrangement.cryptoTransactionProvider.transaction<Any>(any(), any()) }
    }

    @Test
    fun givenJoinFails_whenInvoked_thenNotAllAreRecovered() = runTest {
        val (_, useCase) = Arrangement()
            .withPendingConversations(welcome = listOf(conversation(TestConversation.id(1), GroupState.PENDING_WELCOME_MESSAGE)))
            .withJoinResult(Either.Left(NetworkFailure.NoNetworkConnection(null)))
            .arrange()

        useCase().shouldSucceed { assertEquals(false, it) }
    }

    @Test
    fun givenJoinSucceedsButGroupIsStillPending_whenInvoked_thenNotAllAreRecovered() = runTest {
        val (_, useCase) = Arrangement()
            .withPendingConversations(welcome = listOf(conversation(TestConversation.id(1), GroupState.PENDING_WELCOME_MESSAGE)))
            .withJoinResult(Either.Right(Unit))
            .withConversationAfterJoin(GroupState.PENDING_WELCOME_MESSAGE)
            .arrange()

        useCase().shouldSucceed { assertEquals(false, it) }
    }

    @Test
    fun givenCryptoHasGroupOrBackendDeniesAccess_whenInvoked_thenBothAreRecoveredWithoutExternalCommitForTheFirst() = runTest {
        val groupInCrypto = conversation(TestConversation.id(1), GroupState.PENDING_WELCOME_MESSAGE, epoch = 7UL)
        val accessDenied = conversation(TestConversation.id(2), GroupState.PENDING_WELCOME_MESSAGE)
        val (arrangement, useCase) = Arrangement()
            .withPendingConversations(welcome = listOf(groupInCrypto, accessDenied))
            .withJoinResult(Either.Left(NetworkFailure.ServerMiscommunication(TestNetworkException.accessDenied)))
            .withCryptoGroupAtEpoch(groupInCrypto, epoch = 7UL)
            .arrange()

        useCase().shouldSucceed { assertEquals(true, it) }

        verifySuspend(VerifyMode.not) { arrangement.joinExistingMLSConversation(any(), groupInCrypto.id, any(), any()) }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationRepository.updateMLSGroupIdAndState(
                groupInCrypto.id,
                groupInCrypto.groupId,
                7UL,
                GroupState.ESTABLISHED
            )
        }
    }

    @Test
    fun givenCryptoGroupIsBehindTheRecordedEpoch_whenInvoked_thenItIsJoinedInsteadOfMarkedEstablished() = runTest {
        val staleGroup = conversation(TestConversation.id(1), GroupState.PENDING_WELCOME_MESSAGE, epoch = 7UL)
        val (arrangement, useCase) = Arrangement()
            .withPendingConversations(welcome = listOf(staleGroup))
            .withJoinResult(Either.Right(Unit))
            .withConversationAfterJoin(GroupState.ESTABLISHED)
            .withCryptoGroupAtEpoch(staleGroup, epoch = 3UL)
            .arrange()

        useCase().shouldSucceed { assertEquals(true, it) }

        verifySuspend(VerifyMode.exactly(1)) { arrangement.joinExistingMLSConversation(any(), staleGroup.id, any(), true) }
        verifySuspend(VerifyMode.not) { arrangement.conversationRepository.updateMLSGroupIdAndState(any(), any(), any(), any()) }
    }

    private fun conversation(id: ConversationId, groupState: GroupState, epoch: ULong = 0UL) =
        TestConversation.GROUP(
            TestConversation.MLS_PROTOCOL_INFO.copy(groupId = GroupID("group-${id.value}"), groupState = groupState, epoch = epoch)
        ).copy(id = id)

    private val Conversation.groupId get() = (protocol as Conversation.ProtocolInfo.MLSCapable).groupId

    private class Arrangement : CryptoTransactionProviderArrangement by CryptoTransactionProviderArrangementMokkeryImpl() {
        val joinExistingMLSConversation = mock<JoinExistingMLSConversationUseCase>()
        val conversationRepository = mock<ConversationRepository>()
        val mlsConversationRepository = mock<MLSConversationRepository>()

        init {
            runBlocking {
                everySuspend { mlsConversationRepository.hasEstablishedMLSGroup(any(), any()) } returns Either.Right(false)
            }
        }

        suspend fun withPendingConversations(
            welcome: List<Conversation> = emptyList(),
            join: List<Conversation> = emptyList()
        ) = apply {
            everySuspend { conversationRepository.getConversationsByGroupState(GroupState.PENDING_WELCOME_MESSAGE) } returns
                Either.Right(welcome)
            everySuspend { conversationRepository.getConversationsByGroupState(GroupState.PENDING_JOIN) } returns
                Either.Right(join)
        }

        suspend fun withJoinResult(result: Either<CoreFailure, Unit>) = apply {
            everySuspend { joinExistingMLSConversation(any(), any(), any(), any()) } returns result
        }

        suspend fun withConversationAfterJoin(groupState: GroupState) = apply {
            everySuspend { conversationRepository.getConversationById(any()) } returns
                Either.Right(TestConversation.GROUP(TestConversation.MLS_PROTOCOL_INFO.copy(groupState = groupState)))
        }

        suspend fun withCryptoGroupAtEpoch(conversation: Conversation, epoch: ULong) = apply {
            val groupId = (conversation.protocol as Conversation.ProtocolInfo.MLSCapable).groupId
            everySuspend { mlsConversationRepository.hasEstablishedMLSGroup(any(), groupId) } returns Either.Right(true)
            everySuspend { mlsConversationRepository.getLocalGroupEpoch(any(), any()) } returns Either.Right(epoch)
            everySuspend { conversationRepository.updateMLSGroupIdAndState(conversation.id, any(), any(), any()) } returns
                Either.Right(Unit)
        }

        suspend fun arrange(): Pair<Arrangement, RecoverPendingMLSGroupJoinsUseCase> {
            withTransactionReturning(Either.Right(Unit))
            return this to RecoverPendingMLSGroupJoinsUseCaseImpl(
                transactionProvider = cryptoTransactionProvider,
                joinExistingMLSConversation = joinExistingMLSConversation,
                conversationRepository = conversationRepository,
                mlsConversationRepository = mlsConversationRepository,
            )
        }
    }
}
