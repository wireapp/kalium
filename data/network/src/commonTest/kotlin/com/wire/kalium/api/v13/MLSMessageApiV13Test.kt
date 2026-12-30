/*
 * Wire
 * Copyright (C) 2025 Wire Swiss GmbH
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
package com.wire.kalium.api.v13

import com.wire.kalium.api.ApiTest
import com.wire.kalium.mocks.responses.ErrorResponseJson
import com.wire.kalium.network.api.authenticated.message.SendMLSMessageResponse
import com.wire.kalium.network.api.base.authenticated.message.MLSMessageApi
import com.wire.kalium.network.api.model.FederationErrorResponse
import com.wire.kalium.network.api.model.MLSErrorResponse
import com.wire.kalium.network.api.model.UserId
import com.wire.kalium.network.api.v5.authenticated.MLSMessageApiV5
import com.wire.kalium.network.exceptions.FederationError
import com.wire.kalium.network.exceptions.MLSError
import com.wire.kalium.network.serialization.Mls
import com.wire.kalium.network.tools.KtxSerializer
import com.wire.kalium.network.utils.NetworkResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

internal class MLSMessageApiV13Test : ApiTest() {

    @Test
    fun givenNonFederatingBackends_whenSending_thenPreservesConflictDomains() = runTest {
        val expected = FederationErrorResponse.Conflict(listOf("backend-a.example", "backend-b.example"))
        SEND_CALLS.forEach { call ->
            val error = sendWithConflict(call, ErrorResponseJson.validFederationConflictingBackends(expected).rawJson)

            val federationError = assertIs<FederationError>(error.kException, call.path)
            assertEquals(expected, federationError.errorResponse, call.path)
        }
    }

    @Test
    fun givenGroupOutOfSync_whenSending_thenPreservesMlsError() = runTest {
        val expected = MLSErrorResponse.GroupOutOfSync(
            missingUsers = listOf(UserId("user-id", "backend.example")),
            message = "Group is out of sync",
        )
        SEND_CALLS.forEach { call ->
            val error = sendWithConflict(call, KtxSerializer.json.encodeToString(MLSErrorResponse.serializer(), expected))

            val mlsError = assertIs<MLSError>(error.kException, call.path)
            assertEquals(expected, mlsError.errorBody, call.path)
        }
    }

    private suspend fun sendWithConflict(call: SendCall, responseBody: String): NetworkResponse.Error {
        val networkClient = mockAuthenticatedNetworkClient(
            responseBody = responseBody,
            statusCode = HttpStatusCode.Conflict,
            assertion = {
                assertPost()
                assertContentType(ContentType.Message.Mls)
                assertPathEqual(call.path)
            },
        )
        return assertIs<NetworkResponse.Error>(call.send(MLSMessageApiV5(networkClient)), call.path)
    }

    private class SendCall(
        val path: String,
        val send: suspend (MLSMessageApi) -> NetworkResponse<SendMLSMessageResponse>,
    )

    private companion object {
        val SEND_CALLS = listOf(
            SendCall("mls/commit-bundles") { it.sendCommitBundle(MLSMessageApi.CommitBundle("CommitBundle".encodeToByteArray())) },
            SendCall("mls/messages") { it.sendMessage("Message".encodeToByteArray()) },
        )
    }
}
