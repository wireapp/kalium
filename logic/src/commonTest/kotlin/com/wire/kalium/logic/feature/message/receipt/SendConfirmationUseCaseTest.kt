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

package com.wire.kalium.logic.feature.message.receipt

import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.data.properties.UserPropertyRepository
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.message.MessageOperationResult
import com.wire.kalium.logic.featureFlags.FeatureSupport
import com.wire.kalium.logic.framework.TestClient
import com.wire.kalium.logic.framework.TestMessage
import com.wire.kalium.logic.framework.TestTeam
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.sync.SyncStateObserver
import com.wire.kalium.logic.util.shouldSucceed
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.messaging.sending.MessageTarget
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.matcher.matches
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifyNoMoreCalls
import dev.mokkery.verifySuspend
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

class SendConfirmationUseCaseTest {

    @Test
    fun givenAConversationId_whenReadConfirmationsEnabled_thenShouldSendConfirmation() = runTest {
        val (arrangement, sendConfirmation) = Arrangement()
            .withCurrentClientIdProvider()
            .withGetConversationByIdSuccessful()
            .withToggleReadReceiptsStatus(true)
            .withPendingMessagesResponse()
            .withSendMessageSuccess()
            .arrange()

        val after = Instant.DISTANT_PAST
        val until = after + 10.seconds

        val result = sendConfirmation(MockConversation.ID, after, until)

        result.toEither().shouldSucceed()
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageSender.sendMessage(any(), any())
        }
    }

    @Test
    fun givenMLSOneOnOneConversation_whenSendingReadConfirmation_thenShouldSendConfirmation() = runTest {
        val (arrangement, sendConfirmation) = Arrangement()
            .withCurrentClientIdProvider()
            .withGetConversationByIdSuccessful(MockConversation.MLS_CONVERSATION)
            .withToggleReadReceiptsStatus(true)
            .withPendingMessagesResponse()
            .withSendMessageSuccess()
            .arrange()

        val after = Instant.DISTANT_PAST
        val until = after + 10.seconds

        val result = sendConfirmation(MockConversation.ID, after, until)

        result.toEither().shouldSucceed()
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageSender.sendMessage(any(), any())
        }
    }

    @Test
    fun givenMLSGroupConversationAndTargetedMLSMessagesEnabled_whenSendingReadConfirmation_thenShouldSendConfirmationToOriginalSender() =
        runTest {
            val mlsGroupConversation = MockConversation.MLS_CONVERSATION.copy(
                type = Conversation.Type.Group.Regular,
                receiptMode = Conversation.ReceiptMode.ENABLED
            )
            val (arrangement, sendConfirmation) = Arrangement()
                .withTargetedAndTransientMessagesSupported(true)
                .withCurrentClientIdProvider()
                .withGetConversationByIdSuccessful(mlsGroupConversation)
                .withPendingMessagesResponse()
                .withSendMessageSuccess()
                .arrange()

            val after = Instant.DISTANT_PAST
            val until = after + 10.seconds

            val result = sendConfirmation(MockConversation.ID, after, until)

            result.toEither().shouldSucceed()
            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.messageSender.sendMessage(any(), MessageTarget.Users(TestUser.OTHER_USER_ID))
            }
        }

    @Test
    fun givenMLSGroupConversationAndReceiptModeDisabled_whenSendingReadConfirmation_thenShouldNotSendConfirmation() = runTest {
        val mlsGroupConversation = MockConversation.MLS_CONVERSATION.copy(
            type = Conversation.Type.Group.Regular,
            receiptMode = Conversation.ReceiptMode.DISABLED
        )
        val (arrangement, sendConfirmation) = Arrangement()
            .withTargetedAndTransientMessagesSupported(true)
            .withGetConversationByIdSuccessful(mlsGroupConversation)
            .arrange()

        val after = Instant.DISTANT_PAST
        val until = after + 10.seconds

        val result = sendConfirmation(MockConversation.ID, after, until)

        result.toEither().shouldSucceed()
        verifySuspend(VerifyMode.not) {
            arrangement.messageSender.sendMessage(any(), any())
        }
    }

    @Test
    fun givenMLSGroupConversationAndTargetedMLSMessagesDisabled_whenSendingReadConfirmation_thenShouldNotSendConfirmation() = runTest {
        val mlsGroupConversation = MockConversation.MLS_CONVERSATION.copy(
            type = Conversation.Type.Group.Regular,
            receiptMode = Conversation.ReceiptMode.ENABLED
        )
        val (arrangement, sendConfirmation) = Arrangement()
            .withTargetedAndTransientMessagesSupported(false)
            .withGetConversationByIdSuccessful(mlsGroupConversation)
            .arrange()

        val after = Instant.DISTANT_PAST
        val until = after + 10.seconds

        val result = sendConfirmation(MockConversation.ID, after, until)

        result.toEither().shouldSucceed()
        verifySuspend(VerifyMode.not) {
            arrangement.messageRepository.getPendingConfirmationMessagesByConversationAfterDate(
                any(),
                after,
                until,
                any()
            )
        }
        verifySuspend(VerifyMode.not) {
            arrangement.messageSender.sendMessage(any(), any())
        }
    }

    @Test
    fun givenMixedConversation_whenSendingReadConfirmation_thenShouldSendConfirmationUsingProteus() = runTest {
        val (arrangement, sendConfirmation) = Arrangement()
            .withCurrentClientIdProvider()
            .withGetConversationByIdSuccessful(MockConversation.MIXED_CONVERSATION)
            .withToggleReadReceiptsStatus(true)
            .withPendingMessagesResponse()
            .withSendMessageSuccess()
            .arrange()

        val after = Instant.DISTANT_PAST
        val until = after + 10.seconds

        val result = sendConfirmation(MockConversation.ID, after, until)

        result.toEither().shouldSucceed()
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageSender.sendMessage(any(), any())
        }
    }

    @Test
    fun givenAConversationId_whenSendingReadConfirmation_thenShouldSendConfirmationOnlyToOriginalSender() = runTest {
        val (arrangement, sendConfirmation) = Arrangement()
            .withCurrentClientIdProvider()
            .withGetConversationByIdSuccessful()
            .withToggleReadReceiptsStatus(true)
            .withPendingMessagesResponse(mapOf(TestUser.OTHER_USER_ID to listOf("message-1", "message-2")))
            .withSendMessageSuccess()
            .arrange()

        val after = Instant.DISTANT_PAST
        val until = after + 10.seconds

        val result = sendConfirmation(MockConversation.ID, after, until)

        result.toEither().shouldSucceed()
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageSender.sendMessage(
                matches { (it.content as? MessageContent.Receipt)?.messageIds == listOf("message-1", "message-2") },
                MessageTarget.Users(TestUser.OTHER_USER_ID)
            )
        }
    }

    @Test
    fun givenMessagesFromMultipleSenders_whenSendingReadConfirmation_thenShouldSendOneConfirmationPerSender() = runTest {
        val (arrangement, sendConfirmation) = Arrangement()
            .withCurrentClientIdProvider()
            .withTargetedAndTransientMessagesSupported(true)
            .withGetConversationByIdSuccessful(
                MockConversation.group(teamId = TestTeam.TEAM_ID).copy(receiptMode = Conversation.ReceiptMode.ENABLED))
            .withPendingMessagesResponse(
                mapOf(
                    TestUser.OTHER_USER_ID to listOf("message-1", "message-3"),
                    TestUser.OTHER_USER_ID_2 to listOf("message-2")
                )
            )
            .withSendMessageSuccess()
            .arrange()

        val after = Instant.DISTANT_PAST
        val until = after + 10.seconds

        val result = sendConfirmation(MockConversation.ID, after, until)

        result.toEither().shouldSucceed()
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageSender.sendMessage(
                matches { (it.content as? MessageContent.Receipt)?.messageIds == listOf("message-1", "message-3") },
                MessageTarget.Users(TestUser.OTHER_USER_ID)
            )
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageSender.sendMessage(
                matches { (it.content as? MessageContent.Receipt)?.messageIds == listOf("message-2") },
                MessageTarget.Users(TestUser.OTHER_USER_ID_2)
            )
        }
        verifyNoMoreCalls(arrangement.messageSender)
    }

    @Test
    fun givenSendingToOneSenderFails_whenSendingReadConfirmation_thenShouldStillSendToOtherSendersAndReturnFailure() = runTest {
        val (arrangement, sendConfirmation) = Arrangement()
            .withCurrentClientIdProvider()
            .withTargetedAndTransientMessagesSupported(true)
            .withGetConversationByIdSuccessful(
                MockConversation.group(teamId = TestTeam.TEAM_ID).copy(receiptMode = Conversation.ReceiptMode.ENABLED)
            )
            .withPendingMessagesResponse(
                mapOf(
                    TestUser.OTHER_USER_ID to listOf("message-1"),
                    TestUser.OTHER_USER_ID_2 to listOf("message-2")
                )
            )
            .withSendMessageSuccess()
            .withSendMessageFailureFor(TestUser.OTHER_USER_ID)
            .arrange()

        val after = Instant.DISTANT_PAST
        val until = after + 10.seconds

        val result = sendConfirmation(MockConversation.ID, after, until)

        assertIs<MessageOperationResult.Failure>(result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageSender.sendMessage(any(), MessageTarget.Users(TestUser.OTHER_USER_ID_2))
        }
    }

    @Test
    fun givenAConversationId_whenReadConfirmationsDisabled_thenShouldNOTSendConfirmation() = runTest {
        val (arrangement, sendConfirmation) = Arrangement()
            .withCurrentClientIdProvider()
            .withGetConversationByIdSuccessful()
            .withToggleReadReceiptsStatus(false)
            .withPendingMessagesResponse()
            .withSendMessageSuccess()
            .arrange()

        val after = Instant.DISTANT_PAST
        val until = after + 10.seconds

        val result = sendConfirmation(MockConversation.ID, after, until)

        result.toEither().shouldSucceed()
        verifySuspend(VerifyMode.not) {
            arrangement.messageSender.sendMessage(any(), any())
        }

        verifySuspend(VerifyMode.not) {
            arrangement.messageRepository.getPendingConfirmationMessagesByConversationAfterDate(
                any(),
                after,
                until,
                any()
            )
        }
    }

    private class Arrangement {
        private val currentClientIdProvider = mock<CurrentClientIdProvider>(mode = MockMode.autoUnit)
        private val syncManager = mock<SyncStateObserver>(mode = MockMode.autoUnit)
        val messageSender = mock<MessageSender>(mode = MockMode.autoUnit)
        private val conversationRepository = mock<ConversationRepository>(mode = MockMode.autoUnit)
        val messageRepository = mock<MessageRepository>(mode = MockMode.autoUnit)
        private val userPropertyRepository = mock<UserPropertyRepository>(mode = MockMode.autoUnit)
        private var featureSupport = mock<FeatureSupport>(mode = MockMode.autoUnit)

        fun withTargetedAndTransientMessagesSupported(supported: Boolean) = apply {
            everySuspend {
                featureSupport.isTargetedAndTransientMessagesSupported
            } returns supported
        }

        suspend fun withCurrentClientIdProvider() = apply {
            everySuspend {
                currentClientIdProvider.invoke()
            } returns Either.Right(TestClient.CLIENT_ID)
        }

        suspend fun withSendMessageSuccess() = apply {
            everySuspend {
                messageSender.sendMessage(any(), any())
            } returns Either.Right(Unit)
        }

        suspend fun withGetConversationByIdSuccessful(
            conversation: Conversation = MockConversation.CONVERSATION
        ) = apply {
            everySuspend {
                conversationRepository.getConversationById(any())
            } returns Either.Right(conversation)
        }

        suspend fun withToggleReadReceiptsStatus(enabled: Boolean = false) = apply {
            everySuspend {
                userPropertyRepository.getReadReceiptsStatus()
            } returns enabled
        }

        suspend fun withPendingMessagesResponse(
            messageIdsBySender: Map<UserId, List<String>> = mapOf(TestUser.OTHER_USER_ID to listOf(TestMessage.TEXT_MESSAGE.id))
        ) = apply {
            everySuspend {
                messageRepository.getPendingConfirmationMessagesByConversationAfterDate(any(), any(), any(), any())
            } returns Either.Right(messageIdsBySender)
        }

        suspend fun withSendMessageFailureFor(userId: UserId) = apply {
            everySuspend {
                messageSender.sendMessage(any(), MessageTarget.Users(userId))
            } returns Either.Left(NetworkFailure.NoNetworkConnection(null))
        }

        fun arrange() = this to SendConfirmationUseCase(
            currentClientIdProvider,
            syncManager,
            messageSender,
            TestUser.SELF.id,
            conversationRepository,
            messageRepository,
            userPropertyRepository,
            featureSupport
        )
    }

}
