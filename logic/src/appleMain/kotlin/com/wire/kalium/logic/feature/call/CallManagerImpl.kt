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

@file:Suppress("konsist.useCasesShouldNotAccessNetworkLayerDirectly")

package com.wire.kalium.logic.feature.call

import com.wire.kalium.calling.AppleAvs
import com.wire.kalium.logger.AppleCallTrace
import com.wire.kalium.logger.CallTraceContext
import com.wire.kalium.logger.CallTraceEvent
import com.wire.kalium.logger.CallTraceResult
import com.wire.kalium.calling.AppleAvsBridge
import com.wire.kalium.calling.AppleAvsCallbacks
import com.wire.kalium.calling.CallClosedReason
import com.wire.kalium.calling.CallTypeCalling
import com.wire.kalium.calling.ConversationTypeCalling
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.foldToEitherWhileRight
import com.wire.kalium.common.functional.nullableFold
import com.wire.kalium.common.logger.callingLogger
import com.wire.kalium.logger.obfuscateId
import com.wire.kalium.logic.cache.SelfConversationIdProvider
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.call.CallActiveSpeakers
import com.wire.kalium.logic.data.call.CallClient
import com.wire.kalium.logic.data.call.CallClientList
import com.wire.kalium.logic.data.call.CallHelperImpl
import com.wire.kalium.logic.data.call.CallMetadata
import com.wire.kalium.logic.data.call.CallParticipants
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.call.CallStatus
import com.wire.kalium.logic.data.call.CallType
import com.wire.kalium.logic.data.call.ConversationTypeForCall
import com.wire.kalium.logic.data.call.EpochInfo
import com.wire.kalium.logic.data.call.Participant
import com.wire.kalium.logic.data.call.TestVideoType
import com.wire.kalium.logic.data.call.VideoState
import com.wire.kalium.logic.data.call.VideoStateChecker
import com.wire.kalium.logic.data.call.mapper.CallMapper
import com.wire.kalium.logic.data.call.mapper.ParticipantMapperImpl
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.FederatedIdMapper
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.network.tools.KtxSerializer
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.call.usecase.ConversationClientsInCallUpdater
import com.wire.kalium.logic.feature.call.usecase.CreateAndPersistRecentlyEndedCallMetadataUseCase
import com.wire.kalium.logic.feature.call.usecase.EpochInfoUpdater
import com.wire.kalium.logic.feature.call.usecase.GetCallConversationTypeProvider
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.sync.receiving.missedCallSource
import com.wire.kalium.logic.sync.receiving.incomingCallSource
import com.wire.kalium.logic.sync.receiving.IncomingCallReference
import com.wire.kalium.logic.util.ServerTimeHandler
import com.wire.kalium.logic.util.ServerTimeHandlerImpl
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.messaging.sending.MessageTarget
import com.wire.kalium.network.NetworkState
import com.wire.kalium.network.NetworkStateObserver
import com.wire.kalium.util.KaliumDispatcher
import com.wire.kalium.util.KaliumDispatcherImpl
import io.ktor.util.encodeBase64
import kotlinx.cinterop.COpaquePointer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

@Suppress("LongParameterList", "TooManyFunctions")
internal class CallManagerImpl internal constructor(
    private val callRepository: CallRepository,
    private val currentClientIdProvider: CurrentClientIdProvider,
    private val selfConversationIdProvider: SelfConversationIdProvider,
    private val messageSender: MessageSender,
    private val callMapper: CallMapper,
    private val federatedIdMapper: FederatedIdMapper,
    private val qualifiedIdMapper: QualifiedIdMapper,
    videoStateChecker: VideoStateChecker,
    private val conversationClientsInCallUpdater: ConversationClientsInCallUpdater,
    private val epochInfoUpdater: EpochInfoUpdater,
    private val networkStateObserver: NetworkStateObserver,
    private val getCallConversationType: GetCallConversationTypeProvider,
    private val userConfigRepository: UserConfigRepository,
    private val kaliumConfigs: KaliumConfigs,
    private val mediaManagerService: MediaManagerService,
    private val flowManagerService: FlowManagerService,
    private val createAndPersistRecentlyEndedCallMetadata: CreateAndPersistRecentlyEndedCallMetadataUseCase,
    private val selfUserId: UserId,
    private val serverTimeHandler: ServerTimeHandler = ServerTimeHandlerImpl(),
    kaliumDispatchers: KaliumDispatcher = KaliumDispatcherImpl,
    private val jsonDecoder: Json = KtxSerializer.json,
    private val avs: AppleAvsBridge = AppleAvs.bridge,
) : CallManager {
    private val tagWithUserId = "$TAG(${selfUserId.toLogString()})"
    private val job = SupervisorJob()
    private val callingReady = CompletableDeferred<Unit>(job)
    private val scope = CoroutineScope(job + kaliumDispatchers.io)
    private val participantMapper = ParticipantMapperImpl(videoStateChecker, callMapper, qualifiedIdMapper)
    private val callHelper = CallHelperImpl(userConfigRepository, callRepository)
    private val callbacks = AppleCallbacks()
    private var nativeHandle: UInt? = null
    private var nativeHandleCreationIncomplete = false
    private val teardownMutex = Mutex()
    private val deferredHandle: Deferred<UInt> = startHandleAsync()

    private val clientId: Deferred<ClientId> = scope.async(start = CoroutineStart.LAZY) {
        currentClientIdProvider().fold({ failure ->
            error("Cannot initialize iOS calling without self client id: $failure")
        }, {
            callingLogger.d("$tagWithUserId: clientId: $it")
            it
        })
    }

    private val initializeServerTimeOffsetJob: Deferred<Unit> = scope.async(start = CoroutineStart.LAZY) {
        callRepository.fetchServerTime()?.let { serverTime ->
            callingLogger.d("$tagWithUserId: Computing server time offset: $serverTime")
            serverTimeHandler.computeTimeOffset(serverTime.epochSeconds)
        } ?: callingLogger.w("$tagWithUserId: Failed to fetch server time for offset computation.")
    }

    private suspend fun ensureServerTimeOffsetComputed() {
        if (!initializeServerTimeOffsetJob.isCompleted && !initializeServerTimeOffsetJob.isCancelled) {
            initializeServerTimeOffsetJob.await()
        }
    }

    private fun startHandleAsync(): Deferred<UInt> = scope.async(start = CoroutineStart.LAZY) {
        launch {
            callingLogger.i("$tagWithUserId: Starting MediaManager")
            mediaManagerService.startMediaManager()
        }.join()
        launch {
            callingLogger.i("$tagWithUserId: Starting FlowManager")
            flowManagerService.startFlowManager()
        }.join()
        callingLogger.i("$tagWithUserId: Creating iOS AVS Handle")
        val selfClientId = clientId.await().value
        val nativeSelfUserId = federatedIdMapper.parseToFederatedId(selfUserId)
        AppleCallTrace.record(CallTraceEvent.ENGINE_CREATE, engineContext(), CallTraceResult.REQUESTED)
        nativeHandleCreationIncomplete = true
        avs.userHandle(
            selfUserId = nativeSelfUserId,
            selfClientId = selfClientId,
            callbacks = callbacks
        ).also {
            AppleCallTrace.record(
                CallTraceEvent.ENGINE_CREATE, engineContext(),
                if (it == null) CallTraceResult.FAILED else CallTraceResult.COMPLETED
            )
            nativeHandle = it
            nativeHandleCreationIncomplete = false
        } ?: error("Failed to create iOS AVS wcall user")
    }

    private suspend fun <T> withCalling(action: suspend (handle: UInt) -> T): T = action(deferredHandle.await())

    private var signalJournal: com.wire.kalium.logic.sync.receiving.CallSignalStore? = null
    private val signalGeneration = Uuid.random().toString()
    private var signalReplay: CallSignalReplay? = null

    @kotlin.concurrent.Volatile
    private var callHistorySyncLive = false

    private val callEffects = kotlinx.coroutines.channels.Channel<suspend () -> Unit>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    init {
        scope.launch {
            for (effect in callEffects) {
                try {
                    effect()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    AppleCallTrace.record(CallTraceEvent.CALLBACK_EFFECT, engineContext(), CallTraceResult.FAILED)
                }
            }
        }
    }

    override fun attachSignalJournal(journal: com.wire.kalium.logic.sync.receiving.CallSignalStore) {
        check(signalJournal == null)
        signalJournal = journal
        signalReplay = CallSignalReplay(journal, signalGeneration, ::submitSignal) { signal ->
            AppleCallTrace.record(
                CallTraceEvent.NATIVE_ENQUEUE,
                traceContext(ConversationId(signal.conversationValue, signal.conversationDomain)).withSignal(signal.id),
                CallTraceResult.STALE,
            )
        }
    }

    override suspend fun onCallingMessageReceived(message: Message.Signaling, content: MessageContent.Calling) {
        val target = if (message.isSelfMessage) content.conversationId ?: message.conversationId else message.conversationId
        val (type, _) = getCallConversationType(target)
        val journal = signalJournal
        if (journal == null) {
            if (!receiveSignal(message, content)) callingLogger.w("$tagWithUserId: AVS rejected a calling signal")
            return
        }
        journal.append(
            com.wire.kalium.logic.sync.receiving.ReceivedCallEvent(
            payload = content.value,
            conversationId = com.wire.kalium.persistence.dao.QualifiedIDEntity(target.value, target.domain),
            senderId = com.wire.kalium.persistence.dao.QualifiedIDEntity(message.senderUserId.value, message.senderUserId.domain),
            senderClientId = message.senderClientId.value,
            time = message.date,
            isGroup = type != ConversationTypeCalling.OneOnOne,
            isMLS = type == ConversationTypeCalling.ConferenceMls,
            messageId = message.id,
        )
        )
        replayPendingSignals()
    }

    override suspend fun replayPendingSignals() {
        // Signals are durable before replay, so a failed drain must not fail receiving or startup.
        // Pending signals stay in the journal for the next replay.
        try {
            signalReplay?.replay()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            callingLogger.e("$tagWithUserId: Unable to replay pending call signals", failure)
        }
    }

    override suspend fun reportCallHistorySyncState(isLive: Boolean) {
        callHistorySyncLive = isLive
        if (isLive) callEffects.send {
            if (callHistorySyncLive) signalJournal?.flushMissedCalls(selfUserId.toDao())
        }
    }

    override suspend fun replayIncomingCallSignals(callId: String) {
        checkNotNull(signalReplay) { "Call signal journal is unavailable" }.replayIncoming(callId)
        // Flush repository/presentation effects from callbacks already delivered during enqueue.
        val completed = CompletableDeferred<Unit>(job)
        callEffects.send { completed.complete(Unit) }
        completed.await()
    }

    private suspend fun submitSignal(signal: com.wire.kalium.logic.sync.receiving.CallSignalRecord) {
        val target = ConversationId(signal.conversationValue, signal.conversationDomain)
        val sender = UserId(signal.senderValue, signal.senderDomain)
        val content = MessageContent.Calling(signal.payload, target)
        val trace = traceContext(target).withSignal(signal.id)
        AppleCallTrace.record(CallTraceEvent.NATIVE_ENQUEUE, trace, CallTraceResult.REQUESTED)
        val received = try {
            receiveSignal(
                Message.Signaling(
                    id = signal.messageId, content = content, conversationId = target,
                    date = kotlin.time.Instant.fromEpochMilliseconds(signal.timeMillis), senderUserId = sender,
                    senderClientId = ClientId(signal.senderClientId), status = Message.Status.Sent,
                    isSelfMessage = sender == selfUserId, expirationData = null,
                ),
                content,
            )
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            AppleCallTrace.record(
                CallTraceEvent.NATIVE_ENQUEUE,
                trace,
                if (failure is CancellationException) CallTraceResult.CANCELLED else CallTraceResult.FAILED,
            )
            throw failure
        }
        if (!received) {
            // AVS rejects a payload it cannot decode, such as a newer message type. A retry would fail
            // the same way and hold back every later signal, so it counts as handled.
            callingLogger.w("$tagWithUserId: AVS rejected a calling signal; skipping it")
            AppleCallTrace.record(CallTraceEvent.NATIVE_ENQUEUE, trace, CallTraceResult.FAILED)
            return
        }
        AppleCallTrace.record(CallTraceEvent.NATIVE_ENQUEUE, trace, CallTraceResult.ACCEPTED)
    }

    private suspend fun receiveSignal(message: Message.Signaling, content: MessageContent.Calling) = withCalling { handle ->
        ensureServerTimeOffsetComputed()
        callingLogger.i("$tagWithUserId: onCallingMessageReceived called: { \"message\" : ${message.toLogString()}}")
        val targetConversationId = if (message.isSelfMessage) {
            content.conversationId ?: message.conversationId
        } else {
            message.conversationId
        }
        val (callConversationType, isMeeting) = getCallConversationType(targetConversationId)
        val type = callMapper.toConversationType(callConversationType)
        val received = avs.receiveCallingMessage(
            handle = handle,
            payload = content.value.encodeToByteArray(),
            currentTimeSeconds = serverTimeHandler.toServerTimestamp().toUInt(),
            messageTimeSeconds = message.date.epochSeconds.toUInt(),
            conversationId = federatedIdMapper.parseToFederatedId(targetConversationId),
            senderUserId = federatedIdMapper.parseToFederatedId(message.senderUserId),
            senderClientId = message.senderClientId.value,
            conversationType = callMapper.toConversationTypeCalling(type).avsValue,
            meeting = isMeeting
        )
        received
    }

    override suspend fun startCall(
        conversationId: ConversationId,
        callType: CallType,
        conversationTypeCalling: ConversationTypeCalling,
        isAudioCbr: Boolean,
        isMeeting: Boolean
    ) = traceCommand(CallTraceEvent.START, conversationId) { trace ->
        callingLogger.d("$tagWithUserId: starting call for conversationId: ${conversationId.toLogString()}..")
        var rowCreated = false
        var joinedMls = false
        try {
            // Obtain the account's handle before writing a row, so a failed engine
            // initialization leaves no STARTED call behind. Then wait for AVS readiness,
            // because AVS parks a START it receives before configuration is ready.
            val handle = deferredHandle.await()
            callingReady.await()

            callRepository.createCall(
                conversationId = conversationId,
                type = callMapper.toConversationType(conversationTypeCalling),
                status = CallStatus.STARTED,
                isMuted = false,
                isCameraOn = callType == CallType.VIDEO,
                isCbrEnabled = isAudioCbr,
                callerId = selfUserId
            )
            rowCreated = true

            val startAvs: suspend () -> Unit = {
                val result = avs.startCall(
                    handle = handle,
                    conversationId = federatedIdMapper.parseToFederatedId(conversationId),
                    callType = callMapper.toCallTypeCalling(callType).avsValue,
                    conversationType = conversationTypeCalling.avsValue,
                    audioCbr = isAudioCbr,
                    meeting = isMeeting
                )
                AppleCallTrace.record(
                    CallTraceEvent.AVS_START,
                    trace,
                    if (result == 0) CallTraceResult.ACCEPTED else CallTraceResult.FAILED,
                    code = result
                )
                if (result != 0) throw CallStartException("AVS rejected startup: $result")
                callingLogger.d("$tagWithUserId: wcall_start() called -> ${conversationId.toLogString()}")
            }

            if (callRepository.getCallMetadata(conversationId)?.protocol is Conversation.ProtocolInfo.MLS) {
                callRepository.joinMlsConference(
                    conversationId = conversationId,
                    onJoined = {
                        joinedMls = true
                        startAvs()
                    },
                    onEpochChange = { conversation, epochInfo -> updateEpochInfo(conversation, epochInfo) }
                ).fold({ throw CallStartException("MLS conference join failed: $it") }, {})
            } else {
                startAvs()
            }
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            if (failure is CancellationException) throw failure
            rollbackStartup(conversationId, rowCreated, joinedMls, failure)
            throw failure as? CallStartException ?: CallStartException("Call startup failed", failure)
        }
    }

    /**
     * AVS sends no close callback for a start it rejected, so the partial state
     * this attempt created is closed here.
     */
    private suspend fun rollbackStartup(conversationId: ConversationId, rowCreated: Boolean, joinedMls: Boolean, cause: Exception) {
        runCatching {
            if (rowCreated) callRepository.updateCallStatusById(conversationId, CallStatus.CLOSED)
            if (joinedMls) callRepository.leaveMlsConference(conversationId)
        }.onFailure(cause::addSuppressed)
    }

    override suspend fun answerCall(conversationId: ConversationId, isAudioCbr: Boolean, isVideoCall: Boolean) = traceCommand(
        CallTraceEvent.ANSWER,
        conversationId
    ) { trace ->
        withCalling { handle ->
            callingLogger.d("$tagWithUserId: answering call for conversationId: ${conversationId.toLogString()}..")
            val callType = if (isVideoCall) CallTypeCalling.VIDEO else CallTypeCalling.AUDIO
            val answerAvs = suspend {
                val result = avs.answerCall(
                    handle = handle,
                    conversationId = federatedIdMapper.parseToFederatedId(conversationId),
                    callType = callType.avsValue,
                    audioCbr = isAudioCbr
                )
                AppleCallTrace.record(
                    CallTraceEvent.AVS_ANSWER,
                    trace,
                    if (result == 0) CallTraceResult.ACCEPTED else CallTraceResult.FAILED,
                    code = result
                )
                check(result == 0) { "AVS rejected Answer: $result" }
                callingLogger.i("$tagWithUserId: wcall_answer() called -> ${conversationId.toLogString()}")
            }

            if (callRepository.getCallMetadata(conversationId)?.protocol is Conversation.ProtocolInfo.MLS) {
                callRepository.joinMlsConference(
                    conversationId = conversationId,
                    onJoined = answerAvs,
                    onEpochChange = { conversation, epochInfo -> updateEpochInfo(conversation, epochInfo) }
                ).fold({ error("MLS conference join failed: $it") }, {})
            } else {
                answerAvs()
            }
            Unit
        }
    }

    private val pendingLeaves = MutableStateFlow(emptyMap<ConversationId, CompletableDeferred<Either<CoreFailure, Unit>>>())

    internal fun registerMlsGroupLeave(conversationId: ConversationId): CompletableDeferred<Either<CoreFailure, Unit>>? {
        val metadata = callRepository.getCallMetadata(conversationId) ?: return null
        if (metadata.conversationType !is Conversation.Type.Group || metadata.protocol !is Conversation.ProtocolInfo.MLS) return null
        val completion = CompletableDeferred<Either<CoreFailure, Unit>>(job)
        try {
            pendingLeaves.update { current ->
                check(conversationId !in current) { "MLS leave already pending" }
                current + (conversationId to completion)
            }
        } catch (failure: Exception) {
            completion.cancel()
            throw failure
        }
        completion.invokeOnCompletion {
            pendingLeaves.update { current ->
                if (current[conversationId] === completion) current - conversationId else current
            }
        }
        return completion
    }

    override suspend fun endCall(conversationId: ConversationId) = traceCommand(CallTraceEvent.END, conversationId) {
        withCalling { handle ->
            callingLogger.d("$tagWithUserId: endCall -> ${conversationId.toLogString()}")
            avs.endCall(handle, federatedIdMapper.parseToFederatedId(conversationId))
            Unit
        }
    }

    override suspend fun rejectCall(conversationId: ConversationId) = traceCommand(CallTraceEvent.REJECT, conversationId) {
        withCalling { handle ->
            callingLogger.d("$tagWithUserId: rejectCall -> ${conversationId.toLogString()}")
            avs.rejectCall(handle, federatedIdMapper.parseToFederatedId(conversationId))
            Unit
        }
    }

    override suspend fun muteCall(shouldMute: Boolean) = withCalling { handle ->
        avs.setMute(handle, shouldMute)
        callingLogger.d("$tagWithUserId: wcall_set_mute() called")
        Unit
    }

    override suspend fun setVideoSendState(conversationId: ConversationId, videoState: VideoState) = withCalling { handle ->
        val videoStateCalling = callMapper.toVideoStateCalling(videoState)
        avs.setVideoSendState(handle, federatedIdMapper.parseToFederatedId(conversationId), videoStateCalling.avsValue)
        Unit
    }

    override suspend fun requestVideoStreams(conversationId: ConversationId, callClients: CallClientList) = withCalling { handle ->
        val clients = callClients.clients.map { callClient ->
            CallClient(
                userId = federatedIdMapper.parseToFederatedId(callClient.userId),
                clientId = callClient.clientId,
                isMemberOfSubconversation = callClient.isMemberOfSubconversation,
                quality = callClient.quality
            )
        }
        avs.requestVideoStreams(
            handle = handle,
            conversationId = federatedIdMapper.parseToFederatedId(conversationId),
            mode = DEFAULT_REQUEST_VIDEO_STREAMS_MODE,
            json = CallClientList(clients).toJsonString()
        )
        Unit
    }

    override suspend fun updateEpochInfo(conversationId: ConversationId, epochInfo: EpochInfo) = withCalling { handle ->
        callingLogger.d("$tagWithUserId: wcall_set_epoch_info() called -> ${conversationId.toLogString()} epoch=${epochInfo.epoch}")
        avs.setEpochInfo(
            handle = handle,
            conversationId = federatedIdMapper.parseToFederatedId(conversationId),
            epoch = epochInfo.epoch.toUInt(),
            clientsJson = epochInfo.members.toJsonString(),
            keyBase64 = epochInfo.sharedSecret.encodeBase64()
        )
        Unit
    }

    override suspend fun updateConversationClients(conversationId: ConversationId, clients: String) {
        // AVS uses this list for client-targeted signaling before an MLS client joins the call.
        // Epoch information is supplied separately after the conference subconversation is available.
        withCalling { handle ->
            avs.setClientsForConversation(handle, federatedIdMapper.parseToFederatedId(conversationId), clients)
        }
    }

    override suspend fun reportProcessNotifications(isStarted: Boolean) = withCalling { handle ->
        avs.processNotifications(handle, isStarted)
        Unit
    }

    override suspend fun setTestVideoType(testVideoType: TestVideoType) {
        callingLogger.w("Calls partially supported on iOS: setTestVideoType ignored")
    }

    override suspend fun setTestPreviewActive(shouldEnable: Boolean) {
        callingLogger.w("Calls partially supported on iOS: setTestPreviewActive ignored")
    }

    override suspend fun setTestRemoteVideoStates(conversationId: ConversationId, participants: List<Participant>) {
        callingLogger.w("Calls partially supported on iOS: setTestRemoteVideoStates ignored")
    }

    override suspend fun setBackground(background: Boolean) = withCalling { handle ->
        avs.setBackground(handle, background)
        Unit
    }

    override suspend fun setNetworkQualityInterval(intervalInSeconds: Int) = withCalling { handle ->
        avs.setNetworkQualityInterval(handle, callbacks, intervalInSeconds)
        Unit
    }

    override suspend fun cancelJobs() {
        teardownMutex.withLock {
            // Creation may return a native handle even when cancellation wins the Deferred result.
            // Joining publishes nativeHandle before teardown; never rely on getCompleted()/await().
            job.cancelAndJoin()
            check(!nativeHandleCreationIncomplete) {
                "AVS handle creation did not finish; retain account ownership until process exit"
            }
            nativeHandle?.let {
                AppleCallTrace.record(CallTraceEvent.ENGINE_RELEASE, engineContext(), CallTraceResult.REQUESTED)
                avs.releaseUserHandle(it)
                AppleCallTrace.record(CallTraceEvent.ENGINE_RELEASE, engineContext(), CallTraceResult.COMPLETED)
                nativeHandle = null
            }
        }
    }

    private inner class AppleCallbacks : AppleAvsCallbacks {
        override fun onReady(version: Int) {
            callingLogger.i("$tagWithUserId: readyHandler; version=$version")
            onCallingReady()
        }

        override fun onLog(level: Int, message: String) {
            when (level) {
                AVS_LOG_DEBUG_LEVEL -> callingLogger.d("[AVS] $message")
                AVS_LOG_INFO_LEVEL -> callingLogger.i("[AVS] $message")
                AVS_LOG_WARNING_LEVEL -> callingLogger.w("[AVS] $message")
                AVS_LOG_ERROR_LEVEL -> callingLogger.e("[AVS] $message")
            }
        }

        override fun onSend(
            context: COpaquePointer?,
            conversationId: String?,
            selfUserId: String?,
            selfClientId: String?,
            targetRecipientsJson: String?,
            clientIdDestination: String?,
            data: ByteArray,
            transient: Boolean,
            myClientsOnly: Boolean
        ): Int {
            callingLogger.i("[OnSendOTR/iOS] -> ConversationId: ${conversationId?.obfuscateId()}")
            if (conversationId == null || selfUserId == null || selfClientId == null) return AvsCallBackError.INVALID_ARGUMENT.value
            return try {
                val messageTarget = if (myClientsOnly) {
                    CallingMessageTarget.Self
                } else {
                    val specificTarget = targetRecipientsJson?.let { recipientsJson ->
                        callMapper.toClientMessageTarget(jsonDecoder.decodeFromString<CallClientList>(recipientsJson))
                    } ?: MessageTarget.Conversation()
                    CallingMessageTarget.HostConversation(specificTarget)
                }
                enqueueCallingMessage(
                    context = context,
                    callHostConversationId = qualifiedIdMapper.fromStringToQualifiedID(conversationId),
                    messageString = data.decodeToString(),
                    avsSelfUserId = qualifiedIdMapper.fromStringToQualifiedID(selfUserId),
                    avsSelfClientId = ClientId(selfClientId),
                    messageTarget = messageTarget
                )
                AvsCallBackError.NONE.value
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                callingLogger.e("[OnSendOTR/iOS] -> Error Exception: $e")
                AvsCallBackError.COULD_NOT_DECODE_ARGUMENT.value
            }
        }

        override fun onSftRequest(context: COpaquePointer?, url: String?, data: ByteArray): Int {
            if (url == null) return AvsCallBackError.INVALID_ARGUMENT.value
            scope.launch {
                val connected = withTimeoutOrNull(DEFAULT_WAIT_UNTIL_CONNECTED_TIMEOUT) {
                    networkStateObserver.observeNetworkState().firstOrNull { it is NetworkState.ConnectedWithInternet }
                } != null
                if (!connected) {
                    avs.respondToSft(deferredHandle.await(), AvsSFTError.NO_RESPONSE_DATA.value, byteArrayOf(), context)
                    return@launch
                }
                val dataString = data.decodeToString()
                val responseData = callRepository.connectToSFT(url = url, data = dataString)
                    .nullableFold(
                        { null },
                        { it }
                    ) ?: byteArrayOf()
                val error = if (responseData.isEmpty()) AvsSFTError.NO_RESPONSE_DATA.value else AvsSFTError.NONE.value
                avs.respondToSft(deferredHandle.await(), error, responseData, context)
            }
            return AvsCallBackError.NONE.value
        }

        override fun onIncomingCall(
            conversationId: String?,
            messageTime: UInt,
            userId: String?,
            clientId: String?,
            video: Boolean,
            shouldRing: Boolean,
            conversationType: Int
        ) {
            if (conversationId == null || userId == null) return
            callingLogger.i(
                "[OnIncomingCall/iOS] -> ConversationId: ${conversationId.obfuscateId()}" +
                        " | UserId: ${userId.obfuscateId()} | shouldRing: $shouldRing | type: $conversationType"
            )
            val mappedConversationType = callMapper.fromIntToConversationType(conversationType)
            val isMuted = setOf(ConversationTypeForCall.Conference, ConversationTypeForCall.ConferenceMls).contains(mappedConversationType)
            val status = if (shouldRing) CallStatus.INCOMING else CallStatus.STILL_ONGOING
            val trace = callbackTraceContext(conversationId)
            AppleCallTrace.record(CallTraceEvent.AVS_INCOMING, trace, flag = shouldRing)
            callEffects.trySend {
                val target = qualifiedIdMapper.fromStringToQualifiedID(conversationId)
                val caller = qualifiedIdMapper.fromStringToQualifiedID(userId)
                callRepository.createCall(
                    conversationId = qualifiedIdMapper.fromStringToQualifiedID(conversationId),
                    status = status,
                    callerId = qualifiedIdMapper.fromStringToQualifiedID(userId),
                    isMuted = isMuted,
                    isCameraOn = video,
                    type = mappedConversationType,
                    isCbrEnabled = kaliumConfigs.forceConstantBitrateCalls
                )
                val presentation = signalJournal?.incoming(
                    IncomingCallReference(target.toDao(), caller.toDao(), clientId, messageTime.toLong()),
                    shouldRing,
                    video,
                    signalGeneration
                )
                AppleCallTrace.record(
                    CallTraceEvent.AVS_INCOMING,
                    trace.withSignal(presentation?.id),
                    CallTraceResult.COMPLETED,
                    flag = shouldRing,
                )
            }
        }

        override fun onMissedCall(conversationId: String?, messageTime: UInt, userId: String?, video: Boolean) {
            if (conversationId == null || userId == null) return
            callEffects.trySend {
                val journal = signalJournal ?: return@trySend
                val conversation = qualifiedIdMapper.fromStringToQualifiedID(conversationId)
                val caller = qualifiedIdMapper.fromStringToQualifiedID(userId)
                val source = journal.signals().incomingCallSource(
                    IncomingCallReference(conversation.toDao(), caller.toDao(), null, messageTime.toLong())
                ) ?: return@trySend
                journal.deferMissedCall(source.missedCallSource(), selfUserId.toDao()) { callHistorySyncLive }
            }
        }

        override fun onAnsweredCall(conversationId: String?) {
            if (conversationId == null) return
            AppleCallTrace.record(CallTraceEvent.AVS_ANSWERED, callbackTraceContext(conversationId))
            callEffects.trySend {
                callRepository.updateCallStatusById(qualifiedIdMapper.fromStringToQualifiedID(conversationId), CallStatus.ANSWERED)
            }
        }

        override fun onEstablishedCall(conversationId: String?, userId: String?, clientId: String?) {
            if (conversationId == null) return
            AppleCallTrace.record(CallTraceEvent.AVS_ESTABLISHED, callbackTraceContext(conversationId))
            callEffects.trySend {
                callRepository.updateCallStatusById(qualifiedIdMapper.fromStringToQualifiedID(conversationId), CallStatus.ESTABLISHED)
            }
        }

        override fun onClosedCall(reason: Int, conversationId: String?, messageTime: UInt, userId: String?, clientId: String?) {
            if (conversationId == null) return
            handleClosedCall(reason, conversationId)
        }

        override fun onMetrics(conversationId: String?, metricsJson: String?) {
            callingLogger.i("$tagWithUserId: Calling metrics: $metricsJson")
        }

        override fun onConfigRequest(handle: UInt, context: COpaquePointer?): Int {
            scope.launch {
                callRepository.getCallConfigResponse(limit = null).fold({
                    callingLogger.w("[OnConfigRequest/iOS] - Error: $it")
                    avs.updateConfig(handle, 1, "")
                }, { config ->
                    avs.updateConfig(handle, 0, kaliumConfigs.callConfigTransformer?.invoke(config) ?: config)
                })
            }
            return AvsCallBackError.NONE.value
        }

        override fun onAudioCbrChanged(userId: String?, clientId: String?, enabled: Boolean) {
            scope.launch { callRepository.updateIsCbrEnabled(enabled) }
        }

        override fun onVideoStateChanged(conversationId: String?, userId: String?, clientId: String?, state: Int) {
            callingLogger.i(
                "[onVideoReceiveStateChanged/iOS] - conversationId: ${conversationId?.obfuscateId()}" +
                        " | userId: ${userId?.obfuscateId()} clientId: ${clientId?.obfuscateId()} | state: $state"
            )
        }

        override fun onParticipantChanged(conversationId: String?, data: String?) {
            if (conversationId == null || data == null) return
            scope.launch { handleParticipantsChanged(conversationId, data) }
        }

        override fun onNetworkQualityChanged(conversationId: String?, userId: String?, clientId: String?, qualityInfoJson: String?) {
            if (conversationId == null || qualityInfoJson == null) return
            val callQualityData = jsonDecoder.decodeFromString<com.wire.kalium.logic.data.call.CallQualityData>(qualityInfoJson)
            callRepository.updateCallQualityData(qualifiedIdMapper.fromStringToQualifiedID(conversationId), callQualityData)
        }

        override fun onRequestNewEpoch(handle: UInt, conversationId: String?) {
            if (conversationId == null) return
            scope.launch { epochInfoUpdater(qualifiedIdMapper.fromStringToQualifiedID(conversationId)) }
        }

        override fun onClientsRequest(handle: UInt, conversationId: String?) {
            if (conversationId == null) return
            scope.launch {
                val conversationIdWithDomain = qualifiedIdMapper.fromStringToQualifiedID(conversationId)
                conversationClientsInCallUpdater(conversationIdWithDomain)
                epochInfoUpdater(conversationIdWithDomain)
            }
        }

        override fun onActiveSpeakersChanged(handle: UInt, conversationId: String?, data: String?) {
            if (conversationId == null || data == null) return
            val callActiveSpeakers = jsonDecoder.decodeFromString<CallActiveSpeakers>(data)
            val activeSpeakers = callActiveSpeakers.activeSpeakers.filter { activeSpeaker ->
                activeSpeaker.audioLevel > 0 || activeSpeaker.audioLevelNow > 0
            }.groupBy({ qualifiedIdMapper.fromStringToQualifiedID(it.userId) }) { it.clientId }
            callRepository.updateParticipantsActiveSpeaker(qualifiedIdMapper.fromStringToQualifiedID(conversationId), activeSpeakers)
        }

        override fun onMuteStateChanged(isMuted: Boolean) {
            scope.launch {
                callRepository.establishedCallsFlow().first().firstOrNull()?.conversationId?.let {
                    callRepository.updateIsMutedById(it, isMuted)
                }
            }
        }
    }

    private fun enqueueCallingMessage(
        context: COpaquePointer?,
        callHostConversationId: ConversationId,
        messageString: String,
        avsSelfUserId: UserId,
        avsSelfClientId: ClientId,
        messageTarget: CallingMessageTarget
    ) {
        val trace = traceContext(callHostConversationId, Uuid.random().toString())
        AppleCallTrace.record(CallTraceEvent.SIGNAL_SEND, trace, CallTraceResult.REQUESTED)
        scope.launch {
            val transportConversationIds = when (messageTarget) {
                is CallingMessageTarget.Self -> selfConversationIdProvider()
                is CallingMessageTarget.HostConversation -> Either.Right(listOf(callHostConversationId))
            }
            val result = transportConversationIds.flatMap { conversations ->
                conversations.foldToEitherWhileRight(Unit) { transportConversationId, _ ->
                    sendCallingMessage(
                        callHostConversationId = callHostConversationId,
                        userId = avsSelfUserId,
                        clientId = avsSelfClientId,
                        data = messageString,
                        messageTarget = messageTarget.specificTarget,
                        transportConversationId = transportConversationId
                    )
                }
            }
            val (code, message) = when (result) {
                is Either.Right -> AVS_SEND_SUCCESS_STATUS_CODE to ""
                is Either.Left -> AVS_SEND_FAILURE_STATUS_CODE to "Couldn't send Calling Message"
            }
            AppleCallTrace.record(
                CallTraceEvent.SIGNAL_SEND,
                trace,
                if (result is Either.Right) CallTraceResult.COMPLETED else CallTraceResult.FAILED,
                code = code
            )
            avs.respondToSend(deferredHandle.await(), code, message, context)
        }
    }

    private suspend fun sendCallingMessage(
        callHostConversationId: ConversationId,
        userId: UserId,
        clientId: ClientId,
        data: String,
        messageTarget: MessageTarget,
        transportConversationId: ConversationId
    ) = messageSender.sendMessage(
        Message.Signaling(
            id = Uuid.random().toString(),
            content = MessageContent.Calling(data, callHostConversationId),
            conversationId = transportConversationId,
            date = kotlin.time.Clock.System.now(),
            senderUserId = userId,
            senderClientId = clientId,
            status = Message.Status.Sent,
            isSelfMessage = true,
            expirationData = null
        ),
        messageTarget
    )

    private suspend fun handleParticipantsChanged(conversationId: String, data: String) {
        val participantsChange = jsonDecoder.decodeFromString<CallParticipants>(data)
        val conversationIdWithDomain = qualifiedIdMapper.fromStringToQualifiedID(conversationId)
        val participants = participantsChange.members.map { member ->
            participantMapper.fromCallMemberToParticipantMinimized(member)
        }
        if (callHelper.shouldEndSFTOneOnOneCall(conversationIdWithDomain, participants)) {
            endCall(conversationIdWithDomain)
        }
        callRepository.updateCallParticipants(conversationIdWithDomain, participants)
    }

    private fun handleClosedCall(reason: Int, conversationId: String) {
        val avsReason = CallClosedReason.fromInt(reason)
        val conversationIdWithDomain = qualifiedIdMapper.fromStringToQualifiedID(conversationId)

        val closeContext = traceContext(conversationIdWithDomain, Uuid.random().toString())
        // Cleanup below can wait (e.g. MLS leave) while a newer call's signals are submitted to this engine.
        val closedAt = Clock.System.now().toEpochMilliseconds()
        AppleCallTrace.record(CallTraceEvent.AVS_CLOSED, closeContext, code = reason)
        val completion = pendingLeaves.value[conversationIdWithDomain]
        callEffects.trySend {
            try {
                val result = applyClosedCall(conversationIdWithDomain, avsReason, reason, closeContext, closedAt)
                completion?.complete(checkNotNull(result) { "Expected MLS conference metadata" })
            } catch (failure: Exception) {
                completion?.completeExceptionally(failure)
                throw failure
            }
        }
    }

    private suspend fun applyClosedCall(
        conversationIdWithDomain: ConversationId,
        avsReason: CallClosedReason,
        reason: Int,
        closeContext: CallTraceContext,
        closedAt: Long,
    ): Either<CoreFailure, Unit>? {
        var leaveResult: Either<CoreFailure, Unit>? = null
        var callContinues = false
        var effectsCompleted = false
        try {
            val callMetadata = callRepository.getCallMetadata(conversationIdWithDomain)
            val isConnectedToInternet = networkStateObserver.observeNetworkState().value == NetworkState.ConnectedWithInternet
            val callStatus = getCallStatusFromCloseReason(avsReason, callMetadata?.conversationType)
            callContinues = callStatus == CallStatus.STILL_ONGOING

            if (avsReason == CallClosedReason.ANSWERED_ELSEWHERE) {
                callRepository.updateIsAnsweredElsewhere(conversationIdWithDomain)
            }

            if (isConnectedToInternet &&
                avsReason != CallClosedReason.ANSWERED_ELSEWHERE &&
                shouldPersistMissedCall(callMetadata, callStatus)
            ) {
                persistMissedCall(conversationIdWithDomain)
            }

            val shouldUpdateCallStatus = if (callMetadata?.conversationType == Conversation.Type.OneOnOne) {
                when (callMetadata.callStatus) {
                    CallStatus.MISSED,
                    CallStatus.REJECTED,
                    CallStatus.CLOSED -> false
                    else -> true
                }
            } else {
                true
            }

            if (shouldUpdateCallStatus) {
                callRepository.updateCallStatusById(conversationIdWithDomain, callStatus)
            }
            if (callMetadata?.protocol is Conversation.ProtocolInfo.MLS) {
                leaveResult = callRepository.leaveMlsConference(conversationIdWithDomain)
            }
            createAndPersistRecentlyEndedCallMetadata(conversationIdWithDomain, reason)
            effectsCompleted = leaveResult !is Either.Left
        } finally {
            // A group call that continues keeps its signals, so Join comes back after a restart.
            // Stop presentation even on failure, but keep signals until all effects have succeeded.
            val endedId = signalJournal?.closed(
                conversationIdWithDomain.value,
                conversationIdWithDomain.domain,
                reason,
                handledBy = signalGeneration.takeIf { effectsCompleted && !callContinues && callHistorySyncLive },
                handledBeforeMillis = closedAt,
            )
            if (endedId != null) AppleCallTrace.record(
                CallTraceEvent.JOURNAL_CLOSED,
                closeContext.withSignal(endedId),
                code = reason,
            )
        }
        return leaveResult
    }

    private suspend fun persistMissedCall(conversation: ConversationId) {
        val journal = signalJournal
        if (journal == null) {
            callRepository.persistMissedCall(conversation)
            return
        }
        val presentation = journal.presentations().lastOrNull {
            it.conversationValue == conversation.value && it.conversationDomain == conversation.domain
        }
        val source = presentation?.missedCallSource ?: journal.signals()
            .firstOrNull { it.id == presentation?.id }?.missedCallSource()
        if (source != null) journal.deferMissedCall(source, selfUserId.toDao()) { callHistorySyncLive }
    }

    private fun shouldPersistMissedCall(callMetadata: CallMetadata?, callStatus: CallStatus): Boolean = when {
        callMetadata?.conversationType == Conversation.Type.Group.Meeting -> false
        callStatus == CallStatus.MISSED -> true
        callStatus == CallStatus.CLOSED -> callMetadata?.let { metadata ->
            metadata.establishedTime == null && !metadata.callAnsweredElsewhere &&
                    metadata.callStatus != CallStatus.CLOSED_INTERNALLY &&
                    metadata.callStatus != CallStatus.REJECTED &&
                    metadata.callStatus != CallStatus.STARTED
        } ?: false
        else -> false
    }

    private fun getCallStatusFromCloseReason(reason: CallClosedReason, conversationType: Conversation.Type?): CallStatus = when (reason) {
        CallClosedReason.ANSWERED_ELSEWHERE -> when (conversationType) {
            is Conversation.Type.Group -> CallStatus.STILL_ONGOING
            else -> CallStatus.CLOSED
        }

        CallClosedReason.STILL_ONGOING -> CallStatus.STILL_ONGOING
        CallClosedReason.CANCELLED -> CallStatus.MISSED
        CallClosedReason.REJECTED -> CallStatus.REJECTED
        else -> CallStatus.CLOSED
    }

    private fun onCallingReady() {
        AppleCallTrace.record(CallTraceEvent.ENGINE_READY, engineContext())
        callingReady.complete(Unit)
        callingLogger.i("$tagWithUserId: iOS calling ready")
    }

    internal suspend fun waitUntilInitialized() {
        deferredHandle.await()
    }

    private fun engineContext() = CallTraceContext(engine = signalGeneration)

    // Diagnostic lookup must not move parsing failures out of the callback effect's error boundary.
    private fun callbackTraceContext(conversation: String): CallTraceContext =
        runCatching {
            traceContext(
            qualifiedIdMapper.fromStringToQualifiedID(conversation),
            Uuid.random().toString()
        )
        }.getOrElse { engineContext() }

    private fun traceContext(conversation: ConversationId, operation: String? = null) =
        AppleCallTraceBindings.context(selfUserId, conversation, signalGeneration, operation)

    private suspend fun <T> traceCommand(event: CallTraceEvent, conversation: ConversationId, action: suspend (CallTraceContext) -> T): T {
        val context = traceContext(conversation, Uuid.random().toString())
        AppleCallTrace.record(event, context, CallTraceResult.REQUESTED)
        return try {
            action(context).also { AppleCallTrace.record(event, context, CallTraceResult.COMPLETED) }
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            AppleCallTrace.record(
                event,
                context,
                if (failure is CancellationException) CallTraceResult.CANCELLED else CallTraceResult.FAILED
            )
            throw failure
        }
    }

    private sealed interface CallingMessageTarget {
        val specificTarget: MessageTarget

        data object Self : CallingMessageTarget {
            override val specificTarget: MessageTarget = MessageTarget.Conversation()
        }

        data class HostConversation(override val specificTarget: MessageTarget = MessageTarget.Conversation()) : CallingMessageTarget
    }

    internal companion object {
        private const val DEFAULT_REQUEST_VIDEO_STREAMS_MODE = 0
        private const val AVS_SEND_SUCCESS_STATUS_CODE = 200
        private const val AVS_SEND_FAILURE_STATUS_CODE = 400
        private const val AVS_LOG_DEBUG_LEVEL = 0
        private const val AVS_LOG_INFO_LEVEL = 1
        private const val AVS_LOG_WARNING_LEVEL = 2
        private const val AVS_LOG_ERROR_LEVEL = 3
        private const val TAG = "CallManager"
        private val DEFAULT_WAIT_UNTIL_CONNECTED_TIMEOUT = 15.seconds
    }
}

private suspend fun com.wire.kalium.logic.sync.receiving.CallSignalStore.deferMissedCall(
    source: com.wire.kalium.logic.sync.receiving.MissedCallSource,
    self: com.wire.kalium.persistence.dao.QualifiedIDEntity,
    syncLive: () -> Boolean,
) {
    deferMissedCall(source)
    if (syncLive()) flushMissedCalls(self)
}
