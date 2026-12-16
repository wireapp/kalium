/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.logic.sync.receiving

import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.UserAvailabilityStatusEntity
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import com.wire.kalium.persistence.dao.message.MessageEntityContent
import com.wire.kalium.persistence.withTestUserDatabase
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.Duration.Companion.seconds

class AppleMissedCallPersistenceTest {
    @Test
    fun extensionPersistsMissedConferenceWithoutRingingForMutedOrAwayUsers() = runTest(timeout = TEST_TIMEOUT) {
        for (muted in listOf(false, true)) {
            withTestUserDatabase(SELF) { database ->
                val db = database.builder
                db.userDAO.insertOrIgnoreIncompleteUsers(listOf(SELF, SENDER))
                db.userDAO.updateUserAvailabilityStatus(SELF, if (muted) UserAvailabilityStatusEntity.NONE else UserAvailabilityStatusEntity.AWAY)
                db.conversationDAO.insertConversation(conversation().copy(
                    type = ConversationEntity.Type.GROUP,
                    mutedStatus = if (muted) ConversationEntity.MutedStatus.ALL_MUTED else ConversationEntity.MutedStatus.ALL_ALLOWED,
                ))
                val start = event("start", "GROUPSTART")
                val end = event("end", "CONFEND").copy(time = start.time)
                val journal = CallSignalJournal(db)
                val source = journal.append(start)
                journal.append(end)
                val results = evaluateCallingEvents(listOf(start, end), UserId(SELF.value, SELF.domain), "abc123", db)
                assertEquals(listOf(ReceivedCallType.MISSED), results.map { it.type })
                assertFalse(results.single().shouldNotify)
                val message = assertNotNull(db.messageDAO.getMessageById("missed-call:start", CONVERSATION))
                assertEquals(MessageEntityContent.MissedCall, message.content)
                assertTrue(journal.historySignals().isEmpty())
                // An app callback queued before the extension outcome uses the same message identity.
                assertTrue(CallSignalJournal(db).persistMissedCall(source.missedCallSource(), SELF))
                assertEquals(message, db.messageDAO.getMessageById("missed-call:start", CONVERSATION))
            }
        }
    }

    @Test
    fun lateOneToOneStartPersistsMissedCallWithoutCallKit() = runTest(timeout = TEST_TIMEOUT) {
        withTestUserDatabase(SELF) { database ->
            val db = database.builder
            db.userDAO.insertOrIgnoreIncompleteUsers(listOf(SELF, SENDER))
            db.conversationDAO.insertConversation(conversation())
            val start = event("late-start", "SETUP").copy(
                payload = """{"version":"3.0","type":"SETUP","sessid":"late-call","resp":false,"sdp":"v=0","props":{"videosend":"false"}}""",
                time = Clock.System.now() - 90.seconds,
                isGroup = false,
                isMLS = false,
            )
            val journal = CallSignalJournal(db)
            journal.append(start)
            val results = evaluateCallingEvents(listOf(start), UserId(SELF.value, SELF.domain), "abc123", db)
            assertEquals(listOf(ReceivedCallType.MISSED), results.map { it.type })
            assertNotNull(db.messageDAO.getMessageById("missed-call:late-start", CONVERSATION))
            assertTrue(journal.signals().isEmpty())
        }
    }

    @Test
    fun delayedAnswerOrRejectionOnAnotherDeviceDoesNotBecomeMissed() = runTest(timeout = TEST_TIMEOUT) {
        for (type in listOf("SETUP", "REJECT")) {
            withTestUserDatabase(SELF) { database ->
                val db = database.builder
                db.userDAO.insertOrIgnoreIncompleteUsers(listOf(SELF, SENDER))
                db.conversationDAO.insertConversation(conversation())
                val start = oneToOneStart("answered-start")
                val answer = start.copy(
                    messageId = "handled", senderId = SELF, senderClientId = "other-client", time = start.time + 5.seconds,
                    payload = """{"version":"3.0","type":"$type","sessid":"other-device-session","resp":${type == "SETUP"},"sdp":"v=0"}""",
                )
                val end = start.copy(
                    messageId = "end", time = start.time + 10.seconds,
                    payload = """{"version":"3.0","type":"CANCEL","sessid":"late-call","resp":false}""",
                )
                val journal = CallSignalJournal(db)
                val source = journal.append(start)
                journal.append(answer)
                journal.append(end)
                // The app's missed callback must also respect the already received own-device response.
                assertFalse(journal.persistMissedCall(source.missedCallSource(), SELF))
                val results = evaluateCallingEvents(listOf(start, answer, end), UserId(SELF.value, SELF.domain), "abc123", db)
                assertTrue(results.none { it.type == ReceivedCallType.MISSED })
                assertNull(db.messageDAO.getMessageById("missed-call:answered-start", CONVERSATION))
            }
        }
    }

    @Test
    fun delayedConferenceWaitsForEndBeforeRecordingMissedCall() = runTest(timeout = TEST_TIMEOUT) {
        withTestUserDatabase(SELF) { database ->
            val db = database.builder
            db.userDAO.insertOrIgnoreIncompleteUsers(listOf(SELF, SENDER))
            db.conversationDAO.insertConversation(conversation().copy(type = ConversationEntity.Type.GROUP))
            val start = event("late-conference", "GROUPSTART").copy(time = Clock.System.now() - 90.seconds)
            val journal = CallSignalJournal(db)
            journal.append(start)
            val self = UserId(SELF.value, SELF.domain)
            val first = evaluateCallingEvents(listOf(start), self, "abc123", db)
            assertTrue(first.none { it.type == ReceivedCallType.MISSED })
            assertNull(db.messageDAO.getMessageById("missed-call:late-conference", CONVERSATION))
            assertEquals(1, journal.signals().size)
            val end = event("conference-end", "CONFEND")
            journal.append(end)
            val second = evaluateCallingEvents(listOf(start, end), self, "abc123", db)
            assertEquals(1, second.count { it.type == ReceivedCallType.MISSED })
            assertNotNull(db.messageDAO.getMessageById("missed-call:late-conference", CONVERSATION))
            assertTrue(journal.historySignals().isEmpty())
            val replay = CallSignalJournal(db)
            val next = replay.append(event("next", "CONFSTART", session = "next-session"))
            val pendingEnd = replay.signals().first()
            assertEquals(end.payload, pendingEnd.payload)
            assertEquals(listOf(pendingEnd.id, next.id), replay.signals().map { it.id })
            replay.submitted(pendingEnd.id, "engine")
            assertEquals(listOf(next.id), replay.signals().map { it.id })
        }
    }

    @Test
    fun startAndCancellationReceivedTogetherPersistEvenWithoutNativeMissedCallback() = runTest(timeout = TEST_TIMEOUT) {
        withTestUserDatabase(SELF) { database ->
            val db = database.builder
            db.userDAO.insertOrIgnoreIncompleteUsers(listOf(SELF, SENDER))
            db.conversationDAO.insertConversation(conversation())
            val start = oneToOneStart("cancelled-start").copy(time = Clock.System.now() - 10.seconds)
            val end = start.copy(
                messageId = "cancelled-end", time = start.time,
                payload = """{"version":"3.0","type":"CANCEL","sessid":"late-call","resp":false}""",
            )
            val journal = CallSignalJournal(db)
            journal.append(start)
            journal.append(end)
            val results = evaluateCallingEvents(listOf(start, end), UserId(SELF.value, SELF.domain), "abc123", db)
            assertEquals(listOf(ReceivedCallType.MISSED), results.map { it.type })
            assertNotNull(db.messageDAO.getMessageById("missed-call:cancelled-start", CONVERSATION))
            assertTrue(journal.signals().isEmpty())
        }
    }

    @Test
    fun ownConferenceAnswerOverridesTheLightweightMissedVerdict() = runTest(timeout = TEST_TIMEOUT) {
        withTestUserDatabase(SELF) { database ->
            val db = database.builder
            db.userDAO.insertOrIgnoreIncompleteUsers(listOf(SELF, SENDER))
            db.conversationDAO.insertConversation(conversation().copy(type = ConversationEntity.Type.GROUP))
            val start = event("answered-conference", "GROUPSTART").copy(time = Clock.System.now() - 10.seconds)
            val answer = start.copy(
                messageId = "conference-answer", time = start.time + 1.seconds, senderId = SELF, senderClientId = "other-client",
                payload = """{"version":"3.0","type":"GROUPSTART","sessid":"call","resp":true}""",
            )
            val end = event("answered-end", "CONFEND")
            val journal = CallSignalJournal(db)
            val source = journal.append(start)
            journal.submitted(source.id, "engine")
            val presentation = assertNotNull(journal.incoming(
                IncomingCallReference(CONVERSATION, SENDER, start.senderClientId, start.time.epochSeconds), true, false, "engine"
            ))
            journal.deferMissedCall(assertNotNull(presentation.missedCallSource))
            journal.append(answer)
            val ongoing = evaluateCallingEvents(listOf(start, answer), UserId(SELF.value, SELF.domain), "abc123", db)
            assertTrue(ongoing.none { it.type == ReceivedCallType.MISSED })
            assertEquals(2, journal.signals().size) // Keep the ongoing conference available to the full engine.
            journal.append(end)
            val results = evaluateCallingEvents(listOf(start, answer, end), UserId(SELF.value, SELF.domain), "abc123", db)
            assertTrue(results.none { it.type == ReceivedCallType.MISSED })
            // The resumed engine closes the old ringing presentation after submitting CONFEND.
            journal.submitted(journal.signals().single().id, "engine")
            val resumed = journal.presentations().single()
            assertEquals(presentation.id, resumed.id)
            resumed.missedCallSource?.let { journal.deferMissedCall(it) }
            journal.flushMissedCalls(SELF)
            assertNull(db.messageDAO.getMessageById("missed-call:answered-conference", CONVERSATION))
        }
    }

    @Test
    fun conferenceEndAfterRetentionUsesStoredIdentityAndOtherDeviceAnswer() = runTest(timeout = TEST_TIMEOUT) {
        for ((startType, isGroup) in listOf("GROUPSTART" to true, "CONFSTART" to false)) {
            for (answered in listOf(false, true)) {
                withTestUserDatabase(SELF) { database ->
                    val db = database.builder
                    db.userDAO.insertOrIgnoreIncompleteUsers(listOf(SELF, SENDER))
                    db.conversationDAO.insertConversation(conversation().copy(
                        type = if (isGroup) ConversationEntity.Type.GROUP else ConversationEntity.Type.ONE_ON_ONE,
                        mutedStatus = ConversationEntity.MutedStatus.ALL_MUTED,
                    ))
                    val start = event("long-conference", startType).copy(isGroup = isGroup)
                    val answer = start.copy(
                        messageId = "laptop-answer", senderId = SELF, senderClientId = "laptop", time = start.time + 1.seconds,
                        payload = """{"version":"3.0","type":"$startType","sessid":"call","resp":true}""",
                    )
                    val firstBatch = if (answered) listOf(start, answer) else listOf(start)
                    val journal = CallSignalJournal(db)
                    firstBatch.forEach { journal.append(it) }
                    evaluateCallingEvents(firstBatch, UserId(SELF.value, SELF.domain), "abc123", db)
                    assertNull(db.messageDAO.getMessageById("missed-call:long-conference", CONVERSATION))
                    assertEquals(firstBatch.size, journal.historySignals().size) // Keep own-device participation until CONFEND.
                    val state = assertNotNull(db.metadataDAO.getSerializable(CallSignalJournal.KEY, CallSignalJournalState.serializer()))
                    db.metadataDAO.putSerializable(CallSignalJournal.KEY, state.copy(signals = state.signals.map {
                        it.copy(storedAtMillis = Clock.System.now().toEpochMilliseconds() - 300_000, timeMillis = it.timeMillis - 300_000)
                    }), CallSignalJournalState.serializer())
                    val reopened = CallSignalJournal(db)
                    assertTrue(reopened.signals().isEmpty()) // Expired payloads must not be replayed to AVS.
                    val end = event("long-end", "CONFEND").copy(isGroup = isGroup)
                    reopened.append(end)
                    val result = evaluateCallingEvents(listOf(end), UserId(SELF.value, SELF.domain), "abc123", db)
                    assertEquals(if (answered) 0 else 1, result.count { it.type == ReceivedCallType.MISSED })
                    val message = db.messageDAO.getMessageById("missed-call:long-conference", CONVERSATION)
                    assertEquals(!answered, message != null)
                    assertTrue(reopened.historySignals().isEmpty())
                    reopened.append(end)
                    evaluateCallingEvents(listOf(end), UserId(SELF.value, SELF.domain), "abc123", db)
                    assertEquals(message, db.messageDAO.getMessageById("missed-call:long-conference", CONVERSATION))
                }
            }
        }
    }

    @Test
    fun answeredConferenceDoesNotBecomeMissedWhenAppTimesOutAfterExtensionCleanup() = runTest(timeout = TEST_TIMEOUT) {
        withTestUserDatabase(SELF) { database ->
            val db = database.builder
            db.userDAO.insertOrIgnoreIncompleteUsers(listOf(SELF, SENDER))
            db.conversationDAO.insertConversation(conversation())
            val start = event("answered-before-timeout", "CONFSTART").copy(isGroup = false)
            val answer = start.copy(
                messageId = "other-device-answer", senderId = SELF, senderClientId = "laptop", time = start.time + 1.seconds,
                payload = """{"version":"3.0","type":"CONFSTART","sessid":"call","resp":true}""",
            )
            val end = start.copy(
                messageId = "conference-ended", time = start.time + 60.seconds,
                payload = """{"version":"3.0","type":"CONFEND","sessid":"call","resp":false}""",
            )
            val journal = CallSignalJournal(db)
            val source = journal.append(start).missedCallSource()
            journal.append(answer)
            evaluateCallingEvents(listOf(start, answer), UserId(SELF.value, SELF.domain), "abc123", db)
            journal.append(end)
            evaluateCallingEvents(listOf(end), UserId(SELF.value, SELF.domain), "abc123", db)
            assertTrue(journal.historySignals().isEmpty())
            // The suspended app resumes after the NSE has removed the answered call's signaling.
            // Its delayed close callback still holds the original presentation identity.
            val resumed = CallSignalJournal(db)
            resumed.deferMissedCall(source)
            resumed.flushMissedCalls(SELF)
            assertNull(db.messageDAO.getMessageById("missed-call:answered-before-timeout", CONVERSATION))
            assertFalse(resumed.persistMissedCall(source, SELF))
            // The outcome belongs to this call, not every later call in the conversation.
            val next = resumed.append(oneToOneStart("later-missed-call"))
            assertTrue(resumed.persistMissedCall(next.missedCallSource(), SELF))
        }
    }

    private fun oneToOneStart(id: String) = event(id, "SETUP").copy(
        payload = """{"version":"3.0","type":"SETUP","sessid":"late-call","resp":false,"sdp":"v=0","props":{"videosend":"false"}}""",
        time = Clock.System.now() - 90.seconds,
        isGroup = false,
        isMLS = false,
    )

    private fun event(id: String, type: String, session: String = "call") = ReceivedCallEvent(
        payload = """{"version":"3.0","type":"$type","sessid":"$session","resp":false}""",
        conversationId = CONVERSATION, senderId = SENDER, senderClientId = "def456",
        time = Clock.System.now() - 1.seconds, isGroup = true, isMLS = true, messageId = id,
    )

    private fun conversation() = ConversationEntity(
        id = CONVERSATION, name = "Conversation", type = ConversationEntity.Type.ONE_ON_ONE,
        teamId = null, protocolInfo = ConversationEntity.ProtocolInfo.Proteus, creatorId = SENDER.value,
        lastNotificationDate = null, lastModifiedDate = Instant.DISTANT_PAST, lastReadDate = Instant.DISTANT_PAST,
        access = emptyList(), accessRole = emptyList(), receiptMode = ConversationEntity.ReceiptMode.DISABLED,
        messageTimer = null, userMessageTimer = null, archived = false, archivedInstant = null,
        mlsVerificationStatus = ConversationEntity.VerificationStatus.NOT_VERIFIED,
        proteusVerificationStatus = ConversationEntity.VerificationStatus.NOT_VERIFIED,
        legalHoldStatus = ConversationEntity.LegalHoldStatus.DISABLED, channelAccess = null, channelAddPermission = null,
        wireCell = null, historySharingRetentionSeconds = 0,
    )

    private companion object {
        val SELF = QualifiedIDEntity("self", "example.com")
        val SENDER = QualifiedIDEntity("caller", "example.com")
        val CONVERSATION = QualifiedIDEntity("conversation", "example.com")
    }
}
