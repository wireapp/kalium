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
package com.wire.kalium.logic.feature.call

import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.logic.data.sync.SyncState
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.sync.SyncStateObserver
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import dev.mokkery.every
import dev.mokkery.mock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds

class CallBackgroundManagerTest {

    fun testProcessingSpecificStates(syncState: SyncState, appInBackground: Boolean, expected: Boolean) = runTest {
        val (arrangement, callBackgroundManager) = Arrangement()
            .withSyncStateFlow(syncStateFlow = MutableStateFlow(syncState))
            .arrange(initialBackgroundState = appInBackground)

        launch { callBackgroundManager.startProcessing() }.run {
            advanceUntilIdle()
            verifySuspend(VerifyMode.exactly(1)) { arrangement.callManager.setBackground(expected) }
            verifySuspend(VerifyMode.not) { arrangement.callManager.setBackground(!expected) }
            cancel()
        }
    }

    @Test
    fun givenAppInBackground_andSyncStateIsFailed_whenProcessing_thenSetTrue() =
        testProcessingSpecificStates(syncState = SyncStateFailedNoNetwork, appInBackground = true, expected = true)

    @Test
    fun givenAppInBackground_andSyncStateIsWaiting_whenProcessing_thenSetTrue() =
        testProcessingSpecificStates(syncState = SyncState.Waiting, appInBackground = true, expected = true)

    @Test
    fun givenAppInBackground_andSyncStateIsSlowSync_whenProcessing_thenSetFalse() =
        testProcessingSpecificStates(syncState = SyncState.SlowSync, appInBackground = true, expected = false)

    @Test
    fun givenAppInBackground_andSyncStateIsGathering_whenProcessing_thenSetFalse() =
        testProcessingSpecificStates(syncState = SyncState.GatheringPendingEvents, appInBackground = true, expected = false)

    @Test
    fun givenAppInBackground_andSyncStateIsLive_whenProcessing_thenSetFalse() =
        testProcessingSpecificStates(syncState = SyncState.Live, appInBackground = true, expected = false)

    @Test
    fun givenAppInForeground_andSyncStateIsFailed_whenProcessing_thenSetFalse() =
        testProcessingSpecificStates(syncState = SyncStateFailedNoNetwork, appInBackground = false, expected = false)

    @Test
    fun givenAppInForeground_andSyncStateIsWaiting_whenProcessing_thenSetFalse() =
        testProcessingSpecificStates(syncState = SyncState.Waiting, appInBackground = false, expected = false)

    @Test
    fun givenAppInForeground_andSyncStateIsSlowSync_whenProcessing_thenSetFalse() =
        testProcessingSpecificStates(syncState = SyncState.SlowSync, appInBackground = false, expected = false)

    @Test
    fun givenAppInForeground_andSyncStateIsGathering_whenProcessing_thenSetFalse() =
        testProcessingSpecificStates(syncState = SyncState.GatheringPendingEvents, appInBackground = false, expected = false)

    @Test
    fun givenAppInForeground_andSyncStateIsLive_whenProcessing_thenSetFalse() =
        testProcessingSpecificStates(syncState = SyncState.Live, appInBackground = false, expected = false)

    private fun testProcessingStateChange(
        syncState: SyncState,
        appInBackground: Boolean,
        newSyncState: SyncState = syncState,
        newAppInBackground: Boolean = appInBackground,
        expectedBefore: Boolean,
        expectedAfter: Boolean
    ) = runTest {
        val syncStateFlow = MutableStateFlow(syncState)
        val (arrangement, callBackgroundManager) = Arrangement()
            .withSyncStateFlow(syncStateFlow = syncStateFlow)
            .arrange(initialBackgroundState = appInBackground)

        launch { callBackgroundManager.startProcessing() }.run {
            advanceUntilIdle()
            verifySuspend(VerifyMode.exactly(1)) { arrangement.callManager.setBackground(expectedBefore) }
            verifySuspend(VerifyMode.not) { arrangement.callManager.setBackground(!expectedBefore) }

            callBackgroundManager.setBackground(newAppInBackground)
            syncStateFlow.value = newSyncState
            advanceUntilIdle()
            // The calls verified above no longer count, and an unchanged value must not be set again
            val callsAfterChange = if (expectedAfter == expectedBefore) VerifyMode.not else VerifyMode.exactly(1)
            verifySuspend(VerifyMode.not) { arrangement.callManager.setBackground(expectedBefore) }
            verifySuspend(callsAfterChange) { arrangement.callManager.setBackground(!expectedBefore) }

            cancel()
        }
    }

    @Test
    fun givenAppChangesFromForegroundToBackground_andSyncIsNotRunning_whenProcessing_thenChangeFromFalseToTrue() =
        testProcessingStateChange(
            syncState = SyncState.Waiting,
            appInBackground = false,
            newAppInBackground = true,
            expectedBefore = false,
            expectedAfter = true
        )

    @Test
    fun givenAppChangesFromForegroundToBackground_andSyncIsRunning_whenProcessing_thenKeepFalse() =
        testProcessingStateChange(
            syncState = SyncState.GatheringPendingEvents,
            appInBackground = false,
            newAppInBackground = true,
            expectedBefore = false,
            expectedAfter = false
        )

    @Test
    fun givenAppChangesFromBackgroundToForeground_andSyncIsNotRunning_whenProcessing_thenChangeFromTrueToFalse() =
        testProcessingStateChange(
            syncState = SyncState.Waiting,
            appInBackground = true,
            newAppInBackground = false,
            expectedBefore = true,
            expectedAfter = false
        )

    @Test
    fun givenAppChangesFromBackgroundToForeground_andSyncIsRunning_whenProcessing_thenKeepFalse() =
        testProcessingStateChange(
            syncState = SyncState.GatheringPendingEvents,
            appInBackground = true,
            newAppInBackground = false,
            expectedBefore = false,
            expectedAfter = false
        )

    @Test
    fun givenAppInBackground_andSyncStartsRunning_whenProcessing_thenChangeFromTrueToFalse() =
        testProcessingStateChange(
            syncState = SyncState.Waiting,
            appInBackground = true,
            newSyncState = SyncState.GatheringPendingEvents,
            expectedBefore = true,
            expectedAfter = false
        )

    @Test
    fun givenAppInBackground_andSyncStopsRunning_whenProcessing_thenChangeFromFalseToTrue() =
        testProcessingStateChange(
            syncState = SyncState.GatheringPendingEvents,
            appInBackground = true,
            newSyncState = SyncStateFailedNoNetwork,
            expectedBefore = false,
            expectedAfter = true
        )

    @Test
    fun givenAppInForeground_andSyncStartsRunning_whenProcessing_thenKeepFalse() =
        testProcessingStateChange(
            syncState = SyncState.Waiting,
            appInBackground = false,
            newSyncState = SyncState.GatheringPendingEvents,
            expectedBefore = false,
            expectedAfter = false
        )

    @Test
    fun givenAppInForeground_andSyncStopsRunning_whenProcessing_thenKeepFalse() =
        testProcessingStateChange(
            syncState = SyncState.GatheringPendingEvents,
            appInBackground = false,
            newSyncState = SyncStateFailedNoNetwork,
            expectedBefore = false,
            expectedAfter = false
        )

    inner class Arrangement() {
        internal val callManager = mock<CallManager>(mode = MockMode.autoUnit)
        val syncStateObserver: SyncStateObserver = mock<SyncStateObserver>(mode = MockMode.autoUnit)

        internal fun withSyncStateFlow(syncStateFlow: StateFlow<SyncState>) = apply {
            every { syncStateObserver.syncState } returns syncStateFlow
        }

        internal fun arrange(initialBackgroundState: Boolean = false) = this to CallBackgroundManagerImpl(
            callManager = lazy { callManager },
            syncStateObserver = lazy { syncStateObserver },
            selfUserId = TestUser.USER_ID,
            initialBackgroundState = initialBackgroundState
        )
    }

    companion object {
        private val SyncStateFailedNoNetwork = SyncState.Failed(NetworkFailure.NoNetworkConnection(null), 1.seconds)
    }
}
