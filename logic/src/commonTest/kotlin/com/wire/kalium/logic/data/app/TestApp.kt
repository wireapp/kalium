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

import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.service.ServiceDetails
import com.wire.kalium.logic.data.service.ServiceId
import com.wire.kalium.persistence.dao.AppEntity
import kotlin.uuid.Uuid

internal object TestApp {
    val TEAM_ID = Uuid.random().toString()
    const val TEAM_NAME = "Wire Team"

    val ID = QualifiedID(
        value = Uuid.random().toString(),
        domain = "wire.com"
    )
    val ENTITY_ID = ID.toDao()
    const val NAME = "App Name"
    const val DESCRIPTION = "App Description"
    const val CATEGORY = "DEVELOPER"

    val DETAILS = AppDetails(
        id = ID,
        name = NAME,
        description = DESCRIPTION,
        category = CATEGORY,
        creator = null,
        previewAssetId = null,
        completeAssetId = null
    )

    val ENTITY = AppEntity(
        id = ENTITY_ID,
        name = NAME,
        description = DESCRIPTION,
        category = CATEGORY,
        teamId = TEAM_ID,
        previewAssetId = null,
        completeAssetId = null
    )

    val SERVICE_DETAILS = ServiceDetails(
        id = ServiceId(
            id = ID.value,
            provider = ID.domain
        ),
        name = NAME,
        description = DESCRIPTION,
        category = CATEGORY,
        summary = "",
        enabled = true,
        tags = emptyList(),
        previewAssetId = null,
        completeAssetId = null
    )
}
