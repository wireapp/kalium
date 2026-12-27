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

import dev.mokkery.answering.returns
import dev.mokkery.mock
import dev.mokkery.everySuspend
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SearchAppsByNameUseCaseTest {

    @Test
    fun givenSuccess_whenSearchingAppsByName_thenResultIsServiceDetails() = runTest {
        // given
        val query = "random query"
        val expected = listOf(
            TestApp.SERVICE_DETAILS
        )

        val (_, searchAppsByName) = Arrangement()
            .withSearchAppsByName(
                query,
                flowOf(
                    Either.Right(
                        listOf(TestApp.DETAILS)
                    )
                )
            )
            .arrange()

        // when
        searchAppsByName(query).first().also {
            // then
            assertEquals(expected, it)
        }
    }

    @Test
    fun givenError_whenSearchingAppsByName_thenResultIsEmpty() = runTest {
        // given
        val query = "random query"
        val error = StorageFailure.DataNotFound

        val (_, searchAppsByName) = Arrangement()
            .withSearchAppsByName(query, flowOf(Either.Left(error)))
            .arrange()

        // when
        searchAppsByName(query).first().also {
            // then
            assertEquals(emptyList(), it)
        }
    }

    @Test
    fun givenNoAppsExist_whenSearchingAppsByName_thenResultIsEmpty() = runTest {
        // given
        val query = "random query"

        val (_, searchAppsByName) = Arrangement()
            .withSearchAppsByName(query, flowOf(Either.Right(emptyList())))
            .arrange()

        // when
        searchAppsByName(query).first().also {
            // then
            assertEquals(emptyList(), it)
        }
    }

    private class Arrangement {
        private val appRepository = mock<AppRepository>()

        private val useCase: SearchAppsByNameUseCase = SearchAppsByNameUseCaseImpl(
            appRepository = appRepository
        )

        suspend fun withSearchAppsByName(
            query: String,
            result: Flow<Either<StorageFailure, List<AppDetails>>>
        ) = apply {
            everySuspend {
                appRepository.searchAppsByName(query)
            } returns result
        }

        fun arrange() = this to useCase
    }
}
