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
package com.wire.kalium.logic.feature.call.usecase

import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.call.Call
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationDetails
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.user.type.UserType
import com.wire.kalium.logic.data.user.type.UserTypeInfo
import com.wire.kalium.logic.framework.TestCall
import com.wire.kalium.logic.framework.TestUser
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class EndCallOnConversationChangeUseCaseTest {

    @Test
    fun givenAnEstablishedCall_whenConversationIsDeleted_thenEndTheCurrentCall() = runTest {
        val (arrangement, endCallOnConversationChange) = arrange {
            withObserveConversationDetailsByIdReturning(Either.Left(StorageFailure.DataNotFound))
        }

        endCallOnConversationChange()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.endCall.invoke(conversationId)
        }
    }

    @Test
    fun givenAnEstablishedCall_whenUserIsRemovedFromConversation_thenEndTheCurrentCall() = runTest {
        val (arrangement, endCallOnConversationChange) = arrange {
            withObserveConversationDetailsByIdReturning(Either.Right(groupConversationDetail))
        }

        endCallOnConversationChange()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.endCall.invoke(conversationId)
        }
    }

    @Test
    fun givenAnEstablishedCall_whenUserDeletesHisAccount_thenEndTheCurrentCall() = runTest {
        val (arrangement, endCallOnConversationChange) = arrange {
            withObserveConversationDetailsByIdReturning(Either.Right(oneOnOneConversationDetail))
        }

        endCallOnConversationChange()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.endCall.invoke(conversationId)
        }
    }

    @Test
    fun givenAnEstablishedCall_whenConversationProteusDegraded_thenEndTheCurrentCall() = runTest {
        val verifiedConversation = oneOnOneConversationDetail.copy(
            conversation = conversation.copy(proteusVerificationStatus = Conversation.VerificationStatus.VERIFIED),
            otherUser = otherUser.copy(deleted = false)
        )
        val value0 = Either.Right(verifiedConversation)
        val value1 =
            Either.Right(
                verifiedConversation.copy(
                    conversation = conversation.copy(proteusVerificationStatus = Conversation.VerificationStatus.DEGRADED)
                )
            )
        val (arrangement, endCallOnConversationChange) = arrange {
            withObserveConversationDetailsByIdReturning(value0, value1)
        }

        endCallOnConversationChange()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.endCall.invoke(conversationId)
        }
    }

    @Test
    fun givenAnEstablishedCall_whenConversationMLSDegraded_thenEndTheCurrentCall() = runTest {
        val verifiedConversation = oneOnOneConversationDetail.copy(
            conversation = conversation.copy(mlsVerificationStatus = Conversation.VerificationStatus.VERIFIED),
            otherUser = otherUser.copy(deleted = false)
        )
        val value0 = Either.Right(verifiedConversation)
        val value1 =
            Either.Right(
                verifiedConversation.copy(
                    conversation = conversation.copy(mlsVerificationStatus = Conversation.VerificationStatus.DEGRADED)
                )
            )
        val (arrangement, endCallOnConversationChange) = arrange {
            withObserveConversationDetailsByIdReturning(value0, value1)
        }

        endCallOnConversationChange()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.endCall.invoke(conversationId)
        }
    }

    @Test
    fun givenAnEstablishedCallInVerifiedConversationAndUserIsOkay_thenCurrentCallIsNotEnded() = runTest {
        val verifiedConversation = oneOnOneConversationDetail.copy(
            conversation = conversation.copy(proteusVerificationStatus = Conversation.VerificationStatus.VERIFIED),
            otherUser = otherUser.copy(deleted = false)
        )
        val (arrangement, endCallOnConversationChange) = arrange {
            withObserveConversationDetailsByIdReturning(Either.Right(verifiedConversation))
        }

        endCallOnConversationChange()

        verifySuspend(VerifyMode.not) {
            arrangement.endCall.invoke(conversationId)
        }
    }

    private class Arrangement(private val block: suspend Arrangement.() -> Unit) {
        val callRepository = mock<CallRepository>(mode = MockMode.autoUnit)
        val conversationRepository = mock<ConversationRepository>(mode = MockMode.autoUnit)
        val endCall = mock<EndCallUseCase>(mode = MockMode.autoUnit)
        val endCallDialogManager = mock<EndCallResultListener>(mode = MockMode.autoUnit)

        suspend fun arrange() = run {
            block()
            this@Arrangement to EndCallOnConversationChangeUseCaseImpl(
                callRepository = callRepository,
                conversationRepository = conversationRepository,
                endCallUseCase = endCall,
                endCallListener = endCallDialogManager
            )
        }.also {
            withEstablishedCallsFlow(listOf(call))
        }

        suspend fun withObserveConversationDetailsByIdReturning(vararg results: Either<StorageFailure, ConversationDetails>) {
            everySuspend { conversationRepository.observeConversationDetailsById(any()) } returns (flowOf(*results))
        }

        suspend fun withEstablishedCallsFlow(calls: List<Call>) {
            everySuspend { callRepository.establishedCallsFlow() } returns (flowOf(calls))
        }
    }

    companion object {
        private suspend fun arrange(configuration: suspend Arrangement.() -> Unit) = Arrangement(configuration).arrange()

        val conversationId = ConversationId("conversationId", "domainId")
        private val call = TestCall.oneOnOneEstablishedCall().copy(conversationId = conversationId)

        val conversation = MockConversation.oneOnOne(id = conversationId)

        val otherUser = TestUser.OTHER.copy(deleted = true)

        private val groupConversationDetail = ConversationDetails.Group.Regular(
            conversation = conversation,
            isSelfUserMember = false,
            selfRole = null
        )

        private val oneOnOneConversationDetail = ConversationDetails.OneOne(
            conversation = conversation,
            otherUser = otherUser,
            userType = UserTypeInfo.Regular(UserType.ADMIN)
        )
    }
}
