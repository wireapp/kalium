/*
 * Wire
 * Copyright (C) 2025 Wire Swiss GmbH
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

package com.wire.kalium.logic.feature.call

import com.wire.kalium.calling.Calling
import com.wire.kalium.calling.CallTypeCalling
import com.wire.kalium.calling.ConversationTypeCalling
import com.wire.kalium.calling.LifecycleCalling
import com.wire.kalium.calling.callbacks.ReadyHandler
import com.wire.kalium.calling.types.Handle
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.right
import com.wire.kalium.logic.cache.SelfConversationIdProvider
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.call.CallMetadata
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.call.CallStatus
import com.wire.kalium.logic.data.call.CallType
import com.wire.kalium.logic.data.call.VideoStateChecker
import com.wire.kalium.logic.data.call.mapper.CallMapperImpl
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.FederatedIdMapper
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.call.CallManagerImpl.Companion.DEFAULT_NETWORK_QUALITY_INTERVAL_SECONDS
import com.wire.kalium.logic.feature.call.usecase.ConversationClientsInCallUpdater
import com.wire.kalium.logic.feature.call.usecase.CreateAndPersistRecentlyEndedCallMetadataUseCase
import com.wire.kalium.logic.feature.call.usecase.EpochInfoUpdater
import com.wire.kalium.logic.feature.call.usecase.GetCallConversationTypeProvider
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.framework.TestCall
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.test_util.testKaliumDispatcher
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.network.NetworkStateObserver
import com.wire.kalium.util.KaliumDispatcher
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.matcher.matches
import dev.mokkery.mock
import dev.mokkery.verify
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFailsWith

@OptIn(ExperimentalCoroutinesApi::class)
internal class CallManagerTest {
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
    @Suppress("FunctionNaming") // native function has that name
    fun givenCallManager_whenCallingMessageIsReceived_then_wcall_recv_msg_IsCalled() = runTest {
        val (arrangement, callManager) = Arrangement(testDispatcher.testKaliumDispatcher()).arrange()
        callManager.waitUntilInitialized()

        callManager.onCallingMessageReceived(
            content = CALL_CONTENT,
            message = CALL_MESSAGE,
        )

        verify(VerifyMode.exactly(1)) {
            arrangement.calling.wcall_recv_msg(
                BASE_HANDLE,
                matches { it.contentEquals(CALL_CONTENT.value.toByteArray()) },
                CALL_CONTENT.value.toByteArray().size,
                any(),
                any(),
                CALL_CONV_ID.toString(),
                USER_ID.toString(),
                CLIENT_ID.value,
                ConversationTypeCalling.Conference.avsValue,
                0
            )
        }
    }

    @Test
    @Suppress("FunctionNaming") // native function has that name
    fun givenCallManager_whenCallingMessageIsReceivedForMeeting_then_wcall_recv_msg_IsCalledWithMeetingFlag() = runTest {
        val (arrangement, callManager) = Arrangement(testDispatcher.testKaliumDispatcher())
            .onGetCallConversationTypeReturning(ConversationTypeCalling.ConferenceMls, isMeeting = true)
            .arrange()
        callManager.waitUntilInitialized()

        callManager.onCallingMessageReceived(content = CALL_CONTENT, message = CALL_MESSAGE,)

        verify(VerifyMode.exactly(1)) {
            arrangement.calling.wcall_recv_msg(
                BASE_HANDLE,
                matches { it.contentEquals(CALL_CONTENT.value.toByteArray()) },
                CALL_CONTENT.value.toByteArray().size,
                any(),
                any(),
                CALL_CONV_ID.toString(),
                USER_ID.toString(),
                CLIENT_ID.value,
                ConversationTypeCalling.ConferenceMls.avsValue,
                1
            )
        }
    }

    @Test
    @Suppress("FunctionNaming") // native function has that name
    fun givenMeetingCallManager_whenStartingCallForMeeting_then_wcall_start_IsCalledWithMeetingFlag() = runTest {
        val (arrangement, callManager) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withCreateCallReturning()
            .withCallMetadataReturning(CALL_CONV_ID, CALL_METADATA)
            .onWcallStartReturning(0)
            .arrange()

        callManager.startCall(
            conversationId = CALL_CONV_ID,
            callType = CallType.AUDIO,
            conversationTypeCalling = ConversationTypeCalling.ConferenceMls,
            isAudioCbr = false,
            isMeeting = true
        )

        verify(VerifyMode.exactly(1)) {
            arrangement.calling.wcall_start(
                inst = BASE_HANDLE,
                conversationId = CALL_CONV_ID.toString(),
                callType = CallTypeCalling.AUDIO.avsValue,
                convType = ConversationTypeCalling.ConferenceMls.avsValue,
                audioCbr = 0,
                meeting = 1
            )
        }
    }

    @Test
    fun rejectedNativeStartClosesTheLocalCallInsteadOfReportingRinging() = runTest {
        val (arrangement, callManager) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withCreateCallReturning()
            .withCallMetadataReturning(CALL_CONV_ID, CALL_METADATA)
            .onWcallStartReturning(17)
            .arrange()
        everySuspend { arrangement.callRepository.updateCallStatusById(CALL_CONV_ID, CallStatus.CLOSED) } returns Unit

        assertFailsWith<CallStartException> {
            callManager.startCall(CALL_CONV_ID, CallType.AUDIO, ConversationTypeCalling.Conference, false, false)
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.callRepository.updateCallStatusById(CALL_CONV_ID, CallStatus.CLOSED)
        }
    }

    @Test
    fun failedMlsJoinClosesTheLocalCallWithoutStartingAvs() = runTest {
        val (arrangement, callManager) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withCreateCallReturning()
            .withCallMetadataReturning(CALL_CONV_ID, CALL_METADATA.copy(protocol = MockConversation.MLS_PROTOCOL_INFO))
            .arrange()
        everySuspend { arrangement.callRepository.joinMlsConference(CALL_CONV_ID, any(), any()) } returns
            Either.Left(CoreFailure.Unknown(null))
        everySuspend { arrangement.callRepository.updateCallStatusById(CALL_CONV_ID, CallStatus.CLOSED) } returns Unit

        assertFailsWith<CallStartException> {
            callManager.startCall(CALL_CONV_ID, CallType.AUDIO, ConversationTypeCalling.ConferenceMls, false, false)
        }
        verify(VerifyMode.exactly(0)) { arrangement.calling.wcall_start(any(), any(), any(), any(), any(), any()) }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.callRepository.updateCallStatusById(CALL_CONV_ID, CallStatus.CLOSED)
        }
    }

    @Test
    @Suppress("FunctionNaming") // native function has that name
    fun givenCallManager_whenSettingCallQualityInterval_then_wcall_set_network_quality_handler_IsCalled() = runTest {
        val (arrangement, callManager) = Arrangement(testDispatcher.testKaliumDispatcher())
            .onCurrentClientIdReturning(CLIENT_ID.right())
            .onParseToFederatedIdReturning(USER_ID, USER_ID.toString())
            .onParseToFederatedIdReturning(CALL_CONV_ID, CALL_CONV_ID.toString())
            .onWcallCreateReturning(BASE_HANDLE)
            .onWcallRecvMsgReturning(0)
            .onGetCallConversationTypeReturning(ConversationTypeCalling.Conference)
            .withFetchServerTimeReturning()
            .arrange()
        callManager.waitUntilInitialized()

        // initially the default interval should be set when the call manager is created, so we verify that first
        verify(VerifyMode.exactly(1)) {
            arrangement.calling.wcall_set_network_quality_handler(
                inst = BASE_HANDLE,
                wcall_network_quality_h = any(),
                intervalInSeconds = DEFAULT_NETWORK_QUALITY_INTERVAL_SECONDS,
                arg = any()
            )
        }

        callManager.setNetworkQualityInterval(1)
        verify(VerifyMode.exactly(1)) {
            arrangement.calling.wcall_set_network_quality_handler(
                inst = BASE_HANDLE,
                wcall_network_quality_h = any(),
                intervalInSeconds = 1,
                arg = any()
            )
        }
    }

    @Test
    @Suppress("FunctionNaming") // native function has that name
    fun givenCallManager_whenUpdatingConversationClients_then_wcall_set_clients_for_conv_IsCalled() = runTest {
        val call = ConversationId(value = "call", domain = "domain")
        val clients = "clients"
        val (arrangement, callManager) = Arrangement(testDispatcher.testKaliumDispatcher())
            .onParseToFederatedIdReturning(call, call.toString())
            .withCallMetadataReturning(call, CALL_METADATA)
            .arrange()

        callManager.updateConversationClients(call, clients)

        verify(VerifyMode.exactly(1)) {
            arrangement.calling.wcall_set_clients_for_conv(inst = any(), convId = call.toString(), clientsJson = clients)
        }
    }

    @Test
    fun recoveredMeetingStartsConferenceOnCapableRuntime() = runTest {
        val native = mock<LifecycleCalling>(MockMode.autoUnit)
        every { native.canRecoverMeetingOnStart } returns true
        val handle = Handle(42)
        val (_, manager) = Arrangement(testDispatcher.testKaliumDispatcher(), native)
            .onWcallCreateReturning(handle)
            .withCallMetadataReturning(CALL_CONV_ID, CALL_METADATA.copy(conversationType = Conversation.Type.Group.Meeting))
            .onWcallStartReturning(0)
            .arrange()
        manager.answerCall(CALL_CONV_ID, isAudioCbr = false, isVideoCall = true)
        verify(VerifyMode.exactly(1)) {
            native.wcall_start(
                handle,
                CALL_CONV_ID.toString(),
                CallTypeCalling.VIDEO.avsValue,
                ConversationTypeCalling.Conference.avsValue,
                0,
                1
            )
        }
        verify(VerifyMode.exactly(0)) { native.wcall_answer(any(), any(), any(), any()) }
        manager.cancelJobs()
    }

    @Test
    fun meetingWithoutRecoveryUsesAnswer() = runTest {
        val (arrangement, manager) = Arrangement(testDispatcher.testKaliumDispatcher())
            .withCallMetadataReturning(CALL_CONV_ID, CALL_METADATA.copy(conversationType = Conversation.Type.Group.Meeting))
            .arrange()
        manager.answerCall(CALL_CONV_ID, isAudioCbr = false, isVideoCall = false)
        verify(VerifyMode.exactly(1)) {
            arrangement.calling.wcall_answer(BASE_HANDLE, CALL_CONV_ID.toString(), CallTypeCalling.AUDIO.avsValue, false)
        }
        verify(VerifyMode.exactly(0)) { arrangement.calling.wcall_start(any(), any(), any(), any(), any(), any()) }
        manager.cancelJobs()
    }

    inner class Arrangement(
        private val kaliumTestDispatcher: KaliumDispatcher,
        internal val calling: Calling = mock<Calling>(MockMode.autoUnit)
    ) {
        internal val callRepository = mock<CallRepository>()
        internal val messageSender = mock<MessageSender>()
        internal val currentClientIdProvider = mock<CurrentClientIdProvider>()
        internal val mediaManagerService = mock<MediaManagerService>(MockMode.autoUnit)
        internal val flowManagerService = mock<FlowManagerService>(MockMode.autoUnit)
        internal val selfConversationIdProvider = mock<SelfConversationIdProvider>()
        internal val userConfigRepository = mock<UserConfigRepository>()
        internal val federatedIdMapper = mock<FederatedIdMapper>()
        internal val qualifiedIdMapper = mock<QualifiedIdMapper>()
        internal val conversationClientsInCallUpdater = mock<ConversationClientsInCallUpdater>()
        internal val epochInfoUpdater = mock<EpochInfoUpdater>()
        internal val videoStateChecker = mock<VideoStateChecker>()
        internal val networkStateObserver = mock<NetworkStateObserver>()
        internal val getCallConversationType = mock<GetCallConversationTypeProvider>()
        internal val createAndPersistRecentlyEndedCallMetadata = mock<CreateAndPersistRecentlyEndedCallMetadataUseCase>()
        internal val selfUserId = UserId(value = "selfUserId", domain = "selfDomain")
        internal val kaliumConfigs = KaliumConfigs()
        internal val callMapper = CallMapperImpl(qualifiedIdMapper)

        fun onCurrentClientIdReturning(result: Either<CoreFailure, ClientId>) = apply {
            everySuspend { currentClientIdProvider() } returns result
        }

        fun onParseToFederatedIdReturning(id: QualifiedID, result: String) = apply {
            everySuspend { federatedIdMapper.parseToFederatedId(id) } returns result
        }

        fun onWcallCreateReturning(handle: Handle) = apply {
            every {
                calling
                    .wcall_create(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
            } calls { callArgs ->
                val readyHandler = callArgs.args[2] as ReadyHandler
                readyHandler.onReady(0, null)
                handle
            }
        }

        fun onWcallRecvMsgReturning(result: Int) = apply {
            every { calling.wcall_recv_msg(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns result
        }

        fun onWcallStartReturning(result: Int) = apply {
            every { calling.wcall_start(any(), any(), any(), any(), any(), any()) } returns result
        }

        fun onGetCallConversationTypeReturning(result: ConversationTypeCalling, isMeeting: Boolean = false) = apply {
            everySuspend { getCallConversationType(any()) } returns GetCallConversationTypeProvider.Result(result, isMeeting)
        }

        fun withCreateCallReturning() = apply {
            everySuspend {
                callRepository.createCall(any(), any(), any(), any(), any(), any(), any())
            } returns Unit
        }

        fun withFetchServerTimeReturning() = apply {
            everySuspend { callRepository.fetchServerTime() } returns Instant.parse("2022-03-30T16:36:00.000Z")
        }

        fun withCallMetadataReturning(conversationId: ConversationId, callMetadata: CallMetadata?) = apply {
            everySuspend { callRepository.getCallMetadata(conversationId) } returns callMetadata
        }

        fun arrange() = this to CallManagerImpl(
            calling = calling,
            callRepository = callRepository,
            currentClientIdProvider = currentClientIdProvider,
            selfConversationIdProvider = selfConversationIdProvider,
            userConfigRepository = userConfigRepository,
            messageSender = messageSender,
            kaliumDispatchers = kaliumTestDispatcher,
            federatedIdMapper = federatedIdMapper,
            qualifiedIdMapper = qualifiedIdMapper,
            videoStateChecker = videoStateChecker,
            callMapper = callMapper,
            getCallConversationType = getCallConversationType,
            conversationClientsInCallUpdater = conversationClientsInCallUpdater,
            epochInfoUpdater = epochInfoUpdater,
            networkStateObserver = networkStateObserver,
            kaliumConfigs = kaliumConfigs,
            mediaManagerService = mediaManagerService,
            flowManagerService = flowManagerService,
            createAndPersistRecentlyEndedCallMetadata = createAndPersistRecentlyEndedCallMetadata,
            selfUserId = selfUserId
        )

        init {
            onCurrentClientIdReturning(CLIENT_ID.right())
            onParseToFederatedIdReturning(selfUserId, selfUserId.toString())
            onParseToFederatedIdReturning(USER_ID, USER_ID.toString())
            onParseToFederatedIdReturning(CALL_CONV_ID, CALL_CONV_ID.toString())
            onWcallCreateReturning(BASE_HANDLE)
            onWcallRecvMsgReturning(0)
            onGetCallConversationTypeReturning(ConversationTypeCalling.Conference)
            withFetchServerTimeReturning()
        }
    }

    private companion object {
        val BASE_HANDLE = Handle(value = 0)
        val CLIENT_ID = ClientId(value = "clientId")
        val USER_ID = UserId(value = "userId", domain = "domainId")
        val CALL_CONV_ID = ConversationId(value = "value", domain = "domain")
        val CALL_CONTENT = MessageContent.Calling(value = "{\"type\": \"TYPE\"}", conversationId = CALL_CONV_ID)
        val CALL_MESSAGE = Message.Signaling(
            id = "id",
            content = CALL_CONTENT,
            conversationId = CALL_CONV_ID,
            date = Instant.parse("2022-03-30T15:36:00.000Z"),
            senderUserId = USER_ID,
            senderClientId = CLIENT_ID,
            status = Message.Status.Sent,
            isSelfMessage = false,
            expirationData = null
        )
        private val CALL_METADATA = CallMetadata(
            callerId = TestCall.CALLER_ID,
            isMuted = false,
            isCameraOn = false,
            isCbrEnabled = false,
            conversationName = null,
            conversationType = Conversation.Type.OneOnOne,
            callerName = null,
            callerTeamName = null,
            establishedTime = null,
            callStatus = CallStatus.INCOMING,
            protocol = Conversation.ProtocolInfo.Proteus
        )
    }
}
