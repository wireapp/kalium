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
package com.wire.kalium.logic.data.auth.verification

import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.error.wrapApiRequest
import com.wire.kalium.network.api.base.unauthenticated.verification.VerificationCodeApi

internal interface SecondFactorVerificationRepository {

    suspend fun requestVerificationCode(
        email: String,
        verifiableAction: VerifiableAction,
    ): Either<NetworkFailure, Unit>

    /**
     * Stores the verification code in the local storage for the given email address.
     */
    fun storeVerificationCode(
        email: String,
        verificationCode: String
    )

    /**
     * @return the stored verification code for the given email address, or null if there is no stored code.
     * @see storeVerificationCode
     */
    fun getStoredVerificationCode(
        email: String
    ): String?

    /**
     * Clears the stored verification code for the given email address.
     * @see storeVerificationCode
     * @see getStoredVerificationCode
     */
    suspend fun clearStoredVerificationCode(
        email: String
    )
}

internal class SecondFactorVerificationRepositoryImpl(
    private val verificationCodeApi: VerificationCodeApi,
    private val serverConfigId: String,
    private val verificationCodes: VerificationCodeStorage,
) : SecondFactorVerificationRepository {

    override suspend fun requestVerificationCode(
        email: String,
        verifiableAction: VerifiableAction,
    ): Either<NetworkFailure, Unit> = wrapApiRequest {
        val action = when (verifiableAction) {
            VerifiableAction.LOGIN_OR_CLIENT_REGISTRATION -> VerificationCodeApi.ActionToBeVerified.LOGIN_OR_CLIENT_REGISTRATION
            VerifiableAction.CREATE_SCIM_TOKEN -> VerificationCodeApi.ActionToBeVerified.CREATE_SCIM_TOKEN
            VerifiableAction.DELETE_TEAM -> VerificationCodeApi.ActionToBeVerified.DELETE_TEAM
        }
        verificationCodeApi.sendVerificationCode(email, action)
    }

    override fun storeVerificationCode(email: String, verificationCode: String) {
        verificationCodes.store(serverConfigId, email, verificationCode)
    }

    override fun getStoredVerificationCode(email: String): String? = verificationCodes.get(serverConfigId, email)

    override suspend fun clearStoredVerificationCode(email: String) {
        verificationCodes.clear(serverConfigId, email)
    }
}
