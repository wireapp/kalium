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
import com.wire.kalium.logic.data.app.AppRepository
import com.wire.kalium.logic.data.app.TestApp
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.service.ServiceDetails
import dev.mokkery.answering.returns
import dev.mokkery.mock
import dev.mokkery.everySuspend
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class GetAppByIdUseCaseTest {

    @Test
    fun givenAppId_whenGettingAppById_thenReturnServiceDetails() = runTest {
        // given
        val (_, getAppById) = Arrangement()
            .withGetAppByIdSuccess(appId = TestApp.ID)
            .arrange()

        // when
        val result = getAppById(appId = TestApp.ID)

        // then
        assertIs<ServiceDetails>(result)
        assertEquals(TestApp.SERVICE_DETAILS, result)
    }

    @Test
    fun givenAppId_whenGettingAppByIdAndDoesntExist_thenReturnsStorageFailure() = runTest {
        // given
        val (_, getAppById) = Arrangement()
            .withGetAppByIdFailsWithStorageFailure(appId = TestApp.ID)
            .arrange()

        // when
        val result = getAppById(appId = TestApp.ID)

        // then
        assertEquals(null, result)
    }

    @Test
    fun givenAppId_whenGettingAppByIdReturnsNull_thenReturnNull() = runTest {
        // given
        val (_, getAppById) = Arrangement()
            .withGetAppByIdReturnsNull(appId = TestApp.ID)
            .arrange()

        // when
        val result = getAppById(appId = TestApp.ID)

        // then
        assertEquals(null, result)
    }

    private class Arrangement {
        private val appRepository = mock<AppRepository>()

        private val getAppById = GetAppByIdUseCaseImpl(
            appRepository = appRepository
        )

        fun arrange() = this to getAppById

        suspend fun withGetAppByIdSuccess(
            appId: QualifiedID
        ) = apply {
            everySuspend {
                appRepository.getAppById(appId)
            } returns Either.Right(TestApp.DETAILS)
        }

        suspend fun withGetAppByIdFailsWithStorageFailure(
            appId: QualifiedID
        ) = apply {
            everySuspend {
                appRepository.getAppById(appId)
            }.returns(Either.Left(StorageFailure.DataNotFound))
        }

        suspend fun withGetAppByIdReturnsNull(
            appId: QualifiedID
        ) = apply {
            everySuspend {
                appRepository.getAppById(appId)
            }.returns(Either.Right(null))
        }
    }
}
