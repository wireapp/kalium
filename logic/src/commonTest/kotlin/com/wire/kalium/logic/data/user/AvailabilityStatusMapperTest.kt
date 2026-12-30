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

package com.wire.kalium.logic.data.user

import com.wire.kalium.persistence.dao.UserAvailabilityStatusEntity
import kotlin.test.Test
import kotlin.test.assertEquals

class AvailabilityStatusMapperTest {

    private val availabilityStatusMapper: AvailabilityStatusMapper = AvailabilityStatusMapperImpl()

    @Test
    fun givenDaoAvailabilityStatus_whenMappingToModel_thenTheMatchingStatusIsReturned() {
        (STATUSES + (null to UserAvailabilityStatus.NONE)).forEach { (entity, model) ->
            assertEquals(model, availabilityStatusMapper.fromDaoAvailabilityStatusToModel(entity), "$entity")
        }
    }

    @Test
    fun givenModelAvailabilityStatus_whenMappingToDao_thenTheMatchingStatusIsReturned() {
        STATUSES.forEach { (entity, model) ->
            assertEquals(entity, availabilityStatusMapper.fromModelAvailabilityStatusToDao(model), "$model")
        }
    }

    private companion object {
        val STATUSES = listOf(
            UserAvailabilityStatusEntity.AVAILABLE to UserAvailabilityStatus.AVAILABLE,
            UserAvailabilityStatusEntity.BUSY to UserAvailabilityStatus.BUSY,
            UserAvailabilityStatusEntity.AWAY to UserAvailabilityStatus.AWAY,
            UserAvailabilityStatusEntity.NONE to UserAvailabilityStatus.NONE
        )
    }
}
