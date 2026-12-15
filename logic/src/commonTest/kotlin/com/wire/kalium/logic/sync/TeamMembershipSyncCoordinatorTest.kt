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
import com.wire.kalium.logic.data.id.TeamId
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.sync.SlowSyncRepositoryImpl
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.persistence.withTestUserDatabase
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant

class TeamMembershipSyncCoordinatorTest {
    private val teamId = TeamId("new-team")
    private val completion = Instant.parse("2026-01-01T00:00:00Z")

    @Test
    fun selfJoinSurvivesRecreationAndRequestsOneFullSyncPreservingReceivingAndRecoveryState() = runTest {
        withTestUserDatabase(TestUser.USER_ID.toDao()) { db ->
            val fixture = Fixture(db.builder)
            fixture.initialize()
            val metadata = db.builder.metadataDAO
            metadata.insertValue("saved-cursor", "last_processed_event_id")
            val before = metadata.valuesByKeyRange("", "zzzz")
            assertEquals(Either.Right(Unit), fixture.coordinator().requestRefresh(teamId))
            assertEquals(teamId.value, metadata.valueByKey(TeamMembershipSyncCoordinator.PENDING_MEMBERSHIP_KEY))
            assertEquals(completion, fixture.slowSync.observeLastSlowSyncCompletionInstant().first())

            // The receiver may be acknowledged and the process restarted before the request is consumed.
            assertTrue(fixture.coordinator().refreshIfNeeded(false))
            assertEquals(null, fixture.slowSync.observeLastSlowSyncCompletionInstant().first())
            assertEquals(null, metadata.valueByKey(TeamMembershipSyncCoordinator.PENDING_MEMBERSHIP_KEY))
            assertEquals(before - SlowSyncRepositoryImpl.LAST_SLOW_SYNC_INSTANT_KEY, metadata.valuesByKeyRange("", "zzzz"))
            assertFalse(fixture.slowSync.needsToRecoverMLSGroups())
            assertFalse(fixture.slowSync.needsToPersistHistoryLostMessage())

            // Existing slow sync owns retries even if interrupted after persisting the self user.
            fixture.setLocalTeam(teamId.value)
            assertFalse(fixture.coordinator().refreshIfNeeded(true))
            assertEquals(null, fixture.slowSync.observeLastSlowSyncCompletionInstant().first())
            fixture.slowSync.setLastSlowSyncCompletionInstant(completion)
            fixture.coordinator().requestRefresh(teamId)
            assertFalse(fixture.coordinator().refreshIfNeeded(false))
            assertEquals(completion, fixture.slowSync.observeLastSlowSyncCompletionInstant().first())
        }
    }

    @Test
    fun missedJoinIsRepairedWithoutUpdatingLocalUserBeforeFullSync() = runTest {
        withTestUserDatabase(TestUser.USER_ID.toDao()) { db ->
            val fixture = Fixture(db.builder)
            fixture.initialize()
            assertTrue(fixture.coordinator().refreshIfNeeded(true))
            assertEquals(null, db.builder.userDAO.getTeamIdByQualifiedID(TestUser.USER_ID.toDao()))
            assertEquals(null, fixture.slowSync.observeLastSlowSyncCompletionInstant().first())
        }
    }

    @Test
    fun unchangedPersonalAccountDoesNotRequestFullSyncOrCheckSelfAfterEveryBatch() = runTest {
        withTestUserDatabase(TestUser.USER_ID.toDao()) { db ->
            val fixture = Fixture(db.builder)
            fixture.initialize()
            everySuspend { fixture.repository.fetchSelfTeamId() } returns Either.Right(null)
            assertFalse(fixture.coordinator().refreshIfNeeded(true))
            assertFalse(fixture.coordinator().refreshIfNeeded(false))
            verifySuspend(VerifyMode.exactly(1)) { fixture.repository.fetchSelfTeamId() }
            assertEquals(completion, fixture.slowSync.observeLastSlowSyncCompletionInstant().first())
        }
    }

    @Test
    fun unchangedTeamAndDuplicateJoinDoNotCheckSelfOrRequestFullSync() = runTest {
        withTestUserDatabase(TestUser.USER_ID.toDao()) { db ->
            val fixture = Fixture(db.builder)
            fixture.initialize(teamId.value)
            fixture.coordinator().requestRefresh(teamId)
            fixture.coordinator().requestRefresh(teamId)
            assertFalse(fixture.coordinator().refreshIfNeeded(true))
            verifySuspend(VerifyMode.not) { fixture.repository.fetchSelfTeamId() }
            assertEquals(null, db.builder.metadataDAO.valueByKey(TeamMembershipSyncCoordinator.PENDING_MEMBERSHIP_KEY))
            assertEquals(completion, fixture.slowSync.observeLastSlowSyncCompletionInstant().first())
        }
    }

    @Test
    fun joinRequestIsRetainedWhileSelfIsStaleAndAcrossNetworkFailureAndCancellation() = runTest {
        withTestUserDatabase(TestUser.USER_ID.toDao()) { db ->
            val fixture = Fixture(db.builder)
            fixture.initialize()
            fixture.coordinator().requestRefresh(teamId)
            everySuspend { fixture.repository.fetchSelfTeamId() } returns Either.Right(null)
            assertFailsWith<KaliumSyncException> { fixture.coordinator().refreshIfNeeded(false) }
            everySuspend { fixture.repository.fetchSelfTeamId() } returns Either.Left(NetworkFailure.NoNetworkConnection(null))
            assertFailsWith<KaliumSyncException> { fixture.coordinator().refreshIfNeeded(true) }
            everySuspend { fixture.repository.fetchSelfTeamId() } calls { throw CancellationException("Process stopped") }
            assertFailsWith<CancellationException> { fixture.coordinator().refreshIfNeeded(true) }
            assertEquals(teamId.value, db.builder.metadataDAO.valueByKey(TeamMembershipSyncCoordinator.PENDING_MEMBERSHIP_KEY))
            assertEquals(completion, fixture.slowSync.observeLastSlowSyncCompletionInstant().first())
            everySuspend { fixture.repository.fetchSelfTeamId() } returns Either.Right(teamId)
            assertTrue(fixture.coordinator().refreshIfNeeded(true))
        }
    }

    @Test
    fun missedJoinCanRetryNetworkFailureWithoutMutatingLocalUser() = runTest {
        withTestUserDatabase(TestUser.USER_ID.toDao()) { db ->
            val fixture = Fixture(db.builder)
            fixture.initialize()
            everySuspend { fixture.repository.fetchSelfTeamId() } returns Either.Left(NetworkFailure.NoNetworkConnection(null))
            assertFailsWith<KaliumSyncException> { fixture.coordinator().refreshIfNeeded(true) }
            assertEquals(null, db.builder.userDAO.getTeamIdByQualifiedID(TestUser.USER_ID.toDao()))
            assertEquals(completion, fixture.slowSync.observeLastSlowSyncCompletionInstant().first())
            everySuspend { fixture.repository.fetchSelfTeamId() } returns Either.Right(teamId)
            assertTrue(fixture.coordinator().refreshIfNeeded(true))
        }
    }

    private inner class Fixture(val database: UserDatabaseBuilder) {
        val repository = mock<UserRepository>()
        val slowSync = SlowSyncRepositoryImpl(database.metadataDAO)
        fun coordinator() = TeamMembershipSyncCoordinator(database, repository, TestUser.USER_ID)
        suspend fun initialize(localTeam: String? = null) {
            setLocalTeam(localTeam)
            slowSync.setLastSlowSyncCompletionInstant(completion)
            everySuspend { repository.fetchSelfTeamId() } returns Either.Right(teamId)
        }
        suspend fun setLocalTeam(team: String?) {
            database.userDAO.upsertUser(TestUser.ENTITY.copy(team = team))
        }
    }
}
