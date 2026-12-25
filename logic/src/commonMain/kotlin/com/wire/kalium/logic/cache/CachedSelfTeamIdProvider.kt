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

package com.wire.kalium.logic.cache

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.wrapStorageNullableRequest
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.logic.data.id.TeamId
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.di.account.AccountScope
import com.wire.kalium.logic.di.account.SelfUserId
import com.wire.kalium.persistence.dao.UserDAO
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/** Caches the account's team. "No team" is a cached answer too. */
@Inject
@SingleIn(AccountScope::class)
internal class CachedSelfTeamIdProvider(
    @SelfUserId private val selfUserId: UserId,
    private val userDAO: UserDAO,
) : SelfTeamIdProvider {

    private var cachedTeamId: Either.Right<TeamId?>? = null

    override suspend fun invoke(): Either<CoreFailure, TeamId?> =
        cachedTeamId ?: wrapStorageNullableRequest { userDAO.getTeamIdByQualifiedID(selfUserId.toDao()) }
            .map { teamId -> teamId?.let(::TeamId) }
            .onSuccess { cachedTeamId = Either.Right(it) }

    fun clear() {
        cachedTeamId = null
    }
}
