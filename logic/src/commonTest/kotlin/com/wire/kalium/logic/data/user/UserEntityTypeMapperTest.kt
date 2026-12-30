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

import com.wire.kalium.logic.data.team.TeamRole
import com.wire.kalium.logic.data.user.type.UserEntityTypeMapper
import com.wire.kalium.logic.data.user.type.UserEntityTypeMapperImpl
import com.wire.kalium.logic.data.user.type.UserType
import com.wire.kalium.logic.data.user.type.UserTypeInfo
import com.wire.kalium.persistence.dao.UserTypeEntity
import kotlin.test.Test
import kotlin.test.assertEquals

class UserEntityTypeMapperTest {

    private val userTypeMapper: UserEntityTypeMapper = UserEntityTypeMapperImpl()

    @Test
    fun givenTeamRole_whenMappingItsCode_thenReturnsTheMatchingUserTypeEntity() {
        listOf(
            TeamRole.Admin to UserTypeEntity.ADMIN,
            TeamRole.Owner to UserTypeEntity.OWNER,
            TeamRole.ExternalPartner to UserTypeEntity.EXTERNAL,
            TeamRole.Member to UserTypeEntity.STANDARD
        ).forEach { (teamRole, expected) ->
            assertEquals(expected, userTypeMapper.teamRoleCodeToUserType(teamRole.value), "$teamRole")
        }
    }

    @Test
    fun givenServiceTeamMember_whenMappingItsCode_thenReturnsService() {
        assertEquals(UserTypeEntity.SERVICE, userTypeMapper.teamRoleCodeToUserType(TeamRole.Member.value, isService = true))
    }

    @Test
    fun givenUserTypeInfo_whenMapping_thenReturnsTheMatchingUserTypeEntity() {
        listOf(
            UserTypeInfo.Regular(UserType.INTERNAL) to UserTypeEntity.STANDARD,
            UserTypeInfo.Regular(UserType.ADMIN) to UserTypeEntity.ADMIN,
            UserTypeInfo.Regular(UserType.OWNER) to UserTypeEntity.OWNER,
            UserTypeInfo.Regular(UserType.EXTERNAL) to UserTypeEntity.EXTERNAL,
            UserTypeInfo.Regular(UserType.FEDERATED) to UserTypeEntity.FEDERATED,
            UserTypeInfo.Regular(UserType.GUEST) to UserTypeEntity.GUEST,
            UserTypeInfo.Regular(UserType.NONE) to UserTypeEntity.NONE,
            UserTypeInfo.Bot to UserTypeEntity.SERVICE,
            UserTypeInfo.App to UserTypeEntity.APP
        ).forEach { (userTypeInfo, expected) ->
            assertEquals(expected, userTypeMapper.fromUserTypeInfo(userTypeInfo), "$userTypeInfo")
        }
    }
}
