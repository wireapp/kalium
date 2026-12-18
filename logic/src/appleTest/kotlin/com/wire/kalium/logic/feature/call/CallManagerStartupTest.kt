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
package com.wire.kalium.logic.feature.call

import com.wire.kalium.logic.sync.receiving.CallSignalJournal
import com.wire.kalium.logic.sync.receiving.ReceivedCallEvent
import com.wire.kalium.persistence.withTestUserDatabase
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import com.wire.kalium.logic.sync.receiving.missedCallSource
import com.wire.kalium.logic.sync.receiving.CallSignalStore
import com.wire.kalium.logic.sync.receiving.CallSignalRecord
import com.wire.kalium.logic.sync.receiving.CallPresentationRecord
import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Severity
import com.wire.kalium.logger.AppleCallTrace
import com.wire.kalium.logger.CallTraceRole
import com.wire.kalium.logger.KaliumLogLevel
import com.wire.kalium.logger.KaliumLogger
import kotlin.test.AfterTest
import kotlin.test.assertTrue
import com.wire.kalium.calling.AppleAvsBridge
import com.wire.kalium.calling.AppleAvsCallbacks
import com.wire.kalium.calling.CallClosedReason
import com.wire.kalium.calling.ConversationTypeCalling
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.right
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.call.CallMetadata
import com.wire.kalium.logic.data.call.VideoStateCheckerImpl
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.call.CallStatus
import com.wire.kalium.logic.data.call.CallType
import com.wire.kalium.logic.data.call.ConversationTypeForCall
import com.wire.kalium.logic.data.call.mapper.CallMapperImpl
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.FederatedIdMapper
import com.wire.kalium.logic.data.id.GroupID
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.mls.CipherSuite
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.call.usecase.GetCallConversationTypeProvider
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.framework.TestCall
import com.wire.kalium.logic.test_util.testKaliumDispatcher
import com.wire.kalium.network.NetworkState
import com.wire.kalium.network.NetworkStateObserver
import com.wire.kalium.util.KaliumDispatcher
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class CallManagerStartupTest {

    @AfterTest
    fun resetTrace() { AppleCallTrace.configure(KaliumLogger.Config.DISABLED, CallTraceRole.APP) }

    @Test
    fun rejectedStartTraceLinksNativeCodeToFailedOperationWithoutExceptionText() = runTest {
        val lines = captureTrace()
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
        every { f.avs.startCall(any(), any(), any(), any(), any(), any()) } returns 5
        val manager = f.manager()
        assertFailsWith<CallStartException> { manager.start() }
        val requested = lines.single { "event=START " in it && "result=REQUESTED" in it }
        val operation = requested.substringAfter("operation=").substringBefore(' ')
        assertTrue(lines.any { "event=AVS_START " in it && "operation=$operation" in it && "result=FAILED code=5" in it })
        assertTrue(lines.any { "event=START " in it && "operation=$operation" in it && "result=FAILED" in it })
        assertTrue(lines.none { "AVS rejected startup" in it })
        manager.cancelJobs()
    }

    @Test
    fun malformedCallbackDiagnosticLookupDoesNotThrowThroughNativeBoundary() = runTest {
        val lines = captureTrace()
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
        val manager = f.manager()
        manager.start()
        every { f.qualified.fromStringToQualifiedID("malformed") } calls { error("private malformed identity") }
        f.callbacks.onAnsweredCall("malformed")
        f.callbacks.onEstablishedCall("malformed", null, null)
        runCurrent()
        assertTrue(lines.any { "event=AVS_ANSWERED" in it })
        assertTrue(lines.any { "event=CALLBACK_EFFECT" in it && "result=FAILED" in it })
        assertTrue(lines.none { "private malformed identity" in it })
        manager.cancelJobs()
    }

    private fun captureTrace(): MutableList<String> {
        val lines = mutableListOf<String>()
        val writer = object : LogWriter() {
            override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) { lines += message }
        }
        AppleCallTrace.configure(KaliumLogger.Config(KaliumLogLevel.INFO, listOf(writer)), CallTraceRole.APP)
        return lines
    }

    @Test
    fun acceptedStartKeepsRowStarted() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
        val manager = f.manager()
        manager.start()
        assertEquals(CallStatus.STARTED, f.metadata?.callStatus)
        verify(VerifyMode.exactly(1)) { f.avs.startCall(any(), any(), any(), any(), any(), any()) }
        manager.cancelJobs()
    }

    @Test
    fun rejectedNativeStartClosesRowWithoutEndingOrReleasingHandle() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
        every { f.avs.startCall(any(), any(), any(), any(), any(), any()) } returns 5
        val manager = f.manager()
        assertFailsWith<CallStartException> { manager.start() }
        assertEquals(CallStatus.CLOSED, f.metadata?.callStatus)
        verify(VerifyMode.exactly(0)) { f.avs.endCall(any(), any()) }
        verifySuspend(VerifyMode.exactly(0)) { f.avs.releaseUserHandle(any()) }
        manager.cancelJobs()
    }

    @Test
    fun missingHandleCreatesNoCallRow() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
        every { f.avs.userHandle(any(), any(), any()) } returns null
        val manager = f.manager()
        assertFailsWith<CallStartException> { manager.start() }
        assertNull(f.metadata)
        verify(VerifyMode.exactly(0)) { f.avs.startCall(any(), any(), any(), any(), any(), any()) }
        manager.cancelJobs()
    }

    @Test
    fun directAndForwardedMlsStartsOnlyManageMembershipForTheForwardedCall() = runTest {
        for (route in listOf(ConversationTypeCalling.OneOnOne, ConversationTypeCalling.ConferenceMls)) {
            val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher(), mls = true)
            val manager = f.manager()
            try {
                manager.start(route)
                verify(VerifyMode.exactly(1)) { f.avs.startCall(any(), any(), any(), route.avsValue, any(), any()) }
                manager.endCall(CONVERSATION)
                val count = if (route == ConversationTypeCalling.ConferenceMls) 1 else 0
                verifySuspend(VerifyMode.exactly(count)) { f.repository.joinMlsConference(CONVERSATION, any(), any()) }
                verifySuspend(VerifyMode.exactly(count)) { f.repository.leaveMlsConference(CONVERSATION) }
            } finally {
                manager.cancelJobs()
            }
        }
    }

    @Test
    fun incomingAnswerAndRemoteCloseUseTheCallbackRouteForMlsConversations() = runTest {
        for (route in listOf(ConversationTypeCalling.OneOnOne, ConversationTypeCalling.ConferenceMls)) {
            val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher(), mls = true)
            val manager = f.manager()
            try {
                manager.waitUntilInitialized()
                f.callbacks.onIncomingCall("call@example.com", 1u, "caller@example.com", "client", false, true, route.avsValue)
                runCurrent()
                manager.answerCall(CONVERSATION, false, false)
                verify(VerifyMode.exactly(1)) { f.avs.answerCall(any(), any(), any(), any()) }
                f.callbacks.onClosedCall(CallClosedReason.NORMAL.avsValue, "call@example.com", 1u, "caller@example.com", "client")
                runCurrent()
                val count = if (route == ConversationTypeCalling.ConferenceMls) 1 else 0
                verifySuspend(VerifyMode.exactly(count)) { f.repository.joinMlsConference(CONVERSATION, any(), any()) }
                verifySuspend(VerifyMode.exactly(count)) { f.repository.leaveMlsConference(CONVERSATION) }
            } finally {
                manager.cancelJobs()
            }
        }
    }

    @Test
    fun onlyForwardedOneOnOneCallsEndWhenTwoParticipantsDropToOne() = runTest {
        suspend fun verifyRoute(route: ConversationTypeCalling, localSft: Boolean, group: Boolean, shouldEnd: Boolean) {
            val mls = route == ConversationTypeCalling.ConferenceMls
            val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher(), mls = mls, group = group)
            everySuspend { f.config.shouldUseSFTForOneOnOneCalls() } returns localSft.right()
            val active = TestCall.oneOnOneEstablishedCall()
            val self = active.participants.single()
            val established = active.copy(
                conversationId = CONVERSATION,
                conversationType = if (group) Conversation.Type.Group.Regular else Conversation.Type.OneOnOne,
                participants = listOf(self, self.copy(id = QualifiedID("peer", "example.com"), clientId = "other"))
            )
            every { f.repository.establishedCallsFlow() } returns MutableStateFlow(listOf(established))
            val manager = f.manager()
            try {
                manager.waitUntilInitialized()
                f.callbacks.onIncomingCall("call@example.com", 1u, "caller@example.com", "client", false, true, route.avsValue)
                f.callbacks.onEstablishedCall("call@example.com", "caller@example.com", "client")
                runCurrent()
                f.callbacks.onParticipantChanged(
                    "call@example.com",
                    """{"convid":"call@example.com","members":[{"userid":"self@example.com","clientid":"abcd","aestab":1,"vrecv":0,"muted":0}]}"""
                )
                runCurrent()
                verify(VerifyMode.exactly(if (shouldEnd) 1 else 0)) { f.avs.endCall(HANDLE, "call@example.com") }
                verifySuspend(VerifyMode.exactly(if (shouldEnd && mls) 1 else 0)) { f.repository.leaveMlsConference(CONVERSATION) }
                verifySuspend(VerifyMode.exactly(1)) { f.repository.updateCallParticipants(CONVERSATION, any()) }
                verifySuspend(VerifyMode.exactly(if (route == ConversationTypeCalling.Group) 1 else 0)) {
                    f.config.shouldUseSFTForOneOnOneCalls()
                }
            } finally {
                manager.cancelJobs()
            }
        }

        verifyRoute(ConversationTypeCalling.OneOnOne, localSft = true, group = false, shouldEnd = false)
        verifyRoute(ConversationTypeCalling.ConferenceMls, localSft = false, group = false, shouldEnd = true)
        verifyRoute(ConversationTypeCalling.Conference, localSft = false, group = false, shouldEnd = true)
        verifyRoute(ConversationTypeCalling.ConferenceMls, localSft = true, group = true, shouldEnd = false)
        verifyRoute(ConversationTypeCalling.Group, localSft = true, group = true, shouldEnd = false)
    }

    @Test
    fun failedMlsGroupAnswerLeavesOnlyLocalMembershipAndCanRetry() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher(), mls = true)
        val manager = f.manager()
        try {
            manager.waitUntilInitialized()
            f.callbacks.onIncomingCall(
                "call@example.com", 1u, "caller@example.com", "client", false, false, ConversationTypeCalling.ConferenceMls.avsValue
            )
            runCurrent()
            f.metadata = f.metadata?.copy(conversationType = Conversation.Type.Group.Regular)
            every { f.avs.answerCall(any(), any(), any(), any()) } returns -1
            assertFailsWith<IllegalStateException> { manager.answerCall(CONVERSATION, false, false) }
            assertEquals(CallStatus.STILL_ONGOING, f.metadata?.callStatus)
            verifySuspend(VerifyMode.exactly(1)) { f.repository.leaveMlsConference(CONVERSATION) }
            verify(VerifyMode.not) { f.avs.endCall(any(), any()) }

            every { f.avs.answerCall(any(), any(), any(), any()) } returns 0
            manager.answerCall(CONVERSATION, false, false)
            verifySuspend(VerifyMode.exactly(2)) { f.repository.joinMlsConference(CONVERSATION, any(), any()) }
            verify(VerifyMode.exactly(2)) { f.avs.answerCall(any(), any(), any(), any()) }
        } finally {
            manager.cancelJobs()
        }
    }

    @Test
    fun missingOrUnchangedRowCannotStartOrRollBackAnOlderCall() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
        everySuspend { f.repository.createCall(any(), any(), any(), any(), any(), any(), any()) } returns Unit
        val manager = f.manager()
        try {
            assertFailsWith<CallStartException> { manager.start(ConversationTypeCalling.ConferenceMls) }
            f.metadata = TestCall.oneOnOneCallMetadata().copy(
                callStatus = CallStatus.STARTED, callRoute = ConversationTypeForCall.ConferenceMls, localCallId = "previous"
            )
            assertFailsWith<CallStartException> { manager.start(ConversationTypeCalling.ConferenceMls) }
            everySuspend { f.repository.createCall(any(), any(), any(), any(), any(), any(), any()) } calls {
                f.metadata = f.metadata?.copy(isMuted = false)
            }
            assertFailsWith<CallStartException> { manager.start(ConversationTypeCalling.ConferenceMls) }
            verifySuspend(VerifyMode.not) { f.repository.closeStartedCallIfCurrent(any(), any()) }
            verifySuspend(VerifyMode.not) { f.repository.joinMlsConference(any(), any(), any()) }
            verify(VerifyMode.not) { f.avs.startCall(any(), any(), any(), any(), any(), any()) }
        } finally {
            manager.cancelJobs()
        }
    }

    @Test
    fun missingCallbackMetadataCannotCreateUntrackedMlsMembership() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
        val manager = f.manager()
        try {
            everySuspend { f.routes(any()) } returns GetCallConversationTypeProvider.Result(ConversationTypeCalling.ConferenceMls, false)
            assertFailsWith<IllegalStateException> { manager.answerCall(CONVERSATION, false, false) }
            verifySuspend(VerifyMode.not) { f.repository.joinMlsConference(any(), any(), any()) }
            verify(VerifyMode.not) { f.avs.answerCall(any(), any(), any(), any()) }

            everySuspend { f.routes(any()) } returns GetCallConversationTypeProvider.Result(ConversationTypeCalling.OneOnOne, false)
            assertFailsWith<IllegalStateException> { manager.answerCall(CONVERSATION, false, false) }
            verify(VerifyMode.not) { f.avs.answerCall(any(), any(), any(), any()) }
        } finally {
            manager.cancelJobs()
        }
    }

    @Test
    fun queuedAnswerCannotReusePreviousTerminalRouteInEitherDirection() = runTest {
        for (next in listOf(ConversationTypeCalling.OneOnOne, ConversationTypeCalling.ConferenceMls)) {
            val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher(), mls = true)
            val manager = f.manager()
            try {
                manager.waitUntilInitialized()
                val forwarded = next == ConversationTypeCalling.ConferenceMls
                val previous = if (forwarded) ConversationTypeCalling.OneOnOne else ConversationTypeCalling.ConferenceMls
                f.callbacks.onIncomingCall("call@example.com", 1u, "caller@example.com", "client", false, true, previous.avsValue)
                runCurrent()
                f.metadata = f.metadata?.copy(callStatus = CallStatus.CLOSED)
                f.callbacks.onIncomingCall("call@example.com", 2u, "caller@example.com", "client", false, true, next.avsValue)
                assertFailsWith<IllegalStateException> { manager.answerCall(CONVERSATION, false, false) }
                runCurrent()
                manager.answerCall(CONVERSATION, false, false)
                verify(VerifyMode.exactly(1)) { f.avs.answerCall(any(), any(), any(), any()) }
                verifySuspend(VerifyMode.exactly(if (forwarded) 1 else 0)) { f.repository.joinMlsConference(CONVERSATION, any(), any()) }
            } finally {
                manager.cancelJobs()
            }
        }
    }

    @Test
    fun legacyMlsGroupUsesConsistentStartAndEndMembership() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher(), mls = true, group = true)
        val manager = f.manager()
        try {
            manager.start(ConversationTypeCalling.Group)
            manager.endCall(CONVERSATION)
            verifySuspend(VerifyMode.exactly(1)) { f.repository.joinMlsConference(CONVERSATION, any(), any()) }
            verifySuspend(VerifyMode.exactly(1)) { f.repository.leaveMlsConference(CONVERSATION) }
        } finally {
            manager.cancelJobs()
        }
    }

    @Test
    fun hangupDuringJoinPreventsLateStartAndAllowsRetryAfterRollback() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher(), mls = true)
        val manager = f.manager()
        val resume = f.pauseJoin()
        try {
            val attempt = launch { assertFailsWith<CallStartException> { manager.start(ConversationTypeCalling.ConferenceMls) } }
            runCurrent()
            assertEquals(CallStatus.STARTED, f.metadata?.callStatus)
            manager.endCall(CONVERSATION)
            assertFailsWith<CallStartException> { manager.start(ConversationTypeCalling.ConferenceMls) }
            resume.complete(Unit)
            attempt.join()
            assertEquals(CallStatus.CLOSED, f.metadata?.callStatus)
            verify(VerifyMode.not) { f.avs.startCall(any(), any(), any(), any(), any(), any()) }
            verifySuspend(VerifyMode.exactly(2)) { f.repository.leaveMlsConference(CONVERSATION) }
            manager.start(ConversationTypeCalling.ConferenceMls)
            verify(VerifyMode.exactly(1)) { f.avs.startCall(any(), any(), any(), any(), any(), any()) }
        } finally {
            manager.cancelJobs()
        }
    }

    @Test
    fun closeDuringJoinPreventsLateAnswerBeforeCallbackEffectsRun() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher(), mls = true)
        val manager = f.manager()
        try {
            manager.waitUntilInitialized()
            f.callbacks.onIncomingCall(
                "call@example.com", 1u, "caller@example.com", "client", false, true, ConversationTypeCalling.ConferenceMls.avsValue
            )
            runCurrent()
            everySuspend { f.repository.joinMlsConference(any(), any(), any()) } calls {
                f.callbacks.onClosedCall(CallClosedReason.NORMAL.avsValue, "call@example.com", 2u, "caller@example.com", "client")
                it.arg<suspend () -> Unit>(1)()
                Unit.right()
            }
            assertFailsWith<IllegalStateException> { manager.answerCall(CONVERSATION, false, false) }
            verify(VerifyMode.not) { f.avs.answerCall(any(), any(), any(), any()) }
            verifySuspend(VerifyMode.exactly(1)) { f.repository.leaveMlsConference(CONVERSATION) }
            runCurrent()
            assertEquals(CallStatus.CLOSED, f.metadata?.callStatus)
        } finally {
            manager.cancelJobs()
        }
    }

    @Test
    fun replacedCallIsNeverAnsweredByAnOlderJoin() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher(), mls = true)
        val manager = f.manager()
        val resume = f.pauseJoin()
        try {
            manager.waitUntilInitialized()
            f.callbacks.onIncomingCall(
                "call@example.com", 1u, "caller@example.com", "client", false, true, ConversationTypeCalling.ConferenceMls.avsValue
            )
            runCurrent()
            val attempt = launch { assertFailsWith<IllegalStateException> { manager.answerCall(CONVERSATION, false, false) } }
            runCurrent()
            f.metadata = f.metadata?.copy(localCallId = "replacement")
            resume.complete(Unit)
            attempt.join()
            verify(VerifyMode.not) { f.avs.answerCall(any(), any(), any(), any()) }
            verifySuspend(VerifyMode.exactly(1)) { f.repository.leaveMlsConference(CONVERSATION) }
            assertEquals(CallStatus.INCOMING, f.metadata?.callStatus)
        } finally {
            manager.cancelJobs()
        }
    }

    @Test
    fun cancelledJoinClosesStartedRowWithoutLeavingUnjoinedConference() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher(), mls = true)
        val manager = f.manager()
        f.pauseJoin()
        try {
            val attempt = launch { manager.start(ConversationTypeCalling.ConferenceMls) }
            runCurrent()
            assertEquals(CallStatus.STARTED, f.metadata?.callStatus)
            attempt.cancelAndJoin()
            assertEquals(CallStatus.CLOSED, f.metadata?.callStatus)
            verifySuspend(VerifyMode.not) { f.repository.leaveMlsConference(any()) }
            verify(VerifyMode.not) { f.avs.startCall(any(), any(), any(), any(), any(), any()) }
        } finally {
            manager.cancelJobs()
        }
    }

    @Test
    fun failedStatusWriteCannotSkipMembershipRollback() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher(), mls = true)
        every { f.avs.startCall(any(), any(), any(), any(), any(), any()) } returns -1
        everySuspend { f.repository.closeStartedCallIfCurrent(any(), any()) } calls { error("status failure") }
        val manager = f.manager()
        try {
            val failure = assertFailsWith<CallStartException> { manager.start(ConversationTypeCalling.ConferenceMls) }
            assertEquals("status failure", failure.suppressedExceptions.single().message)
            verifySuspend(VerifyMode.exactly(1)) { f.repository.leaveMlsConference(CONVERSATION) }
        } finally {
            manager.cancelJobs()
        }
    }

    @Test
    fun legacyNonMlsGroupRemainsAnswerable() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
        val manager = f.manager()
        try {
            manager.waitUntilInitialized()
            f.callbacks.onIncomingCall(
                "call@example.com", 1u, "caller@example.com", "client", false, true, ConversationTypeCalling.Group.avsValue
            )
            runCurrent()
            f.metadata = f.metadata?.copy(conversationType = Conversation.Type.Group.Regular)
            manager.answerCall(CONVERSATION, false, false)
            verify(VerifyMode.exactly(1)) { f.avs.answerCall(any(), any(), any(), any()) }
            verifySuspend(VerifyMode.not) { f.repository.joinMlsConference(any(), any(), any()) }
        } finally {
            manager.cancelJobs()
        }
    }

    @Test
    fun nonMlsConferenceRouteCannotStartOrAnswerAnMlsConference() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher(), mls = true)
        val manager = f.manager()
        try {
            assertFailsWith<CallStartException> { manager.start(ConversationTypeCalling.Conference) }
            assertEquals(CallStatus.CLOSED, f.metadata?.callStatus)
            f.callbacks.onIncomingCall(
                "call@example.com", 1u, "caller@example.com", "client", false, true, ConversationTypeCalling.Conference.avsValue
            )
            runCurrent()
            f.metadata = f.metadata?.copy(conversationType = Conversation.Type.Group.Regular)
            assertFailsWith<IllegalStateException> { manager.answerCall(CONVERSATION, false, false) }
            verify(VerifyMode.not) { f.avs.startCall(any(), any(), any(), any(), any(), any()) }
            verify(VerifyMode.not) { f.avs.answerCall(any(), any(), any(), any()) }
            verifySuspend(VerifyMode.not) { f.repository.joinMlsConference(any(), any(), any()) }
        } finally {
            manager.cancelJobs()
        }
    }

    @Test
    fun unknownOutgoingRouteAndDirectMlsGroupRouteCannotReachAvs() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher(), mls = true, group = true)
        val manager = f.manager()
        try {
            assertFailsWith<CallStartException> { manager.start(ConversationTypeCalling.Unknown) }
            assertNull(f.metadata)
            assertFailsWith<CallStartException> { manager.start(ConversationTypeCalling.OneOnOne) }
            assertEquals(CallStatus.CLOSED, f.metadata?.callStatus)
            f.callbacks.onIncomingCall(
                "call@example.com", 1u, "caller@example.com", "client", false, true, ConversationTypeCalling.OneOnOne.avsValue
            )
            runCurrent()
            assertFailsWith<IllegalStateException> { manager.answerCall(CONVERSATION, false, false) }
            verify(VerifyMode.not) { f.avs.startCall(any(), any(), any(), any(), any(), any()) }
            verify(VerifyMode.not) { f.avs.answerCall(any(), any(), any(), any()) }
            verifySuspend(VerifyMode.not) { f.repository.joinMlsConference(any(), any(), any()) }
        } finally {
            manager.cancelJobs()
        }
    }

    @Test
    fun mlsJoinRejectionNeverStartsAvs() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher(), mls = true)
        everySuspend { f.repository.joinMlsConference(any(), any(), any()) } returns Either.Left(CoreFailure.Unknown(null))
        val manager = f.manager()
        assertFailsWith<CallStartException> { manager.start(ConversationTypeCalling.ConferenceMls) }
        assertEquals(CallStatus.CLOSED, f.metadata?.callStatus)
        verify(VerifyMode.exactly(0)) { f.avs.startCall(any(), any(), any(), any(), any(), any()) }
        verifySuspend(VerifyMode.exactly(0)) { f.repository.leaveMlsConference(any()) }
        manager.cancelJobs()
    }

    @Test
    fun nativeRejectionAfterMlsJoinLeavesConference() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher(), mls = true)
        every { f.avs.startCall(any(), any(), any(), any(), any(), any()) } returns -1
        val manager = f.manager()
        assertFailsWith<CallStartException> { manager.start(ConversationTypeCalling.ConferenceMls) }
        verifySuspend(VerifyMode.exactly(1)) { f.repository.leaveMlsConference(CONVERSATION) }
        assertEquals(CallStatus.CLOSED, f.metadata?.callStatus)
        manager.cancelJobs()
    }

    @Test
    fun startWaitsForReadinessBeforeCreatingRow() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher(), ready = false)
        val manager = f.manager()
        val start = launch { manager.start() }
        runCurrent()
        assertNull(f.metadata)
        verify(VerifyMode.exactly(0)) { f.avs.startCall(any(), any(), any(), any(), any(), any()) }
        f.callbacks.onReady(0)
        start.join()
        assertEquals(CallStatus.STARTED, f.metadata?.callStatus)
        verify(VerifyMode.exactly(1)) { f.avs.startCall(any(), any(), any(), any(), any(), any()) }
        manager.cancelJobs()
    }

    @Test
    fun cancelledMeetingDoesNotPersistMissedCall() = verifyClose(CallClosedReason.CANCELLED, CallStatus.MISSED)

    @Test
    fun meetingClosedWithoutJoiningDoesNotPersistMissedCall() = verifyClose(CallClosedReason.NORMAL, CallStatus.CLOSED)

    @Test
    fun callAnsweredElsewhereDoesNotPersistMissedCallWhenClosed() = runTest {
        for (type in listOf(Conversation.Type.OneOnOne, Conversation.Type.Group.Regular)) {
            val fixture = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
            fixture.metadata = TestCall.oneOnOneCallMetadata().copy(callStatus = CallStatus.INCOMING, conversationType = type)
            val manager = fixture.manager()
            try {
                manager.waitUntilInitialized()
                fixture.callbacks.onClosedCall(CallClosedReason.ANSWERED_ELSEWHERE.avsValue, "call@example.com", 1u, "caller@example.com", "client")
                runCurrent()

                assertEquals(true, fixture.metadata?.callAnsweredElsewhere)
                assertEquals(if (type is Conversation.Type.Group) CallStatus.STILL_ONGOING else CallStatus.CLOSED, fixture.metadata?.callStatus)
                verifySuspend(VerifyMode.not) { fixture.repository.persistMissedCall(CONVERSATION) }

                fixture.callbacks.onClosedCall(CallClosedReason.NORMAL.avsValue, "call@example.com", 1u, "caller@example.com", "client")
                runCurrent()

                assertEquals(CallStatus.CLOSED, fixture.metadata?.callStatus)
                verifySuspend(VerifyMode.not) { fixture.repository.persistMissedCall(CONVERSATION) }
            } finally {
                manager.cancelJobs()
            }
        }
    }

    @Test
    fun missedCallbackPersistsTheStartWithoutAnIncomingCallOrPresentation() = runTest {
        val fixture = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
        val journal = mock<CallSignalStore>()
        val source = missedSource()
        everySuspend { journal.signals() } returns listOf(source)
        everySuspend { journal.deferMissedCall(any()) } returns Unit
        everySuspend { journal.flushMissedCalls(any()) } returns Unit
        val manager = fixture.manager()
        manager.attachSignalJournal(journal)
        try {
            manager.waitUntilInitialized()
            fixture.callbacks.onMissedCall("call@example.com", 1u, "caller@example.com", false)
            runCurrent()
            verifySuspend(VerifyMode.exactly(1)) { journal.deferMissedCall(source.missedCallSource()) }
            verifySuspend(VerifyMode.not) { journal.flushMissedCalls(any()) }
            manager.reportCallHistorySyncState(true)
            runCurrent()
            verifySuspend(VerifyMode.exactly(1)) { journal.flushMissedCalls(any()) }
            verifySuspend(VerifyMode.not) { fixture.repository.persistMissedCall(any()) }
        } finally {
            manager.cancelJobs()
        }
    }

    @Test
    fun failedMissedWriteDoesNotClearSignalsAndSuccessfulRetryUsesTheSameStart() = runTest {
        val fixture = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
        fixture.metadata = TestCall.oneOnOneCallMetadata().copy(callStatus = CallStatus.INCOMING, establishedTime = null)
        val journal = mock<CallSignalStore>()
        val source = missedSource()
        everySuspend { journal.signals() } returns listOf(source)
        everySuspend { journal.presentations() } returns listOf(CallPresentationRecord(source.id, "call", "example.com", 1000, true, false))
        var fail = true
        everySuspend { journal.deferMissedCall(any()) } returns Unit
        everySuspend { journal.flushMissedCalls(any()) } calls {
            check(!fail) { "database unavailable" }
        }
        everySuspend { journal.closed(any(), any(), any(), any(), any()) } returns source.id
        val manager = fixture.manager()
        manager.reportCallHistorySyncState(true)
        runCurrent()
        manager.attachSignalJournal(journal)
        try {
            manager.waitUntilInitialized()
            fixture.callbacks.onClosedCall(CallClosedReason.CANCELLED.avsValue, "call@example.com", 1u, "caller@example.com", "client")
            runCurrent()
            verifySuspend(VerifyMode.exactly(1)) { journal.closed("call", "example.com", CallClosedReason.CANCELLED.avsValue, null, any()) }
            fail = false
            fixture.callbacks.onClosedCall(CallClosedReason.CANCELLED.avsValue, "call@example.com", 1u, "caller@example.com", "client")
            runCurrent()
            verifySuspend(VerifyMode.exactly(2)) { journal.flushMissedCalls(any()) }
            verifySuspend(VerifyMode.exactly(1)) { journal.closed(any(), any(), any(), any(), any()) }
            verifySuspend(VerifyMode.not) { fixture.repository.persistMissedCall(any()) }
        } finally {
            manager.cancelJobs()
        }
    }

    @Test
    fun catchUpStartingWhileCallbackIsBeingStoredDefersHistoryAgain() = runTest {
        val fixture = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
        val journal = mock<CallSignalStore>(MockMode.autoUnit)
        val stored = kotlinx.coroutines.CompletableDeferred<Unit>()
        everySuspend { journal.signals() } returns listOf(missedSource())
        everySuspend { journal.deferMissedCall(any()) } calls { stored.await() }
        val manager = fixture.manager()
        manager.attachSignalJournal(journal)
        try {
            manager.waitUntilInitialized()
            manager.reportCallHistorySyncState(true)
            runCurrent()
            fixture.callbacks.onMissedCall("call@example.com", 1u, "caller@example.com", false)
            runCurrent()
            manager.reportCallHistorySyncState(false)
            stored.complete(Unit)
            runCurrent()
            verifySuspend(VerifyMode.exactly(1)) { journal.flushMissedCalls(any()) } // Only the first Live transition.
            manager.reportCallHistorySyncState(true)
            runCurrent()
            verifySuspend(VerifyMode.exactly(1)) { journal.flushMissedCalls(any()) } // The first call was already verified.
        } finally { manager.cancelJobs() }
    }

    @Test
    fun missedCallbackWaitsForCatchUpIncludingLaterAnswerOrRejection() = runTest {
        val self = QualifiedIDEntity("self", "example.com")
        val conversation = QualifiedIDEntity("call", "example.com")
        for ((response, closed) in listOf("SETUP", "REJECT", null).flatMap { response -> listOf(response to false, response to true) }) {
            withTestUserDatabase(self) { database ->
                database.builder.userDAO.insertOrIgnoreIncompleteUsers(listOf(self, conversation))
                database.builder.conversationDAO.insertConversation(historyConversation())
                val journal = CallSignalJournal(database.builder)
                val start = ReceivedCallEvent(
                    payload = """{"version":"3.0","type":"SETUP","resp":false,"sessid":"session","sdp":"v=0"}""",
                    conversationId = conversation, senderId = conversation, senderClientId = "caller-client",
                    time = Clock.System.now() - 90.seconds, isGroup = false, isMLS = false, messageId = "expired-start",
                )
                journal.append(start)
                if (closed) journal.incoming(
                    com.wire.kalium.logic.sync.receiving.IncomingCallReference(conversation, conversation, "caller-client", start.time.epochSeconds),
                    true, false, "test",
                )
                val fixture = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
                fixture.metadata = TestCall.oneOnOneCallMetadata().copy(callStatus = CallStatus.INCOMING, establishedTime = null)
                val manager = fixture.manager()
                manager.attachSignalJournal(journal)
                try {
                    manager.waitUntilInitialized()
                    if (closed) fixture.callbacks.onClosedCall(
                        CallClosedReason.CANCELLED.avsValue, "call@example.com", start.time.epochSeconds.toUInt(), "caller@example.com", "caller-client",
                    ) else fixture.callbacks.onMissedCall("call@example.com", start.time.epochSeconds.toUInt(), "caller@example.com", false)
                    runCurrent()
                    assertNull(database.builder.messageDAO.getMessageById("missed-call:expired-start", conversation))
                    if (response != null) journal.append(start.copy(
                        messageId = "other-device", senderId = self, senderClientId = "laptop", time = start.time + 5.seconds,
                        payload = """{"version":"3.0","type":"$response","resp":${response == "SETUP"},"sessid":"laptop-session","sdp":"v=0"}""",
                    ))
                    // Interrupted or failed catch-up must not finalize the pending callback.
                    manager.reportCallHistorySyncState(false)
                    runCurrent()
                    assertNull(database.builder.messageDAO.getMessageById("missed-call:expired-start", conversation))
                    manager.reportCallHistorySyncState(true)
                    runCurrent()
                    val message = database.builder.messageDAO.getMessageById("missed-call:expired-start", conversation)
                    assertEquals(response == null, message != null)
                    manager.reportCallHistorySyncState(true)
                    runCurrent()
                    assertEquals(message, database.builder.messageDAO.getMessageById("missed-call:expired-start", conversation))
                } finally { manager.cancelJobs() }
            }
        }
    }

    private fun historyConversation() = ConversationEntity(
        id = QualifiedIDEntity("call", "example.com"), name = "Conversation", type = ConversationEntity.Type.ONE_ON_ONE,
        teamId = null, protocolInfo = ConversationEntity.ProtocolInfo.Proteus, creatorId = "call",
        lastNotificationDate = null, lastModifiedDate = Instant.DISTANT_PAST, lastReadDate = Instant.DISTANT_PAST,
        access = emptyList(), accessRole = emptyList(), receiptMode = ConversationEntity.ReceiptMode.DISABLED,
        messageTimer = null, userMessageTimer = null, archived = false, archivedInstant = null,
        mlsVerificationStatus = ConversationEntity.VerificationStatus.NOT_VERIFIED,
        proteusVerificationStatus = ConversationEntity.VerificationStatus.NOT_VERIFIED,
        legalHoldStatus = ConversationEntity.LegalHoldStatus.DISABLED, channelAccess = null, channelAddPermission = null,
        wireCell = null, historySharingRetentionSeconds = 0,
    )

    // The mapper fixture maps both native IDs to CONVERSATION.
    private fun missedSource() = CallSignalRecord(
        "journal-id", "start-message", "call", "example.com", "call", "example.com", "client",
        """{"type":"SETUP","resp":false,"sessid":"call"}""", 1000, false, false, 1000, ready = true,
    )

    private fun verifyClose(reason: CallClosedReason, expectedStatus: CallStatus) = runTest {
        val cases = listOf(
            Conversation.Type.Group.Meeting to false,
            Conversation.Type.Group.Regular to true,
            Conversation.Type.OneOnOne to true,
            null to (reason == CallClosedReason.CANCELLED)
        )
        for ((type, persistMissedCall) in cases) {
            val fixture = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
            fixture.metadata = type?.let {
                TestCall.oneOnOneCallMetadata().copy(
                    callStatus = CallStatus.INCOMING,
                    establishedTime = null,
                    conversationType = it,
                    callRoute = when (it) {
                        Conversation.Type.Group.Meeting -> ConversationTypeForCall.ConferenceMls
                        Conversation.Type.Group.Regular -> ConversationTypeForCall.Conference
                        else -> ConversationTypeForCall.OneOnOne
                    },
                    protocol = if (it == Conversation.Type.Group.Meeting) Conversation.ProtocolInfo.MLS(
                        GroupID("meeting"),
                        Conversation.ProtocolInfo.MLSCapable.GroupState.ESTABLISHED,
                        1uL,
                        Instant.DISTANT_PAST,
                        CipherSuite.fromTag(1)
                    ) else Conversation.ProtocolInfo.Proteus
                )
            }
            val manager = fixture.manager()
            try {
                manager.waitUntilInitialized()
                fixture.callbacks.onClosedCall(reason.avsValue, "call@example.com", 1u, "caller@example.com", "client")
                runCurrent()

                verifySuspend(VerifyMode.exactly(if (persistMissedCall) 1 else 0)) {
                    fixture.repository.persistMissedCall(CONVERSATION)
                }
                verifySuspend(VerifyMode.exactly(1)) {
                    fixture.repository.updateCallStatusById(CONVERSATION, expectedStatus)
                }
                if (type == Conversation.Type.Group.Meeting) {
                    verifySuspend(VerifyMode.exactly(1)) { fixture.repository.leaveMlsConference(CONVERSATION) }
                }
            } finally {
                manager.cancelJobs()
            }
        }
    }

    @Test
    fun acceptedAnswerPreservesExistingConference() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
        f.metadata = TestCall.oneOnOneCallMetadata().copy(callStatus = CallStatus.STILL_ONGOING)
        val manager = f.manager()
        manager.answerCall(CONVERSATION, false, false)
        assertEquals(CallStatus.STILL_ONGOING, f.metadata?.callStatus)
        verify(VerifyMode.exactly(1)) { f.avs.answerCall(any(), any(), any(), any()) }
        manager.cancelJobs()
    }

    @Test
    fun rejectedAnswerPropagatesWithoutClosingRemoteConference() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
        f.metadata = TestCall.oneOnOneCallMetadata().copy(callStatus = CallStatus.STILL_ONGOING)
        every { f.avs.answerCall(any(), any(), any(), any()) } returns -1
        val manager = f.manager()
        assertFailsWith<IllegalStateException> { manager.answerCall(CONVERSATION, false, false) }
        assertEquals(CallStatus.STILL_ONGOING, f.metadata?.callStatus)
        verify(VerifyMode.exactly(0)) { f.avs.endCall(any(), any()) }
        manager.cancelJobs()
    }

    @Test
    fun rejectedMlsAnswerPropagatesWithoutSubmittingAvs() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler).testKaliumDispatcher())
        f.metadata = TestCall.oneOnOneCallMetadata().copy(
            callStatus = CallStatus.INCOMING,
            callRoute = ConversationTypeForCall.ConferenceMls,
            protocol = Conversation.ProtocolInfo.MLS(
                GroupID("group"), Conversation.ProtocolInfo.MLSCapable.GroupState.ESTABLISHED,
                1uL, Instant.DISTANT_PAST, CipherSuite.fromTag(1)
            )
        )
        everySuspend { f.repository.joinMlsConference(any(), any(), any()) } returns Either.Left(CoreFailure.Unknown(null))
        val manager = f.manager()
        assertFailsWith<IllegalStateException> { manager.answerCall(CONVERSATION, false, false) }
        verifySuspend(VerifyMode.exactly(1)) { f.repository.joinMlsConference(any(), any(), any()) }
        verify(VerifyMode.exactly(0)) { f.avs.answerCall(any(), any(), any(), any()) }
        verifySuspend(VerifyMode.exactly(0)) { f.repository.leaveMlsConference(any()) }
        manager.cancelJobs()
    }

    private suspend fun CallManager.start(route: ConversationTypeCalling = ConversationTypeCalling.OneOnOne) =
        startCall(CONVERSATION, CallType.AUDIO, route, false, false)

    private class Fixture(
        private val dispatcher: KaliumDispatcher,
        private val mls: Boolean = false,
        private val ready: Boolean = true,
        private val group: Boolean = false
    ) {
        val avs = mock<AppleAvsBridge>(MockMode.autoUnit)
        val repository = mock<CallRepository>(MockMode.autoUnit)
        val routes = mock<GetCallConversationTypeProvider>()
        val config = mock<UserConfigRepository>()
        var metadata: CallMetadata? = null
        private var nextCallId = 0
        lateinit var callbacks: AppleAvsCallbacks
        private val client = mock<CurrentClientIdProvider>()
        private val federated = mock<FederatedIdMapper>()
        val qualified = mock<QualifiedIdMapper>()
        private val network = mock<NetworkStateObserver>()

        init {
            everySuspend { client() } returns ClientId("client").right()
            everySuspend { federated.parseToFederatedId(any<QualifiedID>()) } calls {
                val id = it.arg<QualifiedID>(0)
                "${id.value}@${id.domain}"
            }
            every { qualified.fromStringToQualifiedID(any()) } returns CONVERSATION
            every { avs.userHandle(any(), any(), any()) } calls {
                callbacks = it.arg(2)
                if (ready) callbacks.onReady(0)
                HANDLE
            }
            every { avs.answerCall(any(), any(), any(), any()) } returns 0
            every { avs.startCall(any(), any(), any(), any(), any(), any()) } returns 0
            every { repository.getCallMetadata(any()) } calls { metadata }
            everySuspend { repository.createCall(any(), any(), any(), any(), any(), any(), any()) } calls {
                metadata = TestCall.oneOnOneCallMetadata().copy(
                    localCallId = "call-${nextCallId++}",
                    callStatus = it.arg(2),
                    callRoute = it.arg(1),
                    conversationType = if (group) Conversation.Type.Group.Regular else Conversation.Type.OneOnOne,
                    protocol = if (mls) Conversation.ProtocolInfo.MLS(
                        GroupID("group"), Conversation.ProtocolInfo.MLSCapable.GroupState.ESTABLISHED,
                        1uL, Instant.DISTANT_PAST, CipherSuite.fromTag(1)
                    ) else Conversation.ProtocolInfo.Proteus
                )
            }
            everySuspend { repository.updateIsAnsweredElsewhere(any()) } calls {
                metadata = metadata?.copy(callAnsweredElsewhere = true)
            }
            everySuspend { repository.updateCallStatusById(any(), any()) } calls {
                metadata = metadata?.copy(callStatus = it.arg(1))
            }
            everySuspend { repository.closeStartedCallIfCurrent(any(), any()) } calls {
                val current = metadata
                if (current?.callStatus == CallStatus.STARTED && current.localCallId == it.arg<String>(1)) {
                    metadata = current.copy(callStatus = CallStatus.CLOSED)
                }
            }
            everySuspend { repository.joinMlsConference(any(), any(), any()) } calls {
                it.arg<suspend () -> Unit>(1)()
                Unit.right()
            }
            every { network.observeNetworkState() } returns MutableStateFlow(NetworkState.ConnectedWithInternet)
        }

        fun pauseJoin(): CompletableDeferred<Unit> {
            val resume = CompletableDeferred<Unit>()
            everySuspend { repository.joinMlsConference(any(), any(), any()) } calls {
                resume.await()
                it.arg<suspend () -> Unit>(1)()
                Unit.right()
            }
            return resume
        }

        fun manager() = CallManagerImpl(
            repository, client, mock(), mock(), CallMapperImpl(qualified), federated, qualified,
            VideoStateCheckerImpl(), mock(MockMode.autoUnit), mock(MockMode.autoUnit), network, routes, config, KaliumConfigs(),
            mock(MockMode.autoUnit), mock(MockMode.autoUnit), mock(MockMode.autoUnit), UserId("self", "example.com"),
            kaliumDispatchers = dispatcher, avs = avs
        )
    }

    private companion object {
        const val HANDLE = 42u
        val CONVERSATION = ConversationId("call", "example.com")
    }
}
