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

package com.wire.kalium.logic.data.user.type

import com.wire.kalium.persistence.dao.UserTypeEntity

internal class DomainUserTypeMapperImpl : DomainUserTypeMapper {

    override fun fromUserTypeEntity(userTypeEntity: UserTypeEntity?): UserTypeInfo {
        return when (userTypeEntity) {
            UserTypeEntity.STANDARD -> UserTypeInfo.Regular(UserType.INTERNAL)
            UserTypeEntity.EXTERNAL -> UserTypeInfo.Regular(UserType.EXTERNAL)
            UserTypeEntity.FEDERATED -> UserTypeInfo.Regular(UserType.FEDERATED)
            UserTypeEntity.GUEST -> UserTypeInfo.Regular(UserType.GUEST)
            UserTypeEntity.NONE -> UserTypeInfo.Regular(UserType.NONE)
            UserTypeEntity.OWNER -> UserTypeInfo.Regular(UserType.OWNER)
            UserTypeEntity.ADMIN -> UserTypeInfo.Regular(UserType.ADMIN)
            UserTypeEntity.SERVICE -> UserTypeInfo.Bot
            UserTypeEntity.APP -> UserTypeInfo.App
            null -> UserTypeInfo.Regular(UserType.NONE)
        }
    }
}

internal interface DomainUserTypeMapper {
    fun fromUserTypeEntity(userTypeEntity: UserTypeEntity?): UserTypeInfo
}
