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
package com.wire.kalium.cells.domain

import com.wire.kalium.cells.data.CellsApiImpl
import com.wire.kalium.cells.domain.model.CellsCredentials
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class NodeServiceApiFactoryTest {

    @Test
    fun givenTwoSessionsCreateTheirApiAtTheSameTime_whenCallingTheApis_thenEachUsesItsOwnClientAndServer() = runTest {
        val requests = mutableListOf<Pair<String, String>>()
        val firstCredentials = CompletableDeferred<CellsCredentials>()

        val first = async { createNodeServiceApi(client("first", requests)) { firstCredentials.await() } }
        runCurrent()
        val second = createNodeServiceApi(client("second", requests)) { credentials("second.example") }
        firstCredentials.complete(credentials("first.example"))

        CellsApiImpl { first.await() }.getNode("node-uuid")
        CellsApiImpl { second }.getNode("node-uuid")

        assertEquals(listOf("first" to "first.example", "second" to "second.example"), requests)
    }

    private fun client(session: String, requests: MutableList<Pair<String, String>>) = HttpClient(
        MockEngine { request ->
            requests += session to request.url.host
            respond("", HttpStatusCode.NotFound)
        }
    )

    private fun credentials(host: String) = CellsCredentials(serverUrl = "https://$host", gatewaySecret = "secret")
}
