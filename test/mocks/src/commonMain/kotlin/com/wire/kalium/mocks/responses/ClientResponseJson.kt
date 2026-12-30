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

import com.wire.kalium.network.api.authenticated.client.ClientCapabilityDTO
import com.wire.kalium.network.api.authenticated.client.ClientDTO
import com.wire.kalium.network.api.authenticated.client.ClientTypeDTO
import com.wire.kalium.network.api.authenticated.client.DeviceTypeDTO
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object ClientResponseJson {
    private val jsonProvider = { client: ClientDTO ->
        clientJson(client, "[${Json.encodeToString(client.capabilities[0])}]")
    }

    // This is backwards compatible with the old format till v5 API get deprecated
    private val jsonProviderCapabilitiesObject = { client: ClientDTO ->
        clientJson(client, """{"capabilities": [${Json.encodeToString(client.capabilities[0])}]}""")
    }

    private val clientDTO = ClientDTO(
        clientId = "defkrr8e7grgsoufhg8",
        type = ClientTypeDTO.Permanent,
        deviceType = DeviceTypeDTO.Phone,
        registrationTime = "2021-05-12T10:52:02.671Z",
        lastActive = "2021-05-12T10:52:02.671Z",
        label = "label",
        cookie = "sldkfmdeklmwldwlek23kl44mntiuepfojfndkjd",
        capabilities = listOf(ClientCapabilityDTO.LegalHoldImplicitConsent),
        model = "model",
        mlsPublicKeys = null
    )

    val validCapabilitiesObject = ValidJsonProvider(clientDTO, jsonProviderCapabilitiesObject)

    val valid = ValidJsonProvider(clientDTO, jsonProvider)

    fun createValid(client: ClientDTO) = ValidJsonProvider(client, jsonProvider)

    internal fun clientJson(client: ClientDTO, capabilitiesJson: String) =
        """
        |{
        |   "id": "${client.clientId}",
        |   "type": "${client.type}",
        |   "time": "${client.registrationTime}",
        |   "last_active": "${client.lastActive}",
        |   "class": "${client.deviceType}",
        |   "label": "${client.label}",
        |   "cookie": "${client.cookie}",
        |   "model": "${client.model}",
        |   "capabilities": $capabilitiesJson,
        |   "mls_public_keys": ${client.mlsPublicKeys}
        |}
        """.trimMargin()
}
