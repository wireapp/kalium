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

package com.wire.kalium.logic.feature.auth.sso

import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.logic.data.auth.login.SSOLoginRepository
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.test_util.serverMiscommunicationFailure
import com.wire.kalium.logic.util.stubs.newServerConfig
import io.ktor.http.HttpStatusCode
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verify
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SSOInitiateLoginUseCaseTest {

    private val ssoLoginRepository = mock<SSOLoginRepository>(mode = MockMode.autoUnit)

    private val validateUUIDUseCase = mock<ValidateSSOCodeUseCase>(mode = MockMode.autoUnit)

    private val serverConfig = newServerConfig(1)

    private lateinit var ssoInitiateLoginUseCase: SSOInitiateLoginUseCase

    @BeforeTest
    fun setup() {
        ssoInitiateLoginUseCase =
            SSOInitiateLoginUseCaseImpl(ssoLoginRepository, validateUUIDUseCase, serverConfig)
    }

    @Test
    fun givenCodeFormatIsInvalid_whenInitiating_thenReturnInvalidCodeFormat() =
        runTest {
            every {
                validateUUIDUseCase.invoke(TEST_CODE)
            } returns ValidateSSOCodeResult.Invalid
            val result = ssoInitiateLoginUseCase(SSOInitiateLoginUseCase.Param.WithoutRedirect(TEST_CODE))
            assertEquals(result, SSOInitiateLoginResult.Failure.InvalidCodeFormat)
            verify(VerifyMode.exactly(1)) {
                validateUUIDUseCase.invoke(TEST_CODE)
            }
        }

    @Test
    fun givenApiReturnsInvalidCode_whenInitiating_thenReturnInvalidCode() = runTest {
        val failure = serverMiscommunicationFailure(code = HttpStatusCode.NotFound.value)
        assertEquals(SSOInitiateLoginResult.Failure.InvalidCode, initiateWithApiFailure(failure))
    }

    @Test
    fun givenApiReturnsInvalidRedirect_whenInitiating_thenReturnInvalidRedirect() = runTest {
        val failure = serverMiscommunicationFailure(code = HttpStatusCode.BadRequest.value)
        assertEquals(SSOInitiateLoginResult.Failure.InvalidRedirect, initiateWithApiFailure(failure))
    }

    @Test
    fun givenApiReturnsOtherError_whenInitiating_thenReturnGenericFailure() = runTest {
        val failure = serverMiscommunicationFailure(code = HttpStatusCode.Forbidden.value)
        assertEquals(SSOInitiateLoginResult.Failure.Generic(failure), initiateWithApiFailure(failure))
    }

    @Test
    fun givenApiReturnsSuccess_whenInitiatingWithoutRedirect_thenReturnSuccess() =
        runTest {
            every {
                validateUUIDUseCase.invoke(TEST_CODE)
            } returns ValidateSSOCodeResult.Valid(TEST_UUID)
            everySuspend {
                ssoLoginRepository.initiate(TEST_UUID)
            } returns Either.Right(TEST_RESPONSE)
            val result = ssoInitiateLoginUseCase(SSOInitiateLoginUseCase.Param.WithoutRedirect(TEST_CODE))
            assertEquals(result, SSOInitiateLoginResult.Success(TEST_RESPONSE, TEST_UUID, serverConfig.id))
        }

    @Test
    fun givenApiReturnsSuccess_whenInitiatingWitRedirect_thenReturnSuccess() = runTest {
        testSuccessWithRedirect(SSOInitiateLoginUseCase.Param.WithRedirect(TEST_CODE), expectedCookieLabel = null)
    }

    @Test
    fun givenCookieLabel_whenInitiatingWithRedirect_thenPassCookieLabelToRepository() = runTest {
        testSuccessWithRedirect(
            SSOInitiateLoginUseCase.Param.WithRedirect(TEST_CODE, TEST_COOKIE_LABEL),
            expectedCookieLabel = TEST_COOKIE_LABEL
        )
    }

    private suspend fun initiateWithApiFailure(failure: NetworkFailure): SSOInitiateLoginResult {
        every { validateUUIDUseCase.invoke(TEST_CODE) } returns ValidateSSOCodeResult.Valid(TEST_UUID)
        everySuspend { ssoLoginRepository.initiate(TEST_UUID) } returns Either.Left(failure)
        return ssoInitiateLoginUseCase(SSOInitiateLoginUseCase.Param.WithoutRedirect(TEST_CODE))
    }

    private suspend fun testSuccessWithRedirect(param: SSOInitiateLoginUseCase.Param.WithRedirect, expectedCookieLabel: String?) {
        val redirects = SSORedirects(serverConfig.id)
        every { validateUUIDUseCase.invoke(TEST_CODE) } returns ValidateSSOCodeResult.Valid(TEST_UUID)
        everySuspend {
            ssoLoginRepository.initiate(TEST_UUID, redirects.success, redirects.error, expectedCookieLabel)
        } returns Either.Right(TEST_RESPONSE)

        val result = ssoInitiateLoginUseCase(param)

        assertEquals(SSOInitiateLoginResult.Success(TEST_RESPONSE, TEST_UUID, serverConfig.id), result)
    }

    private companion object {
        const val TEST_UUID = "fd994b20-b9af-11ec-ae36-00163e9b33ca"
        const val TEST_CODE = "wire-$TEST_UUID"
        const val TEST_RESPONSE = "wire/response"
        const val TEST_COOKIE_LABEL = "shared-device"
    }
}
