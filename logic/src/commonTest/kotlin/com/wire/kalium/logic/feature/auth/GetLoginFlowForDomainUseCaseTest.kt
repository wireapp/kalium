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
package com.wire.kalium.logic.feature.auth

import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.left
import com.wire.kalium.common.functional.right
import com.wire.kalium.logic.configuration.server.CustomServerConfigRepository
import com.wire.kalium.logic.configuration.server.ServerConfig
import com.wire.kalium.logic.data.auth.LoginDomainPath
import com.wire.kalium.logic.data.auth.login.LoginRepository
import com.wire.kalium.logic.data.auth.login.SSOLoginRepository
import com.wire.kalium.network.api.model.GenericAPIErrorResponse
import com.wire.kalium.network.exceptions.KaliumException
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class GetLoginFlowForDomainUseCaseTest {

    @Test
    fun givenEmail_whenInvoked_thenReturnTheDomainPath() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withDomainRegistrationResult(LoginDomainPath.Default.right())
            .arrange()

        val result = useCase(Arrangement.EMAIL)

        verifySuspend { arrangement.loginRepository.getDomainRegistration(Arrangement.EMAIL) }
        assertEquals(EnterpriseLoginResult.Success(LoginRedirectPath.Default), result)
    }

    @Test
    fun givenEmail_whenSsoCodeByEmailExists_thenReturnSsoPath() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withSsoCodeByEmailResult(Arrangement.SSO_CODE.right())
            .arrange()

        val result = useCase(Arrangement.EMAIL)

        verifySuspend { arrangement.ssoLoginRepository.getByEmail(Arrangement.EMAIL) }
        verifySuspend(VerifyMode.exactly(0)) { arrangement.loginRepository.getDomainRegistration(any()) }
        assertEquals(EnterpriseLoginResult.Success(LoginRedirectPath.SSO(Arrangement.SSO_CODE)), result)
    }

    @Test
    fun givenEmail_whenSsoCodeByEmailReturnsNotFound_thenFallbackToDomainRegistration() = runTest {
        val notFoundError = KaliumException.InvalidRequestError(GenericAPIErrorResponse(404, "", "not-found"))
        val (arrangement, useCase) = Arrangement()
            .withSsoCodeByEmailResult(NetworkFailure.ServerMiscommunication(notFoundError).left())
            .withDomainRegistrationResult(LoginDomainPath.Default.right())
            .arrange()

        val result = useCase(Arrangement.EMAIL)

        verifySuspend { arrangement.ssoLoginRepository.getByEmail(Arrangement.EMAIL) }
        verifySuspend { arrangement.loginRepository.getDomainRegistration(Arrangement.EMAIL) }
        assertEquals(EnterpriseLoginResult.Success(LoginRedirectPath.Default), result)
    }

    @Test
    fun givenEmail_whenSsoCodeByEmailReturnsGenericError_thenDoNotFallbackToDomainRegistration() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withSsoCodeByEmailResult(NetworkFailure.ServerMiscommunication(RuntimeException()).left())
            .arrange()

        val result = useCase(Arrangement.EMAIL)

        verifySuspend { arrangement.ssoLoginRepository.getByEmail(Arrangement.EMAIL) }
        verifySuspend(VerifyMode.exactly(0)) { arrangement.loginRepository.getDomainRegistration(any()) }
        assertEquals(EnterpriseLoginResult.Failure.Generic::class, result::class)
    }

    @Test
    fun givenEmail_whenInvokedAndError_thenBubbleUpError() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withDomainRegistrationResult(NetworkFailure.ServerMiscommunication(RuntimeException()).left())
            .arrange()

        val result = useCase(Arrangement.EMAIL)

        verifySuspend { arrangement.loginRepository.getDomainRegistration(Arrangement.EMAIL) }
        assertEquals(EnterpriseLoginResult.Failure.Generic::class, result::class)
    }

    @Test
    fun givenEmail_whenInvokedAndErrorBecauseOfNotSupported_thenReturnNotSupported() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withDomainRegistrationResult(NetworkFailure.FeatureNotSupported.left())
            .arrange()

        val result = useCase(Arrangement.EMAIL)

        verifySuspend { arrangement.loginRepository.getDomainRegistration(Arrangement.EMAIL) }
        assertEquals(EnterpriseLoginResult.Failure.NotSupported, result)
    }

    @Test
    fun givenEmail_whenInvokedCustomBackend_thenFetchTheConfigurationAndMapIt() = runTest {
        val backendConfigUrl = "https://custom-backend.com/domain_redirect_backend.json"
        val configJsonUrl = "https://custom-backend.com/backend_config.json"
        val (arrangement, useCase) = Arrangement()
            .withDomainRegistrationResult(LoginDomainPath.CustomBackend(backendConfigUrl).right())
            .withDomainRedirectCustomBackendConfig(configJsonUrl.right())
            .withServerLinksResult(ServerConfig.DUMMY.right())
            .arrange()

        val result = useCase(Arrangement.EMAIL)

        verifySuspend { arrangement.loginRepository.getDomainRegistration(Arrangement.EMAIL) }
        verifySuspend { arrangement.loginRepository.fetchDomainRedirectCustomBackendConfig(backendConfigUrl) }
        verifySuspend { arrangement.customServerConfigRepository.fetchRemoteConfig(configJsonUrl) }
        assertEquals(
            EnterpriseLoginResult.Success(LoginRedirectPath.CustomBackend(ServerConfig.DUMMY)),
            result,
        )
        assertEquals(true, LoginRedirectPath.Default.isCloudAccountCreationPossible)
        assertEquals(false, LoginRedirectPath.CustomBackend(ServerConfig.DUMMY).isCloudAccountCreationPossible)
    }

    @Test
    fun givenEmail_whenInvokedAndErrorBecauseOfEnterpriseServiceNotEnabled_thenReturnSuccessNoRegistration() = runTest {
        val enterpriseServiceNotEnabledError = KaliumException.ServerError(GenericAPIErrorResponse(503, "", "enterprise-service-not-enabled"))
        val (arrangement, useCase) = Arrangement()
            .withDomainRegistrationResult(NetworkFailure.ServerMiscommunication(enterpriseServiceNotEnabledError).left())
            .arrange()

        val result = useCase(Arrangement.EMAIL)

        verifySuspend { arrangement.loginRepository.getDomainRegistration(Arrangement.EMAIL) }
        assertEquals(EnterpriseLoginResult.Success(LoginRedirectPath.Default), result)
    }

    private class Arrangement {

        val loginRepository: LoginRepository = mock(mode = MockMode.autoUnit)
        val ssoLoginRepository: SSOLoginRepository = mock(mode = MockMode.autoUnit)
        val customServerConfigRepository = mock<CustomServerConfigRepository>(mode = MockMode.autoUnit)
        private var ssoCodeByEmailConfigured = false

        suspend fun withSsoCodeByEmailResult(result: Either<NetworkFailure, String?>) = apply {
            ssoCodeByEmailConfigured = true
            everySuspend { ssoLoginRepository.getByEmail(any()) } returns result
        }

        suspend fun withDomainRegistrationResult(result: Either<NetworkFailure, LoginDomainPath>) = apply {
            everySuspend { loginRepository.getDomainRegistration(any()) } returns result
        }

        suspend fun withDomainRedirectCustomBackendConfig(result: Either<NetworkFailure, String>) = apply {
            everySuspend { loginRepository.fetchDomainRedirectCustomBackendConfig(any()) } returns result
        }

        suspend fun withServerLinksResult(result: Either<NetworkFailure, ServerConfig.Links>) = apply {
            everySuspend { customServerConfigRepository.fetchRemoteConfig(any()) } returns result
        }

        suspend fun arrange(): Pair<Arrangement, GetLoginFlowForDomainUseCase> {
            if (!ssoCodeByEmailConfigured) {
                withSsoCodeByEmailResult(NetworkFailure.FeatureNotSupported.left())
            }
            return this to GetLoginFlowForDomainUseCase(loginRepository, ssoLoginRepository, customServerConfigRepository)
        }

        companion object {
            const val EMAIL = "user@wire.com"
            const val SSO_CODE = "99db9768-04e3-4b5d-9268-831b6a25c4ab"
        }
    }
}
