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

package com.wire.kalium.logic.feature.call

import com.wire.kalium.logger.CallTraceEvent
import com.wire.kalium.logic.data.call.CallMetadata
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.call.CallStatus
import com.wire.kalium.logic.data.call.CallType
import com.wire.kalium.logic.data.call.ConversationTypeForCall
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.user.UserId
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

internal class CallSubmissions(
    private val callRepository: CallRepository,
    private val selfUserId: UserId
) {
    // A conference join can outlive a local hang-up or a remote Close. Invalidate the
    // pending command immediately, before the queued repository effects run. Keep its
    // slot until rollback finishes so a retry cannot inherit the previous membership.
    private enum class Submission { PENDING, ENDED }
    private val submissions = MutableStateFlow<Map<ConversationId, Submission>>(emptyMap())

    fun invalidate(id: ConversationId) {
        submissions.update { if (id in it) it + (id to Submission.ENDED) else it }
    }

    suspend fun submit(event: CallTraceEvent, id: ConversationId, action: suspend () -> Unit) {
        val previous = submissions.getAndUpdate { if (id in it) it else it + (id to Submission.PENDING) }
        if (id in previous) {
            if (event == CallTraceEvent.START) throw CallStartException("Call submission already pending")
            error("Call submission already pending")
        }
        try {
            action()
        } finally {
            submissions.update { it - id }
        }
    }

    suspend fun checkPending(id: ConversationId, expected: CallMetadata? = null) {
        currentCoroutineContext().ensureActive()
        if (expected != null) {
            val current = callRepository.getCallMetadata(id)
            check(
                current != null && current.localCallId == expected.localCallId &&
                    current.callRoute == expected.callRoute && current.callStatus == expected.callStatus
            ) { "Call changed before submission" }
        }
        check(submissions.value[id] == Submission.PENDING) { "Call ended before submission" }
    }

    fun incomingCall(conversationId: ConversationId): CallMetadata {
        // The iOS runtime waits for the incoming callback before answering. A
        // preference lookup cannot tell whether AVS actually received CONFSTART
        // or SETUP, and a previous terminal record can have the opposite route.
        val metadata = checkNotNull(callRepository.getCallMetadata(conversationId)) { "Missing incoming call route" }
        check(metadata.callStatus == CallStatus.INCOMING || metadata.callStatus == CallStatus.STILL_ONGOING) {
            "Call is no longer available to answer"
        }
        metadata.checkMlsRoute()
        return metadata
    }

    suspend fun createStartedCall(
        conversationId: ConversationId,
        route: ConversationTypeForCall,
        callType: CallType,
        isAudioCbr: Boolean
    ): CallMetadata {
        val previous = callRepository.getCallMetadata(conversationId)
        callRepository.createCall(
            conversationId = conversationId,
            type = route,
            status = CallStatus.STARTED,
            isMuted = false,
            isCameraOn = callType == CallType.VIDEO,
            isCbrEnabled = isAudioCbr,
            callerId = selfUserId
        )
        // createCall returns without writing when the conversation lookup fails.
        // Neither join a conference nor roll back an older call in that case.
        val created = callRepository.getCallMetadata(conversationId)
        val sameCall = created === previous || (previous?.localCallId != null && previous.localCallId == created?.localCallId)
        if (sameCall || created?.callStatus != CallStatus.STARTED || created.callRoute != route) {
            throw CallStartException("Failed to create call metadata")
        }
        return created
    }

    /**
     * AVS sends no close callback for a start it rejected, so the partial state
     * this attempt created is closed here.
     */
    suspend fun rollbackStartup(conversationId: ConversationId, startedCall: CallMetadata?, joinedMls: Boolean, cause: Exception) {
        withContext(NonCancellable) {
            if (startedCall != null) runCatching {
                val current = callRepository.getCallMetadata(conversationId)
                if (current?.callStatus == CallStatus.STARTED && current.localCallId == startedCall.localCallId) {
                    callRepository.updateCallStatusById(conversationId, CallStatus.CLOSED)
                }
            }.onFailure(cause::addSuppressed)
            if (joinedMls) runCatching {
                callRepository.leaveMlsConference(conversationId)
            }.onFailure(cause::addSuppressed)
        }
    }
}

internal fun CallMetadata.checkMlsRoute() {
    // AVS can treat a conference signal as non-MLS if route resolution failed
    // during receipt. Do not accept that fallback once we know the protocol.
    if (protocol is Conversation.ProtocolInfo.MLS) {
        check(
            callRoute != ConversationTypeForCall.Conference &&
                (callRoute != ConversationTypeForCall.OneOnOne || conversationType == Conversation.Type.OneOnOne)
        ) { "Incompatible AVS route for MLS conversation" }
    }
}

internal val CallMetadata.requiresMlsConference: Boolean
    get() = when (callRoute) {
        ConversationTypeForCall.ConferenceMls -> true
        ConversationTypeForCall.OneOnOne, ConversationTypeForCall.Conference -> false
        // Legacy AVS GROUP maps to Unknown. Preserve its previous membership policy.
        ConversationTypeForCall.Unknown -> protocol is Conversation.ProtocolInfo.MLS
    }
