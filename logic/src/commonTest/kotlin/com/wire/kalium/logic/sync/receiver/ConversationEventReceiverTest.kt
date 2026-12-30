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
package com.wire.kalium.logic.sync.receiver

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.MLSFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.event.Event
import com.wire.kalium.logic.data.id.GroupID
import com.wire.kalium.logic.framework.TestEvent
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.sync.receiver.conversation.AccessUpdateEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.ChannelAddPermissionUpdateEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.ConversationMessageTimerEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.DeleteConversationReminderEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.DeletedConversationEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.MLSResetConversationEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.MLSWelcomeEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.MemberChangeEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.MemberJoinEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.MemberLeaveEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.NewConversationEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.ProtocolUpdateEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.ReceiptModeUpdateEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.RenamedConversationEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.message.NewMessageEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.message.MLSRejoinQueue
import com.wire.kalium.logic.sync.receiver.handler.CodeDeletedHandler
import com.wire.kalium.logic.sync.receiver.handler.CodeUpdatedHandler
import com.wire.kalium.logic.sync.receiver.handler.TypingIndicatorHandler
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementMokkeryImpl
import com.wire.kalium.logic.util.shouldFail
import com.wire.kalium.logic.util.shouldSucceed
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class ConversationEventReceiverTest {
    @Test
    fun givenNewMessageEvent_whenOnEventInvoked_thenNewMessageEventHandlerShouldBeCalled() = runTest {
        val event = TestEvent.newMessageEvent("some-dummy-encrypted-content")
        val arrangement = receive(event)

        verifySuspend(VerifyMode.exactly(1)) { arrangement.newMessageEventHandler.handleNewProteusMessage(any(), event, any()) }
    }

    @Test
    fun givenNewMLSMessageEvent_whenOnEventInvoked_thenNewMLSMessageEventHandlerShouldBeCalled() = runTest {
        val event = TestEvent.newMLSMessageEvent(Instant.DISTANT_FUTURE)
        val arrangement = receive(event)

        verifySuspend(VerifyMode.exactly(1)) { arrangement.newMessageEventHandler.handleNewMLSMessage(any(), event, any()) }
    }

    @Test
    fun givenNewMLSMessageHandlerFails_thenFailureIsPropagated() = runTest {
        val event = TestEvent.newMLSMessageEvent(Instant.DISTANT_FUTURE)
        val (arrangement, receiver) = Arrangement().arrange {
            everySuspend { newMessageEventHandler.handleNewMLSMessage(any(), event, any()) } returns Either.Left(failure)
        }

        receiver.onEvent(arrangement.transactionContext, event, TestEvent.liveDeliveryInfo)
            .shouldFail { assertEquals(failure, it) }
    }

    @Test
    fun givenNewConversationEvent_whenOnEventInvoked_thenNewConversationHandlerShouldBeCalled() = runTest {
        val event = TestEvent.newConversationEvent()
        val arrangement = receive(event)

        verifySuspend(VerifyMode.exactly(1)) { arrangement.newConversationEventHandler.handle(any(), event) }
    }

    @Test
    fun givenDeletedConversationEvent_whenOnEventInvoked_thenDeletedConversationHandlerShouldBeCalled() = runTest {
        val event = TestEvent.deletedConversation()
        val arrangement = receive(event)

        verifySuspend(VerifyMode.exactly(1)) { arrangement.deletedConversationEventHandler.handle(any(), event) }
    }

    @Test
    fun givenAdminlessDeleteReminderEvent_whenOnEventInvoked_thenDeleteConversationReminderHandlerShouldBeCalled() = runTest {
        val event = TestEvent.adminlessDeleteReminder()
        val arrangement = receive(event)

        verifySuspend(VerifyMode.exactly(1)) { arrangement.deleteConversationReminderEventHandler.handle(event) }
    }

    @Test
    fun givenMemberJoinEvent_whenOnEventInvoked_thenMemberJoinHandlerShouldBeCalled() = runTest {
        val event = TestEvent.memberJoin()
        val arrangement = receive(event)

        verifySuspend(VerifyMode.exactly(1)) { arrangement.memberJoinEventHandler.handle(any(), event) }
    }

    @Test
    fun givenMemberLeaveEvent_whenOnEventInvoked_thenPropagateMemberLeaveHandlerResult() = runTest {
        val event = TestEvent.memberLeave()
        val arrangement = receive(event)

        verifySuspend(VerifyMode.exactly(1)) { arrangement.memberLeaveEventHandler.handle(any(), event) }
    }

    @Test
    fun givenMemberChangeEvent_whenOnEventInvoked_thenMemberChangeHandlerShouldBeCalled() = runTest {
        val event = TestEvent.memberChange(member = Conversation.Member(TestUser.USER_ID, Conversation.Member.Role.Admin))
        val arrangement = receive(event)

        verifySuspend(VerifyMode.exactly(1)) { arrangement.memberChangeEventHandler.handle(any(), event) }
    }

    @Test
    fun givenMLSWelcomeEvent_whenOnEventInvoked_thenMlsWelcomeHandlerShouldBeCalled() = runTest {
        val event = TestEvent.newMLSWelcomeEvent()
        val arrangement = receive(event)

        verifySuspend(VerifyMode.exactly(1)) { arrangement.mlsWelcomeEventHandler.handle(any(), event) }
    }

    @Test
    fun givenMLSWelcomeHandlerFailsRetryably_whenStandardReceive_thenFailureIsPropagated() = runTest {
        val event = TestEvent.newMLSWelcomeEvent()
        val unavailable = com.wire.kalium.network.api.model.GenericAPIErrorResponse(503, "unavailable", "unavailable")
        for (networkFailure in listOf(
            NetworkFailure.NoNetworkConnection(null),
            NetworkFailure.ServerMiscommunication(com.wire.kalium.network.exceptions.KaliumException.ServerError(unavailable)),
        )) {
            val (arrangement, receiver) = Arrangement().arrange {
                everySuspend { mlsWelcomeEventHandler.handle(any(), event) } returns Either.Left(networkFailure)
            }

            receiver.onEvent(arrangement.transactionContext, event, TestEvent.liveDeliveryInfo)
                .shouldFail { assertEquals(networkFailure, it) }
            verifySuspend(VerifyMode.not) { arrangement.rejoinQueue.request(any(), any()) }
        }
    }

    @Test
    fun givenMLSWelcomeHandlerFailsOtherwise_whenStandardReceive_thenQueuesARejoinWithoutFailingTheBatch() = runTest {
        val event = TestEvent.newMLSWelcomeEvent()
        val (arrangement, receiver) = Arrangement().arrange {
            everySuspend { mlsWelcomeEventHandler.handle(any(), event) } returns Either.Left(MLSFailure.TransportUnavailable)
        }

        receiver.onEvent(arrangement.transactionContext, event, TestEvent.liveDeliveryInfo).shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) { arrangement.rejoinQueue.request(event.conversationId, any()) }
    }

    @Test
    fun givenRenamedConversationEvent_whenOnEventInvoked_thenRenamedConversationHandlerShouldBeCalled() = runTest {
        val event = TestEvent.renamedConversation()
        val arrangement = receive(event)

        verifySuspend(VerifyMode.exactly(1)) { arrangement.renamedConversationEventHandler.handle(event) }
    }

    @Test
    fun givenConversationReceiptModeEvent_whenOnEventInvoked_thenReceiptModeUpdateEventHandlerShouldBeCalled() = runTest {
        val event = TestEvent.receiptModeUpdate()
        val arrangement = receive(event)

        verifySuspend(VerifyMode.exactly(1)) { arrangement.receiptModeUpdateEventHandler.handle(event) }
    }

    @Test
    fun givenConversationMessageTimerFailure_whenOnEventInvoked_thenPropagatesRequiredFailure() =
        runTest {
            val conversationMessageTimerEvent = TestEvent.timerChanged()

            val (arrangement, featureConfigEventReceiver) = Arrangement()
                .withConversationMessageTimerFailed()
                .arrange()

            val result = featureConfigEventReceiver.onEvent(
                arrangement.transactionContext,
                conversationMessageTimerEvent,
                TestEvent.liveDeliveryInfo
            )

            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.conversationMessageTimerEventHandler.handle(conversationMessageTimerEvent, false)
            }

            result.shouldFail { assertEquals(failure, it) }
        }

    @Test
    fun givenCodeUpdateEventAndHandlingSuccess_whenOnEventInvoked_thenPropagateCodeUpdatedHandlerResult() = runTest {
        val event = TestEvent.codeUpdated()
        val result = Either.Right(Unit)
        val arrangement = receive(event, result) { withHandleCodeUpdatedEvent(result) }

        verifySuspend(VerifyMode.exactly(1)) { arrangement.codeUpdatedHandler.handle(event) }
    }

    @Test
    fun givenCodeUpdateEventAndHandlingFail_whenOnEventInvoked_thenPropagateCodeUpdatedHandlerResult() = runTest {
        val event = TestEvent.codeUpdated()
        val result = Either.Left(StorageFailure.DataNotFound)
        val arrangement = receive(event, result) { withHandleCodeUpdatedEvent(result) }

        verifySuspend(VerifyMode.exactly(1)) { arrangement.codeUpdatedHandler.handle(event) }
    }

    @Test
    fun givenCodeDeleteEventAndHandlingSuccess_whenOnEventInvoked_thenPropagateCodeDeletedHandlerResult() = runTest {
        val event = TestEvent.codeDeleted()
        val result = Either.Right(Unit)
        val arrangement = receive(event, result) { withHandleCodeDeleteEvent(result) }

        verifySuspend(VerifyMode.exactly(1)) { arrangement.codeDeletedHandler.handle(event) }
    }

    @Test
    fun givenCodeDeleteEventAndHandlingFail_whenOnEventInvoked_thenPropagateCodeDeletedHandlerResult() = runTest {
        val event = TestEvent.codeDeleted()
        val result = Either.Left(StorageFailure.DataNotFound)
        val arrangement = receive(event, result) { withHandleCodeDeleteEvent(result) }

        verifySuspend(VerifyMode.exactly(1)) { arrangement.codeDeletedHandler.handle(event) }
    }

    @Test
    fun givenTypingEventAndHandlingSucceeds_whenOnEventInvoked_thenSuccessHandlerResult() = runTest {
        val event = TestEvent.typingIndicator(Conversation.TypingIndicatorMode.STARTED)
        val result = Either.Right(Unit)
        val arrangement = receive(event, result) { withConversationTypingEventSucceeded(result) }

        verifySuspend(VerifyMode.exactly(1)) { arrangement.typingIndicatorHandler.handle(event) }
    }

    @Test
    fun givenTypingEventAndHandlingFails_whenOnEventInvoked_thenHandlerPropagateFails() = runTest {
        val event = TestEvent.typingIndicator(Conversation.TypingIndicatorMode.STARTED)
        val result = Either.Left(StorageFailure.Generic(RuntimeException("some error")))
        val arrangement = receive(event, result) { withConversationTypingEventSucceeded(result) }

        verifySuspend(VerifyMode.exactly(1)) { arrangement.typingIndicatorHandler.handle(event) }
    }

    @Test
    fun givenAccessUpdateEventAndHandlingSucceeds_whenOnEventInvoked_thenSuccessHandlerResult() = runTest {
        val event = TestEvent.accessUpdate()
        val result = Either.Right(Unit)
        val arrangement = receive(event, result) { withConversationAccessUpdateEventSucceeded(result) }

        verifySuspend(VerifyMode.exactly(1)) { arrangement.accessUpdateEventHandler.handle(event) }
    }

    @Test
    fun givenAccessUpdateEventAndHandlingFails_whenOnEventInvoked_thenHandlerPropagateFails() = runTest {
        val event = TestEvent.accessUpdate()
        val result = Either.Left(StorageFailure.Generic(RuntimeException("some error")))
        val arrangement = receive(event, result) { withConversationAccessUpdateEventSucceeded(result) }

        verifySuspend(VerifyMode.exactly(1)) { arrangement.accessUpdateEventHandler.handle(event) }
    }

    @Test
    fun givenProtocolUpdateEvent_whenOnEventInvoked_thenProtocolHandlerResultIsPropagated() = runTest {
        val event = TestEvent.newConversationProtocolEvent()
        val arrangement = receive(event)

        verifySuspend(VerifyMode.exactly(1)) { arrangement.protocolUpdateEventHandler.handle(any(), event) }
    }

    @Test
    fun givenChannelAddPermissionEvent_whenOnEventInvoked_thenChannelHandlerResultIsPropagated() = runTest {
        val event = TestEvent.newConversationChannelAddPermissionEvent()
        val arrangement = receive(event)

        verifySuspend(VerifyMode.exactly(1)) { arrangement.channelAddPermissionUpdateEventHandler.handle(event) }
    }

    @Test
    fun givenMlsResetEvent_whenOnEventInvoked_thenMlsResetHandlerIsCalled() = runTest {
        val event = Event.Conversation.MLSReset(
            id = "event-id",
            conversationId = TestEvent.newConversationProtocolEvent().conversationId,
            from = TestUser.SELF.id,
            groupID = GroupID("old-group"),
            newGroupID = GroupID("new-group"),
        )
        val arrangement = receive(event)

        verifySuspend(VerifyMode.exactly(1)) { arrangement.mlsResetConversationEventHandler.handle(any(), event) }
    }

    @Test
    fun givenPendingMessageSideEffects_whenFlushing_thenNewMessageHandlerIsFlushed() = runTest {
        val (arrangement, handler) = Arrangement().arrange()

        val result = handler.flushPendingSideEffects()

        result.shouldSucceed()
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.newMessageEventHandler.flushPendingSideEffects()
        }
    }

    private suspend fun receive(
        event: Event.Conversation,
        expectedResult: Either<CoreFailure, Unit> = Either.Right(Unit),
        block: suspend Arrangement.() -> Unit = {},
    ): Arrangement {
        val (arrangement, receiver) = Arrangement().arrange(block)
        assertEquals(expectedResult, receiver.onEvent(arrangement.transactionContext, event, TestEvent.liveDeliveryInfo))
        return arrangement
    }

    private class Arrangement :
        CryptoTransactionProviderArrangement by CryptoTransactionProviderArrangementMokkeryImpl() {

        val conversationMessageTimerEventHandler = mock<ConversationMessageTimerEventHandler>()
        val receiptModeUpdateEventHandler = mock<ReceiptModeUpdateEventHandler>()
        val renamedConversationEventHandler = mock<RenamedConversationEventHandler>()
        val mlsWelcomeEventHandler = mock<MLSWelcomeEventHandler>()
        val memberChangeEventHandler = mock<MemberChangeEventHandler>()
        val memberLeaveEventHandler = mock<MemberLeaveEventHandler>()
        val memberJoinEventHandler = mock<MemberJoinEventHandler>()
        val newMessageEventHandler = mock<NewMessageEventHandler>()
        val newConversationEventHandler = mock<NewConversationEventHandler>()
        val deletedConversationEventHandler = mock<DeletedConversationEventHandler>()
        val deleteConversationReminderEventHandler = mock<DeleteConversationReminderEventHandler>()
        val typingIndicatorHandler = mock<TypingIndicatorHandler>()
        val protocolUpdateEventHandler = mock<ProtocolUpdateEventHandler>()
        val channelAddPermissionUpdateEventHandler = mock<ChannelAddPermissionUpdateEventHandler>()
        val accessUpdateEventHandler = mock<AccessUpdateEventHandler>()
        val mlsResetConversationEventHandler = mock<MLSResetConversationEventHandler>()
        val rejoinQueue = mock<MLSRejoinQueue>(MockMode.autoUnit)
        val codeUpdatedHandler = mock<CodeUpdatedHandler>()
        val codeDeletedHandler = mock<CodeDeletedHandler>()

        private val conversationEventReceiver: ConversationEventReceiver = ConversationEventReceiverImpl(
            newMessageHandler = newMessageEventHandler,
            newConversationHandler = newConversationEventHandler,
            deletedConversationHandler = deletedConversationEventHandler,
            deleteConversationReminderEventHandler = deleteConversationReminderEventHandler,
            memberJoinHandler = memberJoinEventHandler,
            memberLeaveHandler = memberLeaveEventHandler,
            memberChangeHandler = memberChangeEventHandler,
            mlsWelcomeHandler = mlsWelcomeEventHandler,
            renamedConversationHandler = renamedConversationEventHandler,
            receiptModeUpdateEventHandler = receiptModeUpdateEventHandler,
            conversationMessageTimerEventHandler = conversationMessageTimerEventHandler,
            codeUpdatedHandler = codeUpdatedHandler,
            codeDeletedHandler = codeDeletedHandler,
            typingIndicatorHandler = typingIndicatorHandler,
            protocolUpdateEventHandler = protocolUpdateEventHandler,
            channelAddPermissionUpdateEventHandler = channelAddPermissionUpdateEventHandler,
            accessUpdateEventHandler = accessUpdateEventHandler,
            mlsResetConversationEventHandler = mlsResetConversationEventHandler,
            rejoinQueue = rejoinQueue,
        )

        fun arrange(block: suspend Arrangement.() -> Unit = {}) = run {
            runBlocking {
                withDefaultSuccessfulHandlers()
                block()
            }
            this to conversationEventReceiver
        }

        private suspend fun withDefaultSuccessfulHandlers() {
            everySuspend { newMessageEventHandler.handleNewProteusMessage(any(), any(), any()) } returns Unit
            everySuspend { newMessageEventHandler.handleNewMLSMessage(any(), any(), any()) } returns Either.Right(Unit)
            everySuspend { newMessageEventHandler.flushPendingSideEffects() } returns Unit
            everySuspend { newConversationEventHandler.handle(any(), any()) } returns Unit
            everySuspend { deletedConversationEventHandler.handle(any(), any()) } returns Unit
            everySuspend { deleteConversationReminderEventHandler.handle(any()) } returns Unit
            everySuspend { memberJoinEventHandler.handle(any(), any()) } returns Either.Right(Unit)
            everySuspend { memberLeaveEventHandler.handle(any(), any()) } returns Either.Right(Unit)
            everySuspend { memberChangeEventHandler.handle(any(), any()) } returns Either.Right(Unit)
            everySuspend { mlsWelcomeEventHandler.handle(any(), any()) } returns Either.Right(Unit)
            everySuspend { renamedConversationEventHandler.handle(any()) } returns Either.Right(Unit)
            everySuspend { receiptModeUpdateEventHandler.handle(any()) } returns Either.Right(Unit)
            everySuspend { protocolUpdateEventHandler.handle(any(), any()) } returns Either.Right(Unit)
            everySuspend { channelAddPermissionUpdateEventHandler.handle(any()) } returns Either.Right(Unit)
            everySuspend { mlsResetConversationEventHandler.handle(any(), any()) } returns Unit
        }

        suspend fun withConversationMessageTimerFailed() = apply {
            everySuspend {
                conversationMessageTimerEventHandler.handle(any(), false)
            } returns Either.Left(failure)
        }

        suspend fun withConversationTypingEventSucceeded(result: Either<StorageFailure, Unit>) = apply {
            everySuspend {
                typingIndicatorHandler.handle(any())
            } returns result
        }

        suspend fun withConversationAccessUpdateEventSucceeded(result: Either<StorageFailure, Unit>) = apply {
            everySuspend {
                accessUpdateEventHandler.handle(any())
            } returns result
        }

        suspend fun withHandleCodeUpdatedEvent(result: Either<StorageFailure, Unit>) = apply {
            everySuspend {
                codeUpdatedHandler.handle(any())
            } returns result
        }

        suspend fun withHandleCodeDeleteEvent(result: Either<StorageFailure, Unit>) = apply {
            everySuspend {
                codeDeletedHandler.handle(any())
            } returns result
        }
    }

    companion object {
        val failure = CoreFailure.MissingClientRegistration
    }
}
