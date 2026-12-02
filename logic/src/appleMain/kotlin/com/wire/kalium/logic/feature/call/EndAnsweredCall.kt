/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.logic.feature.call

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.id.ConversationId
import kotlinx.coroutines.Deferred

/**
 * Submits End for an answered call. MLS group calls return a cleanup result to await while holding account access.
 * Cancel the returned deferred when execution time expires to detach the waiter.
 */
public suspend fun CallsScope.endAnsweredCall(conversationId: ConversationId): Deferred<Either<CoreFailure, Unit>>? {
    val manager = callManager.value as? CallManagerImpl
    val completion = manager?.registerMlsGroupLeave(conversationId)
    try {
        endCall(conversationId)
        return completion
    } catch (failure: Exception) {
        completion?.cancel()
        throw failure
    }
}
