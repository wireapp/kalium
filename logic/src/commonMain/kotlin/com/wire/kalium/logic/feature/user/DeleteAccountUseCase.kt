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
import com.wire.kalium.common.functional.fold
import com.wire.kalium.logic.data.user.AccountRepository
import com.wire.kalium.network.exceptions.KaliumException
import io.ktor.http.HttpStatusCode

/**
 * Use case for deleting the user account.
 */
// todo(interface). extract interface for use case
public class DeleteAccountUseCase internal constructor(
    private val accountRepository: AccountRepository
) {
    public suspend operator fun invoke(password: String?): Result =
        accountRepository.deleteAccount(password)
            .fold({ failure ->
                val error = (failure as? NetworkFailure.ServerMiscommunication)
                    ?.kaliumException as? KaliumException.InvalidRequestError
                if (error?.errorResponse?.code == HttpStatusCode.Forbidden.value && error.errorResponse.label == "pending-delete") {
                    Result.PendingVerification
                } else {
                    Result.Failure(failure)
                }
            }, { Result.Success })

    public sealed class Result {
        public data object Success : Result()
        public data object PendingVerification : Result()
        public data class Failure(val networkFailure: NetworkFailure) : Result()
    }
}
