/*
 * Wire
 * Copyright (C) 2026 Wire Swiss GmbH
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
package com.wire.kalium.logic.di.account

import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.call.CallingParticipantsOrder
import com.wire.kalium.logic.data.call.CallingParticipantsOrderImpl
import com.wire.kalium.logic.data.call.ParticipantsFilter
import com.wire.kalium.logic.data.call.ParticipantsFilterImpl
import com.wire.kalium.logic.data.call.ParticipantsOrderByName
import com.wire.kalium.logic.data.call.ParticipantsOrderByNameImpl
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.call.CallManager
import com.wire.kalium.logic.feature.call.FlowManagerService
import com.wire.kalium.logic.feature.call.MediaManagerService
import com.wire.kalium.logic.feature.call.usecase.AnswerCallUseCase
import com.wire.kalium.logic.feature.call.usecase.AnswerCallUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.EndCallOnConversationChangeUseCase
import com.wire.kalium.logic.feature.call.usecase.EndCallOnConversationChangeUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.EndCallResultListener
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
import com.wire.kalium.logic.feature.call.usecase.SetCallHandRaisedUseCase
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
import com.wire.kalium.logic.feature.call.usecase.observeAskCallFeedbackUseCase
import com.wire.kalium.logic.feature.call.usecase.video.SetVideoSendStateUseCase
import com.wire.kalium.logic.feature.call.usecase.video.UpdateVideoStateUseCase
import com.wire.kalium.logic.feature.user.ShouldAskCallFeedbackUseCase
import com.wire.kalium.logic.feature.user.UpdateNextTimeCallFeedbackUseCase
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.sync.SyncStateObserver
import com.wire.kalium.messaging.sending.MessageSender
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import kotlinx.coroutines.CoroutineScope
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The use cases of `CallsScope`. */
@BindingContainer
internal interface CallUseCaseBindings {
    @Binds val CallingParticipantsOrderImpl.bind: CallingParticipantsOrder
    @Binds val ParticipantsFilterImpl.bind: ParticipantsFilter
    @Binds val ParticipantsOrderByNameImpl.bind: ParticipantsOrderByName
    @Binds val AnswerCallUseCaseImpl.bind: AnswerCallUseCase
    @Binds val EndCallUseCaseImpl.bind: EndCallUseCase
    @Binds val EndCallOnConversationChangeUseCaseImpl.bind: EndCallOnConversationChangeUseCase
    @Binds val MuteCallUseCaseImpl.bind: MuteCallUseCase
    @Binds val UnMuteCallUseCaseImpl.bind: UnMuteCallUseCase
    @Binds val SetBackgroundUseCaseImpl.bind: SetBackgroundUseCase
    @Binds val GetIncomingCallsUseCaseImpl.bind: GetIncomingCallsUseCase
    @Binds val IsEligibleToStartCallUseCaseImpl.bind: IsEligibleToStartCallUseCase
    @Binds val IsLastCallClosedUseCaseImpl.bind: IsLastCallClosedUseCase
    @Binds val ObserveActiveCallsUseCaseImpl.bind: ObserveActiveCallsUseCase
    @Binds val ObserveOngoingCallsUseCaseImpl.bind: ObserveOngoingCallsUseCase
    @Binds val ObserveOutgoingCallUseCaseImpl.bind: ObserveOutgoingCallUseCase
    @Binds val ObserveOngoingAndIncomingCallsUseCaseImpl.bind: ObserveOngoingAndIncomingCallsUseCase
    @Binds val ObserveJoinableCallsUseCaseImpl.bind: ObserveJoinableCallsUseCase
    @Binds val ObserveEstablishedCallsUseCaseImpl.bind: ObserveEstablishedCallsUseCase
    @Binds val ObserveEstablishedCallWithSortedParticipantsUseCaseImpl.bind: ObserveEstablishedCallWithSortedParticipantsUseCase
    @Binds val ObserveLastActiveCallWithSortedParticipantsUseCaseImpl.bind: ObserveLastActiveCallWithSortedParticipantsUseCase
    @Binds val ObserveRecentlyEndedCallMetadataUseCaseImpl.bind: ObserveRecentlyEndedCallMetadataUseCase
    @Binds val ObserveStaleOpenCallsCleanupUseCaseImpl.bind: ObserveStaleOpenCallsCleanupUseCase
    @Binds val ObserveConferenceCallingEnabledUseCaseImpl.bind: ObserveConferenceCallingEnabledUseCase
    @Binds val ObserveEndCallDueToConversationDegradationUseCaseImpl.bind: ObserveEndCallDueToConversationDegradationUseCase
    @Binds val ObserveInCallReactionsUseCaseImpl.bind: ObserveInCallReactionsUseCase
    @Binds val ObserveCallModerationActionsUseCaseImpl.bind: ObserveCallModerationActionsUseCase
    @Binds val ObserveCallQualityDataUseCaseImpl.bind: ObserveCallQualityDataUseCase

    companion object {
        // One per account: its lock lets only one hand signal be sent at a time.
        @Provides
        @SingleIn(AccountScope::class)
        fun setHandRaised(
            @SelfUserId selfUserId: UserId,
            currentClientIdProvider: CurrentClientIdProvider,
            messageSender: MessageSender,
            callRepository: CallRepository,
            @AccountCoroutineScope coroutineScope: CoroutineScope,
        ): SetCallHandRaisedUseCase =
            SetCallHandRaisedUseCase(selfUserId, currentClientIdProvider, messageSender, callRepository, coroutineScope)

        @Provides
        fun startCall(
            callManager: Lazy<CallManager>,
            syncStateObserver: SyncStateObserver,
            kaliumConfigs: KaliumConfigs,
            callRepository: CallRepository,
            getCallConversationType: GetCallConversationTypeProvider,
            answerCall: AnswerCallUseCase,
        ): StartCallUseCase =
            StartCallUseCase(callManager, syncStateObserver, kaliumConfigs, callRepository, getCallConversationType, answerCall)

        @Provides
        fun rejectCall(callManager: Lazy<CallManager>, callRepository: CallRepository): RejectCallUseCase =
            RejectCallUseCase(callManager, callRepository)

        @Provides fun isCallRunning(callRepository: CallRepository): IsCallRunningUseCase = IsCallRunningUseCase(callRepository)
        @Provides fun updateVideoState(callRepository: CallRepository): UpdateVideoStateUseCase = UpdateVideoStateUseCase(callRepository)

        @Provides fun setVideoSendState(callManager: Lazy<CallManager>): SetVideoSendStateUseCase = SetVideoSendStateUseCase(callManager)
        @Provides fun requestVideoStreams(callManager: Lazy<CallManager>): RequestVideoStreamsUseCase =
            RequestVideoStreamsUseCase(callManager)
        @Provides fun setCallQualityInterval(callManager: Lazy<CallManager>): SetCallQualityIntervalUseCase =
            SetCallQualityIntervalUseCaseImpl(callManager)
        @Provides fun setTestVideoType(callManager: Lazy<CallManager>): SetTestVideoTypeUseCase = SetTestVideoTypeUseCase(callManager)
        @Provides fun setTestPreviewActive(callManager: Lazy<CallManager>): SetTestPreviewActiveUseCase =
            SetTestPreviewActiveUseCase(callManager)
        @Provides fun setTestRemoteVideoStates(callManager: Lazy<CallManager>): SetTestRemoteVideoStatesUseCase =
            SetTestRemoteVideoStatesUseCase(callManager)

        @Provides fun setVideoPreview(flowManager: FlowManagerService): SetVideoPreviewUseCase = SetVideoPreviewUseCase(flowManager)
        @Provides fun setUIRotation(flowManager: FlowManagerService): SetUIRotationUseCase = SetUIRotationUseCase(flowManager)
        @Provides fun flipToFrontCamera(flowManager: FlowManagerService): FlipToFrontCameraUseCase = FlipToFrontCameraUseCase(flowManager)
        @Provides fun flipToBackCamera(flowManager: FlowManagerService): FlipToBackCameraUseCase = FlipToBackCameraUseCase(flowManager)

        @Provides fun turnLoudSpeakerOff(mediaManager: MediaManagerService): TurnLoudSpeakerOffUseCase =
            TurnLoudSpeakerOffUseCase(mediaManager)
        @Provides fun turnLoudSpeakerOn(mediaManager: MediaManagerService): TurnLoudSpeakerOnUseCase =
            TurnLoudSpeakerOnUseCase(mediaManager)
        @Provides fun observeSpeaker(mediaManager: MediaManagerService): ObserveSpeakerUseCase = ObserveSpeakerUseCase(mediaManager)

        @Provides fun observeAskCallFeedback(listener: EndCallResultListener): ObserveAskCallFeedbackUseCase =
            observeAskCallFeedbackUseCase(listener)
        @Provides fun shouldAskCallFeedback(userConfigRepository: UserConfigRepository): ShouldAskCallFeedbackUseCase =
            ShouldAskCallFeedbackUseCase(userConfigRepository)
        @Provides fun updateNextTimeCallFeedback(userConfigRepository: UserConfigRepository): UpdateNextTimeCallFeedbackUseCase =
            UpdateNextTimeCallFeedbackUseCase(userConfigRepository)
    }
}
