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
package com.wire.kalium.logic.sync

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.sync.InMemoryIncrementalSyncRepository
import com.wire.kalium.logic.data.sync.IncrementalSyncStatus
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.logic.data.team.SelfTeamRefreshRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SelfTeamRefreshManagerTest {

    @Test
    fun givenRefreshIsPending_whenSyncBecomesLive_thenRefreshRunsAndFlagIsCleared() = runTest {
        val arrangement = Arrangement(isRefreshNeeded = true).start(this)

        arrangement.syncState(IncrementalSyncStatus.Live)

        assertEquals(1, arrangement.refreshes)
        assertFalse(arrangement.selfTeamRefreshRepository.isRefreshNeeded.value)
    }

    @Test
    fun givenSyncIsLive_whenRefreshIsRequested_thenRefreshRuns() = runTest {
        val arrangement = Arrangement(isRefreshNeeded = false).start(this)
        arrangement.syncState(IncrementalSyncStatus.Live)
        assertEquals(0, arrangement.refreshes)

        arrangement.selfTeamRefreshRepository.isRefreshNeeded.value = true
        runCurrent()

        assertEquals(1, arrangement.refreshes)
        assertFalse(arrangement.selfTeamRefreshRepository.isRefreshNeeded.value)
    }

    @Test
    fun givenRefreshIsPending_whenSyncIsNotLive_thenRefreshDoesNotRun() = runTest {
        val arrangement = Arrangement(isRefreshNeeded = true).start(this)

        arrangement.syncState(IncrementalSyncStatus.FetchingPendingEvents)

        assertEquals(0, arrangement.refreshes)
        assertTrue(arrangement.selfTeamRefreshRepository.isRefreshNeeded.value)
    }

    @Test
    fun givenRefreshFails_whenSyncBecomesLiveAgain_thenFlagIsKeptAndRefreshRetries() = runTest {
        val arrangement = Arrangement(isRefreshNeeded = true, result = Either.Left(NetworkFailure.NoNetworkConnection(null))).start(this)

        arrangement.syncState(IncrementalSyncStatus.Live)
        assertEquals(1, arrangement.refreshes)
        assertTrue(arrangement.selfTeamRefreshRepository.isRefreshNeeded.value)

        arrangement.result = Either.Right(Unit)
        arrangement.syncState(IncrementalSyncStatus.Pending)
        arrangement.syncState(IncrementalSyncStatus.Live)

        assertEquals(2, arrangement.refreshes)
        assertFalse(arrangement.selfTeamRefreshRepository.isRefreshNeeded.value)
    }

    private class FakeSelfTeamRefreshRepository(isRefreshNeeded: Boolean) : SelfTeamRefreshRepository {
        val isRefreshNeeded = MutableStateFlow(isRefreshNeeded)
        override fun observeNeedsRefresh(): Flow<Boolean> = isRefreshNeeded
        override suspend fun setNeedsRefresh(value: Boolean): Either<StorageFailure, Unit> {
            isRefreshNeeded.value = value
            return Either.Right(Unit)
        }
    }

    private class Arrangement(isRefreshNeeded: Boolean, var result: Either<CoreFailure, Unit> = Either.Right(Unit)) {
        val selfTeamRefreshRepository = FakeSelfTeamRefreshRepository(isRefreshNeeded)
        private val incrementalSyncRepository = InMemoryIncrementalSyncRepository()
        private lateinit var scope: TestScope
        var refreshes = 0

        fun start(testScope: TestScope) = apply {
            scope = testScope
            val manager = SelfTeamRefreshManager(incrementalSyncRepository, selfTeamRefreshRepository, {
                refreshes++
                result
            })
            testScope.backgroundScope.launch { manager() }
            testScope.runCurrent()
        }

        suspend fun syncState(status: IncrementalSyncStatus) {
            incrementalSyncRepository.updateIncrementalSyncState(status)
            scope.runCurrent()
        }
    }
}
