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

import com.wire.kalium.logic.data.connection.ConnectionStatusMapper
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.message.reaction.MessageReaction
import com.wire.kalium.logic.data.message.reaction.ReactionsMapperImpl
import com.wire.kalium.logic.data.user.AvailabilityStatusMapper
import com.wire.kalium.logic.data.user.ConnectionState
import com.wire.kalium.logic.data.user.UserAvailabilityStatus
import com.wire.kalium.logic.data.user.type.DomainUserTypeMapper
import com.wire.kalium.logic.data.user.type.UserType
import com.wire.kalium.logic.data.user.type.UserTypeInfo
import com.wire.kalium.persistence.dao.ConnectionEntity
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.UserAvailabilityStatusEntity
import com.wire.kalium.persistence.dao.UserTypeEntity
import com.wire.kalium.persistence.dao.reaction.MessageReactionEntity
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.mock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class ReactionsMapperTest {

    @Test
    fun givenMessageReactionEntity_whenMappingToModel_thenReturnMessageReaction() = runTest {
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

        val (_, reactionsMapper) = Arrangement()
            .withDomainUserTypeStandard()
            .withConnectionStateAccepted()
            .withAvailabilityStatusNone()
            .arrange()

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

    private class Arrangement {
        val availabilityStatusMapper = mock<AvailabilityStatusMapper>(mode = MockMode.autoUnit)
        val connectionStatusMapper = mock<ConnectionStatusMapper>(mode = MockMode.autoUnit)
        val domainUserTypeMapper = mock<DomainUserTypeMapper>(mode = MockMode.autoUnit)

        fun withDomainUserTypeStandard() = apply {
            every {
                domainUserTypeMapper.fromUserTypeEntity(UserTypeEntity.STANDARD)
            }.returns(UserTypeInfo.Regular(UserType.INTERNAL))
        }

        fun withConnectionStateAccepted() = apply {
            every {
                connectionStatusMapper.fromDaoModel(ConnectionEntity.State.ACCEPTED)
            }.returns(ConnectionState.ACCEPTED)
        }

        fun withAvailabilityStatusNone() = apply {
            every {
                availabilityStatusMapper.fromDaoAvailabilityStatusToModel(UserAvailabilityStatusEntity.NONE)
            }.returns(UserAvailabilityStatus.NONE)
        }

        fun arrange() = this to ReactionsMapperImpl(
            availabilityStatusMapper, connectionStatusMapper, domainUserTypeMapper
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
