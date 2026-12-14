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
package com.wire.kalium.logic.data.analytics

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.MLSFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.wrapNetworkMlsFailureIfApplicable

/** Crypto health outcomes with no message, conversation, or device data. */
public sealed interface MetricEvent {
    public data class MlsDecryptionFailed(val cause: MlsDecryptionCause) : MetricEvent
    public data class ProteusDecryptionFailed(val code: String) : MetricEvent
    public data object MlsRejoinedStaleGroup : MetricEvent
    public data class MlsResetGroup(val cause: MlsResetCause) : MetricEvent
    public data object ProteusResetSession : MetricEvent

    public enum class MlsDecryptionCause {
        WRONG_EPOCH, DUPLICATE, BUFFERING, STALE_MESSAGE, STALE_COMMIT, OTHER
    }

    public enum class MlsResetCause {
        INVALID_LEAF_NODE_INDEX, INVALID_LEAF_NODE_SIGNATURE, OTHER
    }
}

internal fun CoreFailure.toMlsDecryptionCause(): MetricEvent.MlsDecryptionCause = when (this) {
    MLSFailure.WrongEpoch -> MetricEvent.MlsDecryptionCause.WRONG_EPOCH
    MLSFailure.DuplicateMessage -> MetricEvent.MlsDecryptionCause.DUPLICATE
    MLSFailure.BufferedFutureMessage, MLSFailure.BufferedCommit, MLSFailure.UnmergedPendingGroup -> MetricEvent.MlsDecryptionCause.BUFFERING
    MLSFailure.MessageEpochTooOld, MLSFailure.StaleProposal, NetworkFailure.MlsMessageRejectedFailure.StaleMessage ->
        MetricEvent.MlsDecryptionCause.STALE_MESSAGE
    is MLSFailure.MessageRejected -> if (cause == NetworkFailure.MlsMessageRejectedFailure.StaleMessage) {
        MetricEvent.MlsDecryptionCause.STALE_MESSAGE
    } else {
        MetricEvent.MlsDecryptionCause.OTHER
    }
    MLSFailure.StaleCommit -> MetricEvent.MlsDecryptionCause.STALE_COMMIT
    else -> MetricEvent.MlsDecryptionCause.OTHER
}

internal fun CoreFailure.toMlsResetCause(): MetricEvent.MlsResetCause =
    when ((wrapNetworkMlsFailureIfApplicable() as? MLSFailure.MessageRejected)?.cause) {
        NetworkFailure.MlsMessageRejectedFailure.InvalidLeafNodeIndex -> MetricEvent.MlsResetCause.INVALID_LEAF_NODE_INDEX
        NetworkFailure.MlsMessageRejectedFailure.InvalidLeafNodeSignature -> MetricEvent.MlsResetCause.INVALID_LEAF_NODE_SIGNATURE
        else -> MetricEvent.MlsResetCause.OTHER
    }
