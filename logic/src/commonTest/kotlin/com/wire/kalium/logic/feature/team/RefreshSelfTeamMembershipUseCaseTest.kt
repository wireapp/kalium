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
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.fold
import com.wire.kalium.logic.feature.featureConfig.SyncFeatureConfigsUseCase
import com.wire.kalium.logic.feature.user.SyncContactsUseCase
import com.wire.kalium.logic.feature.user.SyncSelfUserUseCase
import com.wire.kalium.logic.feature.user.UpdateSelfUserSupportedProtocolsResult
import com.wire.kalium.logic.feature.user.UpdateSelfUserSupportedProtocolsUseCase
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class RefreshSelfTeamMembershipUseCaseTest {

    @Test
    fun givenAllStepsSucceed_whenRefreshing_thenStepsRunInSlowSyncOrder() = runTest {
        val arrangement = Arrangement()

        val result = arrangement.useCase()

        assertEquals(Either.Right(Unit), result)
        assertEquals(listOf("self user", "invalidate team", "feature configs", "protocols", "team", "contacts"), arrangement.calls)
    }

    @Test
    fun givenSelfUserFails_whenRefreshing_thenNothingElseRuns() = runTest {
        val arrangement = Arrangement(failingStep = "self user")

        val result = arrangement.useCase()

        assertEquals(Either.Left(FAILURE), result)
        assertEquals(listOf("self user"), arrangement.calls)
    }

    @Test
    fun givenSupportedProtocolsFail_whenRefreshing_thenLaterStepsDoNotRun() = runTest {
        val arrangement = Arrangement(failingStep = "protocols")

        val result = arrangement.useCase()

        assertEquals(Either.Left(FAILURE), result)
        assertEquals(listOf("self user", "invalidate team", "feature configs", "protocols"), arrangement.calls)
    }

    private class Arrangement(private val failingStep: String? = null) {
        val calls = mutableListOf<String>()

        private fun step(name: String): Either<CoreFailure, Unit> {
            calls += name
            return if (name == failingStep) Either.Left(FAILURE) else Either.Right(Unit)
        }

        val useCase = RefreshSelfTeamMembershipUseCase(
            syncSelfUser = object : SyncSelfUserUseCase {
                override suspend fun invoke() = step("self user")
            },
            invalidateTeamId = { calls += "invalidate team" },
            syncFeatureConfigs = object : SyncFeatureConfigsUseCase {
                override suspend fun invoke() = step("feature configs")
                override suspend fun beforeClientRegistration() = error("Not used")
            },
            updateSupportedProtocols = object : UpdateSelfUserSupportedProtocolsUseCase {
                override suspend fun invoke() = step("protocols").fold(
                    { UpdateSelfUserSupportedProtocolsResult.Failure(it) },
                    { UpdateSelfUserSupportedProtocolsResult.NotUpdated }
                )
            },
            syncSelfTeam = object : SyncSelfTeamUseCase {
                override suspend fun invoke() = step("team")
            },
            syncContacts = object : SyncContactsUseCase {
                override suspend fun invoke() = step("contacts")
            },
        )
    }

    private companion object {
        val FAILURE = NetworkFailure.NoNetworkConnection(null)
    }
}
