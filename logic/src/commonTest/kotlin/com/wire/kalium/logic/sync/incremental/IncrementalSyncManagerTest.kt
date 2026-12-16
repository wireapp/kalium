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

package com.wire.kalium.logic.sync.incremental

import app.cash.turbine.test
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.data.sync.InMemoryIncrementalSyncRepository
import com.wire.kalium.logic.data.sync.IncrementalSyncRepository
import com.wire.kalium.logic.data.sync.IncrementalSyncStatus
import com.wire.kalium.logic.fakes.network.FakeNetworkStateObserver
import com.wire.kalium.logic.util.ExponentialDurationHelper
import com.wire.kalium.logic.util.ExponentialDurationHelperImpl
import com.wire.kalium.logic.util.flowThatFailsOnFirstTime
import com.wire.kalium.network.CurrentNetwork
import com.wire.kalium.network.NetworkState
import io.mockative.Mock
import io.mockative.any
import io.mockative.coEvery
import io.mockative.coVerify
import io.mockative.every
import io.mockative.mock
import io.mockative.once
import io.mockative.twice
import io.mockative.verify
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class IncrementalSyncManagerTest {

    @Test
    fun givenDefaultState_whenStartingIncrementalManager_thenShouldStartWorker() = runTest {
        val sharedFlow = MutableSharedFlow<EventSource>()

        val (arrangement, incrementalSyncManager) = Arrangement()
            .withWorkerReturning(sharedFlow)
            .arrange()

        incrementalSyncManager.performSyncFlow().test {
            val firstStatus = awaitItem()
            assertEquals(IncrementalSyncStatus.Pending, firstStatus)
            assertEquals(1, sharedFlow.subscriptionCount.value)
            cancelAndIgnoreRemainingEvents()
        }

        coVerify {
            arrangement.incrementalSyncWorker.processEventsFlow()
        }.wasInvoked(exactly = once)
    }

    @Test
    fun givenDefaultState_whenStartingIncrementalSync_thenShouldResetRetryTimer() = runTest {
        val sharedFlow = MutableSharedFlow<EventSource>()

        val (arrangement, incrementalSyncManager) = Arrangement()
            .withWorkerReturning(sharedFlow)
            .arrange()

        incrementalSyncManager.performSyncFlow().test {
            advanceUntilIdle()
            cancelAndIgnoreRemainingEvents()
        }

        verify {
            arrangement.exponentialDurationHelper.reset()
        }.wasInvoked(exactly = once)
    }

    @Test
    fun givenNormalOperation_whenWorkerEmitsSources_thenShouldUpdateRepositoryWithState() = runTest {
        val sourceFlow = Channel<EventSource>(Channel.UNLIMITED)

        val (arrangement, incrementalSyncManager) = Arrangement()
            .withWorkerReturning(sourceFlow.consumeAsFlow())
            .arrange()

        incrementalSyncManager.performSyncFlow().test {
            sourceFlow.send(EventSource.PENDING)

            advanceUntilIdle()
            assertEquals(IncrementalSyncStatus.FetchingPendingEvents, arrangement.incrementalSyncRepository.incrementalSyncState.first())

            sourceFlow.send(EventSource.LIVE)
            advanceUntilIdle()
            assertEquals(IncrementalSyncStatus.Live, arrangement.incrementalSyncRepository.incrementalSyncState.first())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenWorkerThrows_whenPerformingSync_thenShouldUpdateRepositoryWithFailedState() = runTest {
        val (arrangement, incrementalSyncManager) = Arrangement()
            .withWorkerReturning(flowThatFailsOnFirstTime())
            .arrange()

        incrementalSyncManager.performSyncFlow().test {
            advanceUntilIdle()
            assertIs<IncrementalSyncStatus.Failed>(arrangement.incrementalSyncRepository.incrementalSyncState.first())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenWorkerThrowsNonCancellation_whenPerformingSync_thenShouldRetry() = runTest {
        val (arrangement, incrementalSyncManager) = Arrangement()
            .withWorkerReturning(flowThatFailsOnFirstTime())
            .withRecoveringFromFailure()
            .arrange()

        incrementalSyncManager.performSyncFlow().test {
            advanceUntilIdle()
            coVerify {
                arrangement.incrementalSyncRecoveryHandler.recover(any(), any())
            }.wasInvoked(exactly = once)

            coVerify {
                arrangement.incrementalSyncWorker.processEventsFlow()
            }.wasInvoked(exactly = twice)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenRetryIsWaitingForExponentialDelay_whenRestartingSync_thenShouldPerformOnlyTwice() = runTest {
        val recoverJob = Job()
        val (arrangement, incrementalSyncManager) = Arrangement()
            .withWorkerReturning(flowThatFailsOnFirstTime())
            .withRecoveringFromFailure { recoverJob.join(); it.retry() }
            .arrange()

        incrementalSyncManager.performSyncFlow().test {
            advanceUntilIdle()
            coVerify {
                arrangement.incrementalSyncWorker.processEventsFlow()
            }.wasInvoked(exactly = once)
            cancelAndIgnoreRemainingEvents()
        }

        incrementalSyncManager.performSyncFlow().test {
            // Now recover from the exponential backoff
            recoverJob.complete()
            advanceUntilIdle()

            coVerify {
                arrangement.incrementalSyncWorker.processEventsFlow()
            }.wasInvoked(exactly = once)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenWorkerThrowsCancellation_whenPerformingSync_thenShouldNotRetry() = runTest {
        val workerFlow = Channel<EventSource>(Channel.UNLIMITED)
        val (arrangement, incrementalSyncManager) = Arrangement()
            .withWorkerReturning(workerFlow.consumeAsFlow())
            .withRecoveringFromFailure()
            .arrange()

        incrementalSyncManager.performSyncFlow().test {
            advanceUntilIdle()
            coVerify {
                arrangement.incrementalSyncRecoveryHandler.recover(any(), any())
            }.wasNotInvoked()

            coVerify {
                arrangement.incrementalSyncWorker.processEventsFlow()
            }.wasInvoked(exactly = once)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenDefaultState_whenCancellingSync_thenShouldUpdateIncrementalSyncStatusToPendingAgain() =
        runTest {
            val workerChannel = Channel<EventSource>(capacity = Channel.UNLIMITED)
            val (arrangement, incrementalSyncManager) = Arrangement()
                .withWorkerReturning(workerChannel.consumeAsFlow())
                .arrange()

            incrementalSyncManager.performSyncFlow().test { // Start
                workerChannel.send(EventSource.PENDING)
                advanceUntilIdle()
                cancelAndIgnoreRemainingEvents()
            } // Stop

            assertEquals(IncrementalSyncStatus.Pending, arrangement.incrementalSyncRepository.incrementalSyncState.first())
        }

    @Test
    fun givenLiveState_whenCancellingSync_thenShouldUpdateIncrementalSyncStatusToPendingAgain() =
        runTest {
            val workerChannel = Channel<EventSource>(capacity = Channel.UNLIMITED)
            val (arrangement, incrementalSyncManager) = Arrangement()
                .withWorkerReturning(workerChannel.consumeAsFlow())
                .arrange()

            incrementalSyncManager.performSyncFlow().test { // Start
                workerChannel.send(EventSource.LIVE)
                advanceUntilIdle()
                cancelAndIgnoreRemainingEvents()
            } // Stop

            assertEquals(IncrementalSyncStatus.Pending, arrangement.incrementalSyncRepository.incrementalSyncState.first())
        }

    @Test
    fun givenSyncIsLive_whenWorkerEmitsSources_thenShouldResetExponentialDuration() = runTest {
        val sourceFlow = Channel<EventSource>(Channel.UNLIMITED)

        val (arrangement, incrementalSyncManager) = Arrangement()
            .withWorkerReturning(sourceFlow.consumeAsFlow())
            .arrange()

        incrementalSyncManager.performSyncFlow().test {
            sourceFlow.send(EventSource.LIVE)
            advanceUntilIdle()
            cancelAndIgnoreRemainingEvents()
        }

        verify {
            arrangement.exponentialDurationHelper.reset()
        }.wasInvoked(exactly = twice)
        // IncrementalSyncManager resets when it starts as well
    }

    @Test
    fun givenWorkerFailure_whenPerformingSync_thenShouldCalculateNextExponentialDelay() = runTest {
        val (arrangement, incrementalSyncManager) = Arrangement()
            .withWorkerReturning(flowThatFailsOnFirstTime())
            .withRecoveringFromFailure()
            .withNextExponentialDuration(1.seconds)
            .arrange()

        incrementalSyncManager.performSyncFlow().test {
            advanceUntilIdle()
            cancelAndIgnoreRemainingEvents()
        }

        verify {
            arrangement.exponentialDurationHelper.next()
        }.wasInvoked(exactly = once)
    }

    @Test
    fun givenDefaultState_whenStartingSync_thenShouldResetExponentialDuration() = runTest {
        val sourceFlow = Channel<EventSource>(Channel.UNLIMITED)

        val (arrangement, incrementalSyncManager) = Arrangement()
            .withWorkerReturning(sourceFlow.consumeAsFlow())
            .arrange()

        incrementalSyncManager.performSyncFlow().test {
            advanceUntilIdle()
            verify {
                arrangement.exponentialDurationHelper.reset()
            }.wasInvoked(exactly = once)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenSyncIsWaitingToRetry_whenCancellingSync_thenShouldUpdateIncrementalSyncStatusToPendingAgain() = runTest {
        val (arrangement, incrementalSyncManager) = Arrangement()
            .withWorkerReturning(flowThatFailsOnFirstTime())
            .withRecoveringFromFailure()
            .withRetryDelayNeverEnding()
            .arrange()

        incrementalSyncManager.performSyncFlow().test { // Start
            advanceUntilIdle()
            assertIs<IncrementalSyncStatus.Failed>(arrangement.incrementalSyncRepository.incrementalSyncState.first())
            cancelAndIgnoreRemainingEvents()
        } // Stop while waiting for the retry delay

        assertEquals(IncrementalSyncStatus.Pending, arrangement.incrementalSyncRepository.incrementalSyncState.first())
    }

    @Test
    fun givenDnsIsNotReadyImmediately_whenNetworkReconnects_thenShouldRetryWithMinimumDelay() = runTest {
        val networkState = MutableStateFlow<NetworkState>(NetworkState.NotConnected)
        var attempts = 0
        val workerFlow = flow<EventSource> {
            attempts++
            if (attempts <= 2) throw IOException("DNS is not ready")
        }
        val (arrangement, incrementalSyncManager) = Arrangement(
            exponentialDurationHelperOverride = ExponentialDurationHelperImpl(1.seconds, 10.minutes),
            configureDefaultExponentialDuration = false,
        )
            .withWorkerReturning(workerFlow)
            .withRecoveringFromFailure()
            .withNetworkState(networkState)
            .arrange()

        incrementalSyncManager.performSyncFlow().test {
            awaitItem()
            runCurrent()
            assertEquals(
                1.seconds,
                (arrangement.incrementalSyncRepository.incrementalSyncState.first() as IncrementalSyncStatus.Failed).retryDelay
            )

            networkState.value = NetworkState.ConnectedWithInternet
            runCurrent()

            assertEquals(2, attempts)
            assertEquals(
                1.seconds,
                (arrangement.incrementalSyncRepository.incrementalSyncState.first() as IncrementalSyncStatus.Failed).retryDelay
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenBackoffHasGrown_whenAnotherValidatedNetworkBecomesAvailable_thenShouldRetryRightAway() = runTest {
        val currentNetwork = MutableStateFlow<CurrentNetwork?>(WIFI)
        var attempts = 0
        val workerFlow = flow {
            attempts++
            if (currentNetwork.value == WIFI) throw IOException("The backend is not reachable through Wi-Fi")
            emit(EventSource.LIVE)
            awaitCancellation()
        }
        val (arrangement, incrementalSyncManager) = Arrangement(
            exponentialDurationHelperOverride = ExponentialDurationHelperImpl(1.seconds, 10.minutes),
            configureDefaultExponentialDuration = false,
        )
            .withWorkerReturning(workerFlow)
            .withRecoveringFromFailure()
            .withCurrentNetwork(currentNetwork)
            .arrange()
        val syncJob = incrementalSyncManager.performSyncFlow().launchIn(backgroundScope)
        runCurrent()
        repeat(3) {
            advanceTimeBy(arrangement.failedState().retryDelay)
            runCurrent()
        }
        assertEquals(8.seconds, arrangement.failedState().retryDelay)
        val attemptsOnWifi = attempts

        // Moving to mobile data keeps the network state ConnectedWithInternet; only the current network changes.
        currentNetwork.value = CELLULAR
        runCurrent()

        assertEquals(attemptsOnWifi + 1, attempts)
        assertEquals(IncrementalSyncStatus.Live, arrangement.incrementalSyncRepository.incrementalSyncState.first())
        syncJob.cancel()
    }

    @Test
    fun givenNetworkChangesWhileAnAttemptRuns_whenThatAttemptFails_thenShouldRetryRightAway() = runTest {
        val currentNetwork = MutableStateFlow<CurrentNetwork?>(WIFI)
        var attempts = 0
        val workerFlow = flow {
            attempts++
            if (attempts == 1) {
                currentNetwork.value = CELLULAR
                throw IOException("The Wi-Fi connection was lost")
            }
            emit(EventSource.LIVE)
            awaitCancellation()
        }
        val (arrangement, incrementalSyncManager) = Arrangement(configureDefaultExponentialDuration = false)
            .withWorkerReturning(workerFlow)
            .withRecoveringFromFailure()
            .withNextExponentialDuration(10.minutes)
            .withCurrentNetwork(currentNetwork)
            .arrange()

        val syncJob = incrementalSyncManager.performSyncFlow().launchIn(backgroundScope)
        runCurrent()

        assertEquals(2, attempts)
        assertEquals(IncrementalSyncStatus.Live, arrangement.incrementalSyncRepository.incrementalSyncState.first())
        syncJob.cancel()
    }

    private class Arrangement(
        exponentialDurationHelperOverride: ExponentialDurationHelper? = null,
        private val configureDefaultExponentialDuration: Boolean = true,
    ) {

        @Mock
        private val mockedExponentialDurationHelper = mock(ExponentialDurationHelper::class)

        val exponentialDurationHelper: ExponentialDurationHelper = exponentialDurationHelperOverride ?: mockedExponentialDurationHelper

        @Mock
        val incrementalSyncWorker = mock(IncrementalSyncWorker::class)

        val incrementalSyncRepository: IncrementalSyncRepository = InMemoryIncrementalSyncRepository()

        @Mock
        val incrementalSyncRecoveryHandler = mock(IncrementalSyncRecoveryHandler::class)

        val networkStateObserver = FakeNetworkStateObserver()

        init {
            withNetworkState(MutableStateFlow(NetworkState.ConnectedWithInternet))
            if (configureDefaultExponentialDuration) {
                withNextExponentialDuration(1.seconds)
            }
        }

        suspend fun withWorkerReturning(sourceFlow: Flow<EventSource>) = apply {
            coEvery {
                incrementalSyncWorker.processEventsFlow()
            }.returns(sourceFlow)
        }

        suspend fun withRecoveringFromFailure(onRecover: suspend (OnIncrementalSyncRetryCallback) -> Unit = { it.retry() }) = apply {
            coEvery {
                incrementalSyncRecoveryHandler.recover(any(), any())
            }.invokes { args ->
                val onRetryCallback = args[1] as OnIncrementalSyncRetryCallback
                onRecover(onRetryCallback)
            }
        }

        fun withRetryDelayNeverEnding() = apply {
            networkStateObserver.reconnectWaitOverride = { awaitCancellation() }
        }

        fun withNetworkState(networkStateFlow: StateFlow<NetworkState>) = apply {
            networkStateObserver.networkStateFlow = networkStateFlow
        }

        fun withCurrentNetwork(currentNetworkFlow: StateFlow<CurrentNetwork?>) = apply {
            networkStateObserver.currentNetworkFlow = currentNetworkFlow
        }

        suspend fun failedState() = assertIs<IncrementalSyncStatus.Failed>(incrementalSyncRepository.incrementalSyncState.first())

        fun withNextExponentialDuration(duration: Duration) = apply {
            every {
                exponentialDurationHelper.next()
            }.returns(duration)
        }

        fun arrange() = this to IncrementalSyncManager(
            incrementalSyncWorker = incrementalSyncWorker,
            incrementalSyncRepository = incrementalSyncRepository,
            incrementalSyncRecoveryHandler = incrementalSyncRecoveryHandler,
            networkStateObserver = networkStateObserver,
            exponentialDurationHelper = exponentialDurationHelper,
            userScopedLogger = kaliumLogger
        )
    }

    private companion object {
        val WIFI = CurrentNetwork("wifi", CurrentNetwork.Type.WIFI, hasInternetAccess = true)
        val CELLULAR = CurrentNetwork("cellular", CurrentNetwork.Type.CELLULAR, hasInternetAccess = true)
    }
}
