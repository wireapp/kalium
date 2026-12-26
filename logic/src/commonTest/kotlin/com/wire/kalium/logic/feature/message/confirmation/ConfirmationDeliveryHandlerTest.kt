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
package com.wire.kalium.logic.feature.message.confirmation

import co.touchlab.stately.collections.ConcurrentMutableMap
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.right
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.feature.message.MessageOperationResult
import com.wire.kalium.logic.framework.TestMessage
import com.wire.kalium.logic.sync.SyncStateObserver
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

class ConfirmationDeliveryHandlerTest {

    @Test
    fun givenANewMessage_whenEnqueuing_thenShouldBeAddedSuccessfullyToTheConversationKey() = runTest {
        val (arrangement, sut) = Arrangement()
            .arrange()

        sut.enqueueConfirmationDelivery(MockConversation.ID, TestMessage.TEST_MESSAGE_ID)

        assertTrue(arrangement.pendingConfirmationMessages.containsKey(MockConversation.ID))
        assertTrue(arrangement.pendingConfirmationMessages.values.flatten().contains(TestMessage.TEST_MESSAGE_ID))
    }

    @Test
    fun givenANewMessage_whenEnqueuingDuplicated_thenShouldNotBeAddedToTheConversationKey() = runTest {
        val (arrangement, sut) = Arrangement()
            .arrange()

        sut.enqueueConfirmationDelivery(MockConversation.ID, TestMessage.TEST_MESSAGE_ID)
        sut.enqueueConfirmationDelivery(MockConversation.ID, TestMessage.TEST_MESSAGE_ID)

        assertTrue(arrangement.pendingConfirmationMessages.containsKey(MockConversation.ID))
        assertEquals(1, arrangement.pendingConfirmationMessages.values.flatten().filter { it == TestMessage.TEST_MESSAGE_ID }.size)
    }

    @Test
    fun givenMessagesEnqueued_whenCollectingThem_thenShouldSendOnlyForOneToOneConversations() = runTest {
        val (arrangement, sut) = Arrangement()
            .withConversationResult(MockConversation.CONVERSATION.right())
            .withSendDeliverSignalResult()
            .arrange()

        val job = launch { sut.sendPendingConfirmations() }
        advanceUntilIdle()

        sut.enqueueConfirmationDelivery(MockConversation.ID, TestMessage.TEST_MESSAGE_ID)
        advanceUntilIdle()
        job.cancel()

        verifySuspend(VerifyMode.atLeast(1)) { arrangement.conversationRepository.getConversationById(any()) }
        verifySuspend(VerifyMode.atLeast(1)) { arrangement.sendDeliverSignal(any(), any()) }
        assertTrue(arrangement.pendingConfirmationMessages.isEmpty())
    }

    @Test
    fun givenMLSOneOnOneConversation_whenCollectingDeliveryConfirmations_thenShouldSendAndClearQueue() = runTest {
        val (arrangement, sut) = Arrangement()
            .withConversationResult(MockConversation.MLS_CONVERSATION.right())
            .withSendDeliverSignalResult()
            .arrange()

        val job = launch { sut.sendPendingConfirmations() }
        advanceUntilIdle()

        sut.enqueueConfirmationDelivery(MockConversation.ID, TestMessage.TEST_MESSAGE_ID)
        advanceUntilIdle()
        job.cancel()

        verifySuspend(VerifyMode.exactly(1)) { arrangement.sendDeliverSignal(any(), any()) }
        assertTrue(arrangement.pendingConfirmationMessages.isEmpty())
    }

    @Test
    fun givenMixedConversation_whenCollectingDeliveryConfirmations_thenShouldSendUsingProteus() = runTest {
        val (arrangement, sut) = Arrangement()
            .withConversationResult(MockConversation.MIXED_CONVERSATION.right())
            .withSendDeliverSignalResult()
            .arrange()

        val job = launch { sut.sendPendingConfirmations() }
        advanceUntilIdle()

        sut.enqueueConfirmationDelivery(MockConversation.ID, TestMessage.TEST_MESSAGE_ID)
        advanceUntilIdle()
        job.cancel()

        verifySuspend(VerifyMode.exactly(1)) { arrangement.sendDeliverSignal(any(), any()) }
        assertTrue(arrangement.pendingConfirmationMessages.isEmpty())
    }

    @Test
    fun givenMessagesEnqueued_whenCollectingThemAndNoSession_thenShouldStopCollecting() = runTest {
        val (arrangement, sut) = Arrangement()
            .withConversationResult(MockConversation.CONVERSATION.right())
            .withSendDeliverSignalResult()
            .arrange()

        val job = launch { sut.sendPendingConfirmations() }
        advanceUntilIdle()

        job.cancel()

        sut.enqueueConfirmationDelivery(MockConversation.ID, TestMessage.TEST_MESSAGE_ID)
        advanceUntilIdle()

        verifySuspend(VerifyMode.not) { arrangement.conversationRepository.getConversationById(any()) }
        verifySuspend(VerifyMode.not) { arrangement.sendDeliverSignal(any(), any()) }
    }

    @Test
    fun givenMessagesEnqueued_whenSendingConfirmationsAndError_thenMessagesShouldPersist() = runTest {
        val (arrangement, sut) = Arrangement()
            .withConversationResult(MockConversation.CONVERSATION.right())
            .withSendDeliverSignalResult(
                MessageOperationResult.Failure(
                    CoreFailure.Unknown(
                        RuntimeException("Something went wrong")
                    )
                )
            )
            .arrange()

        val job = launch { sut.sendPendingConfirmations() }
        advanceUntilIdle()

        sut.enqueueConfirmationDelivery(MockConversation.ID, TestMessage.TEST_MESSAGE_ID)
        advanceUntilIdle()

        job.cancel()

        verifySuspend(VerifyMode.atLeast(1)) { arrangement.conversationRepository.getConversationById(any()) }
        verifySuspend(VerifyMode.atLeast(1)) { arrangement.sendDeliverSignal(any(), any()) }
        assertTrue(arrangement.pendingConfirmationMessages.isNotEmpty())
    }

    @Test
    fun givenABigLoadOfMessagesEnqueued_whenSendingConfirmations_thenShouldAddAndRemoveSecurely() = runTest {
        val (arrangement, sut) = Arrangement()
            .withConversationResult(MockConversation.CONVERSATION.right())
            .withSendDeliverSignalResult()
            .arrange()

        val job = launch { sut.sendPendingConfirmations() }
        advanceUntilIdle()

        val messagesCount = 500
        launch {
            repeat(messagesCount) { sut.enqueueConfirmationDelivery(MockConversation.ID, Uuid.random().toString()) }
            delay(2000)
        }
        advanceTimeBy(1000L)
        launch {
            repeat(messagesCount) { sut.enqueueConfirmationDelivery(MockConversation.ID, Uuid.random().toString()) }
            delay(2000)
        }
        advanceTimeBy(2000L)
        job.cancel()

        verifySuspend(VerifyMode.atLeast(1)) { arrangement.conversationRepository.getConversationById(any()) }
        verifySuspend(VerifyMode.exactly(1)) { arrangement.sendDeliverSignal(any(), any()) }
        assertTrue(arrangement.pendingConfirmationMessages.isEmpty())
    }


    @Test
    fun givenMultipleEnqueues_whenSendingConfirmations_thenShouldOnlySendOnce() = runTest {
        val (arrangement, sut) = Arrangement()
            .withConversationResult(MockConversation.CONVERSATION.right())
            .withSendDeliverSignalResult()
            .arrange()

        val job = launch { sut.sendPendingConfirmations() }
        advanceUntilIdle()

        repeat(100) {
            sut.enqueueConfirmationDelivery(MockConversation.ID, Uuid.random().toString())
        }
        advanceUntilIdle()
        job.cancel()

        verifySuspend(VerifyMode.atLeast(1)) { arrangement.conversationRepository.getConversationById(any()) }
        verifySuspend(VerifyMode.exactly(1)) { arrangement.sendDeliverSignal(any(), any()) }
        assertTrue(arrangement.pendingConfirmationMessages.isEmpty())
    }

    @Test
    fun givenSyncIsOngoing_whenItTakesLongTimeToExecute_thenShouldReturnAnyway() = runTest {
        val (arrangement, handler) = Arrangement()
            .withConversationResult(MockConversation.CONVERSATION.right())
            .withSendDeliverSignalResult()
            .arrange()

        everySuspend { arrangement.syncManager.waitUntilLive() } calls {
            delay(10.seconds)
        }

        val sendJob = launch(Dispatchers.Default) {
            handler.sendPendingConfirmations()
        }
        advanceTimeBy(1.seconds)

        val enqueueJob = launch {
            handler.enqueueConfirmationDelivery(
                MockConversation.ID,
                TestMessage.TEST_MESSAGE_ID
            )
        }
        advanceTimeBy(1.seconds)

        assertTrue(enqueueJob.isCompleted)
        sendJob.cancel()
    }

    @Test
    fun givenMessagesSent_whenCleared_thenShouldRemoveMessagesFromPendingConfirmation() = runTest {
        val (arrangement, handler) = Arrangement()
            .withConversationResult(MockConversation.CONVERSATION.right())
            .withSendDeliverSignalResult()
            .arrange()

        val job = launch { handler.sendPendingConfirmations() }
        advanceUntilIdle()

        handler.enqueueConfirmationDelivery(MockConversation.ID, TestMessage.TEST_MESSAGE_ID)
        advanceUntilIdle()
        job.cancel()

        verifySuspend(VerifyMode.atLeast(1)) { arrangement.conversationRepository.getConversationById(any()) }
        verifySuspend(VerifyMode.atLeast(1)) { arrangement.sendDeliverSignal(any(), any()) }
        assertTrue(arrangement.pendingConfirmationMessages[MockConversation.ID]?.isEmpty() ?: true)
    }

    @Test
    fun givenGroupMessages_whenCollectingDeliveryConfirmations_thenTheyAreDroppedAndNotLookedUpAgain() = runTest {
        val group = MockConversation.CONVERSATION.copy(type = Conversation.Type.Group.Regular)
        val (arrangement, sut) = Arrangement()
            .withConversationResult(group.right())
            .withSendDeliverSignalResult()
            .arrange()
        val groupIds = List(3) { MockConversation.ID.copy(value = "group-$it") }

        val job = launch { sut.sendPendingConfirmations() }
        advanceUntilIdle()

        groupIds.forEach { groupId ->
            sut.enqueueConfirmationDelivery(groupId, TestMessage.TEST_MESSAGE_ID)
            advanceUntilIdle()
        }
        job.cancel()

        // One lookup per group. Kept messages would make it 1 + 2 + 3.
        verifySuspend(VerifyMode.exactly(groupIds.size)) { arrangement.conversationRepository.getConversationById(any()) }
        verifySuspend(VerifyMode.not) { arrangement.sendDeliverSignal(any(), any()) }
        assertTrue(arrangement.pendingConfirmationMessages.isEmpty())
    }

    @Test
    fun givenMessageArrivesWhileSending_whenSendingFinishes_thenItStaysInTheQueue() = runTest {
        val (arrangement, sut) = Arrangement()
            .withConversationResult(MockConversation.CONVERSATION.right())
            .arrange()
        val lateMessageId = "late-message"
        everySuspend { arrangement.sendDeliverSignal(any(), any()) } calls {
            arrangement.pendingConfirmationMessages.block { it.getValue(MockConversation.ID).add(lateMessageId) }
            MessageOperationResult.Success
        }

        val job = launch { sut.sendPendingConfirmations() }
        advanceUntilIdle()

        sut.enqueueConfirmationDelivery(MockConversation.ID, TestMessage.TEST_MESSAGE_ID)
        advanceUntilIdle()
        job.cancel()

        assertEquals(setOf(lateMessageId), arrangement.pendingConfirmationMessages[MockConversation.ID]?.toSet())
    }

    private class Arrangement {

        val syncManager: SyncStateObserver = mock<SyncStateObserver>(mode = MockMode.autoUnit)
        val sendDeliverSignal: SendDeliverSignalUseCase = mock<SendDeliverSignalUseCase>(mode = MockMode.autoUnit)
        val conversationRepository = mock<ConversationRepository>(mode = MockMode.autoUnit)

        val pendingConfirmationMessages: ConcurrentMutableMap<ConversationId, MutableSet<String>> = ConcurrentMutableMap()

        suspend fun withConversationResult(result: Either<StorageFailure, Conversation>) = apply {
            everySuspend { conversationRepository.getConversationById(any()) } returns result
        }

        suspend fun withSendDeliverSignalResult(result: MessageOperationResult = MessageOperationResult.Success) = apply {
            everySuspend { sendDeliverSignal(any(), any()) } returns result
        }

        fun arrange() = this to ConfirmationDeliveryHandlerImpl(
            syncManager = syncManager,
            conversationRepository = conversationRepository,
            sendDeliverSignalUseCase = sendDeliverSignal,
            kaliumLogger = kaliumLogger,
            pendingConfirmationMessages = pendingConfirmationMessages
        )
    }
}
