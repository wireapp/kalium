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

import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.error.wrapStorageRequest
import com.wire.kalium.common.functional.Either
import com.wire.kalium.persistence.dao.MetadataDAO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Whether self joined a team on another client and the team's data still has to be fetched. */
internal interface SelfTeamRefreshRepository {
    fun observeNeedsRefresh(): Flow<Boolean>
    suspend fun setNeedsRefresh(value: Boolean): Either<StorageFailure, Unit>
}

internal class SelfTeamRefreshDataSource(private val metadataDAO: MetadataDAO) : SelfTeamRefreshRepository {

    override fun observeNeedsRefresh(): Flow<Boolean> =
        metadataDAO.valueByKeyFlow(NEEDS_TO_REFRESH_SELF_TEAM_KEY).map { it.toBoolean() }

    override suspend fun setNeedsRefresh(value: Boolean): Either<StorageFailure, Unit> = wrapStorageRequest {
        if (value) {
            metadataDAO.insertValue(value = "true", key = NEEDS_TO_REFRESH_SELF_TEAM_KEY)
        } else {
            metadataDAO.deleteValue(key = NEEDS_TO_REFRESH_SELF_TEAM_KEY)
        }
    }

    private companion object {
        const val NEEDS_TO_REFRESH_SELF_TEAM_KEY = "needsToRefreshSelfTeam"
    }
}
