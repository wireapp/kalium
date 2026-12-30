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
package com.wire.kalium.logic.sync

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.logic.data.sync.IncrementalSyncRepository
import com.wire.kalium.logic.data.sync.IncrementalSyncStatus
import com.wire.kalium.logic.feature.call.CallManager
import com.wire.kalium.common.logger.kaliumLogger
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.time.Duration

class AvsSyncStateReporterTest {

    @Test
    fun givenGatheringEventsSyncState_whenStartingReporting_thenInvokeReportProcessNotificationsWithTrue() =
        testReporting(IncrementalSyncStatus.FetchingPendingEvents, processNotifications = true, callHistorySynced = false)

    @Test
    fun givenLiveSyncState_whenStartingReporting_thenInvokeReportProcessNotificationsWithFalse() =
        testReporting(IncrementalSyncStatus.Live, processNotifications = false, callHistorySynced = true)

    @Test
    fun givenPendingIncrementalSyncState_whenStartingReporting_thenInvokeReportProcessNotificationsWithFalse() =
        testReporting(IncrementalSyncStatus.Pending, processNotifications = false, callHistorySynced = false)

    @Test
    fun givenFailedIncrementalSyncState_whenStartingReporting_thenInvokeReportProcessNotificationsWithFalse() =
        testReporting(
            IncrementalSyncStatus.Failed(CoreFailure.SyncEventOrClientNotFound, Duration.ZERO),
            processNotifications = false,
            callHistorySynced = false
        )

    private fun testReporting(status: IncrementalSyncStatus, processNotifications: Boolean, callHistorySynced: Boolean) = runTest {
        val (arrangement, avsSyncStateReporter) = Arrangement()
            .withIncrementalSyncStatus(status)
            .arrange()

        avsSyncStateReporter.execute()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.callManager.reportProcessNotifications(processNotifications)
            arrangement.callManager.reportCallHistorySyncState(callHistorySynced)
        }
    }

    private class Arrangement {

        val callManager: CallManager = mock<CallManager>(mode = MockMode.autoUnit)
        val incrementalSyncRepository: IncrementalSyncRepository = mock<IncrementalSyncRepository>(mode = MockMode.autoUnit)

        fun arrange() = this to AvsSyncStateReporterImpl(
            callManager = lazy { callManager },
            incrementalSyncRepository = incrementalSyncRepository,
            kaliumLogger = kaliumLogger
        )

        fun withIncrementalSyncStatus(status: IncrementalSyncStatus) = apply {
            every { incrementalSyncRepository.incrementalSyncState } returns flowOf(status)
        }
    }
}
