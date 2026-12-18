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

package com.wire.kalium.logic.data.call

import app.cash.turbine.test
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.right
import com.wire.kalium.cryptography.CryptoQualifiedClientId
import com.wire.kalium.cryptography.MlsCoreCryptoContext
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.call.CallRepositoryTest.Arrangement.Companion.callerId
import com.wire.kalium.logic.data.call.CallRepositoryTest.Arrangement.Companion.participant
import com.wire.kalium.logic.data.call.mapper.CallMapperImpl
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationDetails
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.EpochChangesObserver
import com.wire.kalium.logic.data.conversation.GroupWithEpoch
import com.wire.kalium.logic.data.conversation.JoinSubconversationUseCase
import com.wire.kalium.logic.data.conversation.LeaveSubconversationUseCase
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.conversation.SubconversationRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.FederatedIdMapperImpl
import com.wire.kalium.logic.data.id.GroupID
import com.wire.kalium.logic.data.id.QualifiedClientID
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.data.message.PendingSubconversationProposal
import com.wire.kalium.logic.data.message.PendingSubconversationProposals
import com.wire.kalium.logic.data.message.PendingSubconversationProposalsImpl
import com.wire.kalium.logic.data.mls.CipherSuite
import com.wire.kalium.logic.data.session.SessionRepository
import com.wire.kalium.logic.data.team.TeamRepository
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.data.user.type.UserType
import com.wire.kalium.logic.data.user.type.UserTypeInfo
import com.wire.kalium.logic.framework.TestCall.CALL_QUALITY_DATA
import com.wire.kalium.logic.framework.TestTeam
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.test_util.testKaliumDispatcher
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementImpl
import com.wire.kalium.logic.util.shouldSucceed
import com.wire.kalium.network.api.authenticated.time.ServerTimeDTO
import com.wire.kalium.network.api.base.authenticated.CallApi
import com.wire.kalium.network.api.base.authenticated.SFTApi
import com.wire.kalium.network.api.base.authenticated.ServerTimeApi
import com.wire.kalium.network.exceptions.KaliumException
import com.wire.kalium.network.utils.NetworkResponse
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.TestUserDatabase
import com.wire.kalium.persistence.dao.conversation.PendingSubconversationProposalDAO
import com.wire.kalium.persistence.dao.conversation.PendingSubconversationProposalEntity
import com.wire.kalium.persistence.dao.call.CallDAO
import com.wire.kalium.persistence.dao.call.CallEntity
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import com.wire.kalium.util.KaliumDispatcher
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.answering.sequentiallyReturns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import io.ktor.http.HttpStatusCode
import io.ktor.util.reflect.instanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.yield
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.DurationUnit
import kotlin.time.toDuration

@Suppress("LargeClass")
@OptIn(ExperimentalCoroutinesApi::class)
class CallRepositoryTest {
    private lateinit var testDispatcher: TestDispatcher

    @BeforeTest
    fun setup() {
        testDispatcher = StandardTestDispatcher()
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun breakDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun whenRequestingCallConfig_withNoLimitParam_ThenAResultIsReturned() = runTest {
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenGetCallConfigResponse(NetworkResponse.Success(Arrangement.CALL_CONFIG_API_RESPONSE, mapOf(), 200))
            .arrange()

        val result = callRepository.getCallConfigResponse(limit = null)

        result.shouldSucceed {
            assertEquals(Arrangement.CALL_CONFIG_API_RESPONSE, it)
        }
    }

    @Test
    fun givenEmptyListOfCalls_whenGetAllCallsIsCalled_thenReturnAnEmptyListOfCalls() = runTest {
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher()).arrange()

        val calls = callRepository.callsFlow()

        calls.test {
            assertEquals(0, awaitItem().size)
        }
    }

    @Test
    fun givenAListOfCallProfiles_whenGetAllCallsIsCalled_thenReturnAListOfCalls() = runTest {
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    data = mapOf(
                        Arrangement.conversationId to createOneOnOneCallMetadata()
                    )
                )
            )
            .arrange()

        val calls = callRepository.callsFlow()

        val expectedCall = provideCall(
            id = Arrangement.conversationId,
            status = CallStatus.ESTABLISHED
        )

        calls.test {
            val list = awaitItem()
            assertEquals(1, list.size)
            assertEquals(expectedCall, list[0])
            assertTrue(list[0].instanceOf(Call::class))
        }
    }

    @Test
    fun whenStartingAGroupCall_withNoExistingCall_ThenSaveCallToDatabase() = runTest {
        // given
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenObserveConversationDetailsByIdReturns(
                flowOf(
                    Either.Right(
                        ConversationDetails.Group.Regular(
                            Arrangement.groupConversation,
                            isSelfUserMember = true,
                            selfRole = Conversation.Member.Role.Member
                        )
                    )
                )
            )
            .givenGetKnownUserSucceeds()
            .givenGetTeamSucceeds()
            .givenGetCallStatusByConversationIdReturns(null)
            .givenInsertCallSucceeds()
            .arrange()

        // when
        callRepository.createCall(
            conversationId = Arrangement.conversationId,
            status = CallStatus.STARTED,
            callerId = callerId,
            isMuted = true,
            isCameraOn = false,
            isCbrEnabled = false,
            type = ConversationTypeForCall.Conference
        )

        // then
        verifySuspend {
            arrangement.callDAO.insertCall(any())
        }
    }

    @Test
    fun whenStartingAGroupCall_withExistingClosedCall_ThenSaveCallToDatabase() = runTest {
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(data = mapOf(Arrangement.conversationId to createCallMetadata().copy(isMuted = false)))
            )
            .givenObserveConversationDetailsByIdReturns(
                flowOf(
                    Either.Right(
                        ConversationDetails.Group.Regular(
                            Arrangement.groupConversation,
                            isSelfUserMember = true,
                            selfRole = Conversation.Member.Role.Member
                        )
                    )
                )
            )
            .givenGetKnownUserSucceeds()
            .givenGetTeamSucceeds()
            .givenGetCallStatusByConversationIdReturns(CallEntity.Status.CLOSED)
            .givenInsertCallSucceeds()
            .arrange()

        // when
        callRepository.createCall(
            conversationId = Arrangement.conversationId,
            status = CallStatus.STARTED,
            callerId = callerId,
            isMuted = true,
            isCameraOn = false,
            isCbrEnabled = false,
            type = ConversationTypeForCall.Conference
        )

        // then
        verifySuspend {
            arrangement.callDAO.insertCall(any())
        }

        assertEquals(
            true,
            callRepository.getCallMetadata(Arrangement.conversationId)?.isMuted
        )
    }

    @Test
    fun whenIncomingGroupCall_withNonExistingCall_ThenSaveCallToDatabase() = runTest {
        // given
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenObserveConversationDetailsByIdReturns(
                flowOf(
                    Either.Right(
                        ConversationDetails.Group.Regular(
                            Arrangement.groupConversation,
                            isSelfUserMember = true,
                            selfRole = Conversation.Member.Role.Member
                        )
                    )
                )
            )
            .givenGetKnownUserSucceeds()
            .givenGetTeamSucceeds()
            .givenGetCallStatusByConversationIdReturns(null)
            .givenInsertCallSucceeds()
            .arrange()

        // when
        callRepository.createCall(
            conversationId = Arrangement.conversationId,
            status = CallStatus.INCOMING,
            callerId = callerId,
            isMuted = true,
            isCameraOn = false,
            isCbrEnabled = false,
            type = ConversationTypeForCall.Conference
        )

        // then
        verifySuspend {
            arrangement.callDAO.insertCall(any())
        }

        val created = assertNotNull(callRepository.getCallMetadata(Arrangement.conversationId))
        assertEquals(ConversationTypeForCall.Conference, created.callRoute)
        assertTrue(created.localCallId.isNotBlank())
    }

    @Test
    fun whenIncomingGroupCall_withExistingCallMetadata_ThenDontSaveCallToDatabase() = runTest {
        // given
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(data = mapOf(Arrangement.conversationId to createCallMetadata().copy(isMuted = false)))
            )
            .givenObserveConversationDetailsByIdReturns(
                flowOf(
                    Either.Right(
                        ConversationDetails.Group.Regular(
                            Arrangement.groupConversation,
                            isSelfUserMember = true,
                            selfRole = Conversation.Member.Role.Member
                        )
                    )
                )
            )
            .givenGetKnownUserSucceeds()
            .givenGetTeamSucceeds()
            .givenGetCallStatusByConversationIdReturns(CallEntity.Status.ESTABLISHED)
            .givenInsertCallSucceeds()
            .arrange()

        // when
        callRepository.createCall(
            conversationId = Arrangement.conversationId,
            status = CallStatus.INCOMING,
            callerId = callerId,
            isMuted = true,
            isCameraOn = false,
            isCbrEnabled = false,
            type = ConversationTypeForCall.Conference
        )

        // then
        verifySuspend(VerifyMode.not) {
            arrangement.callDAO.insertCall(any())
        }

        assertEquals(
            CallStatus.ESTABLISHED,
            callRepository.getCallMetadata(Arrangement.conversationId)?.callStatus
        )
    }

    @Test
    fun whenIncomingGroupCall_withStaleActiveCallInDatabase_ThenKeepIncomingCallInMemoryAndInsertFreshCall() = runTest {
        // given
        val callEntity = createCallEntity().copy(
            status = CallEntity.Status.INCOMING
        )

        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenObserveConversationDetailsByIdReturns(
                flowOf(
                    Either.Right(
                        ConversationDetails.Group.Regular(
                            Arrangement.groupConversation,
                            isSelfUserMember = true,
                            selfRole = Conversation.Member.Role.Member
                        )
                    )
                )
            )
            .givenGetKnownUserSucceeds()
            .givenGetTeamSucceeds()
            .givenGetCallStatusByConversationIdReturns(CallEntity.Status.ESTABLISHED)
            .givenInsertCallSucceeds()
            .arrange()

        // when
        callRepository.createCall(
            conversationId = Arrangement.conversationId,
            status = CallStatus.INCOMING,
            callerId = callerId,
            isMuted = true,
            isCameraOn = false,
            isCbrEnabled = false,
            type = ConversationTypeForCall.Conference
        )

        // then
        verifySuspend {
            arrangement.callDAO.updateLastCallStatusByConversationId(
                CallEntity.Status.CLOSED,
                callEntity.conversationId
            )
        }

        verifySuspend {
            arrangement.callDAO.insertCall(any())
        }

        assertEquals(
            CallStatus.INCOMING,
            callRepository.getCallMetadata(Arrangement.conversationId)?.callStatus
        )
    }

    @Test
    fun givenStalePersistedMlsConferenceCall_whenCreatingCall_thenLeaveStaleMlsConference() = runTest {
        // given
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenObserveConversationDetailsByIdReturns(
                flowOf(
                    Either.Right(
                        ConversationDetails.Group.Regular(
                            Arrangement.groupConversation,
                            isSelfUserMember = true,
                            selfRole = Conversation.Member.Role.Member
                        )
                    )
                )
            )
            .givenGetKnownUserSucceeds()
            .givenGetTeamSucceeds()
            .givenGetCallStatusByConversationIdReturns(CallEntity.Status.ESTABLISHED)
            .givenLeaveSubconversationSuccessful()
            .givenInsertCallSucceeds()
            .arrange()

        // when
        callRepository.createCall(
            conversationId = Arrangement.conversationId,
            status = CallStatus.STILL_ONGOING,
            callerId = callerId,
            isMuted = true,
            isCameraOn = false,
            isCbrEnabled = false,
            type = ConversationTypeForCall.ConferenceMls
        )

        // then
        verifySuspend {
            arrangement.leaveSubconversationUseCase.invoke(any(), Arrangement.conversationId, CALL_SUBCONVERSATION_ID)
        }
    }

    @Test
    fun givenStalePersistedNonMlsCall_whenCreatingCall_thenDoNotLeaveStaleMlsConference() = runTest {
        // given
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenObserveConversationDetailsByIdReturns(
                flowOf(
                    Either.Right(
                        ConversationDetails.Group.Regular(
                            Arrangement.groupConversation,
                            isSelfUserMember = true,
                            selfRole = Conversation.Member.Role.Member
                        )
                    )
                )
            )
            .givenGetKnownUserSucceeds()
            .givenGetTeamSucceeds()
            .givenGetCallStatusByConversationIdReturns(CallEntity.Status.ESTABLISHED)
            .givenInsertCallSucceeds()
            .arrange()

        // when
        callRepository.createCall(
            conversationId = Arrangement.conversationId,
            status = CallStatus.STILL_ONGOING,
            callerId = callerId,
            isMuted = true,
            isCameraOn = false,
            isCbrEnabled = false,
            type = ConversationTypeForCall.Conference
        )

        // then
        verifySuspend(VerifyMode.not) {
            arrangement.leaveSubconversationUseCase.invoke(any(), any(), any())
        }
    }

    @Test
    fun givenCurrentSessionCall_whenLeavingStaleMlsConferenceIfNeeded_thenDoNotLeaveMlsConference() = runTest {
        // given
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(data = mapOf(Arrangement.conversationId to createCallMetadata()))
            )
            .arrange()

        // when
        callRepository.leaveStaleMlsConferenceIfNeeded(Arrangement.conversationId)

        // then
        verifySuspend(VerifyMode.not) {
            arrangement.conversationRepository.getConversationProtocolInfo(any())
        }
        verifySuspend(VerifyMode.not) {
            arrangement.leaveSubconversationUseCase.invoke(any(), any(), any())
        }
    }

    @Test
    fun givenNoCurrentSessionMlsConversation_whenLeavingStaleMlsConferenceIfNeeded_thenLeaveMlsConference() = runTest {
        // given
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenGetConversationProtocolInfoReturns(Arrangement.mlsProtocolInfo)
            .givenLeaveSubconversationSuccessful()
            .arrange()

        // when
        callRepository.leaveStaleMlsConferenceIfNeeded(Arrangement.conversationId)

        // then
        verifySuspend {
            arrangement.leaveSubconversationUseCase.invoke(any(), Arrangement.conversationId, CALL_SUBCONVERSATION_ID)
        }
    }

    @Test
    fun givenNoCurrentSessionProteusConversation_whenLeavingStaleMlsConferenceIfNeeded_thenDoNotLeaveMlsConference() = runTest {
        // given
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenGetConversationProtocolInfoReturns(Conversation.ProtocolInfo.Proteus)
            .arrange()

        // when
        callRepository.leaveStaleMlsConferenceIfNeeded(Arrangement.conversationId)

        // then
        verifySuspend(VerifyMode.not) {
            arrangement.leaveSubconversationUseCase.invoke(any(), any(), any())
        }
    }

    @Test
    fun whenStillOngoingGroupCallWithCurrentSessionClosedMetadataAndActivePersistedCall_thenUpdateMemoryOnly() = runTest {
        // given
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    data = mapOf(
                        Arrangement.conversationId to createCallMetadata().copy(callStatus = CallStatus.CLOSED)
                    )
                )
            )
            .givenObserveConversationDetailsByIdReturns(
                flowOf(
                    Either.Right(
                        ConversationDetails.Group.Regular(
                            Arrangement.groupConversation,
                            isSelfUserMember = true,
                            selfRole = Conversation.Member.Role.Member
                        )
                    )
                )
            )
            .givenGetKnownUserSucceeds()
            .givenGetTeamSucceeds()
            .givenGetCallStatusByConversationIdReturns(CallEntity.Status.ESTABLISHED)
            .arrange()

        // when
        callRepository.createCall(
            conversationId = Arrangement.conversationId,
            status = CallStatus.STILL_ONGOING,
            callerId = callerId,
            isMuted = true,
            isCameraOn = false,
            isCbrEnabled = false,
            type = ConversationTypeForCall.Conference
        )

        // then
        verifySuspend(VerifyMode.not) {
            arrangement.callDAO.insertCall(any())
        }

        assertEquals(
            CallStatus.STILL_ONGOING,
            callRepository.getCallMetadata(Arrangement.conversationId)?.callStatus
        )
    }

    @Test
    fun whenStartingAOneOnOneCall_withNoExistingCall_ThenSaveCallToDatabase() = runTest {
        // given
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenObserveConversationDetailsByIdReturns(flowOf(Either.Right(Arrangement.oneOnOneConversationDetails)))
            .givenGetKnownUserSucceeds()
            .givenGetTeamSucceeds()
            .givenGetCallStatusByConversationIdReturns(null)
            .givenInsertCallSucceeds()
            .arrange()

        // when
        callRepository.createCall(
            conversationId = Arrangement.conversationId,
            status = CallStatus.STARTED,
            callerId = callerId,
            isMuted = true,
            isCameraOn = false,
            isCbrEnabled = false,
            type = ConversationTypeForCall.OneOnOne
        )

        // then
        verifySuspend {
            arrangement.callDAO.insertCall(any())
        }
    }

    @Test
    fun whenStartingAOneOnOneCall_withExistingClosedCall_ThenSaveCallToDatabase() = runTest {
        // given
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(data = mapOf(Arrangement.conversationId to createCallMetadata().copy(isMuted = false)))
            )
            .givenObserveConversationDetailsByIdReturns(flowOf(Either.Right(Arrangement.oneOnOneConversationDetails)))
            .givenGetKnownUserSucceeds()
            .givenGetTeamSucceeds()
            .givenGetCallStatusByConversationIdReturns(CallEntity.Status.CLOSED)
            .givenPersistMessageSuccessful()
            .givenInsertCallSucceeds()
            .arrange()

        // when
        callRepository.createCall(
            conversationId = Arrangement.conversationId,
            status = CallStatus.STARTED,
            callerId = callerId,
            isMuted = true,
            isCameraOn = false,
            isCbrEnabled = false,
            type = ConversationTypeForCall.OneOnOne
        )

        // then
        verifySuspend {
            arrangement.callDAO.insertCall(any())
        }

        verifySuspend(VerifyMode.not) {
            arrangement.persistMessage.invoke(any())
        }

        assertEquals(
            true,
            callRepository.getCallMetadata(Arrangement.conversationId)?.isMuted
        )
    }

    @Test
    fun whenIncomingOneOnOneCall_withNonExistingCall_ThenSaveCallToDatabase() = runTest {
        // given
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenObserveConversationDetailsByIdReturns(flowOf(Either.Right(Arrangement.oneOnOneConversationDetails)))
            .givenGetKnownUserSucceeds()
            .givenGetTeamSucceeds()
            .givenGetCallStatusByConversationIdReturns(null)
            .givenPersistMessageSuccessful()
            .givenInsertCallSucceeds()
            .arrange()

        // when
        callRepository.createCall(
            conversationId = Arrangement.conversationId,
            status = CallStatus.INCOMING,
            callerId = callerId,
            isMuted = true,
            isCameraOn = false,
            isCbrEnabled = false,
            type = ConversationTypeForCall.OneOnOne
        )

        verifySuspend(VerifyMode.not) {
            arrangement.persistMessage.invoke(any())
        }

        verifySuspend {
            arrangement.callDAO.insertCall(any())
        }

        assertNotNull(
            callRepository.getCallMetadata(Arrangement.conversationId)
        )
    }

    @Test
    fun whenIncomingOneOnOneCall_withExistingCallMetadata_ThenDontSaveCallToDatabase() = runTest {
        // given
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(data = mapOf(Arrangement.conversationId to createCallMetadata().copy(isMuted = false)))
            )
            .givenObserveConversationDetailsByIdReturns(flowOf(Either.Right(Arrangement.oneOnOneConversationDetails)))
            .givenGetKnownUserSucceeds()
            .givenGetTeamSucceeds()
            .givenGetCallStatusByConversationIdReturns(CallEntity.Status.ESTABLISHED)
            .givenPersistMessageSuccessful()
            .givenInsertCallSucceeds()
            .arrange()

        // when
        callRepository.createCall(
            conversationId = Arrangement.conversationId,
            status = CallStatus.INCOMING,
            callerId = callerId,
            isMuted = true,
            isCameraOn = false,
            isCbrEnabled = false,
            type = ConversationTypeForCall.OneOnOne
        )

        // then
        verifySuspend(VerifyMode.not) {
            arrangement.callDAO.insertCall(any())
        }

        verifySuspend(VerifyMode.not) {
            arrangement.persistMessage.invoke(any())
        }

        assertNotNull(
            callRepository.getCallMetadata(Arrangement.conversationId)
        )
    }

    @Test
    fun whenIncomingOneOnOneCall_withNonExistingCallMetadata_ThenUpdateCallMetadata() = runTest {
        // given
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenObserveConversationDetailsByIdReturns(flowOf(Either.Right(Arrangement.oneOnOneConversationDetails)))
            .givenGetKnownUserSucceeds()
            .givenGetTeamSucceeds()
            .givenGetCallStatusByConversationIdReturns(CallEntity.Status.ESTABLISHED)
            .givenGetCallerIdByConversationIdReturns("callerId@domain")
            .givenInsertCallSucceeds()
            .arrange()

        // when
        callRepository.createCall(
            conversationId = Arrangement.conversationId,
            status = CallStatus.INCOMING,
            callerId = callerId,
            isMuted = true,
            isCameraOn = false,
            isCbrEnabled = false,
            type = ConversationTypeForCall.OneOnOne
        )

        // then
        verifySuspend {
            arrangement.callDAO.updateLastCallStatusByConversationId(CallEntity.Status.CLOSED, Arrangement.conversationId.toDao())
        }

        verifySuspend {
            arrangement.callDAO.insertCall(any())
        }

        assertEquals(
            CallStatus.INCOMING,
            callRepository.getCallMetadata(Arrangement.conversationId)?.callStatus
        )
    }

    @Test
    fun givenDoubledIncomingCall_whenCreatingCall_ThenDoNotAddItTwice() = runTest {
        // given
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenObserveConversationDetailsByIdReturns(flowOf(Either.Right(Arrangement.oneOnOneConversationDetails)))
            .givenGetKnownUserSucceeds()
            .givenGetTeamSucceeds()
            .givenGetCallStatusByConversationIdReturns(
                CallEntity.Status.CLOSED,
                CallEntity.Status.INCOMING // After creating INCOMING call, next time it should return INCOMING status
            )
            .givenGetCallerIdByConversationIdReturns("callerId@domain")
            .givenInsertCallSucceeds()
            .arrange()

        // when
        for (i in 0..1) {
            launch {
                callRepository.createCall(
                    conversationId = Arrangement.conversationId,
                    status = CallStatus.INCOMING,
                    callerId = callerId,
                    isMuted = true,
                    isCameraOn = false,
                    isCbrEnabled = false,
                    type = ConversationTypeForCall.ConferenceMls
                )
            }
        }
        advanceUntilIdle()

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.callDAO.insertCall(any())
        }
    }

    @Test
    fun givenDoubledStillOngoingCall_whenCreatingCall_ThenDoNotAddItTwice() = runTest {
        // given
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenObserveConversationDetailsByIdReturns(flowOf(Either.Right(Arrangement.oneOnOneConversationDetails)))
            .givenGetKnownUserSucceeds()
            .givenGetTeamSucceeds()
            .givenGetCallStatusByConversationIdReturns(
                CallEntity.Status.CLOSED,
                CallEntity.Status.STILL_ONGOING // After creating STILL_ONGOING call, next time it should return STILL_ONGOING status
            )
            .givenGetCallerIdByConversationIdReturns("callerId@domain")
            .givenInsertCallSucceeds()
            .arrange()

        // when
        for (i in 1..2) {
            launch {
                callRepository.createCall(
                    conversationId = Arrangement.conversationId,
                    status = CallStatus.STILL_ONGOING,
                    callerId = callerId,
                    isMuted = true,
                    isCameraOn = false,
                    isCbrEnabled = false,
                    type = ConversationTypeForCall.ConferenceMls
                )
            }
        }
        advanceUntilIdle()

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.callDAO.insertCall(any())
        }
    }

    @Test
    fun givenAConversationIdThatExistsInTheFlow_whenUpdateCallStatus_thenUpdateCallStatusIsCalledCorrectly() = runTest {
        // given
        val callEntity = createCallEntity()
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(data = mapOf(Arrangement.conversationId to createCallMetadata().copy(isMuted = false)))
            )
            .arrange()

        // when
        callRepository.updateCallStatusById(Arrangement.conversationId, CallStatus.ESTABLISHED)

        // then
        verifySuspend {
            arrangement.callDAO.updateLastCallStatusByConversationId(
                CallEntity.Status.ESTABLISHED,
                callEntity.conversationId
            )
        }
    }

    @Test
    fun rollbackOnlyClosesTheMatchingStartedAttemptAfterMediaUpdates() = runTest {
        val id = Arrangement.conversationId
        val started = createCallMetadata().copy(callStatus = CallStatus.STARTED)
        val (arrangement, repository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(CallMetadataProfile(mapOf(id to started)))
            .arrange()

        repository.updateIsMutedById(id, false)
        repository.closeStartedCallIfCurrent(id, "older-attempt")
        assertEquals(started.copy(isMuted = false), repository.getCallMetadata(id))
        verifySuspend(VerifyMode.not) { arrangement.callDAO.updateLastCallStatusByConversationId(any(), any()) }

        repository.closeStartedCallIfCurrent(id, started.localCallId)
        assertEquals(CallStatus.CLOSED, repository.getCallMetadata(id)?.callStatus)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.callDAO.updateLastCallStatusByConversationId(CallEntity.Status.CLOSED, id.toDao())
        }
    }

    @Test
    fun rollbackCannotCloseAnEstablishedOrMissingCall() = runTest {
        val id = Arrangement.conversationId
        val established = createCallMetadata().copy(callStatus = CallStatus.ESTABLISHED)
        val (arrangement, repository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(CallMetadataProfile(mapOf(id to established)))
            .arrange()

        repository.closeStartedCallIfCurrent(id, established.localCallId)
        repository.closeStartedCallIfCurrent(Arrangement.randomConversationId, established.localCallId)

        assertEquals(established, repository.getCallMetadata(id))
        verifySuspend(VerifyMode.not) { arrangement.callDAO.updateLastCallStatusByConversationId(any(), any()) }
    }

    @Test
    fun rollbackRechecksIdentityAfterWaitingForAnIncomingReplacement() = runTest {
        val id = Arrangement.conversationId
        val started = createOneOnOneCallMetadata(CallStatus.STARTED)
        val (arrangement, repository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(CallMetadataProfile(mapOf(id to started)))
            .givenObserveConversationDetailsByIdReturns(flowOf(Either.Right(Arrangement.oneOnOneConversationDetails)))
            .givenGetKnownUserSucceeds()
            .givenGetTeamSucceeds()
            .arrange()

        // Suspend createCall inside the lock while the old STARTED metadata is still visible.
        val resumeCreation = CompletableDeferred<Unit>()
        everySuspend { arrangement.callDAO.getCallStatusByConversationId(any()) } calls {
            resumeCreation.await()
            CallEntity.Status.STARTED
        }
        val incoming = launch {
            repository.createCall(
                conversationId = id,
                status = CallStatus.INCOMING,
                callerId = callerId,
                isMuted = false,
                isCameraOn = false,
                isCbrEnabled = false,
                type = ConversationTypeForCall.OneOnOne
            )
        }
        runCurrent()
        val rollback = launch { repository.closeStartedCallIfCurrent(id, started.localCallId) }
        runCurrent()
        assertTrue(rollback.isActive)
        assertEquals(started, repository.getCallMetadata(id))

        resumeCreation.complete(Unit)
        joinAll(incoming, rollback)

        val replacement = assertNotNull(repository.getCallMetadata(id))
        assertNotEquals(started.localCallId, replacement.localCallId)
        assertEquals(CallStatus.INCOMING, replacement.callStatus)
        verifySuspend(VerifyMode.not) { arrangement.callDAO.updateLastCallStatusByConversationId(any(), any()) }
    }

    @Test
    fun givenClosedCall_whenUpdatingToActiveStatus_thenKeepCallClosed() = runTest {
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    data = mapOf(
                        Arrangement.conversationId to createCallMetadata().copy(callStatus = CallStatus.CLOSED)
                    )
                )
            )
            .arrange()

        callRepository.updateCallStatusById(Arrangement.conversationId, CallStatus.STILL_ONGOING)

        assertEquals(CallStatus.CLOSED, callRepository.getCallMetadata(Arrangement.conversationId)?.callStatus)
        verifySuspend(VerifyMode.not) {
            arrangement.callDAO.updateLastCallStatusByConversationId(any(), any())
        }
    }

    @Test
    fun givenAConversationIdThatDoesNotExistsInTheFlow_whenUpdateCallStatusIsCalled_thenUpdateTheStatus() = runTest {
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher()).arrange()

        callRepository.updateCallStatusById(Arrangement.randomConversationId, CallStatus.INCOMING)

        verifySuspend {
            arrangement.callDAO.updateLastCallStatusByConversationId(any(), any())
        }
    }

    @Test
    fun givenAConversationIdThatDoesNotExistsInTheFlow_whenUpdateIsMutedByIdIsCalled_thenDoNotUpdateTheFlow() = runTest {
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher()).arrange()

        callRepository.updateIsMutedById(Arrangement.randomConversationId, false)

        assertNull(
            callRepository.getCallMetadata(Arrangement.conversationId)
        )
    }

    @Test
    fun givenAConversationIdThatExistsInTheFlow_whenUpdateIsMutedByIdIsCalled_thenUpdateCallStatusInTheFlow() = runTest {
        // given
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    data = mapOf(Arrangement.conversationId to createCallMetadata().copy(isMuted = true))
                )
            )
            .arrange()
        val expectedValue = false

        // when
        callRepository.updateIsMutedById(Arrangement.conversationId, expectedValue)

        // then
        assertEquals(
            expectedValue,
            callRepository.getCallMetadata(Arrangement.conversationId)?.isMuted
        )
    }

    @Test
    fun givenAnEstablishedCall_whenUpdateIsCbrEnabledIsCalled_thenDoUpdateCbrValue() = runTest {
        val call = createCallEntity()
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(data = mapOf(Arrangement.conversationId to createCallMetadata().copy(isCbrEnabled = false)))
            )
            .givenEstablishedCall(call)
            .arrange()
        val expectedValue = true

        callRepository.updateIsCbrEnabled(expectedValue)

        assertEquals(
            expectedValue,
            callRepository.getCallMetadata(Arrangement.conversationId)?.isCbrEnabled
        )
    }

    @Test
    fun givenAConversationIdThatDoesNotExistsInTheFlow_whenUpdateIsCameraOnByIdIsCalled_thenDoNotUpdateTheFlow() = runTest {
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher()).arrange()
        callRepository.updateIsCameraOnById(Arrangement.randomConversationId, false)

        assertNull(
            callRepository.getCallMetadata(Arrangement.conversationId)
        )
    }

    @Test
    fun givenAConversationIdThatExistsInTheFlow_whenUpdateIsCameraOnByIdIsCalled_thenUpdateCallStatusInTheFlow() = runTest {
        // given
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(data = mapOf(Arrangement.conversationId to createCallMetadata().copy(isCameraOn = true)))
            )
            .arrange()
        val expectedValue = false

        // when
        callRepository.updateIsCameraOnById(Arrangement.conversationId, expectedValue)

        // then
        assertEquals(
            expectedValue,
            callRepository.getCallMetadata(Arrangement.conversationId)?.isCameraOn
        )
    }

    @Test
    fun givenAConversationIdThatDoesNotExistsInTheFlow_whenUpdateCallParticipantsIsCalled_thenDoNotUpdateTheFlow() = runTest {
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher()).arrange()
        callRepository.updateCallParticipants(
            Arrangement.randomConversationId,
            emptyList()
        )

        assertNull(
            callRepository.getCallMetadata(Arrangement.conversationId)
        )
    }

    @Test
    fun givenAConversationIdThatExistsInTheFlow_whenUpdateCallParticipantsIsCalled_thenUpdateCallStatusInTheFlow() = runTest {
        // given
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    data = mapOf(
                        Arrangement.conversationId to createCallMetadata().copy(
                            participants = emptyList(),
                            maxParticipants = 0
                        )
                    )
                )
            )
            .givenGetKnownUserMinimizedSucceeds()
            .arrange()
        val participantsList = listOf(
            ParticipantMinimized(
                id = QualifiedID("participantId", ""),
                userId = QualifiedID("participantId", "participantDomain"),
                clientId = "abcd",
                isMuted = true,
                isCameraOn = false,
                isSharingScreen = false,
                hasEstablishedAudio = true
            )
        )

        // when
        callRepository.updateCallParticipants(
            Arrangement.conversationId,
            participantsList
        )

        // then
        val metadata = callRepository.getCallMetadata(Arrangement.conversationId)
        assertEquals(
            participantsList,
            metadata?.participants
        )
    }

    @Test
    fun givenCallWithSomeParticipants_whenUpdateCallParticipantsIsCalledWithNewParticipants_thenOnlyNewUsersFetchedFromDB() =
        runTest {
            // given
            val participant = ParticipantMinimized(
                id = QualifiedID("participantId", ""),
                userId = QualifiedID("participantId", "participantDomain"),
                clientId = "abcd",
                isMuted = true,
                isCameraOn = false,
                isSharingScreen = false,
                hasEstablishedAudio = true
            )
            val newParticipant = participant.copy(userId = QualifiedID("anotherParticipantId", "participantDomain"))
            val participantsList = listOf(participant)
            val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
                .withInitialCallMetadataProfile(
                    CallMetadataProfile(
                        data = mapOf(
                            Arrangement.conversationId to createCallMetadata().copy(
                                participants = participantsList,
                                maxParticipants = 0
                            )
                        )
                    )
                )
                .givenGetKnownUserMinimizedSucceeds()
                .arrange()

            // when
            callRepository.updateCallParticipants(
                Arrangement.conversationId,
                participantsList.plus(newParticipant)
            )

            // then
            verifySuspend {
                arrangement.userRepository.getUsersMinimizedByQualifiedIDs(listOf(newParticipant.userId))
            }
        }

    @Test
    fun givenCallWithSomeParticipants_whenUpdateCallParticipantsIsCalledWithSameParticipants_thenNoFetchingUsersFromDB() =
        runTest {
            // given
            val participant = ParticipantMinimized(
                id = QualifiedID("participantId", ""),
                userId = QualifiedID("participantId", "participantDomain"),
                clientId = "abcd",
                isMuted = true,
                isCameraOn = false,
                isSharingScreen = false,
                hasEstablishedAudio = true
            )
            val otherParticipant = participant.copy(id = QualifiedID("anotherParticipantId", "participantDomain"))
            val participantsList = listOf(participant, otherParticipant)
            val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
                .withInitialCallMetadataProfile(
                    CallMetadataProfile(
                        data = mapOf(
                            Arrangement.conversationId to createCallMetadata().copy(
                                participants = participantsList,
                                maxParticipants = 0
                            )
                        )
                    )
                )
                .givenGetKnownUserMinimizedSucceeds()
                .arrange()

            // when
            callRepository.updateCallParticipants(
                Arrangement.conversationId,
                participantsList
            )

            // then
            verifySuspend(VerifyMode.not) {
                arrangement.userRepository.getUsersMinimizedByQualifiedIDs(listOf(otherParticipant.id))
            }
        }

    @Test
    fun givenStoppedParticipant_whenPauseChanges_thenRepositoryPublishesUpdatedParticipant() = runTest {
        val initial = createOneOnOneCallMetadata(CallStatus.ESTABLISHED).copy(participants = listOf(participant))
        val (_, repository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(CallMetadataProfile(mapOf(Arrangement.conversationId to initial)))
            .arrange()

        listOf(true, false, true, false).forEach { paused ->
            val roster = initial.participants.map { it.copy(isVideoPaused = paused) }
            repository.updateCallParticipants(Arrangement.conversationId, roster)
            val full = repository.getCallMetadata(Arrangement.conversationId)?.getFullParticipants()
            assertEquals(roster.map { it.isVideoPaused }, full?.map { it.isVideoPaused })
            assertEquals(roster.map { it.id to it.clientId }, full?.map { it.id to it.clientId })
        }
    }

    @Test
    fun givenAConversationIdThatDoesNotExistsInTheFlow_whenUpdateParticipantsActiveSpeakerIsCalled_thenDoNotUpdateTheFlow() = runTest {
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher()).arrange()
        callRepository.updateParticipantsActiveSpeaker(
            Arrangement.randomConversationId,
            emptyMap()
        )

        assertNull(
            callRepository.getCallMetadata(Arrangement.conversationId)
        )
    }


    @Test
    fun givenAnIncomingCall_whenRequestingIncomingCalls_thenReturnTheIncomingCall() = runTest {
        // given
        val expectedCall = provideCall(
            id = Arrangement.conversationId,
            status = CallStatus.INCOMING
        )
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    data = mapOf(
                        Arrangement.conversationId to createOneOnOneCallMetadata(CallStatus.INCOMING)
                    )
                )
            )
            .arrange()

        // when
        val incomingCalls = callRepository.incomingCallsFlow()

        // then
        incomingCalls.test {
            val list = awaitItem()
            assertEquals(1, list.size)
            assertEquals(
                expectedCall,
                list[0]
            )
        }
    }

    @Test
    fun givenAnOngoingCall_whenRequestingOngoingCalls_thenReturnTheOngoingCall() = runTest {
        // given
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    data = mapOf(
                        Arrangement.conversationId to createOneOnOneCallMetadata(CallStatus.STILL_ONGOING)
                    )
                )
            )
            .arrange()

        val expectedCall = provideCall(
            id = Arrangement.conversationId,
            status = CallStatus.STILL_ONGOING
        )

        // when
        val ongoingCalls = callRepository.ongoingCallsFlow()

        // then
        ongoingCalls.test {
            val list = awaitItem()
            assertEquals(1, list.size)
            assertEquals(
                expectedCall,
                list[0]
            )
        }
    }

    @Test
    fun givenIncomingAndOngoingCalls_whenRequestingJoinableCalls_thenReturnBothCalls() = runTest {
        // given
        val incomingConversationId = Arrangement.conversationId
        val ongoingConversationId = Arrangement.randomConversationId
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    data = mapOf(
                        incomingConversationId to createOneOnOneCallMetadata(CallStatus.INCOMING),
                        ongoingConversationId to createOneOnOneCallMetadata(CallStatus.STILL_ONGOING),
                        ConversationId("established", "domain") to createOneOnOneCallMetadata(CallStatus.ESTABLISHED)
                    )
                )
            )
            .arrange()

        // when
        val joinableCalls = callRepository.joinableCallsFlow()

        // then
        joinableCalls.test {
            val list = awaitItem()
            assertEquals(2, list.size)
            assertEquals(
                setOf(incomingConversationId, ongoingConversationId),
                list.map { it.conversationId }.toSet()
            )
            assertEquals(
                setOf(CallStatus.INCOMING, CallStatus.STILL_ONGOING),
                list.map { it.status }.toSet()
            )
        }
    }

    @Test
    fun givenIncomingAndOngoingCalls_whenRequestingJoinableCallsByConversationId_thenReturnBothCallsById() = runTest {
        // given
        val incomingConversationId = Arrangement.conversationId
        val ongoingConversationId = Arrangement.randomConversationId
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    data = mapOf(
                        incomingConversationId to createOneOnOneCallMetadata(CallStatus.INCOMING),
                        ongoingConversationId to createOneOnOneCallMetadata(CallStatus.STILL_ONGOING),
                        ConversationId("established", "domain") to createOneOnOneCallMetadata(CallStatus.ESTABLISHED)
                    )
                )
            )
            .arrange()

        // when
        val joinableCalls = callRepository.joinableCallsByConversationIdFlow()

        // then
        joinableCalls.test {
            val callsByConversationId = awaitItem()
            assertEquals(setOf(incomingConversationId, ongoingConversationId), callsByConversationId.keys)
            assertEquals(CallStatus.INCOMING, callsByConversationId[incomingConversationId]?.status)
            assertEquals(CallStatus.STILL_ONGOING, callsByConversationId[ongoingConversationId]?.status)
        }
    }

    @Test
    fun givenAnEstablishedCall_whenRequestingEstablishedCalls_thenReturnTheEstablishedCall() = runTest {
        // given
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    data = mapOf(
                        Arrangement.conversationId to createOneOnOneCallMetadata(CallStatus.ESTABLISHED)
                    )
                )
            )
            .arrange()

        val expectedCall = provideCall(
            id = Arrangement.conversationId,
            status = CallStatus.ESTABLISHED
        )

        // when
        val establishedCalls = callRepository.establishedCallsFlow()

        // then
        establishedCalls.test {
            val list = awaitItem()
            assertEquals(1, list.size)
            assertEquals(
                expectedCall,
                list[0]
            )
        }
    }

    @Suppress("LongMethod")
    @Test
    fun givenSomeCalls_whenRequestingCalls_thenReturnTheCalls() = runTest {
        // given
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    data = mapOf(
                        Arrangement.conversationId to createOneOnOneCallMetadata(CallStatus.MISSED),
                        Arrangement.randomConversationId to createOneOnOneCallMetadata(
                            status = CallStatus.CLOSED,
                            conversationName = "CLOSED CALL"
                        )
                    )
                )
            )
            .arrange()

        val expectedMissedCall = provideCall(
            id = Arrangement.conversationId,
            status = CallStatus.MISSED
        )

        val expectedClosedCall = provideCall(
            id = Arrangement.randomConversationId,
            status = CallStatus.CLOSED
        ).copy(
            conversationName = "CLOSED CALL"
        )

        // when
        val establishedCalls = callRepository.callsFlow()

        // then
        establishedCalls.test {
            val list = awaitItem()
            assertEquals(2, list.size)
            assertEquals(
                expectedMissedCall,
                list[0]
            )
            assertEquals(
                expectedClosedCall,
                list[1]
            )
        }
    }

    @Test
    fun givenAnEstablishedCall_whenRequestingEstablishedCallConversationId_thenReturnTheEstablishedCallConversationId() = runTest {
        // given
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    data = mapOf(
                        Arrangement.conversationId to createOneOnOneCallMetadata(CallStatus.ESTABLISHED)
                    )
                )
            )
            .arrange()

        // when
        val establishedCallConversationId = callRepository.establishedCallConversationId()

        // then
        assertEquals(
            Arrangement.conversationId,
            establishedCallConversationId
        )
    }

    @Test
    fun givenAMissedCall_whenPersistMissedCallInvoked_thenStoreTheMissedCallInDatabase() = runTest {
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenGetCallerIdByConversationIdReturns(Arrangement.callerIdString)
            .givenPersistMessageSuccessful()
            .arrange()

        callRepository.persistMissedCall(Arrangement.conversationId)

        verifySuspend {
            arrangement.callDAO.getCallerIdByConversationId(Arrangement.conversationId.toDao())
        }

        verifySuspend {
            arrangement.persistMessage.invoke(any())
        }
    }

    @Test
    fun givenAMissedCallAndNoCallerId_whenPersistMissedCallInvoked_thenDontStoreMissedCallInDatabase() = runTest {

        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenGetCallerIdByConversationIdReturns(null)
            .givenPersistMessageSuccessful()
            .arrange()

        callRepository.persistMissedCall(Arrangement.conversationId)

        verifySuspend {
            arrangement.callDAO.getCallerIdByConversationId(Arrangement.conversationId.toDao())
        }

        verifySuspend(VerifyMode.not) {
            arrangement.persistMessage.invoke(any())
        }
    }

    @Test
    fun givenMlsConferenceCall_whenJoinMlsConference_thenJoinSubconversation() = runTest {
        var hasJoined = false
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenGetConversationProtocolInfoReturns(Arrangement.mlsProtocolInfo)
            .givenJoinSubconversationSuccessful()
            .givenObserveEpochChangesReturns(emptyFlow())
            .givenGetSubconversationInfoReturns(Arrangement.subconversationGroupId)
            .givenGetMlsEpochReturns(1UL)
            .givenMlsMembersReturns(emptyList())
            .givenDeriveSecretSuccessful()
            .arrange()

        callRepository.joinMlsConference(Arrangement.conversationId, {
            hasJoined = true
        }) { _, _ -> }

        verifySuspend {
            arrangement.joinSubconversationUseCase.invoke(Arrangement.conversationId, CALL_SUBCONVERSATION_ID)
        }
        assertTrue { hasJoined }
    }

    @Test
    fun givenJoinSubconversationSuccessful_whenJoinMlsConference_thenStartObservingEpoch() = runTest(testDispatcher) {
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenGetConversationProtocolInfoReturns(Arrangement.mlsProtocolInfo)
            .givenJoinSubconversationSuccessful()
            .givenObserveEpochChangesReturns(emptyFlow())
            .givenGetSubconversationInfoReturns(Arrangement.subconversationGroupId)
            .givenGetMlsEpochReturns(1UL)
            .givenMlsMembersReturns(emptyList())
            .givenDeriveSecretSuccessful()
            .arrange()

        var onEpochChangeCallCount = 0
        callRepository.joinMlsConference(Arrangement.conversationId, {}) { _, _ ->
            onEpochChangeCallCount += 1
        }
        yield()
        advanceUntilIdle()

        verify {
            arrangement.epochChangesObserver.observe()
        }

        assertEquals(1, onEpochChangeCallCount)
    }

    @Test
    fun givenEpochChange_whenJoinMlsConference_thenInvokeOnEpochChange() = runTest(testDispatcher) {

        val epochFlow = MutableSharedFlow<GroupWithEpoch>()

        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenGetConversationProtocolInfoReturns(Arrangement.mlsProtocolInfo)
            .givenJoinSubconversationSuccessful()
            .givenObserveEpochChangesReturns(epochFlow)
            .givenGetSubconversationInfoReturns(Arrangement.subconversationGroupId)
            .givenGetMlsEpochReturns(1UL)
            .givenMlsMembersReturns(emptyList())
            .givenDeriveSecretSuccessful()
            .arrange()

        var onEpochChangeCallCount = 0
        callRepository.joinMlsConference(Arrangement.conversationId, {}) { _, _ ->
            onEpochChangeCallCount += 1
        }
        yield()
        advanceUntilIdle()

        epochFlow.emit(Arrangement.groupWithEpoch)
        yield()
        advanceUntilIdle()

        epochFlow.emit(Arrangement.subconversationGroupWithEpoch)
        yield()
        advanceUntilIdle()

        assertEquals(3, onEpochChangeCallCount)
    }

    @Test
    fun givenMlsConferenceCall_whenLeaveMlsConference_thenEpochObservingStops() = runTest(testDispatcher) {
        val epochFlow = MutableSharedFlow<GroupWithEpoch>()

        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenGetConversationProtocolInfoReturns(Arrangement.mlsProtocolInfo)
            .givenJoinSubconversationSuccessful()
            .givenObserveEpochChangesReturns(epochFlow)
            .givenGetSubconversationInfoReturns(Arrangement.subconversationGroupId)
            .givenGetMlsEpochReturns(1UL)
            .givenMlsMembersReturns(emptyList())
            .givenDeriveSecretSuccessful()
            .givenLeaveSubconversationSuccessful()
            .arrange()

        var onEpochChangeCallCount = 0
        callRepository.joinMlsConference(Arrangement.conversationId, {}) { _, _ ->
            onEpochChangeCallCount += 1
        }
        yield()
        advanceUntilIdle()

        callRepository.leaveMlsConference(Arrangement.conversationId)
        yield()
        advanceUntilIdle()

        epochFlow.emit(Arrangement.subconversationGroupWithEpoch)
        yield()
        advanceUntilIdle()

        assertEquals(1, onEpochChangeCallCount)
    }

    @Test
    fun givenMlsConferenceCall_whenLeaveMlsConference_thenLeaveSubconversation() = runTest(testDispatcher) {
        val epochFlow = MutableSharedFlow<GroupWithEpoch>()

        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenGetConversationProtocolInfoReturns(Arrangement.mlsProtocolInfo)
            .givenJoinSubconversationSuccessful()
            .givenObserveEpochChangesReturns(epochFlow)
            .givenGetSubconversationInfoReturns(Arrangement.subconversationGroupId)
            .givenGetMlsEpochReturns(1UL)
            .givenMlsMembersReturns(emptyList())
            .givenDeriveSecretSuccessful()
            .givenLeaveSubconversationSuccessful()
            .arrange()

        callRepository.joinMlsConference(Arrangement.conversationId, {}) { _, _ -> }
        yield()
        advanceUntilIdle()

        callRepository.leaveMlsConference(Arrangement.conversationId)
        yield()
        advanceUntilIdle()

        verifySuspend {
            arrangement.leaveSubconversationUseCase.invoke(any(), Arrangement.conversationId, CALL_SUBCONVERSATION_ID)
        }
    }

    @Test
    fun givenSuccessfulMlsLeave_whenTransactionCommits_thenAcknowledgeSnapshottedProposal() = runTest(testDispatcher) {
        val db = TestUserDatabase(QualifiedID("call-leave-success", "test").toDao(), testDispatcher)
        try {
            val queue = PendingSubconversationProposalsImpl(db.builder.pendingSubconversationProposalDAO)
            queue.schedule(Arrangement.subconversationGroupId, Instant.DISTANT_PAST)
            val pendingProposal = queue.current(Arrangement.subconversationGroupId)!!
            val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher(), queue)
                .givenLeaveSubconversationSuccessful(pendingProposal)
                .arrange()

            callRepository.leaveMlsConference(Arrangement.conversationId)

            assertNull(queue.current(Arrangement.subconversationGroupId))
        } finally { db.builder.close(); db.delete() }
    }

    @Test
    fun givenPostcommitAcknowledgementFails_whenLeavingConference_thenReturnAndRetainDurableIntent() = runTest(testDispatcher) {
        val db = TestUserDatabase(QualifiedID("call-leave-ack-failure", "test").toDao(), testDispatcher)
        try {
            val proposals = db.builder.pendingSubconversationProposalDAO
            val queue = PendingSubconversationProposalsImpl(proposals)
            queue.schedule(Arrangement.subconversationGroupId, Instant.DISTANT_PAST)
            val marked = queue.markForRetirement(queue.current(Arrangement.subconversationGroupId)!!)!!
            val failingQueue = PendingSubconversationProposalsImpl(object : PendingSubconversationProposalDAO by proposals {
                override suspend fun acknowledge(record: PendingSubconversationProposalEntity) { error("ACK storage unavailable") }
            })
            val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher(), failingQueue)
                .givenLeaveSubconversationSuccessful(marked)
                .arrange()

            callRepository.leaveMlsConference(Arrangement.conversationId)

            assertEquals(marked, queue.current(Arrangement.subconversationGroupId))
        } finally { db.builder.close(); db.delete() }
    }

    @Test
    fun givenPostcommitAcknowledgementIsCancelled_whenLeavingConference_thenPropagateCancellation() = runTest(testDispatcher) {
        val db = TestUserDatabase(QualifiedID("call-leave-ack-cancelled", "test").toDao(), testDispatcher)
        try {
            val proposals = db.builder.pendingSubconversationProposalDAO
            val queue = PendingSubconversationProposalsImpl(proposals)
            queue.schedule(Arrangement.subconversationGroupId, Instant.DISTANT_PAST)
            val marked = queue.markForRetirement(queue.current(Arrangement.subconversationGroupId)!!)!!
            val cancelledQueue = PendingSubconversationProposalsImpl(object : PendingSubconversationProposalDAO by proposals {
                override suspend fun acknowledge(record: PendingSubconversationProposalEntity) { throw CancellationException("Owner cancelled") }
            })
            val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher(), cancelledQueue)
                .givenLeaveSubconversationSuccessful(marked)
                .arrange()

            assertFailsWith<CancellationException> { callRepository.leaveMlsConference(Arrangement.conversationId) }

            assertEquals(marked, queue.current(Arrangement.subconversationGroupId))
        } finally { db.builder.close(); db.delete() }
    }

    @Test
    fun givenMlsLeaveFails_whenLeavingConference_thenRetainPendingProposal() = runTest(testDispatcher) {
        val db = TestUserDatabase(QualifiedID("call-leave-failure", "test").toDao(), testDispatcher)
        try {
            val queue = PendingSubconversationProposalsImpl(db.builder.pendingSubconversationProposalDAO)
            queue.schedule(Arrangement.subconversationGroupId, Instant.DISTANT_PAST)
            val pendingProposal = queue.current(Arrangement.subconversationGroupId)!!
            val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher(), queue)
                .givenLeaveSubconversationFails(CoreFailure.Unknown(null))
                .arrange()

            callRepository.leaveMlsConference(Arrangement.conversationId)

            assertEquals(pendingProposal, queue.current(Arrangement.subconversationGroupId))
        } finally { db.builder.close(); db.delete() }
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun givenOuterTransactionFailsAfterMlsLeave_whenLeavingConference_thenRetainPendingProposal() = runTest(testDispatcher) {
        val db = TestUserDatabase(QualifiedID("call-leave-outer-failure", "test").toDao(), testDispatcher)
        try {
            val queue = PendingSubconversationProposalsImpl(db.builder.pendingSubconversationProposalDAO)
            queue.schedule(Arrangement.subconversationGroupId, Instant.DISTANT_PAST)
            val pendingProposal = queue.current(Arrangement.subconversationGroupId)!!
            val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher(), queue)
                .givenLeaveSubconversationSuccessful(pendingProposal)
                .arrange()
            everySuspend {
                arrangement.cryptoTransactionProvider.mlsTransaction<PendingSubconversationProposal?>(any(), any())
            } calls {
                val block = it.args[1] as suspend (MlsCoreCryptoContext) -> Either<CoreFailure, PendingSubconversationProposal?>
                block(arrangement.mlsContext)
                assertTrue(queue.isCurrent(pendingProposal))
                Either.Left(CoreFailure.Unknown(null))
            }

            callRepository.leaveMlsConference(Arrangement.conversationId)

            assertEquals(pendingProposal, queue.current(Arrangement.subconversationGroupId))
        } finally { db.builder.close(); db.delete() }
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun givenProposalIsRescheduledBeforeLeaveCommits_whenLeavingConference_thenRetainNewToken() = runTest(testDispatcher) {
        val db = TestUserDatabase(QualifiedID("call-leave-new-token", "test").toDao(), testDispatcher)
        try {
            val queue = PendingSubconversationProposalsImpl(db.builder.pendingSubconversationProposalDAO)
            queue.schedule(Arrangement.subconversationGroupId, Instant.DISTANT_PAST)
            val pendingProposal = queue.current(Arrangement.subconversationGroupId)!!
            val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher(), queue)
                .givenLeaveSubconversationSuccessful(pendingProposal)
                .arrange()
            everySuspend {
                arrangement.cryptoTransactionProvider.mlsTransaction<PendingSubconversationProposal?>(any(), any())
            } calls {
                val block = it.args[1] as suspend (MlsCoreCryptoContext) -> Either<CoreFailure, PendingSubconversationProposal?>
                val result = block(arrangement.mlsContext)
                assertTrue(queue.isCurrent(pendingProposal))
                queue.schedule(Arrangement.subconversationGroupId, Instant.DISTANT_PAST)
                result
            }

            callRepository.leaveMlsConference(Arrangement.conversationId)

            val current = queue.current(Arrangement.subconversationGroupId)
            assertNotNull(current)
            assertTrue(current.token != pendingProposal.token)
        } finally { db.builder.close(); db.delete() }
    }

    @Test
    fun givenMlsConferenceCall_whenAdvanceEpoch_thenKeyMaterialIsUpdatedInSubconversation() = runTest(testDispatcher) {
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .givenGetSubconversationInfoReturns(Arrangement.subconversationGroupId)
            .givenUpdateKeyMaterialSucceeds()
            .arrange()

        callRepository.advanceEpoch(Arrangement.conversationId)

        verifySuspend {
            arrangement.mlsConversationRepository.updateKeyingMaterial(any(), Arrangement.subconversationGroupId)
        }
    }

    @Test
    fun givenMlsConferenceCall_whenParticipantStaysUnconnected_thenParticipantGetRemovedFromSubconversation() = runTest(testDispatcher) {
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    data = mapOf(
                        Arrangement.conversationId to createCallMetadata().copy(
                            protocol = Arrangement.mlsProtocolInfo,
                            maxParticipants = 0
                        )
                    )
                )
            )
            .givenGetKnownUserMinimizedSucceeds()
            .givenGetSubconversationInfoReturns(Arrangement.subconversationGroupId)
            .givenRemoveClientsFromMLSGroupSucceeds()
            .arrange()

        callRepository.updateCallParticipants(
            Arrangement.conversationId,
            listOf(
                participant.copy(
                    hasEstablishedAudio = false
                )
            )
        )
        advanceTimeBy(CallDataSource.STALE_PARTICIPANT_TIMEOUT.toLong(DurationUnit.MILLISECONDS))
        yield()

        verifySuspend {
            arrangement.mlsConversationRepository.removeClientsFromMLSGroup(
                mlsContext = any(),
                groupID = Arrangement.subconversationGroupId,
                clientIdList = listOf(Arrangement.qualifiedClientID)
            )
        }
    }

    @Test
    fun givenMlsConferenceCall_whenParticipantReconnects_thenParticipantIsNotRemovedFromSubconversation() = runTest(testDispatcher) {
        val (arrangement, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    data = mapOf(
                        Arrangement.conversationId to createCallMetadata().copy(
                            protocol = Arrangement.mlsProtocolInfo,
                            maxParticipants = 0
                        )
                    )
                )
            )
            .givenGetSubconversationInfoReturns(Arrangement.subconversationGroupId)
            .givenRemoveClientsFromMLSGroupSucceeds()
            .givenGetKnownUserMinimizedSucceeds()
            .arrange()

        callRepository.updateCallParticipants(
            Arrangement.conversationId,
            listOf(
                Arrangement.participant.copy(
                    hasEstablishedAudio = false
                )
            )
        )
        advanceTimeBy(
            CallDataSource.STALE_PARTICIPANT_TIMEOUT.minus(1.toDuration(DurationUnit.SECONDS)).toLong(
                DurationUnit.MILLISECONDS
            )
        )
        yield()

        callRepository.updateCallParticipants(
            Arrangement.conversationId,
            listOf(
                Arrangement.participant.copy(
                    hasEstablishedAudio = true
                )
            )
        )
        advanceTimeBy(CallDataSource.STALE_PARTICIPANT_TIMEOUT.toLong(DurationUnit.MILLISECONDS))
        yield()

        verifySuspend(VerifyMode.not) {
            arrangement.mlsConversationRepository.removeClientsFromMLSGroup(
                mlsContext = any(),
                groupID = Arrangement.subconversationGroupId,
                clientIdList = listOf(Arrangement.qualifiedClientID)
            )
        }
    }

    @Test
    fun givenStaleOpenCallsCleanupIsObserved_whenCleanupIsMarkedDone_thenInitialAndDoneStatesAreEmitted() = runTest {
        // given
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher()).arrange()

        callRepository.observeStaleOpenCallsCleanupFinished().test {
            assertEquals(false, awaitItem())

            // when
            callRepository.setStaleOpenCallsCleanupFinished()

            // then
            assertEquals(true, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenAConversationIdThatExistsInTheFlow_whenUpdateParticipantsActiveSpeakerIsCalled_thenUpdateTheFlow() = runTest {
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    data = mapOf(
                        Arrangement.conversationId to createCallMetadata().copy(
                            participants = emptyList(),
                            maxParticipants = 0
                        )
                    )
                )
            )
            .arrange()
        val activeSpeakers = mapOf(QualifiedID("participantId", "participantDomain") to listOf("abcd"))

        callRepository.updateParticipantsActiveSpeaker(
            Arrangement.conversationId,
            activeSpeakers
        )

        assertEquals(activeSpeakers, callRepository.getCallMetadata(Arrangement.conversationId)?.activeSpeakers)
    }

    @Test
    fun givenCallWithActiveSpeakers_whenGetFullParticipants_thenOnlySpeakingUsers() = runTest {
        val mutedParticipant = ParticipantMinimized(
            id = QualifiedID("participantId", ""),
            userId = QualifiedID("participantId", "participantDomain"),
            clientId = "abcd0",
            isMuted = true,
            isCameraOn = false,
            isSharingScreen = false,
            hasEstablishedAudio = true
        )
        val unMutedParticipant = mutedParticipant.copy(
            id = QualifiedID("anotherParticipantId", ""),
            userId = QualifiedID("anotherParticipantId", "participantDomain"),
            clientId = "abcd1",
            isMuted = false
        )
        val activeSpeakers = mapOf(
            mutedParticipant.userId to listOf(mutedParticipant.clientId),
            unMutedParticipant.userId to listOf(unMutedParticipant.clientId),
        )
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    data = mapOf(
                        Arrangement.conversationId to createCallMetadata().copy(
                            participants = listOf(mutedParticipant, unMutedParticipant),
                            maxParticipants = 0
                        )
                    )
                )
            )
            .arrange()

        // when
        callRepository.updateParticipantsActiveSpeaker(Arrangement.conversationId, activeSpeakers)

        // then
        val fullParticipants = callRepository.getCallMetadata(Arrangement.conversationId)?.getFullParticipants()

        assertEquals(
            false,
            fullParticipants?.first { it.id == mutedParticipant.id && it.clientId == mutedParticipant.clientId }?.isSpeaking
        )
        assertEquals(
            true,
            fullParticipants?.first { it.id == unMutedParticipant.id && it.clientId == unMutedParticipant.clientId }?.isSpeaking
        )
    }

    @Test
    fun givenCallWithParticipantsNotSharingScreen_whenOneStartsToShare_thenSharingMetadataHasProperValues() = runTest {
        // given
        val otherParticipant = participant.copy(id = QualifiedID("anotherParticipantId", "participantDomain"))
        val participantsList = listOf(participant, otherParticipant)
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(data = mapOf(Arrangement.conversationId to createCallMetadata().copy(participants = participantsList)))
            )
            .givenGetKnownUserMinimizedSucceeds()
            .arrange()

        // when
        callRepository.updateCallParticipants(
            Arrangement.conversationId,
            listOf(participant, otherParticipant.copy(isSharingScreen = true))
        )
        val callMetadata = callRepository.getCallMetadata(Arrangement.conversationId)

        // then
        assertNotNull(callMetadata)
        assertEquals(0L, callMetadata.screenShareMetadata.completedScreenShareDurationInMillis)
        assertTrue(callMetadata.screenShareMetadata.activeScreenShares.containsKey(otherParticipant.id))
    }

    @Test
    fun givenCallWithParticipantsNotSharingScreen_whenTwoStartsAndOneStops_thenSharingMetadataHasProperValues() = runTest {
        // given
        val secondParticipant = participant.copy(id = QualifiedID("secondParticipantId", "participantDomain"))
        val thirdParticipant = participant.copy(id = QualifiedID("thirdParticipantId", "participantDomain"))
        val participantsList = listOf(participant, secondParticipant, thirdParticipant)
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(data = mapOf(Arrangement.conversationId to createCallMetadata().copy(participants = participantsList)))
            )
            .arrange()

        // when
        callRepository.updateCallParticipants(
            Arrangement.conversationId,
            listOf(participant, secondParticipant.copy(isSharingScreen = true), thirdParticipant.copy(isSharingScreen = true))
        )
        callRepository.updateCallParticipants(
            Arrangement.conversationId,
            listOf(participant, secondParticipant, thirdParticipant.copy(isSharingScreen = true))
        )
        val callMetadata = callRepository.getCallMetadata(Arrangement.conversationId)

        // then
        assertNotNull(callMetadata)
        assertTrue(callMetadata.screenShareMetadata.activeScreenShares.size == 1)
        assertTrue(callMetadata.screenShareMetadata.activeScreenShares.containsKey(thirdParticipant.id))
    }

    @Test
    fun givenCallWithParticipantsSharingScreen_whenOneStopsToShare_thenSharingMetadataHasProperValues() = runTest {
        // given
        val otherParticipant = participant.copy(id = QualifiedID("anotherParticipantId", "participantDomain"))
        val participantsList = listOf(participant, otherParticipant)
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(data = mapOf(Arrangement.conversationId to createCallMetadata().copy(participants = participantsList)))
            )
            .arrange()
        callRepository.updateCallParticipants(
            Arrangement.conversationId,
            listOf(participant, otherParticipant.copy(isSharingScreen = true))
        )

        // when
        callRepository.updateCallParticipants(
            Arrangement.conversationId,
            listOf(participant, otherParticipant.copy(isSharingScreen = false))
        )
        val callMetadata = callRepository.getCallMetadata(Arrangement.conversationId)

        // then
        assertNotNull(callMetadata)
        assertTrue(callMetadata.screenShareMetadata.activeScreenShares.isEmpty())
    }

    @Test
    fun givenCallWithParticipantsSharingScreen_whenTheSameParticipantIsSharingMultipleTime_thenSharingMetadataHasUserIdOnlyOnce() =
        runTest {
            // given
            val otherParticipant = participant.copy(id = QualifiedID("anotherParticipantId", "participantDomain"))
            val participantsList = listOf(participant, otherParticipant)
            val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
                .withInitialCallMetadataProfile(
                    CallMetadataProfile(
                        data = mapOf(Arrangement.conversationId to createCallMetadata().copy(participants = participantsList))
                    )
                )
                .arrange()

            // when
            callRepository.updateCallParticipants(
                Arrangement.conversationId,
                listOf(participant, otherParticipant.copy(isSharingScreen = true))
            )
            callRepository.updateCallParticipants(
                Arrangement.conversationId,
                listOf(participant, otherParticipant.copy(isSharingScreen = false))
            )
            callRepository.updateCallParticipants(
                Arrangement.conversationId,
                listOf(participant, otherParticipant.copy(isSharingScreen = true))
            )
            val callMetadata = callRepository.getCallMetadata(Arrangement.conversationId)

            // then
            assertNotNull(callMetadata)
            assertTrue(callMetadata.screenShareMetadata.uniqueSharingUsers.size == 1)
            assertTrue(callMetadata.screenShareMetadata.uniqueSharingUsers.contains(otherParticipant.id.toString()))
        }

    @Test
    fun givenCallWithParticipantsSharingScreen_whenTwoParticipantsAreSharing_thenSharingMetadataHasBothOfUsersIds() = runTest {
        // given
        val secondParticipant = participant.copy(id = QualifiedID("secondParticipantId", "participantDomain"))
        val thirdParticipant = participant.copy(id = QualifiedID("thirdParticipantId", "participantDomain"))
        val participantsList = listOf(participant, secondParticipant, thirdParticipant)
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(data = mapOf(Arrangement.conversationId to createCallMetadata().copy(participants = participantsList)))
            )
            .arrange()

        // when
        callRepository.updateCallParticipants(
            Arrangement.conversationId,
            listOf(participant, secondParticipant.copy(isSharingScreen = true), thirdParticipant.copy(isSharingScreen = true))
        )
        val callMetadata = callRepository.getCallMetadata(Arrangement.conversationId)

        // then
        assertNotNull(callMetadata)
        assertTrue(callMetadata.screenShareMetadata.uniqueSharingUsers.size == 2)
        assertEquals(
            setOf(secondParticipant.id.toString(), thirdParticipant.id.toString()),
            callMetadata.screenShareMetadata.uniqueSharingUsers
        )
    }

    @Test
    fun givenAPIFailure_whenFetchingServerTime_thenReturnNull() = runTest {
        val (_, eventRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withGetServerTimeReturning(NetworkResponse.Error(KaliumException.NoNetwork()))
            .arrange()

        val result = eventRepository.fetchServerTime()

        assertNull(result)
    }

    @Test
    fun givenAPISucceeds_whenFetchingServerTime_thenReturnTime() = runTest {
        val expectedTime = Instant.parse("2025-01-01T00:00:00Z")
        val result = NetworkResponse.Success(
            value = ServerTimeDTO(expectedTime.toString()),
            headers = mapOf(),
            httpCode = HttpStatusCode.OK.value
        )
        val (_, eventRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withGetServerTimeReturning(result)
            .arrange()

        val time = eventRepository.fetchServerTime()

        assertEquals(expectedTime, time)
    }

    @Test
    fun givenACall_whenGettingMetadata_thenReturnCallMetadata() = runTest {
        // given
        val metadata = createCallMetadata()
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(CallMetadataProfile(data = mapOf(Arrangement.conversationId to metadata)))
            .arrange()

        // when
        val result = callRepository.getCallMetadata(Arrangement.conversationId)

        // then
        assertNotNull(result)
        assertEquals(metadata, result)
    }

    @Test
    fun givenNoCall_whenGettingMetadata_thenReturnNull() = runTest {
        // given
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(CallMetadataProfile(data = emptyMap()))
            .arrange()

        // when
        val result = callRepository.getCallMetadata(Arrangement.conversationId)

        // then
        assertNull(result)
    }

    @Test
    fun givenACall_whenTwoMetadataUpdatesAtOnceAndOneGetsDelayed_thenDoNotLoseAnyDataDueToRaceCondition() = runTest {
        // given
        val metadata = createCallMetadata().copy(callStatus = CallStatus.STARTED, participants = emptyList(), users = emptyList())
        val updatedStatus = CallStatus.ANSWERED
        val updatedParticipants = listOf(participant)
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(CallMetadataProfile(data = mapOf(Arrangement.conversationId to metadata)))
            .givenGetKnownUserMinimizedSucceeds()
            .withUpdateLastCallStatusByConversationIdDelayed(250L) // to make sure that status update ends after participants update
            .arrange()

        // when
        listOf(
            launch {
                callRepository.updateCallStatusById(Arrangement.conversationId, updatedStatus)
            },
            launch {
                delay(50L) // to make sure that status update starts before participants update
                callRepository.updateCallParticipants(Arrangement.conversationId, updatedParticipants)
            },
        ).joinAll()

        val result = callRepository.getCallMetadata(Arrangement.conversationId)

        // then
        assertNotNull(result)
        assertEquals(updatedStatus, result.callStatus)
        assertEquals(updatedParticipants, result.participants)
    }

    @Test
    fun givenALastCallIsActive_whenObservingLastActiveCall_thenReturnCall() = runTest {
        // given
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    mapOf(
                        Arrangement.conversationId to createCallMetadata().copy(callStatus = CallStatus.ESTABLISHED)
                    )
                )
            )
            .arrange()
        // when
        callRepository.observeLastActiveCallByConversationId(Arrangement.conversationId).test {
            // then
            assertNotNull(awaitItem()).also { call ->
                assertEquals(CallStatus.ESTABLISHED, call.status)
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenALastCallIsNotActive_whenObservingLastActiveCall_thenReturnNull() = runTest {
        // given
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    mapOf(
                        Arrangement.conversationId to createCallMetadata().copy(callStatus = CallStatus.CLOSED)
                    )
                )
            )
            .arrange()
        // when
        callRepository.observeLastActiveCallByConversationId(Arrangement.conversationId).test {
            // then
            assertNull(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenALastCallIsUpdated_whenObservingLastActiveCall_thenReturnUpdatedCall() = runTest {
        // given
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    mapOf(
                        Arrangement.conversationId to createCallMetadata().copy(callStatus = CallStatus.ANSWERED)
                    )
                )
            )
            .arrange()
        // when
        callRepository.observeLastActiveCallByConversationId(Arrangement.conversationId).test {
            // then
            assertNotNull(awaitItem()).also { call ->
                assertEquals(CallStatus.ANSWERED, call.status)
            }
            callRepository.updateCallStatusById(Arrangement.conversationId, CallStatus.ESTABLISHED)
            assertNotNull(awaitItem()).also { call ->
                assertEquals(CallStatus.ESTABLISHED, call.status)
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenALastCallBecomesNotActive_whenObservingLastActiveCall_thenReturnNull() = runTest {
        // given
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(
                    mapOf(
                        Arrangement.conversationId to createCallMetadata().copy(callStatus = CallStatus.ESTABLISHED)
                    )
                )
            )
            .arrange()
        // when
        callRepository.observeLastActiveCallByConversationId(Arrangement.conversationId).test {
            // then
            assertNotNull(awaitItem()).also { call ->
                assertEquals(CallStatus.ESTABLISHED, call.status)
            }
            callRepository.updateCallStatusById(Arrangement.conversationId, CallStatus.CLOSED)
            assertNull(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenNoActiveCalls_whenObservingActiveCalls_thenReturnEmptyList() = runTest {
        // given
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(CallMetadataProfile(emptyMap()))
            .arrange()
        // when
        callRepository.activeCallsFlow().test {
            // then
            assertEquals(emptyList(), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenActiveCall_whenObservingActiveCalls_thenReturnActiveCall() = runTest {
        // given
        val activeCallMetadata = createOneOnOneCallMetadata(CallStatus.ESTABLISHED)
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(mapOf(Arrangement.conversationId to activeCallMetadata))
            )
            .arrange()
        // when
        callRepository.activeCallsFlow().test {
            // then
            assertEquals(listOf(provideCall(Arrangement.conversationId, CallStatus.ESTABLISHED)), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenActiveCallIsUpdated_whenObservingActiveCalls_thenReturnUpdatedList() = runTest {
        // given
        val activeCallMetadata = createOneOnOneCallMetadata(CallStatus.ESTABLISHED)
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(
                CallMetadataProfile(mapOf(Arrangement.conversationId to activeCallMetadata))
            )
            .arrange()
        // when
        callRepository.activeCallsFlow().test {
            // then
            assertEquals(listOf(provideCall(Arrangement.conversationId, CallStatus.ESTABLISHED)), awaitItem())

            callRepository.updateCallStatusById(Arrangement.conversationId, CallStatus.CLOSED) // now it's not active
            advanceUntilIdle()
            assertEquals(emptyList(), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenACall_whenUpdatingCallQualityData_thenCallQualityDataIsUpdatedCorrectlyAndCallQualityDataObserverEmitsData() = runTest {
        // given
        val conversationId = Arrangement.randomConversationId
        val callQualityData = CALL_QUALITY_DATA
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher()).arrange()

        callRepository.observeCallQualityData(conversationId).test {
            // when
            callRepository.updateCallQualityData(conversationId, callQualityData)
            advanceUntilIdle()

            // then
            assertEquals(callQualityData, awaitItem())
        }
    }

    @Test
    fun givenACall_whenNoCallQualityDataUpdated_thenCallQualityDataObserverDoesNotEmitAnyData() = runTest {
        // given
        val conversationId = Arrangement.randomConversationId
        val (_, callRepository) = Arrangement(testDispatcher.testKaliumDispatcher()).arrange()

        callRepository.observeCallQualityData(conversationId).test {
            // when-then
            expectNoEvents()
        }
    }

    private fun provideCall(id: ConversationId, status: CallStatus) = Call(
        conversationId = id,
        status = status,
        callerId = UserId("callerId", "domain"),
        participants = listOf(),
        isMuted = false,
        isCameraOn = false,
        isCbrEnabled = false,
        maxParticipants = 0,
        conversationName = "ONE_ON_ONE Name",
        conversationType = Conversation.Type.OneOnOne,
        callerName = "otherUsername",
        callerTeamName = "team_1"
    )

    private fun createCallEntity() = CallEntity(
        conversationId = QualifiedIDEntity(
            value = Arrangement.conversationId.value,
            domain = Arrangement.conversationId.domain
        ),
        id = "abcd-1234",
        status = CallEntity.Status.STARTED,
        callerId = callerId.toString(),
        conversationType = ConversationEntity.Type.GROUP,
        type = CallEntity.Type.CONFERENCE
    )

    @Test
    fun handStateSurvivesRepeatedEstablishedStatusAndRejectsOldGeneration() = runTest {
        val device = CallHandIdentity(participant.userId, participant.clientId)
        val initial = CallHandState.start("first", Instant.fromEpochSeconds(1), setOf(device))
            .receive(device, true, Instant.fromEpochSeconds(2), "raise")
        val (_, repository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(CallMetadataProfile(mapOf(
                Arrangement.conversationId to createCallMetadata().copy(participants = listOf(participant), handState = initial)
            ))).arrange()
        repository.updateCallStatusById(Arrangement.conversationId, CallStatus.ESTABLISHED)
        assertEquals(initial, repository.getCallMetadata(Arrangement.conversationId)?.handState)
        assertFalse(repository.updateHand(Arrangement.conversationId, device, false, Instant.fromEpochSeconds(3), "late", "old"))
        assertTrue(repository.updateHand(Arrangement.conversationId, device, true, Instant.fromEpochSeconds(3), "confirmed", "first"))
        assertEquals(listOf(device), repository.getCallMetadata(Arrangement.conversationId)?.handState?.raised)
        assertEquals(listOf(device), repository.observeLastActiveCallByConversationId(Arrangement.conversationId).first()?.raisedHands)
    }

    @Test
    fun leavingClearsHandsAndRejoiningStartsNewGeneration() = runTest {
        val device = CallHandIdentity(participant.userId, participant.clientId)
        val initial = CallHandState.start("first", Instant.fromEpochSeconds(1), setOf(device))
            .receive(device, true, Instant.fromEpochSeconds(2), "raise")
        val (_, repository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(CallMetadataProfile(mapOf(
                Arrangement.conversationId to createCallMetadata().copy(participants = listOf(participant), handState = initial)
            ))).arrange()
        repository.updateCallStatusById(Arrangement.conversationId, CallStatus.STILL_ONGOING)
        assertNull(repository.getCallMetadata(Arrangement.conversationId)?.handState)
        assertFalse(repository.updateHand(Arrangement.conversationId, device, true, Instant.fromEpochSeconds(3), "late", "first"))
        repository.updateCallStatusById(Arrangement.conversationId, CallStatus.ESTABLISHED)
        val rejoined = repository.getCallMetadata(Arrangement.conversationId)?.handState
        assertNotEquals("first", rejoined?.generation)
        assertEquals(emptyList(), rejoined?.raised)
    }

    @Test
    fun mediaChangesKeepHandAndRosterRemovalClearsIt() = runTest {
        val device = CallHandIdentity(participant.userId, participant.clientId)
        val initial = CallHandState.start("first", Instant.fromEpochSeconds(1), setOf(device))
            .receive(device, true, Instant.fromEpochSeconds(2), "raise")
        val (_, repository) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withInitialCallMetadataProfile(CallMetadataProfile(mapOf(
                Arrangement.conversationId to createCallMetadata().copy(participants = listOf(participant), handState = initial)
            ))).arrange()
        repository.updateCallParticipants(Arrangement.conversationId, listOf(participant.copy(hasEstablishedAudio = false)))
        assertEquals(listOf(device), repository.getCallMetadata(Arrangement.conversationId)?.handState?.raised)
        repository.updateCallParticipants(Arrangement.conversationId, emptyList())
        assertEquals(emptyList(), repository.getCallMetadata(Arrangement.conversationId)?.handState?.raised)
    }

    private fun createCallMetadata() = CallMetadata(
        localCallId = "test-call",
        callerId = callerId,
        isMuted = true,
        isCameraOn = false,
        isCbrEnabled = false,
        conversationName = null,
        conversationType = Conversation.Type.Group.Regular,
        callerName = null,
        callerTeamName = null,
        callStatus = CallStatus.ESTABLISHED,
        protocol = Conversation.ProtocolInfo.Proteus,
        activeSpeakers = mapOf()
    )

    private fun createOneOnOneCallMetadata(
        status: CallStatus = CallStatus.ESTABLISHED,
        conversationName: String = "ONE_ON_ONE Name"
    ) = createCallMetadata().copy(
        isMuted = false,
        conversationName = conversationName,
        conversationType = Conversation.Type.OneOnOne,
        callerName = "otherUsername",
        callerTeamName = "team_1",
        callStatus = status
    )

    private class Arrangement(
        private val kaliumTestDispatcher: KaliumDispatcher,
        val subgroupProposals: PendingSubconversationProposals = mock(mode = MockMode.autoUnit),
    ) : CryptoTransactionProviderArrangement by CryptoTransactionProviderArrangementImpl() {

        val callApi = mock<CallApi>()
        val sftApi = mock<SFTApi>()
        val conversationRepository = mock<ConversationRepository>()
        val userRepository = mock<UserRepository>()
        val teamRepository = mock<TeamRepository>()
        val sessionRepository = mock<SessionRepository>()
        val qualifiedIdMapper = mock<QualifiedIdMapper>()
        val persistMessage = mock<PersistMessageUseCase>()
        val joinSubconversationUseCase = mock<JoinSubconversationUseCase>()
        val leaveSubconversationUseCase = mock<LeaveSubconversationUseCase>()
        val subconversationRepository = mock<SubconversationRepository>()
        val mlsConversationRepository = mock<MLSConversationRepository>()
        val epochChangesObserver = mock<EpochChangesObserver>()
        val callDAO = mock<CallDAO>(mode = MockMode.autoUnit)
        val serverTimeApi: ServerTimeApi = mock<ServerTimeApi>()

        val callMapper = CallMapperImpl(qualifiedIdMapper)
        private val federatedIdMapper = FederatedIdMapperImpl(TestUser.SELF.id, qualifiedIdMapper, sessionRepository)
        private var initialCallMetadataProfile: CallMetadataProfile = CallMetadataProfile()

        private fun buildCallRepository(): CallRepository = CallDataSource(
            callApi = callApi,
            sftApi = sftApi,
            serverTimeApi = serverTimeApi,
            callDAO = callDAO,
            qualifiedIdMapper = qualifiedIdMapper,
            conversationRepository = conversationRepository,
            subconversationRepository = subconversationRepository,
            mlsConversationRepository = mlsConversationRepository,
            userRepository = userRepository,
            epochChangesObserver = epochChangesObserver,
            teamRepository = teamRepository,
            persistMessage = persistMessage,
            joinSubconversation = joinSubconversationUseCase,
            leaveSubconversation = leaveSubconversationUseCase,
            subgroupProposals = subgroupProposals,
            callMapper = callMapper,
            federatedIdMapper = federatedIdMapper,
            kaliumDispatchers = kaliumTestDispatcher,
            transactionProvider = cryptoTransactionProvider,
            initialCallMetadataProfile = initialCallMetadataProfile,
        )

        init {
            every {
                qualifiedIdMapper.fromStringToQualifiedID("convId@domainId")
            } returns QualifiedID("convId", "domainId")

            every {
                qualifiedIdMapper.fromStringToQualifiedID("random@domain")
            } returns QualifiedID("random", "domain")

            every {
                qualifiedIdMapper.fromStringToQualifiedID("callerId@domain")
            } returns QualifiedID("callerId", "domain")

            every {
                qualifiedIdMapper.fromStringToQualifiedID("callerId")
            } returns QualifiedID("callerId", "")

        }

        suspend fun arrange() = this to buildCallRepository().also {
            withMLSTransactionReturning(Either.Right(Unit))
            withTransactionReturning(Either.Right(Unit))
        }

        fun withInitialCallMetadataProfile(callMetadataProfile: CallMetadataProfile) = apply {
            initialCallMetadataProfile = callMetadataProfile
        }

        suspend fun givenEstablishedCall(callEntity: CallEntity) = apply {
            everySuspend {
                callDAO.getEstablishedCall()
            } returns callEntity
        }

        suspend fun givenGetCallConfigResponse(response: NetworkResponse<String>) = apply {
            everySuspend {
                callApi.getCallConfig(null)
            } returns response
        }

        suspend fun givenObserveEstablishedCallsReturns(flow: Flow<List<CallEntity>>) = apply {
            everySuspend {
                callDAO.observeEstablishedCalls()
            } returns flow
        }

        suspend fun givenInsertCallSucceeds() = apply {
            everySuspend { callDAO.insertCall(any()) } returns Unit
        }

        suspend fun givenGetCallerIdByConversationIdReturns(callerId: String?) = apply {
            everySuspend {
                callDAO.getCallerIdByConversationId(any())
            } returns callerId
        }

        suspend fun givenObserveConversationDetailsByIdReturns(flow: Flow<Either<StorageFailure, ConversationDetails>>) = apply {
            val result = when (val details = flow.first()) {
                is Either.Left -> Either.Left(details.value)
                is Either.Right -> Either.Right(details.value.conversation)
            }
            everySuspend {
                conversationRepository.getConversationById(any())
            } returns result
        }

        suspend fun givenGetKnownUserSucceeds() = apply {
            everySuspend {
                userRepository.getKnownUser(any())
            } returns flowOf(TestUser.OTHER)
        }

        suspend fun givenGetKnownUserMinimizedSucceeds() = apply {
            everySuspend {
                userRepository.getUsersMinimizedByQualifiedIDs(any())
            } returns listOf(TestUser.OTHER_MINIMIZED).right()
        }

        suspend fun givenGetTeamSucceeds() = apply {
            everySuspend {
                teamRepository.getTeam(any())
            } returns flowOf(TestTeam.TEAM)
        }

        suspend fun givenGetCallStatusByConversationIdReturns(vararg status: CallEntity.Status?) = apply {
            everySuspend {
                callDAO.getCallStatusByConversationId(any())
            } sequentiallyReturns status.asList()
        }

        suspend fun givenPersistMessageSuccessful() = apply {
            everySuspend {
                persistMessage.invoke(any())
            } returns Either.Right(Unit)
        }

        suspend fun givenGetConversationProtocolInfoReturns(protocolInfo: Conversation.ProtocolInfo) = apply {
            everySuspend {
                conversationRepository.getConversationProtocolInfo(any())
            } returns Either.Right(protocolInfo)
        }

        suspend fun givenJoinSubconversationSuccessful() = apply {
            everySuspend {
                joinSubconversationUseCase.invoke(any(), any())
            } returns Either.Right(Unit)
        }

        suspend fun givenLeaveSubconversationSuccessful(pendingProposal: PendingSubconversationProposal? = null) = apply {
            everySuspend {
                leaveSubconversationUseCase.invoke(any(), any(), any())
            } returns Either.Right(pendingProposal)
        }

        suspend fun givenLeaveSubconversationFails(failure: CoreFailure) = apply {
            everySuspend {
                leaveSubconversationUseCase.invoke(any(), any(), any())
            } returns Either.Left(failure)
        }

        fun givenObserveEpochChangesReturns(flow: Flow<GroupWithEpoch>) = apply {
            every {
                epochChangesObserver.observe()
            } returns flow
        }

        suspend fun givenUpdateKeyMaterialSucceeds() = apply {
            everySuspend {
                mlsConversationRepository.updateKeyingMaterial(any(), any())
            } returns Either.Right(Unit)
        }

        suspend fun givenRemoveClientsFromMLSGroupSucceeds() = apply {
            everySuspend {
                mlsConversationRepository.removeClientsFromMLSGroup(any(), any(), any())
            } returns Either.Right(Unit)
        }

        suspend fun givenGetSubconversationInfoReturns(groupId: GroupID?) = apply {
            everySuspend {
                subconversationRepository.getSubconversationInfo(any(), any())
            } returns groupId
        }

        suspend fun givenGetMlsEpochReturns(epoch: ULong) = apply {
            everySuspend {
                mlsContext.conversationEpoch(any())
            } returns epoch
        }

        suspend fun givenMlsMembersReturns(members: List<CryptoQualifiedClientId>) = apply {
            everySuspend {
                mlsContext.members(any())
            } returns members
        }

        suspend fun givenDeriveSecretSuccessful() = apply {
            everySuspend {
                mlsContext.deriveSecret(any(), any())
            } returns ByteArray(32)
        }

        suspend fun withGetServerTimeReturning(result: NetworkResponse<ServerTimeDTO>) = apply {
            everySuspend {
                serverTimeApi.getServerTime()
            } returns result
        }

        suspend fun withUpdateLastCallStatusByConversationIdDelayed(delayMs: Long) = apply {
            everySuspend {
                callDAO.updateLastCallStatusByConversationId(any(), any())
            } calls {
                delay(delayMs)
            }
        }

        companion object {
            const val CALL_CONFIG_API_RESPONSE = "{'call':'success','config':'dummy_config'}"
            val randomConversationId = ConversationId("value", "domain")

            val groupId = GroupID("groupid")
            val groupWithEpoch = GroupWithEpoch(groupId, 1UL)
            val subconversationGroupId = GroupID("subconversation_groupid")
            val subconversationGroupWithEpoch = GroupWithEpoch(subconversationGroupId, 1UL)
            val conversationId = ConversationId(value = "convId", domain = "domainId")
            val groupConversation = MockConversation.group(teamId = TestTeam.TEAM_ID).copy(id = conversationId)
            val oneOnOneConversation = MockConversation.oneOnOne(teamId = TestTeam.TEAM_ID, id = conversationId)
            val callerId = UserId(value = "callerId", domain = "domain")
            const val callerIdString = "callerId@domain"

            val oneOnOneConversationDetails = ConversationDetails.OneOne(
                conversation = oneOnOneConversation,
                otherUser = TestUser.OTHER,
                userType = UserTypeInfo.Regular(UserType.INTERNAL),
            )

            val mlsProtocolInfo = Conversation.ProtocolInfo.MLS(
                groupId,
                Conversation.ProtocolInfo.MLSCapable.GroupState.ESTABLISHED,
                1UL,
                Clock.System.now(),
                CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
            )

            val qualifiedClientID = QualifiedClientID(
                ClientId("abcd"),
                QualifiedID("participantId", "participantDomain")
            )
            val participant = ParticipantMinimized(
                id = qualifiedClientID.userId,
                userId = qualifiedClientID.userId,
                clientId = qualifiedClientID.clientId.value,
                isMuted = true,
                isCameraOn = false,
                isSharingScreen = false,
                hasEstablishedAudio = true
            )
        }
    }
}
