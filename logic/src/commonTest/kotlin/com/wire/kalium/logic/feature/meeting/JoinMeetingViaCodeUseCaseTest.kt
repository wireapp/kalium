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

package com.wire.kalium.logic.feature.meeting

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.meeting.Meeting
import com.wire.kalium.logic.data.meeting.MeetingRepository
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementImpl
import com.wire.kalium.network.api.model.GenericAPIErrorResponse
import com.wire.kalium.network.exceptions.KaliumException
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verifySuspend
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class JoinMeetingViaCodeUseCaseTest {
    @Test
    fun givenServerErrors_whenJoining_thenReturnSpecificFailures() = runTest {
        val cases = listOf(
            GenericAPIErrorResponse(403, "error", "invalid-meeting-password") to JoinMeetingViaCodeUseCase.Result.InvalidPassword,
            GenericAPIErrorResponse(404, "error", "meeting-not-found") to JoinMeetingViaCodeUseCase.Result.MeetingNotFound,
            GenericAPIErrorResponse(403, "error", "id-feature-error") to JoinMeetingViaCodeUseCase.Result.LinkUnavailable,
            GenericAPIErrorResponse(403, "error", "access-denied") to JoinMeetingViaCodeUseCase.Result.Failure,
            GenericAPIErrorResponse(400, "error", "invalid-meeting-password") to JoinMeetingViaCodeUseCase.Result.Failure,
            GenericAPIErrorResponse(400, "Error parsing query parameter password failed: Invalid password", "bad-request") to
                    JoinMeetingViaCodeUseCase.Result.InvalidPassword,
        )
        for ((errorResponse, expected) in cases) {
            val failure = NetworkFailure.ServerMiscommunication(KaliumException.InvalidRequestError(errorResponse))
            val transactions = CryptoTransactionProviderArrangementImpl()
            val repository: MeetingRepository = mock()
            val result: Either<CoreFailure, Meeting> = Either.Left(failure)
            transactions.withTransactionReturning(result)
            everySuspend { repository.joinViaCode("domain", "key", "code", "password", transactions.transactionContext) } returns result
            val useCase = JoinMeetingViaCodeUseCaseImpl(repository, transactions.cryptoTransactionProvider)

            assertEquals(expected, useCase("domain", "key", "code", "password"), "$errorResponse")
        }
    }

    @Test
    fun givenSuccessfulJoin_whenInvoked_thenForwardLinkAndOptionalPasswordAndReturnSuccess() = runTest {
        for (password in listOf(null, "p a&ss?")) {
            val transactions = CryptoTransactionProviderArrangementImpl()
            val repository: MeetingRepository = mock()
            val result: Either<CoreFailure, Meeting> = Either.Right(TestMeeting.MEETING)
            transactions.withTransactionReturning(result)
            everySuspend { repository.joinViaCode("domain", "key", "code", password, transactions.transactionContext) } returns result
            val useCase = JoinMeetingViaCodeUseCaseImpl(repository, transactions.cryptoTransactionProvider)

            assertEquals(JoinMeetingViaCodeUseCase.Result.Success, useCase("domain", "key", "code", password))
            verifySuspend { repository.joinViaCode("domain", "key", "code", password, transactions.transactionContext) }
        }
    }
}
