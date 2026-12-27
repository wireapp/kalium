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
package com.wire.kalium.logic.data.app

import com.wire.kalium.network.api.model.AppDTO
import com.wire.kalium.network.api.model.LegalHoldStatusDTO
import com.wire.kalium.network.api.model.QualifiedID as NetworkQualifiedID
import com.wire.kalium.network.api.model.UserProfileDTO
import com.wire.kalium.network.api.model.UserTypeDTO
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AppMapperTest {

    @Test
    fun givenUserProfileDTO_whenMappingToAppEntity_thenReturnAppEntity() = runTest {
        // given
        val (_, appMapper) = Arrangement()
            .arrange()

        // when
        val result = appMapper.fromUserProfileToAppEntity(
            userProfileDTO = Arrangement.userProfileDTO
        )

        // then
        assertEquals(TestApp.ENTITY, result)
    }

    @Test
    fun givenAppEntity_whenMappingToModel_thenReturnAppDetails() = runTest {
        // given
        val expected = TestApp.DETAILS.copy(
            creator = TestApp.TEAM_NAME
        )
        val (_, appMapper) = Arrangement()
            .arrange()

        // when
        val result = appMapper.fromDaoToModel(
            appEntity = TestApp.ENTITY,
            creator = TestApp.TEAM_NAME
        )

        // then
        assertEquals(expected, result)
    }

    @Test
    fun givenAppDetails_whenMappingToServiceDetails_thenReturnServiceDetails() = runTest {
        // given
        val (_, appMapper) = Arrangement()
            .arrange()

        // when
        val result = appMapper.toServiceDetails(
            appDetails = TestApp.DETAILS.copy(
                creator = TestApp.TEAM_NAME
            )
        )

        // then
        assertEquals(TestApp.SERVICE_DETAILS.copy(creator = TestApp.TEAM_NAME), result)
    }

    private class Arrangement {

        private val appMapper = AppMapper()

        fun arrange() = this to appMapper

        companion object {
            val userProfileDTO = UserProfileDTO(
                id = NetworkQualifiedID(
                    value = TestApp.ID.value,
                    domain = TestApp.ID.domain
                ),
                name = TestApp.NAME,
                handle = null,
                teamId = TestApp.TEAM_ID,
                accentId = 0,
                assets = emptyList(),
                deleted = false,
                email = null,
                expiresAt = null,
                nonQualifiedId = TestApp.ID.value,
                service = null,
                supportedProtocols = null,
                legalHoldStatus = LegalHoldStatusDTO.DISABLED,
                type = UserTypeDTO.APP,
                app = AppDTO(
                    description = TestApp.DESCRIPTION,
                    category = TestApp.CATEGORY
                )
            )
        }
    }
}
