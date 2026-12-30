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

import com.wire.kalium.network.api.authenticated.message.QualifiedSendMessageResponse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlin.time.Instant

object QualifiedSendMessageResponseJson {

    private val TIME = Instant.parse("2021-05-31T10:52:02.671Z")

    private const val USER_1 = "user10d0-000b-9c1a-000d-a4130002c221"
    private const val USER_1_client_1 = "60f85e4b15ad3786"
    private const val USER_1_client_2 = "6e323ab31554353b"
    private const val DOMAIN_1 = "domain1.com"
    private const val USER_2 = "user200d0-000b-9c1a-000d-a4130002c221"

    private const val USER_2_client_1 = "32233lj33j3dfh7u"
    private const val USER_2_client_2 = "duf3eif09324wq5j"
    private const val DOMAIN_2 = "domain2.com"

    private val USER_MAP: Map<String, Map<String, List<String>>> = mapOf(
        DOMAIN_1 to mapOf(USER_1 to arrayListOf(USER_1_client_1, USER_1_client_2)),
        DOMAIN_2 to mapOf(USER_2 to arrayListOf(USER_2_client_1, USER_2_client_2)),
    )

    /**
     * @param usersKey the field that contains [USER_MAP], or null when all fields are empty.
     */
    private fun jsonProvider(usersKey: String?) = { _: QualifiedSendMessageResponse ->
        buildJsonObject {
            put("time", TIME.toString())
            listOf("missing", "redundant", "deleted").forEach { put(it, JsonObject(emptyMap())) }
            usersKey?.let { put(it, Json.encodeToJsonElement(USER_MAP)) }
        }.toString()
    }

    val validMessageSentJson = ValidJsonProvider(
        QualifiedSendMessageResponse.MessageSent(TIME, mapOf(), mapOf(), mapOf()),
        jsonProvider(usersKey = null)
    )

    val missingUsersResponse = ValidJsonProvider(
        QualifiedSendMessageResponse.MissingDevicesResponse(TIME, missing = USER_MAP, mapOf(), mapOf()),
        jsonProvider("missing")
    )

    val deletedUsersResponse = ValidJsonProvider(
        QualifiedSendMessageResponse.MissingDevicesResponse(TIME, mapOf(), mapOf(), deleted = USER_MAP),
        jsonProvider("deleted")
    )

    val redundantUsersResponse = ValidJsonProvider(
        QualifiedSendMessageResponse.MissingDevicesResponse(TIME, mapOf(), redundant = USER_MAP, mapOf()),
        jsonProvider("redundant")
    )

    val failedSentUsersResponse = ValidJsonProvider(
        QualifiedSendMessageResponse.MissingDevicesResponse(TIME, mapOf(), mapOf(), mapOf(), USER_MAP),
        jsonProvider("failed_to_confirm_clients")
    )
}
