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
package com.wire.kalium.logic.feature.message

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.MLSFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.analytics.MetricEvent
import com.wire.kalium.logic.data.analytics.SessionMetricObserver
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.ConversationSyncReason
import com.wire.kalium.logic.data.conversation.FetchConversationUseCase
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.conversation.SubConversation
import com.wire.kalium.logic.data.conversation.SubconversationRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.GroupID
import com.wire.kalium.logic.data.id.SubconversationId
import com.wire.kalium.logic.data.id.toApi
import com.wire.kalium.logic.data.message.SystemMessageInserter
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementImpl
import com.wire.kalium.logic.util.shouldFail
import com.wire.kalium.logic.util.shouldSucceed
import com.wire.kalium.network.api.authenticated.conversation.ConvProtocol
import com.wire.kalium.network.api.authenticated.conversation.ConversationMemberDTO
import com.wire.kalium.network.api.authenticated.conversation.ConversationMembersResponse
import com.wire.kalium.network.api.authenticated.conversation.ConversationResponse
import com.wire.kalium.network.api.authenticated.conversation.ReceiptMode
import com.wire.kalium.network.api.model.ConversationAccessDTO
import com.wire.kalium.network.api.model.ConversationAccessRoleDTO
import com.wire.kalium.util.ConversationPersistenceApi
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.answering.sequentiallyReturns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any as mokkeryAny
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ConversationPersistenceApi::class)
class StaleEpochVerifierTest {

    @Test
    fun givenConversationIsNotMLS_whenHandlingStaleEpoch_thenShouldNotInsertWarning() = runTest {
        val (arrangement, staleEpochHandler) = arrange {
            withFetchConversationResponse(Either.Right(PROTEUS_CONVERSATION_RESPONSE))
        }

        staleEpochHandler.verifyEpoch(arrangement.transactionContext, CONVERSATION_ID).shouldFail()

        verifySuspend(VerifyMode.not) {
            arrangement.systemMessageInserter.insertLostCommitSystemMessage(mokkeryAny(), mokkeryAny(), mokkeryAny(), mokkeryAny())
        }
    }

    @Test
    fun givenMLSConversation_whenHandlingStaleEpoch_thenShouldFetchConversationAgain() = runTest {
        val (arrangement, staleEpochHandler) = arrange {
            withLocalGroupEpoch(Either.Right(REMOTE_EPOCH))
            withFetchConversationResponse(Either.Right(MLS_CONVERSATION_RESPONSE))
        }

        staleEpochHandler.verifyEpoch(arrangement.transactionContext, CONVERSATION_ID).shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.fetchConversationUseCase.invoke(
                arrangement.transactionContext,
                CONVERSATION_ID,
                ConversationSyncReason.Other
            )
        }
    }

    @Test
    fun givenEpochIsLatest_whenHandlingStaleEpoch_thenShouldNotRejoinTheConversation() = runTest {
        val (arrangement, staleEpochHandler) = arrange {
            withLocalGroupEpoch(Either.Right(REMOTE_EPOCH))
            withFetchConversationResponse(Either.Right(MLS_CONVERSATION_RESPONSE))
        }

        staleEpochHandler.verifyEpoch(arrangement.transactionContext, CONVERSATION_ID).shouldSucceed()

        verifySuspend(VerifyMode.not) {
            arrangement.joinExistingMLSConversationUseCase.invoke(
                arrangement.transactionContext,
                CONVERSATION_ID,
                null,
                true
            )
        }
    }

    @Test
    fun givenStaleEpoch_whenHandlingStaleEpoch_thenShouldRejoinTheConversation() = runTest {
        val (arrangement, staleEpochHandler) = arrange {
            withLocalGroupEpoch(Either.Right(REMOTE_EPOCH - 1UL))
            withFetchConversationResponse(Either.Right(MLS_CONVERSATION_RESPONSE))
            withJoinExistingMLSConversationUseCaseReturning(Either.Right(Unit))
            withInsertLostCommitSystemMessage(Either.Right(Unit))
        }

        staleEpochHandler.verifyEpoch(arrangement.transactionContext, CONVERSATION_ID).shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.joinExistingMLSConversationUseCase.invoke(
                mokkeryAny(),
                CONVERSATION_ID,
                mokkeryAny(),
                mokkeryAny()
            )
        }
    }

    @Test
    fun givenRejoiningFails_whenHandlingStaleEpoch_thenShouldNotInsertLostCommitSystemMessage() = runTest {
        val (arrangement, staleEpochHandler) = arrange {
            withLocalGroupEpoch(Either.Right(REMOTE_EPOCH - 1UL))
            withFetchConversationResponse(Either.Right(MLS_CONVERSATION_RESPONSE))
            withJoinExistingMLSConversationUseCaseReturning(Either.Left(NetworkFailure.NoNetworkConnection(null)))
        }

        staleEpochHandler.verifyEpoch(arrangement.transactionContext, CONVERSATION_ID).shouldFail()

        verifySuspend(VerifyMode.not) {
            arrangement.systemMessageInserter.insertLostCommitSystemMessage(CONVERSATION_ID, mokkeryAny(), mokkeryAny(), mokkeryAny())
        }
    }

    @Test
    fun givenConversationIsRejoined_whenHandlingStaleEpoch_thenShouldInsertLostCommitSystemMessage() = runTest {
        val (arrangement, staleEpochHandler) = arrange {
            withLocalGroupEpoch(Either.Right(REMOTE_EPOCH - 1UL))
            withFetchConversationResponse(Either.Right(MLS_CONVERSATION_RESPONSE))
            withJoinExistingMLSConversationUseCaseReturning(Either.Right(Unit))
            withInsertLostCommitSystemMessage(Either.Right(Unit))
        }

        staleEpochHandler.verifyEpoch(arrangement.transactionContext, CONVERSATION_ID).shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.systemMessageInserter.insertLostCommitSystemMessage(CONVERSATION_ID, mokkeryAny(), mokkeryAny(), mokkeryAny())
        }
    }

    @Test
    fun givenSubconversationIdAndValidEpoch_WhenVerified_ThenShouldSucceed() = runTest {
        val subConversationId = SubconversationId("subconversation-id")
        val (arrangement, staleEpochHandler) = arrange {
            withFetchRemoteSubConversationDetails(CONVERSATION_ID, subConversationId, Either.Right(TestSubConversationDetails))
            withLocalGroupEpoch(Either.Right(TestSubConversationDetails.epoch))
        }

        val result = staleEpochHandler.verifyEpoch(arrangement.transactionContext, CONVERSATION_ID, subConversationId, null)

        result.shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.subconversationRepository.fetchRemoteSubConversationDetails(CONVERSATION_ID, subConversationId)
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.mlsConversationRepository.getLocalGroupEpoch(
                mokkeryAny(),
                TestSubConversationDetails.groupId
            )
        }
    }

    @Test
    fun givenSubconversationIdAndStaleEpoch_WhenVerified_ThenShouldJoinUsingExternalCommit() = runTest {
        val subConversationId = SubconversationId("subconversation-id")
        val (arrangement, staleEpochHandler) = arrange {
            withFetchRemoteSubConversationDetails(CONVERSATION_ID, subConversationId, Either.Right(TestSubConversationDetails))
            withLocalGroupEpoch(Either.Right(TestSubConversationDetails.epoch - 1UL))
            withFetchRemoteSubConversationGroupInfo(CONVERSATION_ID, subConversationId, Either.Right(TestGroupInfo))
            withJoinGroupByExternalCommit(TestSubConversationDetails.groupId, TestGroupInfo, Either.Right(Unit))
        }

        val result = staleEpochHandler.verifyEpoch(arrangement.transactionContext, CONVERSATION_ID, subConversationId, null)

        result.shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.subconversationRepository.fetchRemoteSubConversationDetails(CONVERSATION_ID, subConversationId)
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.mlsConversationRepository.joinGroupByExternalCommit(
                mokkeryAny(),
                TestSubConversationDetails.groupId,
                TestGroupInfo
            )
        }
    }

    @Test
    fun givenSubconversationIdAndFetchDetailsFails_WhenVerified_ThenShouldFail() = runTest {
        val subConversationId = SubconversationId("subconversation-id")
        val (arrangement, staleEpochHandler) = arrange {
            withFetchRemoteSubConversationDetails(
                CONVERSATION_ID,
                subConversationId,
                Either.Left(NetworkFailure.NoNetworkConnection(null))
            )
        }

        val result = staleEpochHandler.verifyEpoch(arrangement.transactionContext, CONVERSATION_ID, subConversationId, null)

        result.shouldFail()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.subconversationRepository.fetchRemoteSubConversationDetails(CONVERSATION_ID, subConversationId)
        }
    }

    @Test
    fun givenSubconversationIdAndExternalCommitFails_WhenVerified_ThenShouldFail() = runTest {
        val subConversationId = SubconversationId("subconversation-id")
        val (arrangement, staleEpochHandler) = arrange {
            withFetchRemoteSubConversationDetails(CONVERSATION_ID, subConversationId, Either.Right(TestSubConversationDetails))
            withLocalGroupEpoch(Either.Right(TestSubConversationDetails.epoch - 1UL))
            withFetchRemoteSubConversationGroupInfo(CONVERSATION_ID, subConversationId, Either.Right(TestGroupInfo))
            withJoinGroupByExternalCommit(
                TestSubConversationDetails.groupId,
                TestGroupInfo,
                Either.Left(CoreFailure.Unknown(null))
            )
        }

        val result = staleEpochHandler.verifyEpoch(arrangement.transactionContext, CONVERSATION_ID, subConversationId, null)

        result.shouldFail()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.subconversationRepository.fetchRemoteSubConversationDetails(CONVERSATION_ID, subConversationId)
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.mlsConversationRepository.joinGroupByExternalCommit(
                mokkeryAny(), TestSubConversationDetails.groupId, TestGroupInfo
            )
        }
    }

    @Test
    fun givenSubconversationId_WhenVerified_ThenShouldNotCallFetchConversation() = runTest {
        val subConversationId = SubconversationId("subconversation-id")
        val (arrangement, staleEpochHandler) = arrange {
            withFetchRemoteSubConversationDetails(CONVERSATION_ID, subConversationId, Either.Right(TestSubConversationDetails))
            withLocalGroupEpoch(Either.Right(TestSubConversationDetails.epoch))
        }

        val result = staleEpochHandler.verifyEpoch(arrangement.transactionContext, CONVERSATION_ID, subConversationId, null)

        result.shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.subconversationRepository.fetchRemoteSubConversationDetails(CONVERSATION_ID, subConversationId)
        }

        verifySuspend(VerifyMode.not) {
            arrangement.fetchConversationUseCase.invoke(mokkeryAny(), mokkeryAny(), mokkeryAny())
        }
    }

    @Test
    fun givenMixedConversationWithStaleEpoch_whenVerifying_thenShouldRejoin() = runTest {
        val (arrangement, staleEpochHandler) = arrange {
            withFetchConversationResponse(Either.Right(MLS_CONVERSATION_RESPONSE))
            withLocalProtocolInfo(MockConversation.MIXED_PROTOCOL_INFO.copy(epoch = REMOTE_EPOCH))
            withLocalGroupEpoch(Either.Right(REMOTE_EPOCH - 1UL))
            withJoinExistingMLSConversationUseCaseReturning(Either.Right(Unit))
            withInsertLostCommitSystemMessage(Either.Right(Unit))
        }

        staleEpochHandler.verifyEpoch(arrangement.transactionContext, CONVERSATION_ID).shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.joinExistingMLSConversationUseCase.invoke(mokkeryAny(), CONVERSATION_ID, mokkeryAny(), mokkeryAny())
        }
    }

    @Test
    fun givenLocalGroupIsMissing_whenVerifying_thenShouldRejoinAndWarnWithTheRejoinedEpoch() = runTest {
        val groupId = MockConversation.MLS_PROTOCOL_INFO.groupId
        val (arrangement, staleEpochHandler) = arrange {
            withFetchConversationResponse(Either.Right(MLS_CONVERSATION_RESPONSE))
            withLocalGroupExisting(false, true)
            withLocalGroupEpoch(Either.Right(REMOTE_EPOCH + 1UL))
            withJoinExistingMLSConversationUseCaseReturning(Either.Right(Unit))
            withInsertLostCommitSystemMessage(Either.Right(Unit))
        }

        staleEpochHandler.verifyEpoch(arrangement.transactionContext, CONVERSATION_ID).shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.joinExistingMLSConversationUseCase.invoke(mokkeryAny(), CONVERSATION_ID, mokkeryAny(), mokkeryAny())
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.systemMessageInserter.insertLostCommitSystemMessage(CONVERSATION_ID, groupId, REMOTE_EPOCH + 1UL, mokkeryAny())
        }
        assertEquals(listOf<MetricEvent>(MetricEvent.MlsRejoinedStaleGroup), arrangement.metricEvents)
    }

    @Test
    fun givenRejoinResetsTheConversation_whenVerifying_thenShouldWarnForTheNewGroup() = runTest {
        val newGroupId = GroupID("reset-group")
        val (arrangement, staleEpochHandler) = arrange {
            withFetchConversationResponse(Either.Right(MLS_CONVERSATION_RESPONSE))
            withLocalGroupEpoch(Either.Right(REMOTE_EPOCH - 1UL))
            withJoinExistingMLSConversationUseCaseReturning(Either.Right(Unit))
            withInsertLostCommitSystemMessage(Either.Right(Unit))
            everySuspend { conversationRepository.getConversationProtocolInfo(mokkeryAny()) } sequentiallyReturns listOf(
                Either.Right(MockConversation.MLS_PROTOCOL_INFO.copy(epoch = REMOTE_EPOCH)),
                Either.Right(MockConversation.MLS_PROTOCOL_INFO.copy(groupId = newGroupId, epoch = 1UL)),
            )
        }

        staleEpochHandler.verifyEpoch(arrangement.transactionContext, CONVERSATION_ID).shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.systemMessageInserter.insertLostCommitSystemMessage(CONVERSATION_ID, newGroupId, mokkeryAny(), mokkeryAny())
        }
        assertEquals(emptyList<MetricEvent>(), arrangement.metricEvents)
    }

    @Test
    fun givenRejoinLeavesNoLocalGroup_whenVerifying_thenShouldNotWarn() = runTest {
        val (arrangement, staleEpochHandler) = arrange {
            withFetchConversationResponse(Either.Right(MLS_CONVERSATION_RESPONSE))
            withLocalGroupExisting(false, false)
            withJoinExistingMLSConversationUseCaseReturning(Either.Right(Unit))
        }

        staleEpochHandler.verifyEpoch(arrangement.transactionContext, CONVERSATION_ID).shouldSucceed()

        verifySuspend(VerifyMode.not) {
            arrangement.systemMessageInserter.insertLostCommitSystemMessage(mokkeryAny(), mokkeryAny(), mokkeryAny(), mokkeryAny())
        }
    }

    @Test
    fun givenSubconversationGroupIsMissing_whenVerifying_thenShouldFailWithoutJoining() = runTest {
        val subConversationId = SubconversationId("subconversation-id")
        val (arrangement, staleEpochHandler) = arrange {
            withFetchRemoteSubConversationDetails(CONVERSATION_ID, subConversationId, Either.Right(TestSubConversationDetails))
            withLocalGroupEpoch(Either.Left(MLSFailure.ConversationNotFound))
        }

        staleEpochHandler.verifyEpoch(arrangement.transactionContext, CONVERSATION_ID, subConversationId, null).shouldFail()

        verifySuspend(VerifyMode.not) {
            arrangement.mlsConversationRepository.joinGroupByExternalCommit(mokkeryAny(), mokkeryAny(), mokkeryAny())
        }
    }

    private class Arrangement(private val block: suspend Arrangement.() -> Unit) :
        CryptoTransactionProviderArrangement by CryptoTransactionProviderArrangementImpl() {
        val systemMessageInserter = mock<SystemMessageInserter>(mode = MockMode.autoUnit)
        val conversationRepository = mock<ConversationRepository>(mode = MockMode.autoUnit)
        val mlsConversationRepository = mock<MLSConversationRepository>(mode = MockMode.autoUnit)
        val subconversationRepository = mock<SubconversationRepository>(mode = MockMode.autoUnit)
        val joinExistingMLSConversationUseCase = mock<JoinExistingMLSConversationUseCase>(mode = MockMode.autoUnit)
        val fetchConversationUseCase = mock<FetchConversationUseCase>(mode = MockMode.autoUnit)
        val metricEvents = mutableListOf<MetricEvent>()

        suspend fun withFetchConversationResponse(result: Either<CoreFailure, ConversationResponse>) {
            everySuspend {
                fetchConversationUseCase.invoke(mokkeryAny(), mokkeryAny(), mokkeryAny())
            } returns when (result) {
                is Either.Left -> Either.Left(result.value)
                is Either.Right -> Either.Right(Unit)
            }

            val localProtocolInfo: Either<StorageFailure, Conversation.ProtocolInfo> = when (result) {
                is Either.Left -> Either.Left(StorageFailure.Generic(IllegalStateException(result.value.toString())))
                is Either.Right -> when (result.value.protocol) {
                    ConvProtocol.MLS -> Either.Right(
                        MockConversation.MLS_PROTOCOL_INFO.copy(epoch = result.value.epoch ?: 0UL)
                    )
                    else -> Either.Right(Conversation.ProtocolInfo.Proteus)
                }
            }

            everySuspend {
                conversationRepository.getConversationProtocolInfo(mokkeryAny())
            } returns localProtocolInfo
        }

        suspend fun withLocalProtocolInfo(protocolInfo: Conversation.ProtocolInfo) {
            everySuspend { conversationRepository.getConversationProtocolInfo(mokkeryAny()) } returns Either.Right(protocolInfo)
        }

        suspend fun withLocalGroupExisting(vararg exists: Boolean) {
            everySuspend {
                mlsConversationRepository.hasEstablishedMLSGroup(mokkeryAny(), mokkeryAny())
            } sequentiallyReturns exists.map { Either.Right(it) }
        }

        suspend fun withLocalGroupEpoch(result: Either<CoreFailure, ULong>) {
            everySuspend { mlsConversationRepository.getLocalGroupEpoch(mokkeryAny(), mokkeryAny()) } returns result
        }

        suspend fun withJoinExistingMLSConversationUseCaseReturning(result: Either<CoreFailure, Unit>) {
            everySuspend { joinExistingMLSConversationUseCase.invoke(mokkeryAny(), mokkeryAny(), mokkeryAny(), mokkeryAny()) } returns result
        }

        suspend fun withInsertLostCommitSystemMessage(result: Either<CoreFailure, Unit>) {
            everySuspend { systemMessageInserter.insertLostCommitSystemMessage(mokkeryAny(), mokkeryAny(), mokkeryAny(), mokkeryAny()) } returns result
        }

        suspend fun withFetchRemoteSubConversationDetails(
            conversationId: ConversationId,
            subConversationId: SubconversationId,
            result: Either<NetworkFailure, SubConversation>
        ) {
            everySuspend {
                subconversationRepository.fetchRemoteSubConversationDetails(conversationId, subConversationId)
            } returns result
        }

        suspend fun withFetchRemoteSubConversationGroupInfo(
            conversationId: ConversationId,
            subConversationId: SubconversationId,
            result: Either<CoreFailure, ByteArray>
        ) {
            everySuspend {
                subconversationRepository.fetchRemoteSubConversationGroupInfo(conversationId, subConversationId)
            } returns result
        }

        suspend fun withJoinGroupByExternalCommit(groupId: GroupID, groupInfo: ByteArray, result: Either<CoreFailure, Unit>) {
            everySuspend {
                mlsConversationRepository.joinGroupByExternalCommit(mokkeryAny(), groupId, groupInfo)
            } returns result
        }

        suspend fun arrange() = run {
            everySuspend { mlsConversationRepository.hasEstablishedMLSGroup(mokkeryAny(), mokkeryAny()) } returns Either.Right(true)
            block()
            this@Arrangement to StaleEpochVerifierImpl(
                systemMessageInserter = systemMessageInserter,
                fetchConversationUseCase = fetchConversationUseCase,
                conversationRepository = conversationRepository,
                subconversationRepository = subconversationRepository,
                mlsConversationRepository = mlsConversationRepository,
                joinExistingMLSConversation = joinExistingMLSConversationUseCase,
                metricObserver = SessionMetricObserver { metricEvents.add(it) },
            )
        }
    }

    private companion object {
        suspend fun arrange(configuration: suspend Arrangement.() -> Unit) = Arrangement(configuration).arrange()

        val CONVERSATION_ID = ConversationId("conversation-value", "conversation-domain")
        const val REMOTE_EPOCH = 10UL

        val MLS_CONVERSATION_RESPONSE = ConversationResponse(
            creator = TestUser.USER_ID.value,
            members = ConversationMembersResponse(
                self = ConversationMemberDTO.Self(TestUser.SELF.id.toApi(), "wire_admin"),
                otherMembers = listOf(ConversationMemberDTO.Other(TestUser.OTHER.id.toApi(), "wire_member"))
            ),
            name = "mls-conversation",
            id = CONVERSATION_ID.toApi(),
            groupId = MockConversation.MLS_PROTOCOL_INFO.groupId.value,
            epoch = REMOTE_EPOCH,
            type = ConversationResponse.Type.GROUP,
            messageTimer = 0,
            teamId = null,
            protocol = ConvProtocol.MLS,
            lastEventTime = "2022-03-30T15:36:00.000Z",
            mlsCipherSuiteTag = null,
            access = setOf(ConversationAccessDTO.INVITE),
            accessRole = setOf(ConversationAccessRoleDTO.TEAM_MEMBER),
            receiptMode = ReceiptMode.DISABLED
        )

        val PROTEUS_CONVERSATION_RESPONSE = MLS_CONVERSATION_RESPONSE.copy(
            groupId = null,
            epoch = null,
            protocol = ConvProtocol.PROTEUS
        )

        val TestSubConversationDetails = SubConversation(
            id = SubconversationId("subconversation-value"),
            parentId = CONVERSATION_ID,
            groupId = GroupID("sub-group-id"),
            epoch = 123UL,
            epochTimestamp = null,
            mlsCipherSuiteTag = null,
            members = emptyList()
        )

        val TestGroupInfo = ByteArray(0)
    }
}
