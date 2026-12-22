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

package com.wire.kalium.mocks.responses

import com.wire.kalium.network.api.unbound.versioning.VersionInfoDTO
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

object VersionInfoDTOJson {
    private enum class FederationField { PRESENT, NULL, MISSING }

    private fun json(serializable: VersionInfoDTO, federationField: FederationField = FederationField.PRESENT): String =
        buildJsonObject {
            serializable.developmentSupported?.let {
                putJsonArray("development") {
                    it.forEach { add(it) }
                }
            }
            putJsonArray("supported") {
                serializable.supported.forEach { add(it) }
            }
            when (federationField) {
                FederationField.PRESENT -> put("federation", serializable.federation)
                FederationField.NULL -> put("federation", JsonNull)
                FederationField.MISSING -> Unit
            }
            serializable.domain?.let { put("domain", it) }
        }.toString()

    val valid404Result = VersionInfoDTO(null, null, false, listOf(0))

    val valid = ValidJsonProvider(
        VersionInfoDTO(listOf(6), "wire.com", true, listOf(4, 5))
    ) { json(it) }

    /** The backend explicitly reports that it is not federated. */
    val notFederated = ValidJsonProvider(
        VersionInfoDTO(listOf(6), "wire.com", false, listOf(4, 5))
    ) { json(it) }

    /** The backend left `federation` out of the response. */
    val missingFederation = ValidJsonProvider(
        VersionInfoDTO(listOf(6), "wire.com", true, listOf(4, 5))
    ) { json(it, FederationField.MISSING) }

    /** The backend sent `federation` as an explicit `null`. */
    val nullFederation = ValidJsonProvider(
        VersionInfoDTO(listOf(6), "wire.com", true, listOf(4, 5))
    ) { json(it, FederationField.NULL) }
}
