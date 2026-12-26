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

package com.wire.kalium.logic.feature.user

import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.user.AccountRepository
import com.wire.kalium.network.api.model.GenericAPIErrorResponse
import com.wire.kalium.network.exceptions.KaliumException
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DeleteAccountUseCaseTest {
    @Test
    fun successfulRequestPreservesPasswordAndReturnsSuccess() = runTest {
        val repository = mock<AccountRepository>()
        everySuspend { repository.deleteAccount("password") } returns Either.Right(Unit)

        assertEquals(DeleteAccountUseCase.Result.Success, DeleteAccountUseCase(repository)("password"))
        verifySuspend(VerifyMode.exactly(1)) { repository.deleteAccount("password") }
    }

    @Test
    fun pendingDeletionIsRecognizedByStatusAndLabelRegardlessOfMessage() = runTest {
        for (message in listOf("A verification code for account deletion is still pending.", "Different server text")) {
            val repository = mock<AccountRepository>()
            val failure = NetworkFailure.ServerMiscommunication(
                KaliumException.InvalidRequestError(GenericAPIErrorResponse(403, message, "pending-delete"))
            )
            everySuspend { repository.deleteAccount(null) } returns Either.Left(failure)

            assertEquals(DeleteAccountUseCase.Result.PendingVerification, DeleteAccountUseCase(repository)(null))
        }
    }

    @Test
    fun otherFailuresRetainTheirOriginalCause() = runTest {
        val errors = listOf(
            GenericAPIErrorResponse(403, "Forbidden", "no-self-delete-for-team-owner"),
            GenericAPIErrorResponse(400, "Bad request", "pending-delete"),
            GenericAPIErrorResponse(403, "A verification code for account deletion is still pending.", "unknown")
        )
        val failures = errors.map {
            NetworkFailure.ServerMiscommunication(KaliumException.InvalidRequestError(it))
        } + NetworkFailure.NoNetworkConnection(null)
        for (failure in failures) {
            val repository = mock<AccountRepository>()
            everySuspend { repository.deleteAccount(null) } returns Either.Left(failure)

            assertEquals(DeleteAccountUseCase.Result.Failure(failure), DeleteAccountUseCase(repository)(null))
        }
    }
}
