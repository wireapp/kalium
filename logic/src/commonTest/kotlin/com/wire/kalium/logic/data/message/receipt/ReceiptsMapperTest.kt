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

package com.wire.kalium.logic.data.message.receipt

import com.wire.kalium.logic.sync.receiver.handler.toMessageStatus
import com.wire.kalium.logic.sync.receiver.handler.toReceiptEntity
import com.wire.kalium.logic.data.connection.ConnectionStatusMapperImpl
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.message.UserSummary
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
import com.wire.kalium.persistence.dao.message.MessageEntity
import com.wire.kalium.persistence.dao.receipt.DetailedReceiptEntity
import com.wire.kalium.persistence.dao.receipt.ReceiptTypeEntity
import com.wire.kalium.util.DateTimeUtil
import kotlin.test.Test
import kotlin.test.assertEquals

class ReceiptsMapperTest {

    private val receiptsMapper = ReceiptsMapperImpl(
        AvailabilityStatusMapperImpl(), ConnectionStatusMapperImpl(), DomainUserTypeMapperImpl()
    )

    @Test
    fun givenReceiptType_whenMappingToEntity_thenReturnMatchingReceiptTypeEntity() {
        assertEquals(ReceiptTypeEntity.READ, ReceiptType.READ.toReceiptEntity())
        assertEquals(ReceiptTypeEntity.DELIVERY, ReceiptType.DELIVERED.toReceiptEntity())
    }

    @Test
    fun givenReceiptTypeEntity_whenMappingFromEntity_thenReturnMatchingReceiptType() {
        assertEquals(ReceiptType.READ, receiptsMapper.fromTypeEntity(type = ReceiptTypeEntity.READ))
        assertEquals(ReceiptType.DELIVERED, receiptsMapper.fromTypeEntity(type = ReceiptTypeEntity.DELIVERY))
    }

    @Test
    fun givenDetailedReceiptEntity_whenMappingToModel_thenReturnDetailedReceipt() {
        // given
        val date = DateTimeUtil.currentInstant()
        val detailedReceiptEntity = DetailedReceiptEntity(
            type = ReceiptTypeEntity.READ,
            userId = SELF_USER_ID_ENTITY,
            userName = "Self User Name",
            userHandle = "selfuserhandle",
            userPreviewAssetId = null,
            userType = UserTypeEntity.STANDARD,
            isUserDeleted = false,
            connectionStatus = ConnectionEntity.State.ACCEPTED,
            availabilityStatus = UserAvailabilityStatusEntity.NONE,
            date = date,
            accentId = 0
        )

        val expectedDetailedReceipt = DetailedReceipt(
            type = ReceiptType.READ,
            date = date,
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
        val result = receiptsMapper.fromEntityToModel(detailedReceiptEntity)

        // then
        assertEquals(
            expectedDetailedReceipt,
            result
        )
    }

    @Test
    fun givenReceiptType_whenMappingToMessageEntityStatus_thenReturnMatchingStatus() {
        assertEquals(MessageEntity.Status.READ, ReceiptType.READ.toMessageStatus())
        assertEquals(MessageEntity.Status.DELIVERED, ReceiptType.DELIVERED.toMessageStatus())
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
