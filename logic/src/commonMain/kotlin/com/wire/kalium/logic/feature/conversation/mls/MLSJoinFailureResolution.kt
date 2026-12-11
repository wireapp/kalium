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
package com.wire.kalium.logic.feature.conversation.mls

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.network.exceptions.KaliumException
import com.wire.kalium.network.exceptions.isTooManyRequests

/** How sync handles a failure to join one MLS conversation, group or 1:1. */
internal enum class MLSJoinFailureResolution {
    /** Affects the whole sync: fail it, so it is retried. */
    FAIL_SYNC,

    /** Can never succeed: drop the conversation. */
    SKIP,

    /** Only affects this conversation: queue it for recovery and continue. */
    QUEUE_FOR_RECOVERY,
}

internal fun CoreFailure.mlsJoinFailureResolution(): MLSJoinFailureResolution = when (this) {
    is NetworkFailure -> networkFailureResolution()
    StorageFailure.DataNotFound -> MLSJoinFailureResolution.SKIP
    is StorageFailure -> MLSJoinFailureResolution.FAIL_SYNC
    CoreFailure.MissingClientRegistration -> MLSJoinFailureResolution.FAIL_SYNC
    is CoreFailure.NoCommonProtocolFound -> MLSJoinFailureResolution.SKIP
    else -> MLSJoinFailureResolution.QUEUE_FOR_RECOVERY
}

private fun NetworkFailure.networkFailureResolution(): MLSJoinFailureResolution = when (this) {
    is NetworkFailure.ServerMiscommunication -> when {
        isThrottleFailure() -> MLSJoinFailureResolution.FAIL_SYNC
        kaliumException is KaliumException.InvalidRequestError -> MLSJoinFailureResolution.SKIP
        else -> MLSJoinFailureResolution.FAIL_SYNC
    }

    is NetworkFailure.FederatedBackendFailure.RetryableFailure -> MLSJoinFailureResolution.QUEUE_FOR_RECOVERY
    is NetworkFailure.FederatedBackendFailure -> MLSJoinFailureResolution.SKIP
    is NetworkFailure.MlsMessageRejectedFailure -> MLSJoinFailureResolution.QUEUE_FOR_RECOVERY
    NetworkFailure.FeatureNotSupported -> MLSJoinFailureResolution.SKIP
    is NetworkFailure.NoNetworkConnection, is NetworkFailure.ProxyError -> MLSJoinFailureResolution.FAIL_SYNC
}

internal fun CoreFailure.isThrottleFailure(): Boolean =
    this is NetworkFailure.ServerMiscommunication &&
        (kaliumException as? KaliumException.InvalidRequestError)?.isTooManyRequests() == true
