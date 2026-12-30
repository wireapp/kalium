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

package com.wire.kalium.logic.feature.user

import app.cash.turbine.test
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.logic.data.properties.UserPropertyRepository
import com.wire.kalium.logic.feature.user.readReceipts.ObserveReadReceiptsEnabledUseCaseImpl
import com.wire.kalium.common.functional.Either
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ObserveReadReceiptsEnabledUseCaseTest {

    @Test
    fun givenReadReceiptsEnabled_whenObserving_thenReturnTrue() =
        assertReadReceiptsEnabled(expected = true, storedStatus = Either.Right(true))

    @Test
    fun givenReadReceiptsDisabled_whenObserving_thenReturnFalse() =
        assertReadReceiptsEnabled(expected = false, storedStatus = Either.Right(false))

    @Test
    fun givenStorageFailure_whenObservingReadReceipts_thenFallBackToTrue() =
        assertReadReceiptsEnabled(expected = true, storedStatus = Either.Left(StorageFailure.DataNotFound))

    private fun assertReadReceiptsEnabled(expected: Boolean, storedStatus: Either<StorageFailure, Boolean>) = runTest {
        val (arrangement, observeReadReceiptsEnabled) = Arrangement()
            .withReadReceiptsStatus(storedStatus)
            .arrange()

        observeReadReceiptsEnabled().test {
            assertEquals(expected, awaitItem())

            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.userPropertyRepository.observeReadReceiptsStatus()
            }

            awaitComplete()
        }
    }

    private class Arrangement {

        val userPropertyRepository = mock<UserPropertyRepository>()

        val observeReadReceiptsEnabled = ObserveReadReceiptsEnabledUseCaseImpl(userPropertyRepository)

        suspend fun withReadReceiptsStatus(status: Either<StorageFailure, Boolean>) = apply {
            everySuspend {
                userPropertyRepository.observeReadReceiptsStatus()
            } returns flowOf(status)
        }

        fun arrange() = this to observeReadReceiptsEnabled
    }
}
