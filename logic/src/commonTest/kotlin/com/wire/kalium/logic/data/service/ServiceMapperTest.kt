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
package com.wire.kalium.logic.data.service

import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.network.api.model.AssetSizeDTO
import com.wire.kalium.network.api.model.ServiceDetailDTO
import com.wire.kalium.network.api.model.UserAssetDTO
import com.wire.kalium.network.api.model.UserAssetTypeDTO
import com.wire.kalium.persistence.dao.BotIdEntity
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.ServiceEntity
import kotlin.test.Test
import kotlin.test.assertEquals

class ServiceMapperTest {

    @Test
    fun givenServiceDTO_whenMappingToEntity_thenReturnServiceEntity() {
        // when
        val result = ServiceMapper().mapToServiceEntity(
            dto = serviceDetailDTO,
            selfId = selfUserId
        )

        // then
        assertEquals(serviceEntity, result)
    }

    private companion object {
        const val SERVICE_ID = "serviceId"
        const val PROVIDER_ID = "providerId"
        const val SERVICE_NAME = "Service Name"
        const val SERVICE_DESCRIPTION = "Service Description"
        const val SERVICE_SUMMARY = "Service Summary"
        const val SERVICE_ENABLED = true
        val SERVICE_TAGS = emptyList<String>()

        val selfUserId = UserId(
            value = "userId",
            domain = "userDomain"
        )

        val botIdEntity = BotIdEntity(
            id = SERVICE_ID,
            provider = PROVIDER_ID
        )

        val serviceDetailDTO = ServiceDetailDTO(
            enabled = SERVICE_ENABLED,
            assets = listOf(
                UserAssetDTO("previewKey", AssetSizeDTO.PREVIEW, UserAssetTypeDTO.IMAGE),
                UserAssetDTO("completeKey", AssetSizeDTO.COMPLETE, UserAssetTypeDTO.IMAGE)
            ),
            id = SERVICE_ID,
            provider = PROVIDER_ID,
            name = SERVICE_NAME,
            description = SERVICE_DESCRIPTION,
            summary = SERVICE_SUMMARY,
            tags = SERVICE_TAGS
        )

        val serviceEntity = ServiceEntity(
            id = botIdEntity,
            name = SERVICE_NAME,
            description = SERVICE_DESCRIPTION,
            summary = SERVICE_SUMMARY,
            enabled = SERVICE_ENABLED,
            tags = SERVICE_TAGS,
            previewAssetId = QualifiedIDEntity("previewKey", selfUserId.domain),
            completeAssetId = QualifiedIDEntity("completeKey", selfUserId.domain)
        )
    }
}
