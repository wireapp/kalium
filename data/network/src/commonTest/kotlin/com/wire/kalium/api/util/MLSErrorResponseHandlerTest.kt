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
package com.wire.kalium.api.util

import com.wire.kalium.network.api.model.MLSErrorResponse
import com.wire.kalium.network.api.model.UserId
import com.wire.kalium.network.exceptions.MLSError
import com.wire.kalium.network.tools.KtxSerializer
import com.wire.kalium.network.utils.HttpResponseData
import com.wire.kalium.network.utils.MLSErrorResponseHandler
import com.wire.kalium.network.utils.NetworkResponse
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class MLSErrorResponseHandlerTest {

    private val subject = MLSErrorResponseHandler

    @Test
    fun givenNonMLSLabel_whenIntercepting_thenShouldReturnNull() = runTest {
        val result = subject.intercept(
            HttpResponseData(
                emptyMap(),
                HttpStatusCode.BadRequest,
                """{"label":"non-mls-label", "message":"hee hee"}""",
                KtxSerializer.json
            )
        )
        assertNull(result)
    }

    @Test
    fun givenKnownMLSLabels_whenIntercepting_thenShouldReturnTheMatchingError() = runTest {
        val message = "test message"
        mapOf(
            "mls-stale-message" to MLSErrorResponse.StaleMessage(message),
            "mls-self-removal-not-allowed" to MLSErrorResponse.SelfRemovalNotAllowed(message),
            "mls-protocol-error" to MLSErrorResponse.ProtocolError(message),
            "mls-not-enabled" to MLSErrorResponse.NotEnabled(message),
            "mls-invalid-leaf-node-index" to MLSErrorResponse.InvalidLeafNodeIndex(message),
            "mls-invalid-leaf-node-signature" to MLSErrorResponse.InvalidLeafNodeSignature(message),
            "mls-group-conversation-mismatch" to MLSErrorResponse.GroupConversationMismatch(message),
            "mls-commit-missing-references" to MLSErrorResponse.CommitMissingReferences(message),
            "mls-client-sender-user-mismatch" to MLSErrorResponse.ClientSenderUserMismatch(message),
            "mls-subconv-join-parent-missing" to MLSErrorResponse.SubconversationJoinParentMissing(message),
            "mls-proposal-not-found" to MLSErrorResponse.ProposalNotFound(message),
            "mls-client-mismatch" to MLSErrorResponse.ClientMismatch(message),
            "mls-unsupported-proposal" to MLSErrorResponse.UnsupportedProposal(message),
            "mls-unsupported-message" to MLSErrorResponse.UnsupportedMessage(message),
            "mls-welcome-mismatch" to MLSErrorResponse.WelcomeMismatch(message),
            "mls-missing-group-info" to MLSErrorResponse.MissingGroupInfo(message),
        ).forEach { (label, expectedResult) ->
            val result = subject.intercept(
                HttpResponseData(
                    emptyMap(),
                    HttpStatusCode.BadRequest,
                    """{"label":"$label", "message":"$message"}""",
                    KtxSerializer.json
                )
            )
            assertIs<NetworkResponse.Error>(result, label)
            assertIs<MLSError>(result.kException, label)
            assertEquals(expectedResult, result.kException.errorBody, label)
        }
    }

    @Test
    fun givenGroupOutOfSyncResponse_whenIntercepting_thenShouldReturnItProperly() = runTest {
        val message = "test message"
        val expectedUserIds = listOf(
            UserId("u1", "d1"),
            UserId("u2", "d2")
        )
        val expectedResult = MLSErrorResponse.GroupOutOfSync(expectedUserIds, message)
        val result = subject.intercept(
            HttpResponseData(
                emptyMap(),
                HttpStatusCode.BadRequest,
                """
                    |{
                    |  "label":"mls-group-out-of-sync",
                    |  "message":"$message",
                    |  "missing_users":[
                    |    {"domain": "d1", "id": "u1"},
                    |    {"domain": "d2", "id": "u2"}
                    |  ]
                    |}""".trimMargin(),
                KtxSerializer.json
            )
        )
        assertIs<NetworkResponse.Error>(result)
        assertIs<MLSError>(result.kException)
        assertEquals(expectedResult, result.kException.errorBody)
    }
}
