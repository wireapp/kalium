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
import com.wire.kalium.logic.data.id.TeamId
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.data.user.UserRepository
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class RequestFullSyncIfTeamJoinedUseCaseTest {

    @Test
    fun givenPersonalAccountJoinedTeamRemotely_whenInvoked_thenFullSyncIsRequested() = runTest {
        val arrangement = Arrangement(localTeam = null, remoteTeam = Either.Right(TEAM_ID))

        arrangement.useCase()

        arrangement.verifyFullSyncRequested(VerifyMode.exactly(1))
    }

    @Test
    fun givenAccountIsStillPersonalRemotely_whenInvoked_thenFullSyncIsNotRequested() = runTest {
        val arrangement = Arrangement(localTeam = null, remoteTeam = Either.Right(null))

        arrangement.useCase()

        arrangement.verifyFullSyncRequested(VerifyMode.not)
    }

    @Test
    fun givenTeamIsAlreadyKnownLocally_whenInvoked_thenRemoteIsNotChecked() = runTest {
        val arrangement = Arrangement(localTeam = TEAM_ID, remoteTeam = Either.Right(TEAM_ID))

        arrangement.useCase()

        verifySuspend(VerifyMode.not) { arrangement.userRepository.fetchSelfTeamId() }
        arrangement.verifyFullSyncRequested(VerifyMode.not)
    }

    @Test
    fun givenRemoteCheckFails_whenInvoked_thenItCompletesWithoutRequestingFullSync() = runTest {
        val arrangement = Arrangement(localTeam = null, remoteTeam = Either.Left(NetworkFailure.NoNetworkConnection(null)))

        arrangement.useCase()

        arrangement.verifyFullSyncRequested(VerifyMode.not)
    }

    private class Arrangement(localTeam: TeamId?, remoteTeam: Either<CoreFailure, TeamId?>) {
        val userRepository = mock<UserRepository>()
        private val slowSyncRepository = mock<SlowSyncRepository>(MockMode.autoUnit)
        val useCase = RequestFullSyncIfTeamJoinedUseCase(userRepository, { Either.Right(localTeam) }, slowSyncRepository)

        init {
            everySuspend { userRepository.fetchSelfTeamId() } returns remoteTeam
        }

        fun verifyFullSyncRequested(mode: VerifyMode) = verifySuspend(mode) {
            slowSyncRepository.clearLastSlowSyncCompletionInstant()
        }
    }

    private companion object {
        val TEAM_ID = TeamId("joined-team")
    }
}
