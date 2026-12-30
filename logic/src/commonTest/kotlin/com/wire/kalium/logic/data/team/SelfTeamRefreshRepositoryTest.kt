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

package com.wire.kalium.logic.data.team

import app.cash.turbine.test
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.test_util.TestKaliumDispatcher
import com.wire.kalium.persistence.TestUserDatabase
import com.wire.kalium.persistence.dao.UserIDEntity
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SelfTeamRefreshRepositoryTest {

    private val testDispatcher = TestKaliumDispatcher.default

    @Test
    fun givenRefreshIsRequestedAndCleared_whenObserving_thenTheChangesArePropagated() = runTest(testDispatcher) {
        val database = TestUserDatabase(UserIDEntity("SELF_USER", "DOMAIN"), testDispatcher)
        val repository = SelfTeamRefreshDataSource(database.builder.metadataDAO)

        repository.observeNeedsRefresh().test {
            assertEquals(false, awaitItem())
            assertEquals(Either.Right(Unit), repository.setNeedsRefresh(true))
            assertEquals(true, awaitItem())
            assertEquals(Either.Right(Unit), repository.setNeedsRefresh(false))
            assertEquals(false, awaitItem())
        }
    }
}
