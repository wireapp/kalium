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

package com.wire.kalium.api.v19

import com.wire.kalium.api.ApiTest
import com.wire.kalium.mocks.responses.ErrorResponseJson
import com.wire.kalium.mocks.responses.SendMLSMessageResponseJson
import com.wire.kalium.network.api.authenticated.message.SendMLSMessageResponse
import com.wire.kalium.network.api.base.authenticated.message.MLSMessageApi
import com.wire.kalium.network.api.model.GenericAPIErrorResponse
import com.wire.kalium.network.api.model.MLSErrorResponse
import com.wire.kalium.network.api.v19.authenticated.MLSMessageApiV19
import com.wire.kalium.network.api.v5.authenticated.MLSMessageApiV5
import com.wire.kalium.network.exceptions.APINotSupported
import com.wire.kalium.network.exceptions.MLSError
import com.wire.kalium.network.serialization.Mls
import com.wire.kalium.network.utils.NetworkResponse
import com.wire.kalium.network.utils.isSuccessful
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

internal class MLSMessageApiV19Test : ApiTest() {

    @Test
    fun givenApiV19_whenSending_thenRequestIsConfiguredCorrectly() = runTest {
        SEND_CALLS.forEach { call ->
            val networkClient = mockAuthenticatedNetworkClient(
                SendMLSMessageResponseJson.validMessageSentJson.rawJson,
                statusCode = HttpStatusCode.Created,
                assertion = {
                    assertPost()
                    assertContentType(ContentType.Message.Mls)
                    assertPathEqual(call.path)
                },
            )

            val response = call.send(MLSMessageApiV19(networkClient))

            assertTrue(response.isSuccessful(), call.path)
        }
    }

    @Test
    fun givenServerRespondsWithStaleMessage_whenSending_thenReturnsMlsError() = runTest {
        SEND_CALLS.forEach { call ->
            val networkClient = mockAuthenticatedNetworkClient(
                ErrorResponseJson.valid(
                    GenericAPIErrorResponse(
                        code = HttpStatusCode.Conflict.value,
                        message = "The conversation epoch in a message is too old",
                        label = "mls-stale-message"
                    )
                ).rawJson,
                statusCode = HttpStatusCode.Conflict,
                assertion = {
                    assertPost()
                    assertContentType(ContentType.Message.Mls)
                    assertPathEqual(call.path)
                },
            )

            val response = call.send(MLSMessageApiV19(networkClient))

            assertIs<NetworkResponse.Error>(response, call.path)
            assertIs<MLSError>(response.kException, call.path)
            assertIs<MLSErrorResponse.StaleMessage>(response.kException.errorBody, call.path)
        }
    }

    @Test
    fun givenApiV18_whenSending_thenReturnsApiNotSupported() = runTest {
        SEND_CALLS.forEach { call ->
            val networkClient = mockAuthenticatedNetworkClient(
                SendMLSMessageResponseJson.validMessageSentJson.rawJson,
                statusCode = HttpStatusCode.Created,
            )

            val response = call.send(MLSMessageApiV5(networkClient))

            assertIs<NetworkResponse.Error>(response, call.path)
            assertIs<APINotSupported>(response.kException, call.path)
        }
    }

    private class SendCall(
        val path: String,
        val send: suspend (MLSMessageApi) -> NetworkResponse<SendMLSMessageResponse>,
    )

    private companion object {
        val TARGETED_MESSAGE_BATCH = MLSMessageApi.TargetedMessageBatch("TargetedMessageBatch".encodeToByteArray())
        val TRANSIENT_MESSAGE = MLSMessageApi.TransientMessage("TransientMessage".encodeToByteArray())
        val TRANSIENT_TARGETED_MESSAGE_BATCH =
            MLSMessageApi.TargetedMessageBatch("TransientTargetedMessageBatch".encodeToByteArray())

        val SEND_CALLS = listOf(
            SendCall("mls/messages/targeted") { it.sendTargetedMessage(TARGETED_MESSAGE_BATCH) },
            SendCall("mls/messages/transient") { it.sendTransientMessage(TRANSIENT_MESSAGE) },
            SendCall("mls/messages/transient-targeted") { it.sendTransientTargetedMessage(TRANSIENT_TARGETED_MESSAGE_BATCH) },
        )
    }
}
