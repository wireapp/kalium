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
package com.wire.kalium.logic.feature.featureConfig.handler

import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.configuration.AppLockTeamConfig
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.featureConfig.AppLockModel
import com.wire.kalium.logic.data.featureConfig.Status
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

internal class AppLockConfigHandlerTest {

    @Test
    fun givenNoStoredStatus_whenLockIsDisabled_thenStatusIsNotMarkedAsChanged() =
        assertStatusChanged(Either.Left(StorageFailure.DataNotFound), Status.DISABLED, expected = false)

    @Test
    fun givenNoStoredStatus_whenLockIsEnabled_thenStatusIsMarkedAsChanged() =
        assertStatusChanged(Either.Left(StorageFailure.DataNotFound), Status.ENABLED, expected = true)

    @Test
    fun givenLockWasDisabled_whenLockIsEnabled_thenStatusIsMarkedAsChanged() =
        assertStatusChanged(Either.Right(AppLockTeamConfig(false, 44.seconds, false)), Status.ENABLED, expected = true)

    private fun assertStatusChanged(stored: Either<StorageFailure, AppLockTeamConfig>, newStatus: Status, expected: Boolean) = runTest {
        val (arrangement, handler) = Arrangement().arrange()
        everySuspend { arrangement.userConfigRepository.isTeamAppLockEnabled() } returns stored

        assertEquals(Either.Right(Unit), handler.handle(AppLockModel(newStatus, 20)))

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userConfigRepository.isTeamAppLockEnabled()
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userConfigRepository.setAppLockStatus(newStatus.toBoolean(), 20, expected)
        }
    }

    @Test
    fun unchangedEnforcementPreservesNullableNotificationState() = runTest {
        for (enabled in listOf(false, true)) for (changed in listOf(null, false, true)) {
            val (arrangement, handler) = Arrangement().arrange()
            everySuspend { arrangement.userConfigRepository.isTeamAppLockEnabled() } returns
                Either.Right(AppLockTeamConfig(enabled, 44.seconds, changed))

            assertEquals(Either.Right(Unit), handler.handle(AppLockModel(if (enabled) Status.ENABLED else Status.DISABLED, 60)))

            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.userConfigRepository.setAppLockStatus(enabled, 60, changed)
            }
        }
    }

    private class Arrangement {

        val userConfigRepository: UserConfigRepository = mock<UserConfigRepository>(mode = MockMode.autoUnit)

        fun arrange() = run {
            this@Arrangement to AppLockConfigHandler(
                userConfigRepository = userConfigRepository
            )
        }

        init {
            runBlocking {
                everySuspend {
                    userConfigRepository.setAppLockStatus(any(), any(), any())
                } returns Either.Right(Unit)
            }
        }
    }
}
