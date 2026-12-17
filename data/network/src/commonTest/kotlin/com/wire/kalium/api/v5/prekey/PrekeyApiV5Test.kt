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

package com.wire.kalium.api.v5.prekey

import com.wire.kalium.api.ApiTest
import com.wire.kalium.network.api.base.authenticated.prekey.PreKeyApi
import com.wire.kalium.network.api.authenticated.prekey.PreKeyDTO
import com.wire.kalium.network.api.v5.authenticated.PreKeyApiV5
import com.wire.kalium.network.utils.isSuccessful
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

internal class PrekeyApiV5Test : ApiTest() {

    @Test
    fun givenTheServerReturnsOK_whenUploadingPreKeys_thenTheCorrectResponseIsReturned() = runTest {
        val networkClient = mockAuthenticatedNetworkClient(
            responseBody = "",
            statusCode = HttpStatusCode.OK
        )
        val preKeyApi: PreKeyApi = PreKeyApiV5(networkClient)
        val response = preKeyApi.uploadNewPrekeys("clientId", listOf())
        assertTrue(response.isSuccessful())
    }

    @Test
    fun givenPreKeyAndClientId_whenUploadingPreKeys_thenTheRequestIsConfiguredCorrectly() = runTest {
        val preKeyDTO = PreKeyDTO(42, "testKey")
        val clientId = "testClientId"
        val networkClient = mockAuthenticatedNetworkClient(
            responseBody = "",
            statusCode = HttpStatusCode.OK,
            assertion = {
                assertPathEqual("/clients/$clientId")
                assertJson()
                assertJsonBodyContent(
                    """
                    |{
                    |  "prekeys": [
                    |    {
                    |      "id": ${preKeyDTO.id},
                    |      "key": "${preKeyDTO.key}"
                    |    }
                    |  ]
                    |}
                    """.trimMargin()
                )
            }
        )
        val preKeyApi: PreKeyApi = PreKeyApiV5(networkClient)
        val response = preKeyApi.uploadNewPrekeys(clientId, listOf(preKeyDTO))
        assertTrue(response.isSuccessful())
    }
}
