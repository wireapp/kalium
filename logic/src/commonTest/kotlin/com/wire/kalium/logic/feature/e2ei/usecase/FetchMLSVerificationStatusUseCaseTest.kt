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
package com.wire.kalium.logic.feature.e2ei.usecase

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.cryptography.CryptoCertificateStatus
import com.wire.kalium.cryptography.E2EIConversationState
import com.wire.kalium.cryptography.MLSClient
import com.wire.kalium.cryptography.WireIdentity
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.client.MLSClientProvider
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.conversation.mls.EpochChangesData
import com.wire.kalium.logic.data.conversation.mls.NameAndHandle
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.e2ei.getMockedIdentity
import com.wire.kalium.logic.framework.TestTeam
import com.wire.kalium.logic.framework.TestUser
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class FetchMLSVerificationStatusUseCaseTest {

    @Test
    fun givenNotVerifiedConversation_whenNotVerifiedStatusComes_thenNothingChanged() =
        testNotVerifiedStatusChangesNothing(MockConversation.MLS_CONVERSATION)

    @Test
    fun givenVerifiedConversation_whenNotVerifiedStatusComes_thenStatusSetToDegradedAndSystemMessageAdded() = runTest {
        val conversationDetails = MockConversation.group(teamId = TestTeam.TEAM_ID).copy(
            mlsVerificationStatus = Conversation.VerificationStatus.VERIFIED
        )
        val (arrangement, handler) = arrange {
            withGetMLSClientSuccess()
            withIsGroupVerified(E2EIConversationState.NOT_VERIFIED)
            withConversationByMLSGroupId(Either.Right(conversationDetails))
        }

        handler(MockConversation.GROUP_ID)
        advanceUntilIdle()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationRepository.updateMlsVerificationStatus(
                verificationStatus = Conversation.VerificationStatus.DEGRADED,
                conversationID = conversationDetails.id
            )
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.persistMessageUseCase.invoke(any<Message.System>())
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationRepository.setDegradedConversationNotifiedFlag(any(), false)
        }
    }

    @Test
    fun givenDegradedConversation_whenNotVerifiedStatusComes_thenNothingChanged() = testNotVerifiedStatusChangesNothing(
        MockConversation.group(teamId = TestTeam.TEAM_ID).copy(mlsVerificationStatus = Conversation.VerificationStatus.DEGRADED)
    )

    private fun testNotVerifiedStatusChangesNothing(conversation: Conversation) = runTest {
        val (arrangement, handler) = arrange {
            withGetMLSClientSuccess()
            withIsGroupVerified(E2EIConversationState.NOT_VERIFIED)
            withConversationByMLSGroupId(Either.Right(conversation))
        }

        handler(MockConversation.GROUP_ID)
        advanceUntilIdle()

        verifySuspend(VerifyMode.not) {
            arrangement.conversationRepository.updateMlsVerificationStatus(any(), any())
        }

        verifySuspend(VerifyMode.not) {
            arrangement.persistMessageUseCase.invoke(any())
        }

        verifySuspend(VerifyMode.not) {
            arrangement.conversationRepository.setDegradedConversationNotifiedFlag(any(), any())
        }
    }

    @Test
    fun givenDegradedConversation_whenVerifiedStatusComes_thenStatusUpdated() = runTest {
        val (arrangement, handler) = arrangeVerifiedGroupWithTwoMembers(
            storedStatus = Conversation.VerificationStatus.DEGRADED,
            user1CertificateStatus = CryptoCertificateStatus.VALID
        )

        handler(MockConversation.GROUP_ID)
        advanceUntilIdle()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationRepository.updateMlsVerificationStatus(
                Conversation.VerificationStatus.VERIFIED,
                MockConversation.CONVERSATION.id
            )
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.persistMessageUseCase.invoke(any<Message.System>())
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationRepository.setDegradedConversationNotifiedFlag(any(), true)
        }
    }

    @Test
    fun givenVerifiedConversation_whenVerifiedStatusComesAndUserNamesDivergeFromCC_thenStatusUpdatedToDegraded() = runTest {
        val (arrangement, handler) = arrangeVerifiedGroupWithTwoMembers(
            storedStatus = Conversation.VerificationStatus.VERIFIED,
            user1CertificateStatus = CryptoCertificateStatus.REVOKED
        )

        handler(MockConversation.GROUP_ID)
        advanceUntilIdle()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationRepository.updateMlsVerificationStatus(
                Conversation.VerificationStatus.DEGRADED,
                MockConversation.CONVERSATION.id
            )
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.persistMessageUseCase.invoke(any<Message.System>())
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationRepository.setDegradedConversationNotifiedFlag(any(), false)
        }
    }

    private suspend fun arrangeVerifiedGroupWithTwoMembers(
        storedStatus: Conversation.VerificationStatus,
        user1CertificateStatus: CryptoCertificateStatus
    ) = arrange {
        val user1 = QualifiedID("user1", "domain1") to NameAndHandle("name1", "device1")
        val user2 = QualifiedID("user2", "domain2") to NameAndHandle("name2", "device2")

        withGetMLSClientSuccess()
        withIsGroupVerified(E2EIConversationState.VERIFIED)
        withSelectGroupStatusMembersNamesAndHandles(
            Either.Right(
                EpochChangesData(
                    conversationId = MockConversation.CONVERSATION.id,
                    members = mapOf(user1, user2),
                    mlsVerificationStatus = storedStatus
                )
            )
        )
        withGetMembersIdentities(
            mapOf(
                user1.first to listOf(getMockedIdentity(user1.first, user1.second, user1CertificateStatus)),
                user2.first to listOf(getMockedIdentity(user2.first, user2.second))
            )
        )
    }

    private suspend fun arrange(block: suspend Arrangement.() -> Unit) = Arrangement(block).arrange()

    private class Arrangement(
        private val block: suspend Arrangement.() -> Unit
    ) {

        val mlsClientProvider: MLSClientProvider = mock()
        val mlsClient: MLSClient = mock()
        val mlsConversationRepository: MLSConversationRepository = mock()
        val conversationRepository: ConversationRepository = mock()
        val persistMessageUseCase: PersistMessageUseCase = mock()
        val userRepository: UserRepository = mock()

        suspend fun withGetMLSClientSuccess() {
            everySuspend { mlsClientProvider.getMLSClient(any()) } returns Either.Right(mlsClient)
        }

        suspend fun withIsGroupVerified(result: E2EIConversationState) {
            everySuspend {
                mlsClient.getGroupState(any())
            } returns result
        }

        suspend fun withGetMembersIdentities(result: Map<UserId, List<WireIdentity>>) {
            everySuspend {
                mlsConversationRepository.getMembersIdentities(mlsClient, any(), any())
            } returns Either.Right(result)
        }

        suspend fun withUpdateVerificationStatus(result: Either<CoreFailure, Unit>) {
            everySuspend { conversationRepository.updateMlsVerificationStatus(any(), any()) } returns result
        }

        suspend fun withConversationByMLSGroupId(result: Either<CoreFailure, Conversation>) {
            everySuspend { conversationRepository.getConversationByMLSGroupId(any()) } returns result
        }

        suspend fun withPersistingMessage(result: Either<CoreFailure, Unit>) {
            everySuspend { persistMessageUseCase.invoke(any()) } returns result
        }

        suspend fun withSetDegradedConversationNotifiedFlag(result: Either<CoreFailure, Unit>) {
            everySuspend { conversationRepository.setDegradedConversationNotifiedFlag(any(), any()) } returns result
        }

        suspend fun withSelectGroupStatusMembersNamesAndHandles(result: Either<StorageFailure, EpochChangesData>) {
            everySuspend { conversationRepository.getGroupStatusMembersNamesAndHandles(any()) } returns result
        }

        suspend inline fun arrange() = let {
            withUpdateVerificationStatus(Either.Right(Unit))
            withPersistingMessage(Either.Right(Unit))
            withSetDegradedConversationNotifiedFlag(Either.Right(Unit))
            block()
            this to FetchMLSVerificationStatusUseCaseImpl(
                mlsClientProvider = mlsClientProvider,
                mlsConversationRepository = mlsConversationRepository,
                conversationRepository = conversationRepository,
                persistMessage = persistMessageUseCase,
                selfUserId = TestUser.USER_ID,
                kaliumLogger = kaliumLogger,
                userRepository = userRepository
            )
        }
    }
}
