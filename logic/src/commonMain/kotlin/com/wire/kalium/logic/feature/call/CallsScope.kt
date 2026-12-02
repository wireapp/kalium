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

package com.wire.kalium.logic.feature.call

import com.wire.kalium.logic.feature.call.usecase.SetCallHandRaisedUseCase
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.call.CallModerationActionsRepository
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.call.CallingParticipantsOrder
import com.wire.kalium.logic.data.call.CallingParticipantsOrderImpl
import com.wire.kalium.logic.data.call.InCallReactionsRepository
import com.wire.kalium.logic.data.call.ParticipantsFilterImpl
import com.wire.kalium.logic.data.call.ParticipantsOrderByNameImpl
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.call.usecase.AnswerCallUseCase
import com.wire.kalium.logic.feature.call.usecase.AnswerCallUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ConversationClientsInCallUpdater
import com.wire.kalium.logic.feature.call.usecase.EndCallOnConversationChangeUseCase
import com.wire.kalium.logic.feature.call.usecase.EndCallOnConversationChangeUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.EndCallResultListenerImpl
import com.wire.kalium.logic.feature.call.usecase.EndCallUseCase
import com.wire.kalium.logic.feature.call.usecase.EndCallUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.FlipToBackCameraUseCase
import com.wire.kalium.logic.feature.call.usecase.FlipToFrontCameraUseCase
import com.wire.kalium.logic.feature.call.usecase.GetCallConversationTypeProvider
import com.wire.kalium.logic.feature.call.usecase.GetIncomingCallsUseCase
import com.wire.kalium.logic.feature.call.usecase.GetIncomingCallsUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.IsCallRunningUseCase
import com.wire.kalium.logic.feature.call.usecase.IsEligibleToStartCallUseCase
import com.wire.kalium.logic.feature.call.usecase.IsEligibleToStartCallUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.IsLastCallClosedUseCase
import com.wire.kalium.logic.feature.call.usecase.IsLastCallClosedUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.MuteCallUseCase
import com.wire.kalium.logic.feature.call.usecase.MuteCallUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ObserveActiveCallsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveActiveCallsUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ObserveAskCallFeedbackUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveCallModerationActionsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveCallModerationActionsUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ObserveCallQualityDataUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveCallQualityDataUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ObserveConferenceCallingEnabledUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveConferenceCallingEnabledUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ObserveEndCallDueToConversationDegradationUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveEndCallDueToConversationDegradationUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ObserveEstablishedCallWithSortedParticipantsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveEstablishedCallWithSortedParticipantsUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ObserveEstablishedCallsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveEstablishedCallsUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ObserveInCallReactionsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveInCallReactionsUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ObserveJoinableCallsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveJoinableCallsUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ObserveLastActiveCallWithSortedParticipantsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveLastActiveCallWithSortedParticipantsUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ObserveOngoingAndIncomingCallsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveOngoingAndIncomingCallsUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ObserveOngoingCallsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveOngoingCallsUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ObserveOutgoingCallUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveOutgoingCallUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ObserveRecentlyEndedCallMetadataUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveRecentlyEndedCallMetadataUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ObserveSpeakerUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveStaleOpenCallsCleanupUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveStaleOpenCallsCleanupUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.RejectCallUseCase
import com.wire.kalium.logic.feature.call.usecase.RequestVideoStreamsUseCase
import com.wire.kalium.logic.feature.call.usecase.SetBackgroundUseCase
import com.wire.kalium.logic.feature.call.usecase.SetBackgroundUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.SetCallQualityIntervalUseCase
import com.wire.kalium.logic.feature.call.usecase.SetCallQualityIntervalUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.SetTestPreviewActiveUseCase
import com.wire.kalium.logic.feature.call.usecase.SetTestRemoteVideoStatesUseCase
import com.wire.kalium.logic.feature.call.usecase.SetTestVideoTypeUseCase
import com.wire.kalium.logic.feature.call.usecase.SetUIRotationUseCase
import com.wire.kalium.logic.feature.call.usecase.SetVideoPreviewUseCase
import com.wire.kalium.logic.feature.call.usecase.StartCallUseCase
import com.wire.kalium.logic.feature.call.usecase.TurnLoudSpeakerOffUseCase
import com.wire.kalium.logic.feature.call.usecase.TurnLoudSpeakerOnUseCase
import com.wire.kalium.logic.feature.call.usecase.UnMuteCallUseCase
import com.wire.kalium.logic.feature.call.usecase.UnMuteCallUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.UpdateConversationClientsForCurrentCallUseCase
import com.wire.kalium.logic.feature.call.usecase.UpdateConversationClientsForCurrentCallUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.observeAskCallFeedbackUseCase
import com.wire.kalium.logic.feature.call.usecase.video.SetVideoSendStateUseCase
import com.wire.kalium.logic.feature.call.usecase.video.UpdateVideoStateUseCase
import com.wire.kalium.logic.feature.user.ShouldAskCallFeedbackUseCase
import com.wire.kalium.logic.feature.user.UpdateNextTimeCallFeedbackUseCase
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.sync.SyncStateObserver
import com.wire.kalium.util.KaliumDispatcher
import com.wire.kalium.util.KaliumDispatcherImpl

@Suppress("LongParameterList")
public class CallsScope internal constructor(
    public val setHandRaised: SetCallHandRaisedUseCase,
    internal val callManager: Lazy<CallManager>,
    private val callBackgroundManager: CallBackgroundManager,
    private val callRepository: CallRepository,
    private val conversationRepository: ConversationRepository,
    private val userRepository: UserRepository,
    private val flowManagerService: FlowManagerService,
    private val mediaManagerService: MediaManagerService,
    private val syncStateObserver: Lazy<SyncStateObserver>,
    private val qualifiedIdMapper: QualifiedIdMapper,
    private val currentClientIdProvider: CurrentClientIdProvider,
    private val userConfigRepository: UserConfigRepository,
    private val conversationClientsInCallUpdater: ConversationClientsInCallUpdater,
    private val getCallConversationType: GetCallConversationTypeProvider,
    private val kaliumConfigs: KaliumConfigs,
    private val inCallReactionsRepository: InCallReactionsRepository,
    private val callModerationActionsRepository: CallModerationActionsRepository,
    private val selfUserId: UserId,
    internal val dispatcher: KaliumDispatcher = KaliumDispatcherImpl
) {

    public val allCallsWithSortedParticipants: ObserveEstablishedCallWithSortedParticipantsUseCase
        get() = ObserveEstablishedCallWithSortedParticipantsUseCaseImpl(callRepository, callingParticipantsOrder)

    public val establishedCall: ObserveEstablishedCallsUseCase
        get() = ObserveEstablishedCallsUseCaseImpl(
            callRepository = callRepository,
        )

    public val getIncomingCalls: GetIncomingCallsUseCase
        get() = GetIncomingCallsUseCaseImpl(
            callRepository = callRepository,
            conversationRepository = conversationRepository,
            userRepository = userRepository,
        )
    public val observeOutgoingCall: ObserveOutgoingCallUseCase
        get() = ObserveOutgoingCallUseCaseImpl(
            callRepository = callRepository
        )

    public val isCallRunning: IsCallRunningUseCase
        get() = IsCallRunningUseCase(
            callRepository = callRepository
        )

    public val observeOngoingCalls: ObserveOngoingCallsUseCase
        get() = ObserveOngoingCallsUseCaseImpl(
            callRepository = callRepository,
        )

    public val observeJoinableCalls: ObserveJoinableCallsUseCase
        get() = ObserveJoinableCallsUseCaseImpl(
            callRepository = callRepository,
        )

    internal val observeOngoingAndIncomingCalls: ObserveOngoingAndIncomingCallsUseCase by lazy {
        ObserveOngoingAndIncomingCallsUseCaseImpl(callRepository = callRepository)
    }

    public val observeEstablishedCallWithSortedParticipants: ObserveEstablishedCallWithSortedParticipantsUseCase
        get() = ObserveEstablishedCallWithSortedParticipantsUseCaseImpl(
            callRepository = callRepository,
            callingParticipantsOrder = callingParticipantsOrder
        )

    public val observeActiveCalls: ObserveActiveCallsUseCase
        get() = ObserveActiveCallsUseCaseImpl(
            callRepository = callRepository
        )

    public val startCall: StartCallUseCase
        get() = StartCallUseCase(
            callManager = callManager,
            syncStateObserver = syncStateObserver.value,
            callRepository = callRepository,
            answerCall = answerCall,
            getCallConversationType = getCallConversationType,
            kaliumConfigs = kaliumConfigs
        )

    public val answerCall: AnswerCallUseCase
        get() = AnswerCallUseCaseImpl(
            observeOngoingAndIncomingCalls,
            callManager,
            muteCall,
            kaliumConfigs
        )

    public val endCall: EndCallUseCase
        get() = EndCallUseCaseImpl(
            callManager = callManager,
            callRepository = callRepository,
            endCallListener = EndCallResultListenerImpl,
            shouldAskCallFeedback = shouldAskCallFeedback
        )

    public val endCallOnConversationChange: EndCallOnConversationChangeUseCase
        get() = EndCallOnConversationChangeUseCaseImpl(
            callRepository = callRepository,
            conversationRepository = conversationRepository,
            endCallUseCase = endCall,
            endCallListener = EndCallResultListenerImpl
        )

    internal val updateConversationClientsForCurrentCallUseCase: UpdateConversationClientsForCurrentCallUseCase
        get() = UpdateConversationClientsForCurrentCallUseCaseImpl(
            callRepository,
            conversationClientsInCallUpdater
        )

    public val rejectCall: RejectCallUseCase get() = RejectCallUseCase(callManager, callRepository, KaliumDispatcherImpl)

    public val muteCall: MuteCallUseCase get() = MuteCallUseCaseImpl(callManager, callRepository)

    public val unMuteCall: UnMuteCallUseCase get() = UnMuteCallUseCaseImpl(callManager, callRepository)

    public val updateVideoState: UpdateVideoStateUseCase get() = UpdateVideoStateUseCase(callRepository)
    public val setVideoSendState: SetVideoSendStateUseCase get() = SetVideoSendStateUseCase(callManager)

    public val setVideoPreview: SetVideoPreviewUseCase get() = SetVideoPreviewUseCase(flowManagerService)
    public val setUIRotation: SetUIRotationUseCase get() = SetUIRotationUseCase(flowManagerService)
    public val flipToFrontCamera: FlipToFrontCameraUseCase get() = FlipToFrontCameraUseCase(flowManagerService)
    public val flipToBackCamera: FlipToBackCameraUseCase get() = FlipToBackCameraUseCase(flowManagerService)

    public val setTestVideoType: SetTestVideoTypeUseCase get() = SetTestVideoTypeUseCase(callManager)
    public val setTestPreviewActive: SetTestPreviewActiveUseCase get() = SetTestPreviewActiveUseCase(callManager)
    public val setTestRemoteVideoStates: SetTestRemoteVideoStatesUseCase get() = SetTestRemoteVideoStatesUseCase(callManager)

    public val turnLoudSpeakerOff: TurnLoudSpeakerOffUseCase get() = TurnLoudSpeakerOffUseCase(mediaManagerService)

    public val turnLoudSpeakerOn: TurnLoudSpeakerOnUseCase get() = TurnLoudSpeakerOnUseCase(mediaManagerService)

    public val observeSpeaker: ObserveSpeakerUseCase get() = ObserveSpeakerUseCase(mediaManagerService)

    private val callingParticipantsOrder: CallingParticipantsOrder
        get() = CallingParticipantsOrderImpl(
            currentClientIdProvider = currentClientIdProvider,
            participantsFilter = ParticipantsFilterImpl(qualifiedIdMapper),
            participantsOrderByName = ParticipantsOrderByNameImpl(),
            selfUserId = selfUserId
        )

    public val isLastCallClosed: IsLastCallClosedUseCase get() = IsLastCallClosedUseCaseImpl(callRepository)

    public val requestVideoStreams: RequestVideoStreamsUseCase get() = RequestVideoStreamsUseCase(callManager, KaliumDispatcherImpl)

    public val isEligibleToStartCall: IsEligibleToStartCallUseCase
        get() = IsEligibleToStartCallUseCaseImpl(
            userConfigRepository,
            callRepository
        )

    public val observeConferenceCallingEnabled: ObserveConferenceCallingEnabledUseCase
        get() = ObserveConferenceCallingEnabledUseCaseImpl(userConfigRepository)

    public val observeEndCallDueToDegradationDialog: ObserveEndCallDueToConversationDegradationUseCase
        get() = ObserveEndCallDueToConversationDegradationUseCaseImpl(EndCallResultListenerImpl)
    public val observeAskCallFeedbackUseCase: ObserveAskCallFeedbackUseCase
        get() = observeAskCallFeedbackUseCase(EndCallResultListenerImpl)

    private val shouldAskCallFeedback: ShouldAskCallFeedbackUseCase by lazy {
        ShouldAskCallFeedbackUseCase(userConfigRepository)
    }

    public val updateNextTimeCallFeedback: UpdateNextTimeCallFeedbackUseCase by lazy {
        UpdateNextTimeCallFeedbackUseCase(userConfigRepository)
    }

    public val observeRecentlyEndedCallMetadata: ObserveRecentlyEndedCallMetadataUseCase
        get() = ObserveRecentlyEndedCallMetadataUseCaseImpl(
            callRepository = callRepository
        )

    public val observeInCallReactions: ObserveInCallReactionsUseCase
        get() = ObserveInCallReactionsUseCaseImpl(inCallReactionsRepository)

    public val observeLastActiveCallWithSortedParticipants: ObserveLastActiveCallWithSortedParticipantsUseCase
        get() = ObserveLastActiveCallWithSortedParticipantsUseCaseImpl(callRepository, callingParticipantsOrder)

    public val setBackground: SetBackgroundUseCase
        get() = SetBackgroundUseCaseImpl(callBackgroundManager = callBackgroundManager)

    public val observeCallQualityData: ObserveCallQualityDataUseCase
        get() = ObserveCallQualityDataUseCaseImpl(callRepository = callRepository)

    public val setCallQualityInterval: SetCallQualityIntervalUseCase
        get() = SetCallQualityIntervalUseCaseImpl(callManager = callManager, dispatchers = dispatcher)

    public val observeCallModerationActions: ObserveCallModerationActionsUseCase
        get() = ObserveCallModerationActionsUseCaseImpl(callModerationActionsRepository = callModerationActionsRepository)

    public val observeStaleOpenCallsCleanup: ObserveStaleOpenCallsCleanupUseCase
        get() = ObserveStaleOpenCallsCleanupUseCaseImpl(callRepository = callRepository)
}
