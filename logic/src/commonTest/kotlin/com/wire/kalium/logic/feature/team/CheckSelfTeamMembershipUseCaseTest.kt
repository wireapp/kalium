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
package com.wire.kalium.logic.feature.team

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.id.TeamId
import com.wire.kalium.logic.data.team.SelfTeamRefreshRepository
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.sync.SyncStateObserver
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CheckSelfTeamMembershipUseCaseTest {

    @Test
    fun givenSelfTeamIsStoredLocally_whenChecking_thenBackendIsNotAskedAndNoRefreshIsRequested() = runTest {
        val arrangement = Arrangement(localTeamId = TEAM_ID)

        arrangement.useCase()

        verifySuspend(VerifyMode.not) { arrangement.userRepository.getRemoteSelfTeamId() }
        assertFalse(arrangement.selfTeamRefreshRepository.isRefreshNeeded.value)
    }

    @Test
    fun givenNoLocalTeamAndRemoteTeam_whenChecking_thenRefreshIsRequested() = runTest {
        val arrangement = Arrangement(localTeamId = null, remoteTeamId = Either.Right(TEAM_ID))

        arrangement.useCase()

        assertTrue(arrangement.selfTeamRefreshRepository.isRefreshNeeded.value)
    }

    @Test
    fun givenNoLocalTeamAndNoRemoteTeam_whenChecking_thenNoRefreshIsRequested() = runTest {
        val arrangement = Arrangement(localTeamId = null, remoteTeamId = Either.Right(null))

        arrangement.useCase()

        verifySuspend(VerifyMode.exactly(1)) { arrangement.userRepository.getRemoteSelfTeamId() }
        assertFalse(arrangement.selfTeamRefreshRepository.isRefreshNeeded.value)
    }

    @Test
    fun givenRemoteTeamCannotBeRead_whenChecking_thenNoRefreshIsRequested() = runTest {
        val arrangement = Arrangement(localTeamId = null, remoteTeamId = Either.Left(NetworkFailure.NoNetworkConnection(null)))

        arrangement.useCase()

        assertFalse(arrangement.selfTeamRefreshRepository.isRefreshNeeded.value)
    }

    @Test
    fun givenSyncDoesNotBecomeLive_whenChecking_thenNothingIsChecked() = runTest {
        val arrangement = Arrangement(
            localTeamId = null,
            remoteTeamId = Either.Right(TEAM_ID),
            syncResult = Either.Left(NetworkFailure.NoNetworkConnection(null)),
        )

        arrangement.useCase()

        assertFalse(arrangement.localTeamIdWasRead)
        verifySuspend(VerifyMode.not) { arrangement.userRepository.getRemoteSelfTeamId() }
        assertFalse(arrangement.selfTeamRefreshRepository.isRefreshNeeded.value)
    }

    private class FakeSelfTeamRefreshRepository : SelfTeamRefreshRepository {
        val isRefreshNeeded = MutableStateFlow(false)
        override fun observeNeedsRefresh(): Flow<Boolean> = isRefreshNeeded
        override suspend fun setNeedsRefresh(value: Boolean): Either<StorageFailure, Unit> {
            isRefreshNeeded.value = value
            return Either.Right(Unit)
        }
    }

    private class Arrangement(
        localTeamId: TeamId?,
        remoteTeamId: Either<CoreFailure, TeamId?> = Either.Right(null),
        syncResult: Either<CoreFailure, Unit> = Either.Right(Unit),
    ) {
        val syncStateObserver = mock<SyncStateObserver> {
            everySuspend { waitUntilLiveOrFailure() } returns syncResult
        }
        val userRepository = mock<UserRepository> {
            everySuspend { getRemoteSelfTeamId() } returns remoteTeamId
        }
        val selfTeamRefreshRepository = FakeSelfTeamRefreshRepository()
        var localTeamIdWasRead = false

        val useCase = CheckSelfTeamMembershipUseCaseImpl(
            syncStateObserver = syncStateObserver,
            selfTeamIdProvider = {
                localTeamIdWasRead = true
                Either.Right(localTeamId)
            },
            userRepository = userRepository,
            selfTeamRefreshRepository = selfTeamRefreshRepository,
        )
    }

    private companion object {
        val TEAM_ID = TeamId("teamId")
    }
}
