/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.logic.feature.call

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.id.ConversationId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Submits End for an answered call. MLS group calls return a cleanup result to await while holding account access.
 * Cancel the returned deferred when execution time expires to detach the waiter.
 */
@Suppress("TooGenericExceptionCaught") // Detach the waiter on every submission failure and propagate the original error.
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

internal class MlsLeaveCompletions(private val job: Job) {
    private val pendingLeaves = MutableStateFlow(emptyMap<ConversationId, CompletableDeferred<Either<CoreFailure, Unit>>>())

    operator fun get(id: ConversationId) = pendingLeaves.value[id]

    fun register(conversationId: ConversationId): CompletableDeferred<Either<CoreFailure, Unit>> {
        val completion = CompletableDeferred<Either<CoreFailure, Unit>>(job)
        try {
            pendingLeaves.update { current ->
                check(conversationId !in current) { "MLS leave already pending" }
                current + (conversationId to completion)
            }
        } catch (failure: IllegalStateException) {
            completion.cancel()
            throw failure
        }
        completion.invokeOnCompletion {
            pendingLeaves.update { current ->
                if (current[conversationId] === completion) current - conversationId else current
            }
        }
        return completion
    }
}
