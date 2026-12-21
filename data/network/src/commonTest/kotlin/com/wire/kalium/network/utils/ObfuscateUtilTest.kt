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

package com.wire.kalium.network.utils

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

class ObfuscateUtilTest {
    @Test
    fun jsonLogRedactsAuthenticationInfoLikeHttpHeaders() {
        val result = obfuscatedJsonMessage(
            """{"Authentication-Info":"nextnonce=secret","Location":"signed-url","message":"safe"}"""
        )
        val fields = Json.parseToJsonElement(result).jsonObject

        assertEquals("***", fields["Authentication-Info"]?.jsonPrimitive?.content)
        assertEquals("***", fields["Location"]?.jsonPrimitive?.content)
        assertEquals("safe", fields["message"]?.jsonPrimitive?.content)
    }

    @Test
    fun sensitiveItemsLogKeepsOnlyTypeAndTimeOfTheFirstPayloadEntry() {
        val result = deleteSensitiveItemsFromJson(
            """{"id":"event-id","payload":[{"type":"conversation.create","data":{"secret":1},"time":"2024-01-01"},""" +
                """{"type":"second"}],"other":[{"type":"ignored"}]}"""
        )

        assertEquals(""" type : "conversation.create" time : "2024-01-01"""", result)
    }

    @Test
    fun sensitiveItemsLogIsEmptyWhenPayloadIsEmpty() {
        assertEquals("", deleteSensitiveItemsFromJson("""{"payload":[]}"""))
    }

    @Test
    fun sensitiveItemsLogReportsAnErrorForInvalidJson() {
        assertEquals("error while logging ", deleteSensitiveItemsFromJson("not json"))
    }
}
