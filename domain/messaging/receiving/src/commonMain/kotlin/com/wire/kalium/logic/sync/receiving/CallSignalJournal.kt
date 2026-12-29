/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.logic.sync.receiving

import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.matchesSystemMessage
import com.wire.kalium.logic.data.message.toEntity
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import com.wire.kalium.persistence.dao.MetadataDAO
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlin.time.Clock
import kotlin.uuid.Uuid

/** Encrypted account storage. App and NSE must hold the existing exclusive account lease. */
@Serializable
data class CallSignalRecord(
    @SerialName("id") val id: String,
    @SerialName("messageId") val messageId: String,
    @SerialName("conversationValue") val conversationValue: String,
    @SerialName("conversationDomain") val conversationDomain: String,
    @SerialName("senderValue") val senderValue: String,
    @SerialName("senderDomain") val senderDomain: String,
    @SerialName("senderClientId") val senderClientId: String,
    @SerialName("payload") val payload: String,
    @SerialName("timeMillis") val timeMillis: Long,
    @SerialName("isGroup") val isGroup: Boolean,
    @SerialName("isMLS") val isMLS: Boolean,
    @SerialName("storedAtMillis") val storedAtMillis: Long,
    @SerialName("submittedGeneration") val submittedGeneration: String? = null,
    @SerialName("submittedAtMillis") val submittedAtMillis: Long = 0L,
    @SerialName("incomingGeneration") val incomingGeneration: String? = null,
    @SerialName("ready") val ready: Boolean = false,
    @SerialName("missedNotificationClaimed") val missedNotificationClaimed: Boolean = false,
    @SerialName("pendingConferenceEnd") val pendingConferenceEnd: Boolean = false,
)

/** The small durable identity needed after the signaling payload expires. */
@Serializable
data class MissedCallSource(
    @SerialName("messageId") val messageId: String,
    @SerialName("conversation") val conversation: QualifiedIDEntity,
    @SerialName("caller") val caller: QualifiedIDEntity,
)

fun CallSignalRecord.missedCallSource() = MissedCallSource(
    messageId,
    QualifiedIDEntity(conversationValue, conversationDomain),
    QualifiedIDEntity(senderValue, senderDomain),
)

@Serializable
data class CallPresentationRecord(
    @SerialName("id") val id: String,
    @SerialName("conversationValue") val conversationValue: String,
    @SerialName("conversationDomain") val conversationDomain: String,
    @SerialName("startTimeMillis") val startTimeMillis: Long,
    @SerialName("ringing") val ringing: Boolean,
    @SerialName("hasVideo") val hasVideo: Boolean,
    @SerialName("endReason") val endReason: Int? = null,
    @SerialName("missedCallSource") val missedCallSource: MissedCallSource? = null,
)

@Serializable
internal data class CallSignalJournalState(
    @SerialName("signals") val signals: List<CallSignalRecord> = emptyList(),
    @SerialName("presentations") val presentations: List<CallPresentationRecord> = emptyList(),
    @SerialName("handledCalls") val handledCalls: List<MissedCallSource> = emptyList(),
    @SerialName("pendingMissedCalls") val pendingMissedCalls: List<MissedCallSource> = emptyList(),
)

/** Native callback evidence; equal references can describe more than one stored start request. */
data class IncomingCallReference(
    val conversation: QualifiedIDEntity,
    val caller: QualifiedIDEntity,
    val callerClientId: String?,
    val messageTimeSeconds: Long,
)

/** Durable signaling and presentation decisions, independently of the native handle lifetime. */
interface CallSignalStore {
    suspend fun signals(): List<CallSignalRecord>
    suspend fun presentations(): List<CallPresentationRecord>
    suspend fun append(event: ReceivedCallEvent): CallSignalRecord
    suspend fun persistMissedCall(source: MissedCallSource, self: QualifiedIDEntity): Boolean
    suspend fun deferMissedCall(source: MissedCallSource)
    suspend fun flushMissedCalls(self: QualifiedIDEntity)

    /** For the account's owner only: a signal it finds unready was left by an attempt stopped after its crypto commit. */
    suspend fun markAllSignalsReady()

    /** [atMillis] is taken before native enqueue, so a close callback raised by that enqueue covers the signal. */
    suspend fun submitted(id: String, generation: String, atMillis: Long = Clock.System.now().toEpochMilliseconds())

    /** Retire older ringing entries only when the callback matches a newer start. */
    suspend fun retireSupersededIncoming(reference: IncomingCallReference) = Unit

    suspend fun incoming(
        reference: IncomingCallReference,
        ring: Boolean,
        video: Boolean,
        generation: String
    ): CallPresentationRecord?

    /**
     * Ends the conversation's latest presentation. With [handledBy], also forgets the conversation's signals
     * that engine generation handled up to [handledBeforeMillis], so a restart cannot replay a call that has
     * ended. Cleanup can run long after the close callback; signals submitted since then belong to a newer call.
     */
    suspend fun closed(
        conversationValue: String,
        conversationDomain: String,
        reason: Int,
        handledBy: String? = null,
        handledBeforeMillis: Long = Long.MAX_VALUE,
    ): String?
}

/**
 * Submission is an acknowledgement of native enqueue, not an exactly-once AVS effect.
 * Signals are kept for [SIGNAL_RETENTION_MS], so a NEW native handle after a host restart
 * still sees every signal AVS accepts by age; older ones would only be discarded by AVS.
 * A live handle uses one generation token to suppress re-enqueue after duplicate pushes.
 */
@Suppress("TooManyFunctions") // Signal, presentation and deferred-history updates share the same transactional journal.
class CallSignalJournal(private val database: UserDatabaseBuilder) : CallSignalStore {
    override suspend fun signals(): List<CallSignalRecord> = read(database.metadataDAO).signals.filter {
        it.ready && (it.pendingConferenceEnd || Clock.System.now().toEpochMilliseconds() - it.storedAtMillis < SIGNAL_RETENTION_MS)
    }

    internal suspend fun pendingNotificationSignals(): List<CallSignalRecord> =
        signals().filter { !it.pendingConferenceEnd && it.submittedGeneration == null }

    /** History evidence can outlive the payloads that AVS is willing to replay. */
    suspend fun historySignals(): List<CallSignalRecord> = read(database.metadataDAO).signals.filter {
        it.ready && !it.pendingConferenceEnd
    }

    override suspend fun deferMissedCall(source: MissedCallSource) = database.writeMessageEffects {
        val state = read(metadata)
        write(metadata, state.copy(pendingMissedCalls = (state.pendingMissedCalls + source).distinct().takeLast(MAX_SIGNALS)))
    }

    /** Called only after successful catch-up, never after a failed or interrupted prefix. */
    override suspend fun flushMissedCalls(self: QualifiedIDEntity) = database.writeMessageEffects {
        val state = read(metadata)
        state.pendingMissedCalls.forEach { persistMissedCall(it, self) }
        write(metadata, read(metadata).copy(pendingMissedCalls = emptyList()))
    }
    override suspend fun presentations(): List<CallPresentationRecord> = read(database.metadataDAO).presentations
    fun observePresentations() = database.metadataDAO.observeSerializable(KEY, CallSignalJournalState.serializer())
        .map { it?.presentations.orEmpty() }.distinctUntilChanged()

    /** Read-only lookup; the full engine owns ringing and termination state. */
    suspend fun incomingSource(reference: IncomingCallReference): CallSignalRecord? =
        historySignals().incomingCallSource(reference)

    override suspend fun append(event: ReceivedCallEvent): CallSignalRecord = database.writeMessageEffects {
        val record = append(metadata, event)
        val state = read(metadata)
        write(metadata, state.copy(signals = state.signals.map { if (it.id == record.id) it.copy(ready = true) else it }))
        record.copy(ready = true)
    }

    suspend fun committed(events: List<ReceivedCallEvent>) {
        if (events.isEmpty()) return
        database.writeMessageEffects {
            val ids = events.map { append(metadata, it).id }.toSet()
            val state = read(metadata)
            write(metadata, state.copy(signals = state.signals.map { if (it.id in ids) it.copy(ready = true) else it }))
        }
    }

    override suspend fun markAllSignalsReady() = database.writeMessageEffects {
        val state = read(metadata)
        if (state.signals.any { !it.ready }) write(metadata, state.copy(signals = state.signals.map { it.copy(ready = true) }))
    }

    override suspend fun submitted(id: String, generation: String, atMillis: Long) = database.writeMessageEffects {
        val state = read(metadata)
        val acknowledged = state.copy(
            signals = state.signals.mapNotNull { signal ->
                when {
                    signal.id != id -> signal
                    signal.pendingConferenceEnd -> null
                    else -> signal.copy(submittedGeneration = generation, submittedAtMillis = atMillis)
                }
            },
        )
        write(metadata, acknowledged.reconcilingSuppressedCancellation(id, generation))
    }

    /** Both processes use the start message identity, even after journal cleanup or a restart. */
    override suspend fun persistMissedCall(source: MissedCallSource, self: QualifiedIDEntity): Boolean = database.writeMessageEffects {
        val conversationId = source.conversation
        val caller = source.caller
        val conversation = conversations.getConversationById(conversationId) ?: return@writeMessageEffects false
        if (caller == self || conversation.type == ConversationEntity.Type.MEETING) return@writeMessageEffects false
        val state = read(metadata)
        if (source in state.handledCalls) return@writeMessageEffects false
        val handled = reconcileCallSignals(state.signals, setOf(source.messageId), self, Clock.System.now().toEpochMilliseconds())
            .any { !it.missed && it.source.missedCallSource() == source }
        if (handled) return@writeMessageEffects false
        val message = Message.System(
            id = "missed-call:${source.messageId}",
            content = MessageContent.MissedCall,
            conversationId = ConversationId(conversationId.value, conversationId.domain),
            date = Clock.System.now(),
            senderUserId = UserId(caller.value, caller.domain),
            status = Message.Status.Sent,
            visibility = Message.Visibility.VISIBLE,
            expirationData = null,
        ).toEntity()
        val existing = messages.getMessageById(message.id, conversationId)
        if (existing == null) {
            messages.insertOrIgnoreMessages(listOf(message))
            conversations.updateConversationModifiedDate(conversationId, message.date)
        } else {
            check(existing.matchesSystemMessage(caller, message.content)) { "Missed call identity conflicts with stored message" }
        }
        true
    }

    /** Forget only signals evaluated by the extension for this session, never a newer call. */
    suspend fun completeNotification(
        source: CallSignalRecord,
        evaluatedIds: Set<String>,
        handled: Boolean = false,
    ) = database.writeMessageEffects {
        val state = read(metadata)
        val session = source.sessionId()
        val completed = state.signals.filter {
            it.id in evaluatedIds && it.conversationValue == source.conversationValue &&
                it.conversationDomain == source.conversationDomain &&
                (it.id == source.id || session != null && it.sessionId() == session)
        }.map { it.id }.toSet()
        write(
            metadata,
            state.copy(
                signals = state.signals.mapNotNull { signal ->
                    when {
                        signal.id !in completed -> signal
                        // A suspended AVS handle can still own this conference after a local Leave.
                        signal.submittedGeneration == null && signal.isConferenceEndRequest() ->
                            signal.copy(pendingConferenceEnd = true)
                        else -> null
                    }
                },
                // Native callbacks can arrive after NSE cleanup, even after the app resumes hours later.
                handledCalls = if (handled) {
                    (state.handledCalls + source.missedCallSource()).distinct().takeLast(MAX_SIGNALS)
                } else state.handledCalls,
                pendingMissedCalls = state.pendingMissedCalls.filterNot { it == source.missedCallSource() },
            )
        )
    }

    /**
     * Atomically consumes the one missed-call notification opportunity for this signal.
     * Suppressed notifications are claimed too, so a later replay cannot alert under changed policy.
     */
    suspend fun claimMissedNotification(id: String): Boolean = database.writeMessageEffects {
        val state = read(metadata)
        val source = state.signals.firstOrNull { it.id == id }
        if (source == null || source.missedNotificationClaimed) return@writeMessageEffects false
        write(
            metadata,
            state.copy(
                signals = state.signals.map {
                    if (it.id == id) it.copy(missedNotificationClaimed = true) else it
                }
            )
        )
        true
    }

    override suspend fun retireSupersededIncoming(reference: IncomingCallReference) {
        database.writeMessageEffects {
            val state = read(metadata)
            val source = state.signals.incomingCallSource(reference) ?: return@writeMessageEffects
            val presentations = state.retiringOlderPresentations(source)
            if (presentations != state.presentations) write(metadata, state.copy(presentations = presentations))
        }
    }

    @Suppress("CyclomaticComplexMethod") // Keep presentation selection in one database transaction.
    override suspend fun incoming(
        reference: IncomingCallReference,
        ring: Boolean,
        video: Boolean,
        generation: String,
    ): CallPresentationRecord? = database.writeMessageEffects {
        val state = read(metadata)
        val source = state.signals.incomingCallSource(reference) ?: return@writeMessageEffects null
        val existing = state.presentations.find { it.id == source.id }
        val presentation = when {
            !ring && existing != null -> existing.copy(ringing = false)
            existing != null -> existing // A replay cannot resurrect a completed presentation.
            else -> CallPresentationRecord(
                source.id,
                source.conversationValue,
                source.conversationDomain,
                source.timeMillis,
                ring,
                video,
                missedCallSource = source.missedCallSource(),
            )
        }
        // Native close callbacks carry only the conversation. Keep incoming callback order,
        // including replay, so closing an old replay cannot end a newer stored presentation.
        write(
            metadata,
            state.copy(
                signals = state.signals.map { if (it.id == source.id) it.copy(incomingGeneration = generation) else it },
                presentations = state.presentations.filterNot { it.id == presentation.id } + presentation,
            )
        )
        presentation
    }

    override suspend fun closed(
        conversationValue: String,
        conversationDomain: String,
        reason: Int,
        handledBy: String?,
        handledBeforeMillis: Long,
    ): String? = database.writeMessageEffects {
        val state = read(metadata)
        val current = state.presentations.lastOrNull {
            it.conversationValue == conversationValue && it.conversationDomain == conversationDomain
        }
        val signals = state.signals.filterNot {
            state.pendingMissedCalls.none { pending ->
                pending.conversation.value == it.conversationValue && pending.conversation.domain == it.conversationDomain
            } && handledBy != null && it.submittedGeneration == handledBy && it.submittedAtMillis <= handledBeforeMillis &&
                it.conversationValue == conversationValue && it.conversationDomain == conversationDomain
        }
        if (current == null && signals.size == state.signals.size) return@writeMessageEffects null
        write(
            metadata,
            state.copy(
                signals = signals,
                presentations = state.presentations.map {
                    if (it.id == current?.id) it.copy(ringing = false, endReason = reason) else it
                },
            )
        )
        current?.id
    }

    companion object {
        internal const val MAX_SIGNALS = 4096
        internal const val KEY = "apple_call_signal_journal_v1"

        /** AVS ignores conference starts older than 120 s and only reports a 1:1 start older than 60 s as missed. */
        internal const val SIGNAL_RETENTION_MS = 3 * 60 * MILLISECONDS_PER_SECOND
        private const val PRESENTATION_RETENTION_MS = 24 * 60 * 60 * MILLISECONDS_PER_SECOND

        /** Called inside the SAME SQL transaction as receiving effects, before the processed marker. */
        suspend fun append(metadata: MetadataDAO, event: ReceivedCallEvent): CallSignalRecord {
            require(event.messageId.isNotBlank())
            val state = read(metadata)
            state.signals.firstOrNull {
                it.messageId == event.messageId && it.conversationValue == event.conversationId.value &&
                    it.conversationDomain == event.conversationId.domain && it.senderValue == event.senderId.value &&
                    it.senderDomain == event.senderId.domain && it.senderClientId == event.senderClientId
            }?.let {
                val sameExpiredConference = Clock.System.now().toEpochMilliseconds() - it.storedAtMillis >= SIGNAL_RETENTION_MS &&
                    it.conferenceHistoryEvidence()?.payload?.let { compact ->
                        compact == it.copy(payload = event.payload).conferenceHistoryEvidence()?.payload
                    } == true
                check(it.payload == event.payload || sameExpiredConference) { "Call signal identity conflict" }
                return it
            }
            val now = Clock.System.now().toEpochMilliseconds()
            // read() already left out expired signals. A full journal must not block receiving, so drop the oldest instead.
            val dropped = (state.signals.size - MAX_SIGNALS + 1).coerceAtLeast(0)
            if (dropped > 0) kaliumLogger.w("Call signal journal is full; dropping $dropped oldest signals")
            val record = CallSignalRecord(
                Uuid.random().toString(), event.messageId, event.conversationId.value, event.conversationId.domain,
                event.senderId.value, event.senderId.domain, event.senderClientId, event.payload,
                event.time.toEpochMilliseconds(), event.isGroup, event.isMLS, now,
            )
            write(
                metadata,
                state.copy(
                    signals = state.signals.drop(dropped) + record,
                presentations = state.presentations.filter { it.ringing || now - it.startTimeMillis < PRESENTATION_RETENTION_MS }
                )
            )
            return record
        }

        /** Expired conference evidence is compacted, not replayed. Terminal processing removes it.
         * The existing journal capacity still bounds storage if a conference end never arrives.
         */
        private suspend fun read(metadata: MetadataDAO): CallSignalJournalState {
            val state = metadata.getSerializable(KEY, CallSignalJournalState.serializer()) ?: return CallSignalJournalState()
            val now = Clock.System.now().toEpochMilliseconds()
            return state.copy(
                signals = state.signals.mapNotNull { signal ->
                    when {
                        signal.pendingConferenceEnd || now - signal.storedAtMillis < SIGNAL_RETENTION_MS -> signal
                        state.pendingMissedCalls.any {
                            it.conversation.value == signal.conversationValue && it.conversation.domain == signal.conversationDomain
                        } -> signal
                        else -> signal.conferenceHistoryEvidence()
                    }
                }
            )
        }

        private suspend fun write(metadata: MetadataDAO, state: CallSignalJournalState) =
            metadata.putSerializable(KEY, state, CallSignalJournalState.serializer())
    }
}

/** AVS suppresses both callbacks when a one-to-one call ends while processing notifications. */
private fun CallSignalJournalState.reconcilingSuppressedCancellation(
    signalId: String,
    generation: String,
): CallSignalJournalState {
    val source = cancelledStart(signalId, generation) ?: return this
    // Existing presentations remain owned by native callbacks, including answered/group calls.
    return if (presentations.any { it.id == source.id }) {
        this
    } else {
        val ended = CallPresentationRecord(
            source.id,
            source.conversationValue,
            source.conversationDomain,
            source.timeMillis,
            ringing = false,
            hasVideo = false,
            endReason = CANCELLED_REASON,
        )
        // closed() uses native callback order. A historical tombstone must never steal a newer close.
        copy(presentations = listOf(ended) + presentations)
    }
}

private fun CallSignalJournalState.cancelledStart(signalId: String, generation: String): CallSignalRecord? {
    val cancel = signals.singleOrNull { it.id == signalId && it.ready && !it.isGroup }
    val session = cancel?.requestSession("CANCEL")
    return if (cancel == null || session == null) null else signals.singleOrNull {
        it.ready && !it.isGroup && it.submittedGeneration == generation &&
            it.conversationValue == cancel.conversationValue && it.conversationDomain == cancel.conversationDomain &&
            it.senderValue == cancel.senderValue && it.senderDomain == cancel.senderDomain &&
            it.senderClientId == cancel.senderClientId && it.timeMillis <= cancel.timeMillis &&
            it.requestSession("SETUP") == session
    }
}

private fun CallSignalRecord.requestSession(type: String): String? = runCatching {
    val json = Json.parseToJsonElement(payload).jsonObject
    if (json["type"]?.jsonPrimitive?.content?.uppercase() != type ||
        json["resp"]?.jsonPrimitive?.booleanOrNull != false
    ) return@runCatching null
    json["sessid"]?.jsonPrimitive?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
}.getOrNull()

private fun CallSignalJournalState.retiringOlderPresentations(source: CallSignalRecord): List<CallPresentationRecord> {
    if (presentations.any { it.id == source.id && it.endReason != null }) return presentations
    return presentations.map { previous ->
        val sameConversation = previous.conversationValue == source.conversationValue &&
            previous.conversationDomain == source.conversationDomain
        if (previous.ringing && sameConversation && previous.startTimeMillis < source.timeMillis) {
            previous.copy(ringing = false, endReason = SUPERSEDED_REASON)
        } else {
            previous
        }
    }
}

private const val MILLISECONDS_PER_SECOND = 1000L
private const val SUPERSEDED_REASON = 0 // AVS WCALL_REASON_NORMAL
private const val CANCELLED_REASON = 4 // AVS WCALL_REASON_CANCELED

/** Session identity is used only to associate a terminal notification with its stored start. */
internal fun CallSignalRecord.sessionId(): String? = runCatching {
    Json.parseToJsonElement(payload).jsonObject["sessid"]?.jsonPrimitive
        ?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
}.getOrNull()

/** Same start selection for the lightweight notification engine and the application's engine. */
fun List<CallSignalRecord>.incomingCallSource(reference: IncomingCallReference): CallSignalRecord? = firstOrNull {
    it.ready && it.conversationValue == reference.conversation.value && it.conversationDomain == reference.conversation.domain &&
        it.senderValue == reference.caller.value && it.senderDomain == reference.caller.domain &&
        (reference.callerClientId == null || it.senderClientId == reference.callerClientId) &&
        it.timeMillis / MILLISECONDS_PER_SECOND == reference.messageTimeSeconds && it.isStartRequest()
}

private fun CallSignalRecord.isStartRequest(): Boolean = runCatching {
    val json = Json.parseToJsonElement(payload).jsonObject
    json["type"]?.jsonPrimitive?.content?.uppercase() in setOf("SETUP", "GROUPSTART", "CONFSTART") &&
        json["resp"]?.jsonPrimitive?.booleanOrNull == false
}.getOrDefault(false)
