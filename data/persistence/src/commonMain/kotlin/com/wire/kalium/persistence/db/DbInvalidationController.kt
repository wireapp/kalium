/*
 * Wire
 * Copyright (C) 2025 Wire Swiss GmbH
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
@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.wire.kalium.persistence.db

import com.wire.kalium.persistence.kaliumLogger
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.concurrent.atomics.decrementAndFetch
import kotlin.concurrent.atomics.update

/**
 * Controls SQLDelight query invalidations (`notifyListeners`).
 * While muted, query keys are collected without duplicates. Leaving the outermost [runMuted] notifies each key once.
 * Used for event batches, where one notification per write would re-run every observed query.
 */
class DbInvalidationController(
    private val enabled: Boolean,
    private val notifyKey: (String) -> Unit,
) {
    private val muteDepth = AtomicInt(0)

    private val notifyCalls = AtomicInt(0)

    private val notifyKeysTotal = AtomicInt(0)

    private val notifyMutedCalls = AtomicInt(0)

    // Accumulated keys while muted. We keep an immutable Set to update lock-free.
    private val pendingKeys = AtomicReference<Set<String>>(emptySet())

    fun isEnabled(): Boolean = enabled
    fun isMuted(): Boolean = enabled && muteDepth.load() > 0

    suspend fun <T> runMuted(block: suspend () -> T): T {
        if (!enabled) return block()

        enter()
        return try {
            block()
        } finally {
            exitAndFlushIfNeeded()
        }
    }

    internal fun onNotify(queryKeys: Array<out String>) {
        if (queryKeys.isEmpty()) return

        if (!enabled) {
            queryKeys.forEach(notifyKey)
            return
        }

        notifyCalls.incrementAndFetch()
        notifyKeysTotal.addAndFetch(queryKeys.size)
        if (isMuted()) notifyMutedCalls.incrementAndFetch()

        if (isMuted()) {
            pendingKeys.update { current ->
                var acc = current
                for (k in queryKeys) acc = acc + k
                acc
            }
        } else {
            queryKeys.forEach(notifyKey)
        }
    }

    private fun enter() {
        muteDepth.incrementAndFetch()
    }

    private fun exitAndFlushIfNeeded() {
        val depth = muteDepth.decrementAndFetch()
        if (depth != 0) return

        val calls = notifyCalls.exchange(0)
        val mutedCalls = notifyMutedCalls.exchange(0)
        val keysTotal = notifyKeysTotal.exchange(0)

        val keysToFlush = pendingKeys.exchange(emptySet())
        kaliumLogger.d(
            "[DbInvalidationController][mute] DONE " +
                    "notifyCalls=$calls " +
                    "mutedCalls=$mutedCalls " +
                    "keysTotal=$keysTotal " +
                    "flushKeys=${keysToFlush.size}"
        )

        if (keysToFlush.isNotEmpty()) {
            keysToFlush.forEach(notifyKey)
        }
    }
}
