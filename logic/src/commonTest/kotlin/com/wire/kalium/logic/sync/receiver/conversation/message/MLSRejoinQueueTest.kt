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
package com.wire.kalium.logic.sync.receiver.conversation.message

import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.feature.message.StaleEpochVerifier
import com.wire.kalium.logic.framework.TestConversation
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementImpl
import io.mockative.any
import io.mockative.coEvery
import io.mockative.coVerify
import io.mockative.eq
import io.mockative.mock
import io.mockative.once
import io.mockative.twice
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.Instant
import kotlin.test.Test

class MLSRejoinQueueTest {

    @Test
    fun givenSameConversationRequestedTwice_whenRejoining_thenItIsRejoinedOnceWithTheFirstMessageTime() = runTest {
        val (arrangement, queue) = Arrangement().withVerifyEpoch(Either.Right(Unit)).arrange()

        queue.request(TestConversation.ID, FIRST)
        queue.request(TestConversation.ID, SECOND)
        queue.rejoinQueued()

        coVerify {
            arrangement.staleEpochVerifier.verifyEpoch(any(), eq(TestConversation.ID), eq(null), eq(FIRST))
        }.wasInvoked(exactly = once)
    }

    @Test
    fun givenTwoConversations_whenRejoining_thenEachRejoinsInItsOwnTransaction() = runTest {
        val (arrangement, queue) = Arrangement().withVerifyEpoch(Either.Right(Unit)).arrange()

        queue.request(TestConversation.id(1), FIRST)
        queue.request(TestConversation.id(2), FIRST)
        queue.rejoinQueued()

        coVerify { arrangement.cryptoTransactionProvider.transaction<Unit>(any(), any()) }.wasInvoked(exactly = twice)
    }

    @Test
    fun givenRejoinFails_whenRejoiningAgain_thenItIsForgottenUntilRequestedAgain() = runTest {
        val (arrangement, queue) = Arrangement().withVerifyEpoch(Either.Left(NetworkFailure.NoNetworkConnection(null))).arrange()

        queue.request(TestConversation.ID, FIRST)
        queue.rejoinQueued()
        queue.rejoinQueued()

        coVerify { arrangement.staleEpochVerifier.verifyEpoch(any(), any(), any(), any()) }.wasInvoked(exactly = once)
    }

    private class Arrangement : CryptoTransactionProviderArrangement by CryptoTransactionProviderArrangementImpl() {
        val staleEpochVerifier = mock(StaleEpochVerifier::class)

        suspend fun withVerifyEpoch(result: Either<NetworkFailure, Unit>) = apply {
            coEvery { staleEpochVerifier.verifyEpoch(any(), any(), any(), any()) }.returns(result)
        }

        suspend fun arrange() = apply { withTransactionReturning(Either.Right(Unit)) }
            .let { it to MLSRejoinQueueImpl(cryptoTransactionProvider, staleEpochVerifier) }
    }

    private companion object {
        val FIRST = Instant.parse("2026-12-01T10:00:00Z")
        val SECOND = Instant.parse("2026-12-01T10:00:05Z")
    }
}
