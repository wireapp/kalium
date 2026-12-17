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

package com.wire.kalium.logic.sync.receiver

import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.framework.TestEvent
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.logic.data.id.TeamId
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementMokkeryImpl
import com.wire.kalium.logic.util.arrangement.repository.UserRepositoryArrangement
import com.wire.kalium.logic.util.arrangement.repository.UserRepositoryArrangementImpl
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.answering.throws
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertEquals

class TeamEventReceiverTest {

    private val selfJoinEvent = TestEvent.teamMemberJoin().copy(memberId = TestUser.USER_ID.value)

    @Test
    fun givenPersonalAccount_whenSelfJoinsTeam_thenFullSyncIsRequested() = runTest {
        val (arrangement, eventReceiver) = Arrangement().arrange { withSelfTeamId(Either.Right(null)) }

        val result = eventReceiver.onEvent(arrangement.transactionContext, selfJoinEvent, TestEvent.liveDeliveryInfo)

        assertEquals(Either.Right(Unit), result)
        arrangement.verifyFullSyncRequested(VerifyMode.exactly(1))
        verifySuspend(VerifyMode.not) { arrangement.userRepository.fetchUsersIfUnknownByIds(any()) }
    }

    @Test
    fun givenTeamIsAlreadyKnown_whenSelfJoinsTeam_thenFullSyncIsNotRequested() = runTest {
        val (arrangement, eventReceiver) = Arrangement().arrange {
            withSelfTeamId(Either.Right(TeamId(selfJoinEvent.teamId)))
        }

        val result = eventReceiver.onEvent(arrangement.transactionContext, selfJoinEvent, TestEvent.liveDeliveryInfo)

        assertEquals(Either.Right(Unit), result)
        arrangement.verifyFullSyncRequested(VerifyMode.not)
    }

    @Test
    fun givenRequestingFullSyncFails_whenSelfJoinsTeam_thenFailureIsReturnedSoTheEventIsRetried() = runTest {
        val (arrangement, eventReceiver) = Arrangement().arrange {
            withSelfTeamId(Either.Right(null))
            withRequestingFullSyncFailing()
        }

        val result = eventReceiver.onEvent(arrangement.transactionContext, selfJoinEvent, TestEvent.liveDeliveryInfo)

        assertIs<Either.Left<StorageFailure>>(result)
    }

    @Test
    fun givenMemberJoinEventUnknownUserIsFetched() = runTest {
        val event = TestEvent.teamMemberJoin()
        val memberId = UserId(event.memberId, TestUser.USER_ID.domain)
        val (arrangement, eventReceiver) = Arrangement()
            .arrange {
                withFetchUsersIfUnknownByIdsReturning(
                    result = Either.Right(Unit),
                    userIdList = { it == setOf(memberId) },
                )
            }

        val result = eventReceiver.onEvent(
            arrangement.transactionContext,
            event,
            TestEvent.liveDeliveryInfo,
        )

        assertIs<Either.Right<Unit>>(result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userRepository.fetchUsersIfUnknownByIds(setOf(memberId))
        }
        arrangement.verifyFullSyncRequested(VerifyMode.not)
    }

    @Test
    fun givenMemberLeaveEvent_RepoAndPersisMessageAreInvoked() = runTest {
        val event = TestEvent.teamMemberLeave()
        val (arrangement, eventReceiver) = Arrangement()
            .arrange {
                withMarkUserAsDeletedAndRemoveFromGroupConversationsSuccess(
                    listOf(MockConversation.ID)
                )
                withPersistMessageSuccess()
            }

        eventReceiver.onEvent(
            arrangement.transactionContext,
            event,
            TestEvent.liveDeliveryInfo
        )

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.persistMessageUseCase.invoke(any())
        }

    }

    private class Arrangement : UserRepositoryArrangement by UserRepositoryArrangementImpl(),
        CryptoTransactionProviderArrangement by CryptoTransactionProviderArrangementMokkeryImpl() {
        val persistMessageUseCase = mock<PersistMessageUseCase>()
        private val selfTeamIdProvider = mock<SelfTeamIdProvider>()
        private val slowSyncRepository = mock<SlowSyncRepository>(MockMode.autoUnit)

        private val teamEventReceiver: TeamEventReceiver = TeamEventReceiverImpl(
            userRepository,
            persistMessageUseCase,
            TestUser.USER_ID,
            selfTeamIdProvider,
            slowSyncRepository,
        )

        fun withSelfTeamId(result: Either<CoreFailure, TeamId?>) = apply {
            everySuspend { selfTeamIdProvider.invoke() } returns result
        }

        fun withRequestingFullSyncFailing() = apply {
            everySuspend { slowSyncRepository.clearLastSlowSyncCompletionInstant() } throws IllegalStateException("Write failed")
        }

        fun verifyFullSyncRequested(mode: VerifyMode) = verifySuspend(mode) {
            slowSyncRepository.clearLastSlowSyncCompletionInstant()
        }

        suspend fun withPersistMessageSuccess() = apply {
            everySuspend {
                persistMessageUseCase.invoke(any())
            } returns Either.Right(Unit)
        }

        suspend fun arrange(block: suspend Arrangement.() -> Unit = { }) = run {
            withGetKnownUserReturning(flowOf(TestUser.OTHER))
            block()
            this to teamEventReceiver
        }
    }
}
