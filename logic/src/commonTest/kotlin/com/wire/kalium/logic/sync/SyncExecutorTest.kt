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
package com.wire.kalium.logic.sync

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.logic.data.sync.IncrementalSyncStatus
import com.wire.kalium.logic.data.sync.SlowSyncStatus
import com.wire.kalium.logic.data.sync.SlowSyncStep
import com.wire.kalium.logic.data.sync.SyncRetryStatus
import com.wire.kalium.logic.data.sync.SyncState
import com.wire.kalium.logic.fakes.sync.FakeIncrementalSyncManager
import com.wire.kalium.logic.fakes.sync.FakeSlowSyncManager
import com.wire.kalium.logic.fakes.sync.FakeSyncStateObserver
import com.wire.kalium.logic.sync.incremental.IncrementalSyncManager
import com.wire.kalium.logic.sync.slow.SlowSyncManager
import com.wire.kalium.logic.test_util.TestKaliumDispatcher
import com.wire.kalium.util.DelicateKaliumApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class SyncExecutorTest {
    @Test
    fun refreshResetsBothBackoffsWithoutReplacingActiveExecution() = runTest(TestKaliumDispatcher.default) {
        val (arrangement, executor) = Arrangement(backgroundScope).arrange()
        executor.startAndStopSyncAsNeeded()
        val owner = backgroundScope.launch { executor.request { awaitCancellation() } }
        runCurrent()
        val starts = arrangement.slowSyncManager.performSyncFlowCount
        assertEquals(1, starts)
        executor.retryNow()
        runCurrent()
        assertEquals(1, arrangement.slowSyncManager.resetRetryBackoffCount)
        assertEquals(1, arrangement.incrementalSyncManager.resetRetryBackoffCount)
        assertEquals(starts, arrangement.slowSyncManager.performSyncFlowCount)
        assertEquals(0, arrangement.slowSyncManager.cancelledSyncFlowCount)
        owner.cancel()
    }

    @Test
    fun givenNoRequests_whenStartingAsNeeded_thenShouldNotStartAnySync() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val (arrangement, syncExecutor) = Arrangement(backgroundScope).arrange()

        syncExecutor.startAndStopSyncAsNeeded()
        advanceUntilIdle()

        assertEquals(0, arrangement.slowSyncManager.fakeSyncFlow.subscriptionCount.value)
        assertEquals(0, arrangement.incrementalSyncManager.fakeSyncFlow.subscriptionCount.value)
        syncScope.cancel()
    }

    @Test
    fun givenOneRequest_whenStartingAsNeeded_thenShouldStartWithSlowSyncFirst() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

        syncExecutor.startAndStopSyncAsNeeded()

        syncExecutor.request {
            advanceUntilIdle()
            assertEquals(1, arrangement.slowSyncManager.fakeSyncFlow.subscriptionCount.value)
            assertEquals(0, arrangement.incrementalSyncManager.fakeSyncFlow.subscriptionCount.value)
        }
        syncScope.cancel()
    }

    @Test
    fun givenWaitingUntilLive_whenLiveState_thenShouldProceed() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

        syncExecutor.startAndStopSyncAsNeeded()

        var didContinue = false
        val waitJob = backgroundScope.launch {
            syncExecutor.request {
                advanceUntilIdle()
                val result = waitUntilLiveOrFailure()
                assertEquals(SyncRequestResult.Success, result)
                didContinue = true
            }
        }
        advanceUntilIdle()
        assertFalse(didContinue)
        arrangement.syncStateObserver.mutableSyncState.emit(SyncState.Live)
        waitJob.join()
        advanceUntilIdle()
        assertTrue(didContinue)
        syncScope.cancel()
    }

    @Test
    fun givenRequestWithWaiter_whenNoOtherRequests_thenShouldStartSync() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

        syncExecutor.startAndStopSyncAsNeeded()

        val waitingJob = backgroundScope.launch {
            syncExecutor.request {
                waitUntilLiveOrFailure()
            }
        }
        advanceUntilIdle()

        assertEquals(1, arrangement.slowSyncManager.fakeSyncFlow.subscriptionCount.value)

        arrangement.syncStateObserver.mutableSyncState.emit(SyncState.Live)
        waitingJob.join()
        syncScope.cancel()
    }

    @Test
    fun givenWaitingUntilPendingEvents_whenStateIsReached_thenShouldProceed() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

        syncExecutor.startAndStopSyncAsNeeded()

        var didContinue = false
        val waitingJob = backgroundScope.launch {
            syncExecutor.request {
                advanceUntilIdle()
                val result = waitUntilOrFailure(SyncState.GatheringPendingEvents)
                assertEquals(SyncRequestResult.Success, result)
                didContinue = true
            }
        }
        advanceUntilIdle()
        assertFalse(didContinue)
        arrangement.syncStateObserver.mutableSyncState.emit(SyncState.GatheringPendingEvents)
        advanceUntilIdle()
        waitingJob.join()
        assertTrue(didContinue)
        syncScope.cancel()
    }

    @Test
    fun givenWaitingForState_whenFailureHappens_thenShouldContinue() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

        syncExecutor.startAndStopSyncAsNeeded()
        val expectedFailure = CoreFailure.SyncEventOrClientNotFound
        var actualFailure: CoreFailure? = null
        var didContinue = false

        val waitingJob = backgroundScope.launch {
            syncExecutor.request {
                advanceUntilIdle()
                val result = waitUntilOrFailure(SyncState.GatheringPendingEvents)
                assertIs<SyncRequestResult.Failure>(result)
                actualFailure = result.error
                didContinue = true
            }
        }
        advanceUntilIdle()
        assertFalse(didContinue)
        arrangement.syncStateObserver.mutableSyncState.emit(SyncState.Failed(expectedFailure, 1.seconds))
        advanceUntilIdle()
        waitingJob.join()
        assertTrue(didContinue)
        assertEquals(expectedFailure, actualFailure)
        syncScope.cancel()
    }

    @Test
    fun givenWaitingUntilLive_whenCurrentStateIsFailed_thenShouldFailImmediately() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()
        val expectedFailure = CoreFailure.SyncEventOrClientNotFound

        syncExecutor.startAndStopSyncAsNeeded()
        arrangement.syncStateObserver.mutableSyncState.emit(SyncState.Failed(expectedFailure, 1.seconds))
        advanceUntilIdle()

        syncExecutor.request {
            val result = waitUntilLiveOrFailure()

            assertIs<SyncRequestResult.Failure>(result)
            assertEquals(expectedFailure, result.error)
        }
        syncScope.cancel()
    }

    @Test
    fun givenWaitingUntilNextLive_whenCurrentStateIsLive_thenShouldProceedImmediately() = runTest(TestKaliumDispatcher.default) {
        val (arrangement, syncExecutor) = Arrangement(backgroundScope).arrange()
        syncExecutor.startAndStopSyncAsNeeded()
        arrangement.syncStateObserver.mutableSyncState.value = SyncState.Live

        val result = backgroundScope.async { syncExecutor.request { waitUntilNextLiveOrFailure() } }
        runCurrent()

        assertTrue(result.isCompleted)
        assertEquals(SyncRequestResult.Success, result.await())
    }

    @Test
    fun givenWaitingUntilNextLive_whenCurrentStateIsFailedAndLiveStateHappens_thenShouldProceed() =
        runTest(TestKaliumDispatcher.default) {
            val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
            val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

            syncExecutor.startAndStopSyncAsNeeded()
            arrangement.syncStateObserver.mutableSyncState.emit(SyncState.Failed(CoreFailure.SyncEventOrClientNotFound, 1.seconds))
            advanceUntilIdle()

            var didContinue = false
            val waitingStarted = CompletableDeferred<Unit>()
            val waitingJob = backgroundScope.launch {
                syncExecutor.request {
                    waitingStarted.complete(Unit)
                    val result = waitUntilNextLiveOrFailure()
                    assertEquals(SyncRequestResult.Success, result)
                    didContinue = true
                }
            }
            waitingStarted.await()
            assertFalse(didContinue)

            arrangement.syncStateObserver.mutableSyncState.emit(SyncState.Live)
            advanceUntilIdle()
            waitingJob.join()

            assertTrue(didContinue)
            syncScope.cancel()
        }

    @Test
    fun givenWaitingUntilNextLive_whenStaleFailureIsEmittedBeforeSyncProgress_thenShouldIgnoreStaleFailure() =
        runTest(TestKaliumDispatcher.default) {
            val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
            val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

            syncExecutor.startAndStopSyncAsNeeded()

            var didContinue = false
            val waitingJob = backgroundScope.launch {
                syncExecutor.request {
                    val result = waitUntilNextLiveOrFailure()
                    assertEquals(SyncRequestResult.Success, result)
                    didContinue = true
                }
            }
            advanceUntilIdle()
            assertFalse(didContinue)

            arrangement.syncStateObserver.mutableSyncState.emit(SyncState.Failed(CoreFailure.SyncEventOrClientNotFound, 1.seconds))
            advanceUntilIdle()
            assertFalse(didContinue)

            arrangement.syncStateObserver.mutableSyncState.emit(SyncState.GatheringPendingEvents)
            advanceUntilIdle()
            assertFalse(didContinue)

            arrangement.syncStateObserver.mutableSyncState.emit(SyncState.Live)
            advanceUntilIdle()
            waitingJob.join()

            assertTrue(didContinue)
            syncScope.cancel()
        }

    @Test
    fun givenWaitingUntilNextLive_whenCurrentStateIsFailedAndNewFailureHappens_thenShouldFailWithNewFailure() =
        runTest(TestKaliumDispatcher.default) {
            val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
            val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()
            val expectedFailure = CoreFailure.Unknown(RuntimeException("next sync failed"))

            syncExecutor.startAndStopSyncAsNeeded()
            arrangement.syncStateObserver.mutableSyncState.emit(SyncState.Failed(CoreFailure.SyncEventOrClientNotFound, 1.seconds))
            advanceUntilIdle()

            var actualFailure: CoreFailure? = null
            var didContinue = false
            val waitingStarted = CompletableDeferred<Unit>()
            val waitingJob = backgroundScope.launch {
                syncExecutor.request {
                    waitingStarted.complete(Unit)
                    val result = waitUntilNextLiveOrFailure()
                    assertIs<SyncRequestResult.Failure>(result)
                    actualFailure = result.error
                    didContinue = true
                }
            }
            waitingStarted.await()
            assertFalse(didContinue)

            arrangement.syncStateObserver.mutableSyncState.emit(SyncState.GatheringPendingEvents)
            advanceUntilIdle()
            assertFalse(didContinue)

            arrangement.syncStateObserver.mutableSyncState.emit(SyncState.Failed(expectedFailure, 1.seconds))
            advanceUntilIdle()
            waitingJob.join()

            assertTrue(didContinue)
            assertEquals(expectedFailure, actualFailure)
            syncScope.cancel()
        }

    @Test
    fun givenOneRequest_whenSyncScopeIsCancelled_thenShouldStopSyncManagerSubscriptions() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

        syncExecutor.startAndStopSyncAsNeeded()

        syncExecutor.request {
            advanceUntilIdle()
            syncScope.cancel()
        }
        syncScope.cancel()
        assertEquals(0, arrangement.slowSyncManager.fakeSyncFlow.subscriptionCount.value)
        assertEquals(0, arrangement.incrementalSyncManager.fakeSyncFlow.subscriptionCount.value)
    }

    @Test
    fun givenSlowSyncCompletes_whenStartingAsNeeded_thenShouldStartIncrementalSync() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

        syncExecutor.startAndStopSyncAsNeeded()

        syncExecutor.request {
            arrangement.slowSyncManager.fakeSyncFlow.emit(SlowSyncStatus.Complete)
            advanceUntilIdle()

            assertEquals(1, arrangement.slowSyncManager.fakeSyncFlow.subscriptionCount.value)
            assertEquals(1, arrangement.incrementalSyncManager.fakeSyncFlow.subscriptionCount.value)
        }
        syncScope.cancel()
    }

    @Test
    fun givenSlowSyncCompletes_whenSlowSyncIsReset_thenShouldStopIncrementalSync() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

        syncExecutor.startAndStopSyncAsNeeded()

        syncExecutor.request {
            arrangement.slowSyncManager.fakeSyncFlow.emit(SlowSyncStatus.Complete)
            advanceUntilIdle()

            arrangement.slowSyncManager.fakeSyncFlow.emit(SlowSyncStatus.Ongoing(SlowSyncStep.CONNECTIONS))
            advanceUntilIdle()

            assertEquals(1, arrangement.slowSyncManager.fakeSyncFlow.subscriptionCount.value)
            assertEquals(0, arrangement.incrementalSyncManager.fakeSyncFlow.subscriptionCount.value)
        }
        syncScope.cancel()
    }

    @Test
    fun givenNoMoreRequests_whenStartingAsNeeded_thenShouldStopSync() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

        syncExecutor.startAndStopSyncAsNeeded()

        syncExecutor.request {
            advanceUntilIdle()
        }
        advanceUntilIdle()
        assertEquals(0, arrangement.slowSyncManager.fakeSyncFlow.subscriptionCount.value)
        assertEquals(0, arrangement.incrementalSyncManager.fakeSyncFlow.subscriptionCount.value)
        syncScope.cancel()
    }

    @Test
    fun givenRunningSync_whenSuspendingExecution_thenSyncHasStoppedOnReturnAndRestartsOnResume() =
        runTest(TestKaliumDispatcher.default) {
            val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
            val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

            syncExecutor.startAndStopSyncAsNeeded()

            syncExecutor.request {
                arrangement.slowSyncManager.fakeSyncFlow.emit(SlowSyncStatus.Complete)
                advanceUntilIdle()
                assertEquals(1, arrangement.incrementalSyncManager.fakeSyncFlow.subscriptionCount.value)

                syncExecutor.suspendExecution()

                // Suspension itself waits for the cancelled sync to finish.
                assertEquals(0, arrangement.slowSyncManager.fakeSyncFlow.subscriptionCount.value)
                assertEquals(0, arrangement.incrementalSyncManager.fakeSyncFlow.subscriptionCount.value)
                assertEquals(1, arrangement.incrementalSyncManager.cancelledSyncFlowCount)

                syncExecutor.resumeExecution()
                advanceUntilIdle()
                assertEquals(2, arrangement.slowSyncManager.performSyncFlowCount)
                assertEquals(1, arrangement.slowSyncManager.fakeSyncFlow.subscriptionCount.value)
            }
            syncScope.cancel()
        }

    @Test
    fun givenSuspendedExecution_whenNewRequestStarts_thenSyncWaitsForResume() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

        syncExecutor.startAndStopSyncAsNeeded()
        syncExecutor.suspendExecution()

        syncExecutor.request {
            advanceUntilIdle()
            assertEquals(0, arrangement.slowSyncManager.performSyncFlowCount)

            syncExecutor.resumeExecution()
            advanceUntilIdle()
            assertEquals(1, arrangement.slowSyncManager.fakeSyncFlow.subscriptionCount.value)
        }
        syncScope.cancel()
    }

    @Test
    fun givenNewerSuspension_whenOlderSuspensionIsCancelled_thenSyncStaysStopped() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

        syncExecutor.startAndStopSyncAsNeeded()

        syncExecutor.request {
            advanceUntilIdle()
            val older = syncExecutor.suspendExecution()
            syncExecutor.suspendExecution()
            older.cancel()
            advanceUntilIdle()

            assertEquals(1, arrangement.slowSyncManager.performSyncFlowCount)
            assertEquals(0, arrangement.slowSyncManager.fakeSyncFlow.subscriptionCount.value)
        }
        syncScope.cancel()
    }

    @Test
    fun givenSyncSlowToStop_whenSuspensionIsCancelled_thenSyncRestarts() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val stopped = CompletableDeferred<Unit>()
        var started = 0
        val slowSyncManager = object : SlowSyncManager {
            override fun performSyncFlow(): Flow<SlowSyncStatus> = flow {
                started++
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { stopped.await() }
                }
            }

            override fun resetRetryBackoff() = Unit
        }
        val syncExecutor = SyncExecutorImpl(FakeSyncStateObserver(), slowSyncManager, FakeIncrementalSyncManager(), syncScope)

        syncExecutor.startAndStopSyncAsNeeded()

        syncExecutor.request {
            advanceUntilIdle()
            val suspending = launch { syncExecutor.suspendExecution() }
            advanceUntilIdle()
            assertFalse(suspending.isCompleted)

            suspending.cancel()
            stopped.complete(Unit)
            advanceUntilIdle()
            assertEquals(2, started)
        }
        syncScope.cancel()
    }

    @Test
    fun givenNoRequests_whenExecutionResumes_thenShouldNotStartSync() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

        syncExecutor.startAndStopSyncAsNeeded()
        syncExecutor.request {
            advanceUntilIdle()
        }
        advanceUntilIdle()
        syncExecutor.suspendExecution()
        syncExecutor.resumeExecution()
        advanceUntilIdle()

        assertEquals(1, arrangement.slowSyncManager.performSyncFlowCount)
        assertEquals(0, arrangement.slowSyncManager.fakeSyncFlow.subscriptionCount.value)
        syncScope.cancel()
    }

    @Test
    @OptIn(DelicateKaliumApi::class)
    fun givenKeepSyncAlwaysOn_whenRequestBlockEnds_thenShouldKeepSync() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

        syncExecutor.startAndStopSyncAsNeeded()

        syncExecutor.request {
            keepSyncAlwaysOn()
            advanceUntilIdle()
        }
        advanceUntilIdle()
        assertEquals(1, arrangement.slowSyncManager.fakeSyncFlow.subscriptionCount.value)
        syncScope.cancel()
    }

    @Test
    fun givenMultipleRequests_whenProcessingSync_thenShouldHaveOnlyOneSubscriptionToEachSyncManager() =
        runTest(TestKaliumDispatcher.default) {
            val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
            val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

            syncExecutor.startAndStopSyncAsNeeded()

            syncExecutor.request {
                arrangement.slowSyncManager.fakeSyncFlow.emit(SlowSyncStatus.Complete)
                advanceUntilIdle()
                syncExecutor.request {
                    advanceUntilIdle()
                    assertEquals(1, arrangement.slowSyncManager.fakeSyncFlow.subscriptionCount.value)
                    assertEquals(1, arrangement.incrementalSyncManager.fakeSyncFlow.subscriptionCount.value)
                }
            }
            syncScope.cancel()
        }

    @Test
    fun givenSyncIsConnecting_whenNewRequestStarts_thenShouldNotResetBackoffOrRestartSync() =
        runTest(TestKaliumDispatcher.default) {
            listOf(
                SyncState.Waiting,
                SyncState.SlowSync,
                SyncState.GatheringPendingEvents,
            ).forEach { connectingState ->
                val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
                val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

                syncExecutor.startAndStopSyncAsNeeded()

                syncExecutor.request {
                    arrangement.syncStateObserver.mutableSyncState.emit(connectingState)
                    advanceUntilIdle()

                    syncExecutor.request {
                        advanceUntilIdle()
                        assertEquals(0, arrangement.slowSyncManager.resetRetryBackoffCount)
                        assertEquals(0, arrangement.incrementalSyncManager.resetRetryBackoffCount)
                        assertEquals(1, arrangement.slowSyncManager.performSyncFlowCount)
                        assertEquals(0, arrangement.slowSyncManager.cancelledSyncFlowCount)
                    }
                }
                syncScope.cancel()
            }
        }

    @Test
    fun givenSyncIsLive_whenNewRequestStarts_thenShouldNotRestartOrResetSync() =
        runTest(TestKaliumDispatcher.default) {
            val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
            val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

            syncExecutor.startAndStopSyncAsNeeded()

            syncExecutor.request {
                arrangement.slowSyncManager.fakeSyncFlow.emit(SlowSyncStatus.Complete)
                advanceUntilIdle()
                assertEquals(1, arrangement.incrementalSyncManager.performSyncFlowCount)

                arrangement.syncStateObserver.mutableSyncState.emit(SyncState.Live)
                advanceUntilIdle()

                syncExecutor.request {
                    advanceUntilIdle()
                    assertEquals(1, arrangement.incrementalSyncManager.performSyncFlowCount)
                    assertEquals(0, arrangement.incrementalSyncManager.cancelledSyncFlowCount)
                    assertEquals(0, arrangement.slowSyncManager.resetRetryBackoffCount)
                    assertEquals(0, arrangement.incrementalSyncManager.resetRetryBackoffCount)
                }
            }
            syncScope.cancel()
        }

    @Test
    fun givenSyncFailed_whenNewRequestStarts_thenShouldWakeRetryWithFreshBackoffWithoutRestartingSync() =
        runTest(TestKaliumDispatcher.default) {
            val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
            val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

            syncExecutor.startAndStopSyncAsNeeded()

            syncExecutor.request {
                arrangement.slowSyncManager.fakeSyncFlow.emit(SlowSyncStatus.Complete)
                advanceUntilIdle()
                assertEquals(1, arrangement.incrementalSyncManager.performSyncFlowCount)

                arrangement.syncStateObserver.mutableSyncState.emit(
                    SyncState.Failed(CoreFailure.SyncEventOrClientNotFound, 10.seconds)
                )
                val retry = arrangement.awaitRetry()
                advanceUntilIdle()

                syncExecutor.request {
                    advanceUntilIdle()
                    assertEquals(RetryTrigger.USER_REQUESTED, retry.await())
                    assertEquals(1, arrangement.incrementalSyncManager.performSyncFlowCount)
                    assertEquals(0, arrangement.incrementalSyncManager.cancelledSyncFlowCount)
                    assertEquals(1, arrangement.incrementalSyncManager.fakeSyncFlow.subscriptionCount.value)
                    assertEquals(1, arrangement.slowSyncManager.resetRetryBackoffCount)
                    assertEquals(1, arrangement.incrementalSyncManager.resetRetryBackoffCount)
                }
            }
            syncScope.cancel()
        }

    @Test
    fun givenExistingRequestAndFailedSync_whenWaitingForLive_thenShouldNotRestartSync() =
        runTest(TestKaliumDispatcher.default) {
            val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
            val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

            syncExecutor.startAndStopSyncAsNeeded()

            syncExecutor.request {
                arrangement.slowSyncManager.fakeSyncFlow.emit(SlowSyncStatus.Complete)
                advanceUntilIdle()
                assertEquals(1, arrangement.incrementalSyncManager.performSyncFlowCount)

                arrangement.syncStateObserver.mutableSyncState.emit(
                    SyncState.Failed(CoreFailure.SyncEventOrClientNotFound, 10.seconds)
                )
                advanceUntilIdle()

                assertIs<SyncRequestResult.Failure>(waitUntilLiveOrFailure())
                advanceUntilIdle()

                assertEquals(1, arrangement.incrementalSyncManager.performSyncFlowCount)
                assertEquals(0, arrangement.incrementalSyncManager.cancelledSyncFlowCount)
            }
            syncScope.cancel()
        }

    @Test
    fun givenFailedSync_whenNewRequestWaitsForLive_thenShouldWakeRetryExactlyOnce() =
        runTest(TestKaliumDispatcher.default) {
            val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
            val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()

            syncExecutor.startAndStopSyncAsNeeded()

            syncExecutor.request {
                arrangement.slowSyncManager.fakeSyncFlow.emit(SlowSyncStatus.Complete)
                advanceUntilIdle()
                assertEquals(1, arrangement.incrementalSyncManager.performSyncFlowCount)

                arrangement.syncStateObserver.mutableSyncState.emit(
                    SyncState.Failed(CoreFailure.SyncEventOrClientNotFound, 10.seconds)
                )
                advanceUntilIdle()

                val result = syncExecutor.request {
                    waitUntilLiveOrFailure()
                }
                advanceUntilIdle()

                assertIs<SyncRequestResult.Failure>(result)
                assertEquals(1, arrangement.incrementalSyncManager.performSyncFlowCount)
                assertEquals(0, arrangement.incrementalSyncManager.cancelledSyncFlowCount)
                assertEquals(1, arrangement.slowSyncManager.resetRetryBackoffCount)
                assertEquals(1, arrangement.incrementalSyncManager.resetRetryBackoffCount)
            }
            syncScope.cancel()
        }

    @Test
    fun givenFailedStateNotYetDeliveredToCollectors_whenNewRequestStarts_thenShouldWakeRetryImmediately() =
        runTest(TestKaliumDispatcher.default) {
            val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
            val syncStateObserver = PausableSyncStateObserver()
            val (arrangement, syncExecutor) = Arrangement(syncScope, syncStateObserver).arrange()

            syncExecutor.startAndStopSyncAsNeeded()

            syncExecutor.request {
                arrangement.slowSyncManager.fakeSyncFlow.emit(SlowSyncStatus.Complete)
                syncStateObserver.mutableSyncState.value = SyncState.Live
                advanceUntilIdle()
                assertEquals(1, arrangement.incrementalSyncManager.performSyncFlowCount)

                syncStateObserver.mutableSyncState.pauseDelivery()
                syncStateObserver.mutableSyncState.value =
                    SyncState.Failed(CoreFailure.SyncEventOrClientNotFound, 10.seconds)
                val retry = arrangement.awaitRetry()
                runCurrent()

                syncExecutor.request {
                    advanceUntilIdle()
                    assertEquals(RetryTrigger.USER_REQUESTED, retry.await())
                    assertEquals(1, arrangement.incrementalSyncManager.performSyncFlowCount)
                    assertEquals(0, arrangement.incrementalSyncManager.cancelledSyncFlowCount)
                }
            }
            syncScope.cancel()
        }

    @Test
    fun givenRecoveredStateNotYetDeliveredToCollectors_whenNewRequestStarts_thenShouldNotRestartSync() =
        runTest(TestKaliumDispatcher.default) {
            val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
            val syncStateObserver = PausableSyncStateObserver()
            val (arrangement, syncExecutor) = Arrangement(syncScope, syncStateObserver).arrange()

            syncExecutor.startAndStopSyncAsNeeded()

            syncExecutor.request {
                arrangement.slowSyncManager.fakeSyncFlow.emit(SlowSyncStatus.Complete)
                syncStateObserver.mutableSyncState.value =
                    SyncState.Failed(CoreFailure.SyncEventOrClientNotFound, 10.seconds)
                advanceUntilIdle()
                assertEquals(1, arrangement.incrementalSyncManager.performSyncFlowCount)

                syncStateObserver.mutableSyncState.pauseDelivery()
                syncStateObserver.mutableSyncState.value = SyncState.Live

                syncExecutor.request {
                    advanceUntilIdle()
                    assertEquals(1, arrangement.incrementalSyncManager.performSyncFlowCount)
                    assertEquals(0, arrangement.incrementalSyncManager.cancelledSyncFlowCount)
                }
            }
            syncScope.cancel()
        }

    @Test
    fun givenRetryEnteredItsWorkerBeforeObserverForwardedIt_whenNewRequestStarts_thenShouldNotCancelTheAttempt() =
        runTest(TestKaliumDispatcher.default) {
            val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
            val retryController = SyncRetryController()
            val retryDelayElapsed = CompletableDeferred<Boolean>()
            val attemptStarted = CompletableDeferred<Unit>()
            var attempts = 0
            var attemptCancelled = false
            val incrementalSyncManager = object : IncrementalSyncManager {
                override fun performSyncFlow(): Flow<IncrementalSyncStatus> = flow {
                    retryController.awaitRetry(retryController.generation(), {}) { retryDelayElapsed.await() }
                    attempts++
                    attemptStarted.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        attemptCancelled = true
                    }
                }

                override fun resetRetryBackoff() = Unit
            }
            val syncStateObserver = FakeSyncStateObserver()
            val slowSyncManager = FakeSlowSyncManager()
            val syncExecutor = SyncExecutorImpl(
                syncStateObserver,
                slowSyncManager,
                incrementalSyncManager,
                syncScope,
                retryController = retryController,
            )

            syncExecutor.startAndStopSyncAsNeeded()

            syncExecutor.request {
                slowSyncManager.fakeSyncFlow.emit(SlowSyncStatus.Complete)
                syncStateObserver.mutableSyncState.value =
                    SyncState.Failed(CoreFailure.SyncEventOrClientNotFound, 10.seconds, scheduledRetry("retry"))
                advanceUntilIdle()

                // The retry enters its worker, but the observer still forwards the schedule it replaced.
                retryDelayElapsed.complete(false)
                attemptStarted.await()

                syncExecutor.request {
                    advanceUntilIdle()
                    assertEquals(1, attempts)
                    assertFalse(attemptCancelled)
                }
            }
            syncScope.cancel()
        }

    @Test
    fun givenRetryAttemptInFlight_whenItFailsBeforeAnyProgress_thenNextLiveWaitShouldReturnItsFailure() =
        runTest(TestKaliumDispatcher.default) {
            val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
            val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()
            val expectedFailure = CoreFailure.Unknown(RuntimeException("retry failed"))

            syncExecutor.startAndStopSyncAsNeeded()

            syncExecutor.request {
                arrangement.syncStateObserver.mutableSyncState.value =
                    SyncState.Failed(CoreFailure.SyncEventOrClientNotFound, 10.seconds, SyncRetryStatus.Attempting("retry"))
                advanceUntilIdle()

                val result = syncScope.async { syncExecutor.request { waitUntilNextLiveOrFailure() } }
                advanceUntilIdle()
                assertFalse(result.isCompleted)

                arrangement.syncStateObserver.mutableSyncState.value = SyncState.Failed(expectedFailure, 1.seconds)
                advanceUntilIdle()

                assertEquals(SyncRequestResult.Failure(expectedFailure), result.await())
                assertEquals(1, arrangement.slowSyncManager.performSyncFlowCount)
                assertEquals(0, arrangement.slowSyncManager.cancelledSyncFlowCount)
            }
            syncScope.cancel()
        }

    @Test
    fun givenScheduledRetry_whenWaitMissesTheAttemptStates_thenNextLiveWaitShouldReturnFailureOnTheNextSchedule() =
        runTest(TestKaliumDispatcher.default) {
            val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
            val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()
            val expectedFailure = CoreFailure.Unknown(RuntimeException("retry failed"))

            syncExecutor.startAndStopSyncAsNeeded()

            syncExecutor.request {
                arrangement.syncStateObserver.mutableSyncState.value =
                    SyncState.Failed(CoreFailure.SyncEventOrClientNotFound, 10.seconds, scheduledRetry("first"))
                advanceUntilIdle()

                val result = syncScope.async { syncExecutor.request { waitUntilNextLiveOrFailure() } }
                advanceUntilIdle()
                assertFalse(result.isCompleted)

                // A state collector is conflated, so it can skip the attempt and its failure before the next schedule.
                arrangement.syncStateObserver.mutableSyncState.value =
                    SyncState.Failed(expectedFailure, 1.seconds, scheduledRetry("second"))
                advanceUntilIdle()

                assertEquals(SyncRequestResult.Failure(expectedFailure), result.await())
            }
            syncScope.cancel()
        }

    @Test
    fun givenFailureBeforeItsRetryIsScheduled_whenThatRetryFails_thenNextLiveWaitShouldReturnOnlyTheRetryFailure() =
        runTest(TestKaliumDispatcher.default) {
            val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
            val (arrangement, syncExecutor) = Arrangement(syncScope).arrange()
            val staleFailure = CoreFailure.SyncEventOrClientNotFound
            val expectedFailure = CoreFailure.Unknown(RuntimeException("retry failed"))

            syncExecutor.startAndStopSyncAsNeeded()

            syncExecutor.request {
                arrangement.syncStateObserver.mutableSyncState.value = SyncState.Failed(staleFailure, 10.seconds)
                advanceUntilIdle()

                val result = syncScope.async { syncExecutor.request { waitUntilNextLiveOrFailure() } }
                advanceUntilIdle()

                arrangement.syncStateObserver.mutableSyncState.value =
                    SyncState.Failed(staleFailure, 10.seconds, scheduledRetry("retry"))
                advanceUntilIdle()
                assertFalse(result.isCompleted)

                arrangement.syncStateObserver.mutableSyncState.value =
                    SyncState.Failed(staleFailure, 10.seconds, SyncRetryStatus.Attempting("retry"))
                advanceUntilIdle()
                assertFalse(result.isCompleted)

                arrangement.syncStateObserver.mutableSyncState.value = SyncState.Failed(expectedFailure, 1.seconds)
                advanceUntilIdle()

                assertEquals(SyncRequestResult.Failure(expectedFailure), result.await())
            }
            syncScope.cancel()
        }

    @Test
    fun givenActiveSync_whenStoppedForRestart_thenNewRequestsCannotRestartIt() = runTest(TestKaliumDispatcher.default) {
        val syncScope = CoroutineScope(coroutineContext + SupervisorJob())
        val (arrangement, executor) = Arrangement(syncScope).arrange()
        executor.startAndStopSyncAsNeeded()
        executor.request {
            arrangement.slowSyncManager.fakeSyncFlow.emit(SlowSyncStatus.Complete)
            advanceUntilIdle()
            assertEquals(1, arrangement.incrementalSyncManager.performSyncFlowCount)
            executor.stopForRestart()
            assertEquals(1, arrangement.incrementalSyncManager.cancelledSyncFlowCount)
            executor.suspendExecution()
            executor.resumeExecution()
            executor.startAndStopSyncAsNeeded()
            executor.request { advanceUntilIdle() }
            assertEquals(1, arrangement.incrementalSyncManager.performSyncFlowCount)
        }
        syncScope.cancel()
    }

    private fun scheduledRetry(id: String) = SyncRetryStatus.Scheduled(id, TimeSource.Monotonic.markNow() + 10.seconds)

    private class Arrangement(
        val syncScope: CoroutineScope,
        syncStateObserverOverride: SyncStateObserver? = null,
    ) {
        val syncStateObserver = FakeSyncStateObserver()
        val slowSyncManager = FakeSlowSyncManager()
        val incrementalSyncManager = FakeIncrementalSyncManager()
        val retryController = SyncRetryController()
        private val observedSyncState = syncStateObserverOverride ?: syncStateObserver

        fun arrange() = this to SyncExecutorImpl(
            observedSyncState,
            slowSyncManager,
            incrementalSyncManager,
            syncScope,
            retryController = retryController,
        )

        /** A retry wait as registered by a backing-off sync manager. */
        suspend fun awaitRetry() = retryController.generation().let { generation ->
            syncScope.async { retryController.awaitRetry(generation, {}) { awaitCancellation() } }
        }
    }

    private class PausableSyncStateObserver(
        delegate: FakeSyncStateObserver = FakeSyncStateObserver(),
    ) : SyncStateObserver by delegate {
        val mutableSyncState = PausableStateFlow<SyncState>(SyncState.Waiting)
        override val syncState: StateFlow<SyncState> = mutableSyncState
    }

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    private class PausableStateFlow<T>(initialValue: T) : StateFlow<T> {
        private val delegate = MutableStateFlow(initialValue)
        private val deliveryEnabled = MutableStateFlow(true)

        override var value: T
            get() = delegate.value
            set(value) {
                delegate.value = value
            }

        override val replayCache: List<T>
            get() = delegate.replayCache

        fun pauseDelivery() {
            deliveryEnabled.value = false
        }

        override suspend fun collect(collector: FlowCollector<T>): Nothing = delegate.collect { value ->
            deliveryEnabled.first { it }
            collector.emit(value)
        }
    }

}
