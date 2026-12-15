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

import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.data.id.TeamId
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.sync.SlowSyncRepositoryImpl
import com.wire.kalium.logic.data.sync.SlowSyncStatus
import com.wire.kalium.logic.data.sync.SlowSyncStep
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.fakes.network.FakeNetworkStateObserver
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.sync.slow.SlowSyncCriteriaProvider
import com.wire.kalium.logic.sync.slow.SlowSyncManager
import com.wire.kalium.logic.sync.slow.SlowSyncRecoveryHandler
import com.wire.kalium.logic.sync.slow.SlowSyncWorker
import com.wire.kalium.logic.sync.slow.SyncCriteriaResolution
import com.wire.kalium.persistence.withTestUserDatabase
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class TeamMembershipFullSyncRecoveryTest {
    @Test
    fun fullSyncRestartsAfterFailureOrInterruptionEvenWhenSelfAlreadyHasTeam() = runTest {
        for (failWithNetworkError in listOf(false, true)) {
            withTestUserDatabase(TestUser.USER_ID.toDao()) { db ->
                val database = db.builder
                val slowSync = SlowSyncRepositoryImpl(database.metadataDAO)
                database.userDAO.upsertUser(TestUser.ENTITY.copy(team = null))
                slowSync.setLastSlowSyncCompletionInstant(Instant.parse("2026-01-01T00:00:00Z"))
                val users = mock<UserRepository>()
                everySuspend { users.fetchSelfTeamId() } returns Either.Right(TeamId("joined-team"))
                val coordinator = TeamMembershipSyncCoordinator(database, users, TestUser.USER_ID)
                assertTrue(coordinator.refreshIfNeeded(true))

                val criteria = mock<SlowSyncCriteriaProvider>()
                everySuspend { criteria.syncCriteriaFlow() } returns flowOf(SyncCriteriaResolution.Ready)
                val worker = mock<SlowSyncWorker>()
                val recovery = mock<SlowSyncRecoveryHandler>()
                val selfPersisted = CompletableDeferred<Unit>()
                val failed = CompletableDeferred<Unit>()
                var attempts = 0
                everySuspend { recovery.recover(any(), any()) } calls { failed.complete(Unit); Unit }
                everySuspend { worker.slowSyncStepsFlow(any()) } calls {
                    flow {
                        attempts++
                        database.userDAO.upsertUser(TestUser.ENTITY.copy(team = "joined-team"))
                        emit(SlowSyncStep.SELF_USER)
                        selfPersisted.complete(Unit)
                        if (attempts == 1) {
                            if (failWithNetworkError) throw KaliumSyncException("Network failed after self sync", NetworkFailure.NoNetworkConnection(null))
                            awaitCancellation()
                        }
                        emit(SlowSyncStep.SELF_TEAM)
                        emit(SlowSyncStep.CONTACTS)
                    }
                }
                fun manager() = SlowSyncManager(
                    slowSyncCriteriaProvider = criteria,
                    slowSyncRepository = slowSync,
                    slowSyncWorker = worker,
                    slowSyncRecoveryHandler = recovery,
                    networkStateObserver = FakeNetworkStateObserver(),
                    syncMigrationStepsProvider = { mock() },
                    userScopedLogger = kaliumLogger,
                    apiVersion = 5,
                )
                val interrupted = launch { manager().performSyncFlow().collect() }
                selfPersisted.await()
                if (failWithNetworkError) failed.await()
                interrupted.cancelAndJoin()
                assertEquals("joined-team", database.userDAO.getTeamIdByQualifiedID(TestUser.USER_ID.toDao()))
                assertEquals(null, slowSync.observeLastSlowSyncCompletionInstant().first())
                assertFalse(coordinator.refreshIfNeeded(true))

                val restarted = launch { manager().performSyncFlow().collect() }
                slowSync.slowSyncStatus.first { it == SlowSyncStatus.Complete }
                assertNotNull(slowSync.observeLastSlowSyncCompletionInstant().first())
                assertEquals(2, attempts)
                assertFalse(slowSync.needsToRecoverMLSGroups())
                assertFalse(slowSync.needsToPersistHistoryLostMessage())
                restarted.cancelAndJoin()
            }
        }
    }
}
