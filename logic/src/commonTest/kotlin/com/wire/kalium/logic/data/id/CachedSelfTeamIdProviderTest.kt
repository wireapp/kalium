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

package com.wire.kalium.logic.data.id

import com.wire.kalium.common.error.wrapStorageNullableRequest
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.map
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.persistence.withTestUserDatabase
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class CachedSelfTeamIdProviderTest {
    @Test
    fun personalMembershipIsReadAgainWhileKnownTeamIsCachedUntilInvalidation() = runTest {
        withTestUserDatabase(TestUser.USER_ID.toDao()) { db ->
            db.builder.userDAO.upsertUser(TestUser.ENTITY.copy(team = null))
            var reads = 0
            val provider = CachedSelfTeamIdProvider {
                reads++
                wrapStorageNullableRequest { db.builder.userDAO.getTeamIdByQualifiedID(TestUser.USER_ID.toDao()) }
                    .map { it?.let(::TeamId) }
            }
            assertEquals(Either.Right(null), provider())
            db.builder.userDAO.upsertUser(TestUser.ENTITY.copy(team = "joined-team"))
            assertEquals(Either.Right(TeamId("joined-team")), provider())
            assertEquals(Either.Right(TeamId("joined-team")), provider())
            assertEquals(2, reads)
            provider.invalidate()
            assertEquals(Either.Right(TeamId("joined-team")), provider())
            assertEquals(3, reads)
        }
    }
}
