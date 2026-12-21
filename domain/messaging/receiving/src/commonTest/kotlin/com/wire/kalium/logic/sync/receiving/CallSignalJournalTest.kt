/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.logic.sync.receiving

import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import com.wire.kalium.persistence.dao.message.MessageEntityContent
import kotlinx.coroutines.flow.first
import kotlin.test.assertFails
import kotlin.test.assertNotNull
import com.wire.kalium.persistence.TestUserDatabase
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.UserIDEntity
import com.wire.kalium.persistence.withTestUserDatabase
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class CallSignalJournalTest {

    @Test
    fun missedCallSurvivesProcessRestartAndJournalCleanupWithoutChangingMessageOrOrdering() = runTest {
        withJournal { journal, database ->
            database.builder.conversationDAO.insertConversation(conversation())
            val source = journal.append(start("missed"))
            assertTrue(journal.persistMissedCall(source.missedCallSource(), SELF))
            val message = assertNotNull(database.builder.messageDAO.getMessageById("missed-call:missed", CONVERSATION))
            assertEquals(MessageEntityContent.MissedCall, message.content)
            assertEquals(SENDER, message.senderUserId)
            val modified = database.builder.conversationDAO.getConversationById(CONVERSATION)?.lastModifiedDate
            // A crash before cleanup replays the same source through the other process.
            val app = CallSignalJournal(database.builder)
            assertTrue(app.persistMissedCall(source.missedCallSource(), SELF))
            app.completeNotification(source, setOf(source.id))
            // Even recreating the journal row must retain the original message identity.
            val replayed = app.append(start("missed"))
            assertTrue(app.persistMissedCall(replayed.missedCallSource(), SELF))
            assertEquals(listOf(message), database.builder.messageDAO.getMessagesByConversationAndVisibility(CONVERSATION, 10, 0).first())
            assertEquals(modified, database.builder.conversationDAO.getConversationById(CONVERSATION)?.lastModifiedDate)
        }
    }

    @Test
    fun missedCallIsStoredForMutedConversationButNotForMeetingOrSelfCall() = runTest {
        withJournal { journal, database ->
            database.builder.conversationDAO.insertConversation(conversation().copy(mutedStatus = ConversationEntity.MutedStatus.ALL_MUTED))
            val source = journal.append(start("muted"))
            assertTrue(journal.persistMissedCall(source.missedCallSource(), SELF))
            assertNotNull(database.builder.messageDAO.getMessageById("missed-call:muted", CONVERSATION))
            assertFalse(journal.persistMissedCall(source.copy(messageId = "self").missedCallSource(), SENDER))
            database.builder.conversationDAO.insertConversation(conversation().copy(type = ConversationEntity.Type.MEETING))
            assertFalse(journal.persistMissedCall(source.copy(messageId = "meeting").missedCallSource(), SELF))
            assertNull(database.builder.messageDAO.getMessageById("missed-call:self", CONVERSATION))
            assertNull(database.builder.messageDAO.getMessageById("missed-call:meeting", CONVERSATION))
        }
    }

    @Test
    fun presentationRetainsMissedCallIdentityAfterSignalingExpires() = runTest {
        withJournal { journal, database ->
            database.builder.conversationDAO.insertConversation(conversation())
            val source = journal.append(start("long-call"))
            val presentation = assertNotNull(journal.incoming(reference(), true, false, "engine"))
            val expired = source.copy(storedAtMillis = Clock.System.now().toEpochMilliseconds() - CallSignalJournal.SIGNAL_RETENTION_MS - 1)
            database.builder.metadataDAO.putSerializable(
                CallSignalJournal.KEY,
                CallSignalJournalState(listOf(expired), listOf(presentation)),
                CallSignalJournalState.serializer(),
            )
            val reopened = CallSignalJournal(database.builder)
            assertTrue(reopened.signals().isEmpty())
            val identity = assertNotNull(reopened.presentations().single().missedCallSource)
            assertTrue(reopened.persistMissedCall(identity, SELF))
            assertNotNull(database.builder.messageDAO.getMessageById("missed-call:long-call", CONVERSATION))
        }
    }

    @Test
    fun failedMissedCallWriteKeepsJournalAvailableForRetry() = runTest {
        withJournal { journal, database ->
            database.builder.conversationDAO.insertConversation(conversation())
            val source = journal.append(start("failed").copy(senderId = QualifiedIDEntity("unknown", "example.com")))
            assertFails { journal.persistMissedCall(source.missedCallSource(), SELF) }
            assertEquals(listOf(source), journal.signals())
            assertNull(database.builder.messageDAO.getMessageById("missed-call:failed", CONVERSATION))
            database.builder.userDAO.insertOrIgnoreIncompleteUsers(listOf(QualifiedIDEntity("unknown", "example.com")))
            assertTrue(journal.persistMissedCall(source.missedCallSource(), SELF))
        }
    }

    @Test
    fun deferredMissedCallSurvivesRestartAndWaitsForLaterOwnDeviceResponse() = runTest {
        withJournal { journal, database ->
            database.builder.conversationDAO.insertConversation(conversation())
            val source = journal.append(start("deferred", payload = """{"version":"3.0","type":"SETUP","resp":false,"sessid":"deferred","sdp":"v=0"}"""))
            journal.deferMissedCall(source.missedCallSource())
            val reopened = CallSignalJournal(database.builder)
            reopened.submitted(source.id, "engine")
            reopened.closed(CONVERSATION.value, CONVERSATION.domain, 4, "engine")
            assertEquals(listOf(source.id), reopened.signals().map { it.id })
            reopened.append(start("answer").copy(
                senderId = SELF, senderClientId = "laptop", time = CALL_TIME + 1.seconds,
                payload = """{"version":"3.0","type":"SETUP","resp":true,"sessid":"laptop","sdp":"v=0"}""",
            ))
            reopened.flushMissedCalls(SELF)
            assertNull(database.builder.messageDAO.getMessageById("missed-call:deferred", CONVERSATION))
        }
    }

    @Test
    fun failedDeferredWriteRetainsOutcomeForRetryAfterReopening() = runTest {
        withJournal { journal, database ->
            database.builder.conversationDAO.insertConversation(conversation())
            val unknown = QualifiedIDEntity("unknown", "example.com")
            val source = journal.append(start("retry-deferred").copy(senderId = unknown))
            journal.deferMissedCall(source.missedCallSource())
            assertFails { journal.flushMissedCalls(SELF) }
            assertNull(database.builder.messageDAO.getMessageById("missed-call:retry-deferred", CONVERSATION))
            database.builder.userDAO.insertOrIgnoreIncompleteUsers(listOf(unknown))
            CallSignalJournal(database.builder).flushMissedCalls(SELF)
            val stored = assertNotNull(database.builder.messageDAO.getMessageById("missed-call:retry-deferred", CONVERSATION))
            CallSignalJournal(database.builder).flushMissedCalls(SELF)
            assertEquals(stored, database.builder.messageDAO.getMessageById("missed-call:retry-deferred", CONVERSATION))
        }
    }

    @Test
    fun extensionCleanupOnlyRemovesEvaluatedSignalsOfTheCompletedSession() = runTest {
        withJournal { journal, _ ->
            val source = journal.append(start("old"))
            val presentation = journal.incoming(reference(), true, false, "engine")
            val cancel = journal.append(cancellation("old"))
            val next = journal.append(start("new").copy(time = CALL_TIME + 2.seconds))
            val unprocessed = journal.append(cancellation("old").copy(messageId = "not-evaluated"))
            journal.completeNotification(cancel, setOf(source.id, cancel.id, next.id))
            assertEquals(setOf(next.id, unprocessed.id), journal.signals().map { it.id }.toSet())
            assertEquals(listOf(presentation), journal.presentations()) // Only the app owns CallKit presentation.
        }
    }

    @Test
    fun conferenceEndSurvivesSuspensionUntilBothConsumersFinish() = runTest {
        for (appFirst in listOf(false, true)) withJournal { journal, database ->
            val end = journal.append(start("end", payload = """{"version":"3.0","type":"CONFEND","sessid":"old","resp":false}"""))
            if (appFirst) journal.submitted(end.id, "engine")
            journal.completeNotification(end, setOf(end.id))
            assertTrue(journal.historySignals().isEmpty())
            if (!appFirst) {
                val metadata = database.builder.metadataDAO
                val serializer = CallSignalJournalState.serializer()
                val state = checkNotNull(metadata.getSerializable(CallSignalJournal.KEY, serializer))
                val expired = state.signals.single().copy(storedAtMillis = 0)
                metadata.putSerializable(CallSignalJournal.KEY, state.copy(signals = listOf(expired)), serializer)
                assertEquals(end.payload, journal.signals().single().payload)
                journal.submitted(end.id, "engine")
            }
            assertTrue(journal.signals().isEmpty())
        }
    }

    @Test
    fun tiedStartsKeepOneIdentityAcrossAdaptersAndEngineGenerations() = runTest {
        withJournal { journal, _ ->
            val first = journal.append(start("first"))
            journal.append(start("second").copy(time = CALL_TIME + 500.milliseconds))

            assertEquals(first.id, journal.incomingSource(reference())?.id)
            assertTrue(journal.presentations().isEmpty()) // NSE lookup does not publish live call state.
            assertTrue(journal.signals().all { it.incomingGeneration == null })

            val presentation = checkNotNull(journal.incoming(reference(), true, false, "engine-one"))
            assertEquals(first.id, presentation.id)
            journal.submitted(first.id, "engine-one")
            repeat(2) {
                assertEquals(presentation, journal.incoming(reference(), true, false, "engine-one"))
                assertEquals(first.id, journal.incomingSource(reference())?.id)
            }
            assertEquals(presentation, journal.incoming(reference(), true, false, "engine-two"))
            assertEquals(listOf(presentation), journal.presentations())
        }
    }

    @Test
    fun terminalPresentationCannotAdvanceToATiedStartOnReplay() = runTest {
        withJournal { journal, database ->
            val first = journal.append(start("first"))
            journal.append(start("second"))
            journal.incoming(reference(), true, true, "engine-one")
            assertEquals(first.id, journal.closed(CONVERSATION.value, CONVERSATION.domain, 5))

            val reopened = CallSignalJournal(database.builder)
            for (generation in listOf("engine-one", "engine-two")) {
                assertEquals(first.id, reopened.incomingSource(reference())?.id)
                val replay = checkNotNull(reopened.incoming(reference(), true, true, generation))
                assertEquals(first.id, replay.id)
                assertFalse(replay.ringing)
                assertEquals(5, replay.endReason)
            }
            assertEquals(1, reopened.presentations().size)
        }
    }

    @Test
    fun fullEngineReplayClosesTheOldCallBeforeRestoringTheNewerPresentation() = runTest {
        withJournal { journal, database ->
            val first = journal.append(start("first"))
            journal.incoming(reference(), true, false, "engine-one")
            journal.closed(CONVERSATION.value, CONVERSATION.domain, 5)
            val nextTime = CALL_TIME + 2.seconds
            val next = journal.append(start("next").copy(time = nextTime))
            val nextReference = reference().copy(messageTimeSeconds = nextTime.epochSeconds)
            journal.incoming(nextReference, true, false, "engine-one")

            val reopened = CallSignalJournal(database.builder)
            assertFalse(checkNotNull(reopened.incoming(reference(), true, false, "engine-two")).ringing)
            assertEquals(first.id, reopened.closed(CONVERSATION.value, CONVERSATION.domain, 5))
            assertTrue(checkNotNull(reopened.incoming(nextReference, true, false, "engine-two")).ringing)
            assertEquals(next.id, reopened.presentations().last().id)
        }
    }

    @Test
    fun newCallRetiresOlderRingingPresentationAndReplayKeepsItEnded() = runTest {
        withJournal { journal, database ->
            val old = journal.append(start("old"))
            journal.incoming(reference(), true, false, "engine")
            val nextTime = CALL_TIME + 2.seconds
            val next = journal.append(start("next").copy(time = nextTime))
            val nextReference = reference().copy(messageTimeSeconds = nextTime.epochSeconds)
            journal.retireSupersededIncoming(nextReference.copy(messageTimeSeconds = nextTime.epochSeconds + 1))
            assertTrue(journal.presentations().single().ringing)

            journal.retireSupersededIncoming(nextReference)
            val reopened = CallSignalJournal(database.builder)
            val retired = reopened.presentations().single()
            assertEquals(old.id, retired.id)
            assertFalse(retired.ringing)
            assertNotNull(retired.endReason)

            val current = checkNotNull(reopened.incoming(nextReference, true, false, "engine"))
            assertEquals(next.id, current.id)
            assertTrue(current.ringing)
            assertEquals(retired, reopened.incoming(reference(), true, false, "other-engine"))

            // AVS closes the last incoming callback it delivered, including a terminal replay.
            assertEquals(old.id, reopened.closed(CONVERSATION.value, CONVERSATION.domain, 5))
            assertEquals(current, reopened.presentations().first { it.id == next.id })
        }
    }

    @Test
    fun incomingIgnoresUnreadyStartsUntilTheirNativeCommit() = runTest {
        withJournal { journal, database ->
            CallSignalJournal.append(database.builder.metadataDAO, start("unready"))
            assertNull(journal.incomingSource(reference()))
            assertNull(journal.incoming(reference(), true, false, "engine"))

            val ready = journal.append(start("ready"))
            assertEquals(ready.id, journal.incomingSource(reference())?.id)
            assertEquals(ready.id, journal.incoming(reference(), true, false, "engine")?.id)
        }
    }

    @Test
    fun callerClientEvidenceDiscriminatesTiedStarts() = runTest {
        withJournal { journal, _ ->
            val first = journal.append(start("first", "client-one"))
            val second = journal.append(start("second", "client-two"))
            assertEquals(second.id, journal.incomingSource(reference("client-two"))?.id)
            assertEquals(second.id, journal.incoming(reference("client-two"), true, false, "engine")?.id)
            assertEquals(first.id, journal.incomingSource(reference(null))?.id)
            assertEquals(first.id, journal.incoming(reference(null), true, false, "engine")?.id)
            assertNull(journal.incomingSource(reference("unknown-client")))
            assertNull(journal.incoming(reference("unknown-client"), true, false, "engine"))
        }
    }

    @Test
    fun onlyStartRequestsCanSupplyIncomingIdentity() = runTest {
        withJournal { journal, _ ->
            for ((index, payload) in listOf(
                "not json", "{}", """{"type":"CONFEND","resp":false}""",
                """{"type":"SETUP","resp":true}""", """{"type":"SETUP"}""",
            ).withIndex()) {
                journal.append(start("ignored-$index", payload = payload))
            }
            assertNull(journal.incomingSource(reference()))
            val request = journal.append(start("request"))
            journal.append(start("response", payload = """{"type":"SETUP","resp":true}"""))
            assertEquals(request.id, journal.incomingSource(reference())?.id)
            assertEquals(request.id, journal.incoming(reference(), true, false, "engine")?.id)
        }
    }

    @Test
    fun allNativeStartTypesUseTheSharedDecision() = runTest {
        withJournal { journal, _ ->
            for ((index, type) in listOf("SETUP", "GROUPSTART", "CONFSTART", "setup").withIndex()) {
                val time = CALL_TIME + index.seconds
                val source = journal.append(start(type, payload = """{"type":"$type","resp":false}""").copy(time = time))
                val callback = reference().copy(messageTimeSeconds = time.epochSeconds)
                assertEquals(source.id, journal.incomingSource(callback)?.id)
                assertEquals(source.id, journal.incoming(callback, true, false, "engine")?.id)
            }
        }
    }

    @Test
    fun unmatchedCallbackCannotReuseAnotherPresentation() = runTest {
        withJournal { journal, _ ->
            journal.append(start("first"))
            val presentation = checkNotNull(journal.incoming(reference(), true, false, "engine"))
            for (callback in listOf(
                reference().copy(conversation = CONVERSATION.copy(value = "other")),
                reference().copy(conversation = CONVERSATION.copy(domain = "other.example")),
                reference().copy(caller = SENDER.copy(value = "other")),
                reference().copy(caller = SENDER.copy(domain = "other.example")),
                reference().copy(messageTimeSeconds = CALL_TIME.epochSeconds + 1),
            )) {
                assertNull(journal.incomingSource(callback))
                assertNull(journal.incoming(callback, false, false, "engine"))
            }
            assertEquals(listOf(presentation), journal.presentations())
        }
    }

    @Test
    fun nonRingingCallbackUpdatesOnlyItsMatchingPresentation() = runTest {
        withJournal { journal, _ ->
            val first = journal.append(start("first"))
            val nextTime = CALL_TIME + 2.seconds
            val next = journal.append(start("next").copy(time = nextTime))
            journal.incoming(reference(), true, false, "engine")
            journal.incoming(reference().copy(messageTimeSeconds = nextTime.epochSeconds), true, false, "engine")

            val quiet = checkNotNull(journal.incoming(reference(), false, false, "engine"))
            assertEquals(first.id, quiet.id)
            assertFalse(quiet.ringing)
            assertTrue(journal.presentations().single { it.id == next.id }.ringing)
        }
    }

    @Test
    fun givenFullJournalOfUnsubmittedSignals_whenAppending_thenOldestSignalIsDropped() = runTest {
        val database = TestUserDatabase(UserIDEntity("call-journal", "example.com"), StandardTestDispatcher(testScheduler))
        try {
            val metadata = database.builder.metadataDAO
            val now = Clock.System.now().toEpochMilliseconds()
            val stored = List(CallSignalJournal.MAX_SIGNALS) { record("stored-$it", now) }
            metadata.putSerializable(CallSignalJournal.KEY, CallSignalJournalState(stored), CallSignalJournalState.serializer())

            val appended = CallSignalJournal.append(metadata, event("new-message"))

            val signals = checkNotNull(metadata.getSerializable(CallSignalJournal.KEY, CallSignalJournalState.serializer())).signals
            assertEquals(CallSignalJournal.MAX_SIGNALS, signals.size)
            assertEquals("stored-1", signals.first().id)
            assertEquals(appended.id, signals.last().id)
        } finally {
            database.delete()
        }
    }

    @Test
    fun expiredSignalsAreNeitherReplayedNorKept() = runTest {
        withJournal { journal, database ->
            val metadata = database.builder.metadataDAO
            val stored = Clock.System.now().toEpochMilliseconds() - CallSignalJournal.SIGNAL_RETENTION_MS
            val expired = record("expired", stored).copy(ready = true)
            metadata.putSerializable(CallSignalJournal.KEY, CallSignalJournalState(listOf(expired)), CallSignalJournalState.serializer())
            assertTrue(journal.signals().isEmpty())

            val fresh = journal.append(start("fresh"))
            val kept = checkNotNull(metadata.getSerializable(CallSignalJournal.KEY, CallSignalJournalState.serializer())).signals
            assertEquals(listOf(fresh.id), kept.map { it.id })
        }
    }

    @Test
    fun closingAnEndedCallForgetsOnlyTheSignalsItsEngineHandled() = runTest {
        withJournal { journal, _ ->
            val handled = journal.append(start("handled"))
            journal.submitted(handled.id, "engine")
            val pending = journal.append(start("pending").copy(time = CALL_TIME + 1.seconds))

            journal.closed(CONVERSATION.value, CONVERSATION.domain, 5)
            assertEquals(2, journal.signals().size)
            journal.closed(CONVERSATION.value, CONVERSATION.domain, 5, handledBy = "engine")
            assertEquals(listOf(pending.id), journal.signals().map { it.id })
        }
    }

    @Test
    fun delayedCloseKeepsSignalsSubmittedAfterTheCloseCallback() = runTest {
        withJournal { journal, _ ->
            val old = journal.append(start("old"))
            val next = journal.append(start("next").copy(time = CALL_TIME + 1.seconds))
            journal.submitted(old.id, "engine", atMillis = 1_000)
            journal.submitted(next.id, "engine", atMillis = 3_000)

            journal.closed(CONVERSATION.value, CONVERSATION.domain, 5, handledBy = "engine", handledBeforeMillis = 2_000)
            assertEquals(listOf(next.id), journal.signals().map { it.id })
        }
    }

    @Test
    fun acceptedCancellationBeforeIncomingCallbackPersistsTerminalPresentation() = runTest {
        withJournal { journal, database ->
            val source = journal.append(start("fast"))
            val cancel = journal.append(cancellation("fast"))
            assertTrue(journal.presentations().isEmpty())
            journal.submitted(source.id, "engine")
            journal.submitted(cancel.id, "engine")

            val ended = journal.presentations().single()
            assertEquals(source.id, ended.id)
            assertFalse(ended.ringing)
            assertEquals(4, ended.endReason)
            val reopened = CallSignalJournal(database.builder)
            assertEquals(ended, reopened.incoming(reference(), true, false, "next-engine"))
            reopened.submitted(cancel.id, "next-engine")
            assertEquals(listOf(ended), reopened.presentations())
        }
    }

    @Test
    fun cancellationDoesNotReplaceNativeStateOrStealLaterCallsClose() = runTest {
        withJournal { journal, _ ->
            val old = journal.append(start("old"))
            val newerTime = CALL_TIME + 2.seconds
            val newer = journal.append(start("newer").copy(time = newerTime))
            val live = journal.incoming(reference().copy(messageTimeSeconds = newerTime.epochSeconds), true, false, "engine")
            val cancel = journal.append(cancellation("old"))
            journal.submitted(old.id, "engine")
            journal.submitted(cancel.id, "engine")
            assertEquals(live, journal.presentations().last())
            assertEquals(newer.id, journal.closed(CONVERSATION.value, CONVERSATION.domain, 5))
            assertEquals(4, journal.presentations().single { it.id == old.id }.endReason)
        }
        withJournal { journal, _ ->
            val source = journal.append(start("active"))
            val live = journal.incoming(reference(), false, false, "engine")
            val cancel = journal.append(cancellation("active"))
            journal.submitted(source.id, "engine")
            journal.submitted(cancel.id, "engine")
            assertEquals(listOf(live), journal.presentations())
        }
    }

    @Test
    fun cancellationRequiresUnambiguousAcceptedOneToOneSessionEvidence() = runTest {
        val base = cancellation("source")
        val mismatches = listOf(
            base.copy(conversationId = CONVERSATION.copy(value = "other")),
            base.copy(conversationId = CONVERSATION.copy(domain = "other.example")),
            base.copy(senderId = SENDER.copy(value = "other")),
            base.copy(senderId = SENDER.copy(domain = "other.example")),
            base.copy(senderClientId = "other"),
            base.copy(time = CALL_TIME - 1.seconds),
            base.copy(isGroup = true),
            base.copy(payload = """{"type":"CANCEL","resp":true,"sessid":"source"}"""),
            base.copy(payload = """{"type":"REJECT","resp":false,"sessid":"source"}"""),
            base.copy(payload = """{"type":"CANCEL","resp":false,"sessid":"other"}"""),
            base.copy(payload = """{"type":"CANCEL","resp":false}"""),
            base.copy(payload = "not json"),
        )
        for (event in mismatches) withJournal { journal, _ ->
            val source = journal.append(start("source"))
            val cancel = journal.append(event)
            journal.submitted(source.id, "engine")
            journal.submitted(cancel.id, "engine")
            assertTrue(journal.presentations().isEmpty(), event.toString())
        }
        withJournal { journal, _ ->
            journal.append(start("source")) // Not yet accepted by this engine.
            val cancel = journal.append(base)
            journal.submitted(cancel.id, "engine")
            assertTrue(journal.presentations().isEmpty())
        }
        withJournal { journal, _ ->
            val source = journal.append(start("source"))
            val duplicate = journal.append(start("duplicate", payload = source.payload))
            val cancel = journal.append(base)
            journal.submitted(source.id, "engine")
            journal.submitted(duplicate.id, "engine")
            journal.submitted(cancel.id, "engine")
            assertTrue(journal.presentations().isEmpty())
        }
    }

    @Test
    fun cancellationPreservesExistingRingingAndEndedPresentations() = runTest {
        for (ended in listOf(false, true)) withJournal { journal, _ ->
            val source = journal.append(start("existing"))
            journal.incoming(reference(), true, false, "engine")
            if (ended) journal.closed(CONVERSATION.value, CONVERSATION.domain, 5)
            val original = journal.presentations()
            val cancel = journal.append(cancellation("existing"))
            journal.submitted(source.id, "engine")
            journal.submitted(cancel.id, "engine")
            assertEquals(original, journal.presentations())
        }
    }

    @Test
    fun cancellationIgnoresGroupSourcesOtherEnginesAndUnreadySignals() = runTest {
        withJournal { journal, _ ->
            val source = journal.append(start("source").copy(isGroup = true))
            val cancel = journal.append(cancellation("source"))
            journal.submitted(source.id, "engine")
            journal.submitted(cancel.id, "engine")
            assertTrue(journal.presentations().isEmpty())
        }
        withJournal { journal, _ ->
            val source = journal.append(start("source"))
            val cancel = journal.append(cancellation("source"))
            journal.submitted(source.id, "old-engine")
            journal.submitted(cancel.id, "new-engine")
            assertTrue(journal.presentations().isEmpty())
        }
        withJournal { journal, database ->
            val source = journal.append(start("source"))
            val cancel = CallSignalJournal.append(database.builder.metadataDAO, cancellation("source"))
            journal.submitted(source.id, "engine")
            journal.submitted(cancel.id, "engine")
            assertTrue(journal.presentations().isEmpty())
        }
        for (session in listOf("null", "42", "\"\"")) withJournal { journal, _ ->
            val source = journal.append(start("source", payload = """{"type":"SETUP","resp":false,"sessid":$session}"""))
            val cancel = journal.append(start("cancel", payload = """{"type":"CANCEL","resp":false,"sessid":$session}"""))
            journal.submitted(source.id, "engine")
            journal.submitted(cancel.id, "engine")
            assertTrue(journal.presentations().isEmpty())
        }
    }

    private fun cancellation(session: String) = start(
        "cancel-$session", payload = """{"type":"CANCEL","resp":false,"sessid":"$session"}""",
    ).copy(time = CALL_TIME + 500.milliseconds)

    private fun record(id: String, now: Long) = CallSignalRecord(
        id = id,
        messageId = id,
        conversationValue = CONVERSATION.value,
        conversationDomain = CONVERSATION.domain,
        senderValue = SENDER.value,
        senderDomain = SENDER.domain,
        senderClientId = "client",
        payload = "{}",
        timeMillis = now,
        isGroup = false,
        isMLS = false,
        storedAtMillis = now,
    )

    private fun event(messageId: String) = ReceivedCallEvent(
        payload = "{}",
        conversationId = CONVERSATION,
        senderId = SENDER,
        senderClientId = "client",
        time = Clock.System.now(),
        isGroup = false,
        isMLS = false,
        messageId = messageId,
    )

    private fun start(
        messageId: String,
        client: String = "client",
        payload: String = """{"type":"SETUP","resp":false,"sessid":"$messageId"}""",
    ) = event(messageId).copy(
        payload = payload,
        senderClientId = client,
        time = CALL_TIME,
    )

    private fun reference(client: String? = "client") = IncomingCallReference(CONVERSATION, SENDER, client, CALL_TIME.epochSeconds)

    private suspend fun TestScope.withJournal(block: suspend (CallSignalJournal, TestUserDatabase) -> Unit) {
        withTestUserDatabase(UserIDEntity("call-identity", "example.com")) {
            it.builder.userDAO.insertOrIgnoreIncompleteUsers(listOf(SENDER, SELF))
            block(CallSignalJournal(it.builder), it)
        }
    }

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
        val CALL_TIME = Instant.fromEpochMilliseconds(Clock.System.now().toEpochMilliseconds() / 1000 * 1000)
        val CONVERSATION = QualifiedIDEntity("conversation", "example.com")
        val SENDER = QualifiedIDEntity("sender", "example.com")
    }
}
