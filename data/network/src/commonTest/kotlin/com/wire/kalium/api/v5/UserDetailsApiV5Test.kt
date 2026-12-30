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
package com.wire.kalium.api.v5

import com.wire.kalium.api.ApiTest
import com.wire.kalium.api.json.model.QualifiedHandleSample
import com.wire.kalium.mocks.responses.ListUsersResponseJson
import com.wire.kalium.mocks.responses.samples.QualifiedIDSamples
import com.wire.kalium.network.api.authenticated.userDetails.ListUserRequest
import com.wire.kalium.network.api.authenticated.userDetails.qualifiedHandles
import com.wire.kalium.network.api.authenticated.userDetails.qualifiedIds
import com.wire.kalium.network.api.model.UserTypeDTO
import com.wire.kalium.network.api.v5.authenticated.UserDetailsApiV5
import com.wire.kalium.network.tools.KtxSerializer
import com.wire.kalium.network.utils.isSuccessful
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@ExperimentalCoroutinesApi
internal class UserDetailsApiV5Test : ApiTest() {

    @Test
    fun givenListOfQualifiedIds_whenGettingListOfUsers_thenBodyShouldSerializeCorrectly() = runTest {
        val params = ListUserRequest.qualifiedIds(
            listOf(QualifiedIDSamples.one, QualifiedIDSamples.two, QualifiedIDSamples.three)
        )
        val expectedRequestBody = KtxSerializer.json.encodeToString(params)
        listOf(
            ListUsersResponseJson.v4_withFailedUsers to true,
            ListUsersResponseJson.v4 to false
        ).forEach { (successResponse, hasFailedUsers) ->
            val networkClient = mockAuthenticatedNetworkClient(
                successResponse.rawJson,
                statusCode = HttpStatusCode.Created,
                assertion = {
                    assertPost()
                    assertJson()
                    assertNoQueryParams()
                    assertPathEqual(PATH_LIST_USERS)
                    assertJsonBodyContent(expectedRequestBody)
                }
            )

            val response = UserDetailsApiV5(networkClient).getMultipleUsers(params)
            assertTrue(response.isSuccessful(), "hasFailedUsers=$hasFailedUsers")
            assertEquals(hasFailedUsers, response.value.usersFailed.isNotEmpty())
            assertEquals(successResponse.serializableData.usersFound, response.value.usersFound, "hasFailedUsers=$hasFailedUsers")
        }
    }

    @Test
    fun givenListOfQualifiedHandles_whenGettingListOfUsers_thenBodyShouldSerializeCorrectly() = runTest {
        val params = ListUserRequest.qualifiedHandles(listOf(QualifiedHandleSample.one, QualifiedHandleSample.two))
        val expectedRequestBody = KtxSerializer.json.encodeToString(params)
        val networkClient = mockAuthenticatedNetworkClient(
            ListUsersResponseJson.v4.rawJson,
            statusCode = HttpStatusCode.Created,
            assertion = {
                assertJsonBodyContent(expectedRequestBody)
            }
        )

        UserDetailsApiV5(networkClient).getMultipleUsers(params)
    }

    @Test
    fun givenAUserId_whenInvokingUserInfo_thenShouldConfigureTheRequestOkAndReturnTheUserType() = runTest {
        listOf(UserTypeDTO.REGULAR, UserTypeDTO.APP, UserTypeDTO.BOT, null).forEach { type ->
            val networkClient = mockAuthenticatedNetworkClient(
                ListUsersResponseJson.v12(type).rawJson,
                statusCode = HttpStatusCode.OK,
                assertion = {
                    assertGet()
                    assertJson()
                    assertPathEqual("$PATH_USERS/${QualifiedIDSamples.one.domain}/${QualifiedIDSamples.one.value}")
                }
            )

            val result = UserDetailsApiV5(networkClient).getUserInfo(QualifiedIDSamples.one)
            assertTrue(result.isSuccessful(), "type=$type")
            assertEquals(type, result.value.type)
        }
    }

    private companion object {
        const val PATH_LIST_USERS = "/list-users"
        const val PATH_USERS = "/users"
    }
}
