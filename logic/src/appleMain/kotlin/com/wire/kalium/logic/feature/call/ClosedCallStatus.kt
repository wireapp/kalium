/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.logic.feature.call

import com.wire.kalium.calling.CallClosedReason
import com.wire.kalium.logic.data.call.CallMetadata
import com.wire.kalium.logic.data.call.CallStatus
import com.wire.kalium.logic.data.conversation.Conversation

internal fun shouldUpdateClosedCallStatus(metadata: CallMetadata?): Boolean {
    if (metadata?.conversationType != Conversation.Type.OneOnOne) return true
    return when (metadata.callStatus) {
        CallStatus.MISSED, CallStatus.REJECTED, CallStatus.CLOSED -> false
        else -> true
    }
}

internal fun shouldPersistMissedCall(callMetadata: CallMetadata?, callStatus: CallStatus): Boolean = when {
    callMetadata?.conversationType == Conversation.Type.Group.Meeting -> false
    callStatus == CallStatus.MISSED -> true
    callStatus == CallStatus.CLOSED -> callMetadata?.let { metadata ->
        metadata.establishedTime == null && !metadata.callAnsweredElsewhere &&
                metadata.callStatus != CallStatus.CLOSED_INTERNALLY &&
                metadata.callStatus != CallStatus.REJECTED &&
                metadata.callStatus != CallStatus.STARTED
    } ?: false
    else -> false
}

internal fun getCallStatusFromCloseReason(reason: CallClosedReason, conversationType: Conversation.Type?): CallStatus = when (reason) {
    CallClosedReason.ANSWERED_ELSEWHERE -> when (conversationType) {
        is Conversation.Type.Group -> CallStatus.STILL_ONGOING
        else -> CallStatus.CLOSED
    }

    CallClosedReason.STILL_ONGOING -> CallStatus.STILL_ONGOING
    CallClosedReason.CANCELLED -> CallStatus.MISSED
    CallClosedReason.REJECTED -> CallStatus.REJECTED
    else -> CallStatus.CLOSED
}
