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

package com.wire.kalium.logic.feature.conversation

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.conversation.ConversationGroupRepository
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.conversation.mls.MLSAdditionResult
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.toModel
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.sync.receiver.conversation.MemberJoinEventHandler
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementImpl
import com.wire.kalium.network.api.authenticated.conversation.ConversationMemberAddedResponse
import com.wire.kalium.network.api.authenticated.conversation.model.ConversationCodeInfo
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
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class JoinConversationViaCodeUseCaseTest {

    @Test
    fun givenConversationJoinedWithProteusProtocol_thenReturnSuccessAndHandlerIsInvokedButNotMLSJoining() = runTest {
        val (useCase, arrangement) = Arrangement()
            .withJoinResult(Either.Right(MockConversation.ADD_MEMBER_TO_CONVERSATION_SUCCESSFUL_RESPONSE))
            .withMemberJoinHandler()
            .withProtocolInfo(Either.Right(MockConversation.PROTEUS_PROTOCOL_INFO))
            .arrange()

        useCase(CODE, KEY, DOMAIN, password = null).also {
            assertIs<JoinConversationViaCodeUseCase.Result.Success.Changed>(it)
            assertEquals(
                MockConversation.ADD_MEMBER_TO_CONVERSATION_SUCCESSFUL_RESPONSE.event.qualifiedConversation.toModel(),
                it.conversationId
            )
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationGroupRepository.joinViaInviteCode(any(), any(), null, any())
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.memberJoinEventHandler.handle(any(), any())
        }

        verifySuspend(VerifyMode.not) {
            arrangement.joinExistingMLSConversation.invoke(any(), any(), any(), any())
        }
    }

    @Test
    fun givenConversationJoinedWithMLSProtocol_thenHandlerAndMLSJoiningAreInvoked() = runTest {
        val (useCase, arrangement) = Arrangement()
            .withJoinResult(Either.Right(MockConversation.ADD_MEMBER_TO_CONVERSATION_SUCCESSFUL_RESPONSE))
            .withMemberJoinHandler()
            .withProtocolInfo(Either.Right(MockConversation.MLS_PROTOCOL_INFO))
            .withJoinExistingMLSConversationSucceeds()
            .withAddMemberToMLSGroupSucceeds()
            .arrange()

        useCase(CODE, KEY, DOMAIN, password = null).also {
            assertIs<JoinConversationViaCodeUseCase.Result.Success.Changed>(it)
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.memberJoinEventHandler.handle(any(), any())
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.joinExistingMLSConversation.invoke(any(), any(), any(), any())
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.mlsConversationRepository.addMemberToMLSGroup(any(), any(), listOf(selfUserId), any())
        }
    }

    @Test
    fun givenConversationUnchanged_thenHandlerIsNotInvoked() = runTest {
        val limitedConversationInfo = ConversationCodeInfo("id", null)
        val (useCase, arrangement) = Arrangement()
            .withJoinResult(Either.Right(ConversationMemberAddedResponse.Unchanged))
            .withLimitedInfoResult(Either.Right(limitedConversationInfo))
            .arrange()

        useCase(CODE, KEY, DOMAIN, password = null).also {
            assertIs<JoinConversationViaCodeUseCase.Result.Success.Unchanged>(it)
            assertEquals(ConversationId(limitedConversationInfo.nonQualifiedId, DOMAIN), it.conversationId)
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationGroupRepository.fetchLimitedInfoViaInviteCode(any(), any())
        }

        verifySuspend(VerifyMode.not) {
            arrangement.memberJoinEventHandler.handle(any(), any())
        }
    }

    @Test
    fun givenConversationUnchanged_whenNoDomainIsPassed_thenUseSelfUserDomain() = runTest {
        val limitedConversationInfo = ConversationCodeInfo("id", null)
        val (useCase, _) = Arrangement()
            .withJoinResult(Either.Right(ConversationMemberAddedResponse.Unchanged))
            .withLimitedInfoResult(Either.Right(limitedConversationInfo))
            .arrange()

        useCase(CODE, KEY, domain = null, password = null).also {
            assertIs<JoinConversationViaCodeUseCase.Result.Success.Unchanged>(it)
            assertEquals(ConversationId(limitedConversationInfo.nonQualifiedId, selfUserId.domain), it.conversationId)
        }
    }

    @Test
    fun givenFetchConversationCodeInfoFail_whenJoiningViaCode_thenReturnUnchangedWithNullConversationId() = runTest {
        val (useCase, _) = Arrangement()
            .withJoinResult(Either.Right(ConversationMemberAddedResponse.Unchanged))
            .withLimitedInfoResult(Either.Left(NetworkFailure.NoNetworkConnection(CancellationException())))
            .arrange()

        useCase(CODE, KEY, domain = null, password = null).also {
            assertIs<JoinConversationViaCodeUseCase.Result.Success.Unchanged>(it)
            assertEquals(null, it.conversationId)
        }
    }

    @Test
    fun givenMemberJoinHandlerFails_whenJoiningViaCode_thenReturnGenericFailure() = runTest {
        val storageFailure = StorageFailure.Generic(RuntimeException("db error"))

        val (useCase, arrangement) = Arrangement()
            .withJoinResult(Either.Right(MockConversation.ADD_MEMBER_TO_CONVERSATION_SUCCESSFUL_RESPONSE))
            .withMemberJoinHandler(Either.Left(storageFailure))
            .arrange()

        useCase(CODE, KEY, DOMAIN, password = null).also {
            assertIs<JoinConversationViaCodeUseCase.Result.Failure.Generic>(it)
            assertEquals(storageFailure, it.failure)
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.memberJoinEventHandler.handle(any(), any())
        }

        verifySuspend(VerifyMode.not) {
            arrangement.joinExistingMLSConversation.invoke(any(), any(), any(), any())
        }
    }

    @Test
    fun givenMLSJoinFails_whenJoiningViaCode_thenReturnGenericFailure() = runTest {
        val mlsFailure = NetworkFailure.NoNetworkConnection(RuntimeException("no network"))

        val (useCase, arrangement) = Arrangement()
            .withJoinResult(Either.Right(MockConversation.ADD_MEMBER_TO_CONVERSATION_SUCCESSFUL_RESPONSE))
            .withMemberJoinHandler()
            .withProtocolInfo(Either.Right(MockConversation.MLS_PROTOCOL_INFO))
            .also { arr ->
                everySuspend {
                    arr.joinExistingMLSConversation.invoke(any(), any(), any(), any())
                } returns Either.Left(mlsFailure)
            }
            .arrange()

        useCase(CODE, KEY, DOMAIN, password = null).also {
            assertIs<JoinConversationViaCodeUseCase.Result.Failure.Generic>(it)
            assertEquals(mlsFailure, it.failure)
        }

        verifySuspend(VerifyMode.not) {
            arrangement.mlsConversationRepository.addMemberToMLSGroup(any(), any(), any(), any())
        }
    }

    @Test
    fun givenWrongPasswordError_whenJoiningViaCode_thenWrongPasswordIsReturned() = runTest {
        val (useCase, arrangement) = Arrangement()
            .withJoinResult(
                Either.Left(
                    NetworkFailure.ServerMiscommunication(
                        KaliumException.InvalidRequestError(
                            GenericAPIErrorResponse(403, "wrong password", "invalid-conversation-password")
                        )
                    )
                )
            )
            .arrange()

        useCase(CODE, KEY, domain = null, password = null).also {
            assertIs<JoinConversationViaCodeUseCase.Result.Failure.IncorrectPassword>(it)
        }

        verifySuspend(VerifyMode.not) {
            arrangement.conversationGroupRepository.fetchLimitedInfoViaInviteCode(any(), any())
        }
    }

    private companion object {
        const val CODE = "code"
        const val KEY = "key"
        const val DOMAIN = "domain"
        val selfUserId = UserId("selfUserId", "selfUserIdDomain")
    }

    private class Arrangement : CryptoTransactionProviderArrangement by CryptoTransactionProviderArrangementImpl() {
        val conversationGroupRepository = mock<ConversationGroupRepository>(mode = MockMode.autoUnit)
        val conversationRepository = mock<ConversationRepository>(mode = MockMode.autoUnit)
        val memberJoinEventHandler = mock<MemberJoinEventHandler>(mode = MockMode.autoUnit)
        val joinExistingMLSConversation = mock<JoinExistingMLSConversationUseCase>(mode = MockMode.autoUnit)
        val mlsConversationRepository = mock<MLSConversationRepository>(mode = MockMode.autoUnit)
        private val useCase: JoinConversationViaCodeUseCase =
            JoinConversationViaCodeUseCase(
                conversationGroupRepository,
                conversationRepository,
                memberJoinEventHandler,
                joinExistingMLSConversation,
                mlsConversationRepository,
                cryptoTransactionProvider,
                selfUserId,
            )

        suspend fun withJoinResult(result: Either<NetworkFailure, ConversationMemberAddedResponse>): Arrangement = apply {
            everySuspend {
                conversationGroupRepository.joinViaInviteCode(CODE, KEY, null, null)
            } returns result
        }

        suspend fun withLimitedInfoResult(result: Either<NetworkFailure, ConversationCodeInfo>): Arrangement = apply {
            everySuspend {
                conversationGroupRepository.fetchLimitedInfoViaInviteCode(CODE, KEY)
            } returns result
        }

        suspend fun withMemberJoinHandler(result: Either<CoreFailure, Unit> = Either.Right(Unit)): Arrangement = apply {
            everySuspend {
                memberJoinEventHandler.handle(any(), any())
            } returns result
            withTransactionReturning(result)
        }

        suspend fun withProtocolInfo(result: Either<StorageFailure, com.wire.kalium.logic.data.conversation.Conversation.ProtocolInfo>): Arrangement = apply {
            everySuspend {
                conversationRepository.getConversationProtocolInfo(any())
            } returns result
        }

        suspend fun withJoinExistingMLSConversationSucceeds(): Arrangement = apply {
            everySuspend {
                joinExistingMLSConversation.invoke(any(), any(), any(), any())
            } returns Either.Right(Unit)
        }

        suspend fun withAddMemberToMLSGroupSucceeds(): Arrangement = apply {
            everySuspend {
                mlsConversationRepository.addMemberToMLSGroup(any(), any(), any(), any())
            } returns Either.Right(MLSAdditionResult.Empty)
        }

        fun arrange() = useCase to this
    }
}
