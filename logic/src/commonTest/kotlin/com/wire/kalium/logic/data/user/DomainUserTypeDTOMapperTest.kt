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

import com.wire.kalium.logic.data.user.type.DomainUserTypeMapper
import com.wire.kalium.logic.data.user.type.DomainUserTypeMapperImpl
import com.wire.kalium.logic.data.user.type.UserType
import com.wire.kalium.logic.data.user.type.UserTypeInfo
import com.wire.kalium.persistence.dao.UserTypeEntity
import kotlin.test.Test
import kotlin.test.assertEquals

class DomainUserTypeDTOMapperTest {

    private val domainUserTypeMapper: DomainUserTypeMapper = DomainUserTypeMapperImpl()

    @Test
    fun givenUserTypeEntity_whenMapping_thenReturnsTheMatchingUserTypeInfo() {
        listOf(
            UserTypeEntity.STANDARD to UserTypeInfo.Regular(UserType.INTERNAL),
            UserTypeEntity.EXTERNAL to UserTypeInfo.Regular(UserType.EXTERNAL),
            UserTypeEntity.FEDERATED to UserTypeInfo.Regular(UserType.FEDERATED),
            UserTypeEntity.GUEST to UserTypeInfo.Regular(UserType.GUEST),
            UserTypeEntity.NONE to UserTypeInfo.Regular(UserType.NONE),
            UserTypeEntity.OWNER to UserTypeInfo.Regular(UserType.OWNER),
            UserTypeEntity.ADMIN to UserTypeInfo.Regular(UserType.ADMIN),
            UserTypeEntity.SERVICE to UserTypeInfo.Bot,
            UserTypeEntity.APP to UserTypeInfo.App,
            null to UserTypeInfo.Regular(UserType.NONE)
        ).forEach { (entity, expected) ->
            assertEquals(expected, domainUserTypeMapper.fromUserTypeEntity(entity), "$entity")
        }
    }
}
