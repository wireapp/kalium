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

import com.wire.kalium.common.logger.kaliumLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class PendingOneOnOneResolutionRunnerTest {

    @Test
    fun givenABurstOfRequestsBeforeTheLoopRuns_whenItRuns_thenResolvesOnce() = runTest {
        val arrangement = Arrangement(this)
        repeat(3) { arrangement.runner(Duration.ZERO) }

        arrangement.startLoop()

        assertEquals(1, arrangement.runs)
    }

    @Test
    fun givenARunInProgress_whenRequestedSeveralTimes_thenResolvesExactlyOnceMore() = runTest {
        val finishFirstRun = CompletableDeferred<Unit>()
        val arrangement = Arrangement(this) { run -> if (run == 1) finishFirstRun.await() }
        arrangement.startLoop()
        arrangement.request(Duration.ZERO)

        repeat(3) { arrangement.request(Duration.ZERO) }
        assertEquals(1, arrangement.runs)

        finishFirstRun.complete(Unit)
        runCurrent()
        assertEquals(2, arrangement.runs)
    }

    @Test
    fun givenAFailedRun_whenRequestedAgain_thenResolvesAgain() = runTest {
        val arrangement = Arrangement(this) { run -> if (run == 1) error("first run fails") }
        arrangement.startLoop()

        repeat(2) { arrangement.request(Duration.ZERO) }

        assertEquals(2, arrangement.runs)
    }

    @Test
    fun givenADelay_whenRequested_thenResolvesOnlyAfterIt() = runTest {
        val arrangement = Arrangement(this)
        arrangement.startLoop()
        arrangement.request(3.seconds)

        advanceTimeBy(3.seconds - 1.milliseconds)
        assertEquals(0, arrangement.runs)

        advanceTimeBy(2.milliseconds)
        assertEquals(1, arrangement.runs)
    }

    private class Arrangement(private val testScope: TestScope, onRun: suspend (run: Int) -> Unit = {}) {
        var runs = 0
            private set
        val runner = PendingOneOnOneResolutionRunner({ onRun(++runs) }, kaliumLogger, testScope.backgroundScope)

        fun startLoop() {
            testScope.backgroundScope.launch { runner.run() }
            testScope.runCurrent()
        }

        fun request(after: Duration) {
            runner(after)
            testScope.runCurrent()
        }
    }
}
