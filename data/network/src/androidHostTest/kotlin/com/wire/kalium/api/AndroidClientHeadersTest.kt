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

package com.wire.kalium.api

import com.wire.kalium.network.configureAndroidClientHeaders
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

internal class AndroidClientHeadersTest : ApiTest() {
    @AfterTest
    fun resetHeaders() {
        configureAndroidClientHeaders(null, 0)
    }

    @Test
    fun backendRequestsIncludeVersionAndFullBuildOnce() = runTest {
        val versions = mapOf(
            "4.21.0-23456-dev" to "4.21.0+123456",
            "4.21.0-23456" to "4.21.0+123456",
            "4.21.0" to "4.21.0+123456",
            "4.37.0-beta" to "4.37.0-beta+123456",
            "4.37.0-beta.3" to "4.37.0-beta.3+123456"
        )
        for ((name, expected) in versions) {
            configureAndroidClientHeaders(name, 123456)
            val client = mockUnauthenticatedNetworkClient("", HttpStatusCode.OK, assertion = {
                assertEquals(listOf("Android"), headers.getAll("Wire-Client"))
                assertEquals(listOf(expected), headers.getAll("Wire-Client-Version"), name)
            })
            client.httpClient.get("self")
        }
    }
}
