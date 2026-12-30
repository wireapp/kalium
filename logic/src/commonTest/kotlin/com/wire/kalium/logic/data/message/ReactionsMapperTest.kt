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

package com.wire.kalium.logic.data.message

import com.wire.kalium.logic.data.connection.ConnectionStatusMapperImpl
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.message.reaction.MessageReaction
import com.wire.kalium.logic.data.message.reaction.ReactionsMapperImpl
import com.wire.kalium.logic.data.user.AvailabilityStatusMapperImpl
import com.wire.kalium.logic.data.user.ConnectionState
import com.wire.kalium.logic.data.user.UserAvailabilityStatus
import com.wire.kalium.logic.data.user.type.DomainUserTypeMapperImpl
import com.wire.kalium.logic.data.user.type.UserType
import com.wire.kalium.logic.data.user.type.UserTypeInfo
import com.wire.kalium.persistence.dao.ConnectionEntity
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.UserAvailabilityStatusEntity
import com.wire.kalium.persistence.dao.UserTypeEntity
import com.wire.kalium.persistence.dao.reaction.MessageReactionEntity
import kotlin.test.Test
import kotlin.test.assertEquals

class ReactionsMapperTest {

    private val reactionsMapper = ReactionsMapperImpl(
        AvailabilityStatusMapperImpl(), ConnectionStatusMapperImpl(), DomainUserTypeMapperImpl()
    )

    @Test
    fun givenMessageReactionEntity_whenMappingToModel_thenReturnMessageReaction() {
        // given
        val messageReactionEntity = MessageReactionEntity(
            emoji = "🤯",
            userId = SELF_USER_ID_ENTITY,
            name = "Self User Name",
            handle = "selfuserhandle",
            previewAssetIdEntity = null,
            userTypeEntity = UserTypeEntity.STANDARD,
            deleted = false,
            connectionStatus = ConnectionEntity.State.ACCEPTED,
            availabilityStatus = UserAvailabilityStatusEntity.NONE,
            accentId = 0
        )

        val expectedMessageReaction = MessageReaction(
            emoji = "🤯",
            isSelfUser = true,
            userSummary = UserSummary(
                userId = SELF_USER_ID,
                userName = "Self User Name",
                userHandle = "selfuserhandle",
                userPreviewAssetId = null,
                userType = UserTypeInfo.Regular(UserType.INTERNAL),
                isUserDeleted = false,
                connectionStatus = ConnectionState.ACCEPTED,
                availabilityStatus = UserAvailabilityStatus.NONE,
                accentId = 0
            )
        )

        // when
        val result = reactionsMapper.fromEntityToModel(
            selfUserId = SELF_USER_ID,
            messageReactionEntity
        )

        // then
        assertEquals(
            expectedMessageReaction,
            result
        )
    }

    private companion object {
        val SELF_USER_ID = QualifiedID(
            value = "selfUserValue",
            domain = "selfUserDomain"
        )
        val SELF_USER_ID_ENTITY = QualifiedIDEntity(
            value = "selfUserValue",
            domain = "selfUserDomain"
        )
    }
}
