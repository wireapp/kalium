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
package com.wire.kalium.logic.feature.app

import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.app.AppDetails
import com.wire.kalium.logic.data.app.AppRepository
import com.wire.kalium.logic.data.app.TestApp
import com.wire.kalium.logic.data.service.ServiceDetails
import dev.mokkery.answering.returns
import dev.mokkery.mock
import dev.mokkery.everySuspend
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ObserveAllAppsUseCaseTest {

    @Test
    fun givenSuccess_whenObservingAllApps_thenResultIsServiceDetails() = runTest {
        // given
        val expected: List<ServiceDetails> = listOf(TestApp.SERVICE_DETAILS)

        val (_, observeAllApps) = Arrangement()
            .withObserveAllApps(
                flowOf(
                    Either.Right(listOf(TestApp.DETAILS))
                )
            )
            .arrange()

        // when
        observeAllApps().first().also {
            // then
            assertEquals(expected, it)
        }
    }

    @Test
    fun givenError_whenObservingAllApps_thenResultIsEmpty() = runTest {
        // given
        val error = StorageFailure.DataNotFound

        val (_, observeAllApps) = Arrangement()
            .withObserveAllApps(
                flowOf(
                    Either.Left(error)
                )
            )
            .arrange()

        // when
        observeAllApps().first().also {
            // then
            assertEquals(emptyList(), it)
        }
    }

    @Test
    fun givenNoAppsExist_whenObservingAllApps_thenResultIsEmpty() = runTest {
        // given
        val (_, observeAllApps) = Arrangement()
            .withObserveAllApps(
                flowOf(
                    Either.Right(emptyList())
                )
            )
            .arrange()

        // when
        observeAllApps().first().also {
            // then
            assertEquals(emptyList(), it)
        }
    }

    private class Arrangement {
        private val appRepository = mock<AppRepository>()

        private val useCase: ObserveAllAppsUseCase = ObserveAllAppsUseCaseImpl(
            appRepository = appRepository
        )

        suspend fun withObserveAllApps(result: Flow<Either<StorageFailure, List<AppDetails>>>) = apply {
            everySuspend {
                appRepository.observeAllApps()
            } returns result
        }

        fun arrange() = this to useCase
    }
}
