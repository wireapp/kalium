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
package com.wire.kalium.network.api.authenticated.client

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith


class ClientCapabilityDTOSerializerTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val jsonStringByCapability = mapOf(
        ClientCapabilityDTO.LegalHoldImplicitConsent to "\"legalhold-implicit-consent\"",
        ClientCapabilityDTO.ConsumableNotifications to "\"consumable-notifications\"",
        ClientCapabilityDTO.Unknown("custom-capability") to "\"custom-capability\"",
        ClientCapabilityDTO.Unknown("unknown-capability") to "\"unknown-capability\"",
    )

    @Test
    fun givenCapability_whenSerializing_thenReturnsItsJsonString() {
        jsonStringByCapability.forEach { (capability, jsonString) ->
            assertEquals(jsonString, json.encodeToString(ClientCapabilityDTO.serializer(), capability))
        }
    }

    @Test
    fun givenJsonString_whenDeserializing_thenReturnsTheCapability() {
        jsonStringByCapability.forEach { (capability, jsonString) ->
            assertEquals(capability, json.decodeFromString(ClientCapabilityDTO.serializer(), jsonString))
        }
    }

    @Test
    fun deserialization_fails_on_invalid_json_format() {
        val invalidJson = "12345" // Invalid format for a string
        assertFailsWith<SerializationException> {
            json.decodeFromString(ClientCapabilityDTO.serializer(), invalidJson)
        }
    }
}
