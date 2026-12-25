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

import com.wire.kalium.logic.feature.call.usecase.AnswerCallUseCase
import com.wire.kalium.logic.feature.call.usecase.EndCallOnConversationChangeUseCase
import com.wire.kalium.logic.feature.call.usecase.EndCallUseCase
import com.wire.kalium.logic.feature.call.usecase.FlipToBackCameraUseCase
import com.wire.kalium.logic.feature.call.usecase.FlipToFrontCameraUseCase
import com.wire.kalium.logic.feature.call.usecase.GetIncomingCallsUseCase
import com.wire.kalium.logic.feature.call.usecase.IsCallRunningUseCase
import com.wire.kalium.logic.feature.call.usecase.IsEligibleToStartCallUseCase
import com.wire.kalium.logic.feature.call.usecase.IsLastCallClosedUseCase
import com.wire.kalium.logic.feature.call.usecase.MuteCallUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveActiveCallsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveAskCallFeedbackUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveCallModerationActionsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveCallQualityDataUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveConferenceCallingEnabledUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveEndCallDueToConversationDegradationUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveEstablishedCallWithSortedParticipantsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveEstablishedCallsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveInCallReactionsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveJoinableCallsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveLastActiveCallWithSortedParticipantsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveOngoingCallsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveOutgoingCallUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveRecentlyEndedCallMetadataUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveSpeakerUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveStaleOpenCallsCleanupUseCase
import com.wire.kalium.logic.feature.call.usecase.RejectCallUseCase
import com.wire.kalium.logic.feature.call.usecase.RequestVideoStreamsUseCase
import com.wire.kalium.logic.feature.call.usecase.SetBackgroundUseCase
import com.wire.kalium.logic.feature.call.usecase.SetCallHandRaisedUseCase
import com.wire.kalium.logic.feature.call.usecase.SetCallQualityIntervalUseCase
import com.wire.kalium.logic.feature.call.usecase.SetTestPreviewActiveUseCase
import com.wire.kalium.logic.feature.call.usecase.SetTestRemoteVideoStatesUseCase
import com.wire.kalium.logic.feature.call.usecase.SetTestVideoTypeUseCase
import com.wire.kalium.logic.feature.call.usecase.SetUIRotationUseCase
import com.wire.kalium.logic.feature.call.usecase.SetVideoPreviewUseCase
import com.wire.kalium.logic.feature.call.usecase.StartCallUseCase
import com.wire.kalium.logic.feature.call.usecase.TurnLoudSpeakerOffUseCase
import com.wire.kalium.logic.feature.call.usecase.TurnLoudSpeakerOnUseCase
import com.wire.kalium.logic.feature.call.usecase.UnMuteCallUseCase
import com.wire.kalium.logic.feature.call.usecase.video.SetVideoSendStateUseCase
import com.wire.kalium.logic.feature.call.usecase.video.UpdateVideoStateUseCase
import com.wire.kalium.logic.feature.user.UpdateNextTimeCallFeedbackUseCase

public class CallsScope internal constructor(private val account: CallsAccessors) {
    public val setHandRaised: SetCallHandRaisedUseCase get() = account.setHandRaised
    public val allCallsWithSortedParticipants: ObserveEstablishedCallWithSortedParticipantsUseCase
        get() = account.allCallsWithSortedParticipants
    public val establishedCall: ObserveEstablishedCallsUseCase get() = account.establishedCall
    public val getIncomingCalls: GetIncomingCallsUseCase get() = account.getIncomingCalls
    public val observeOutgoingCall: ObserveOutgoingCallUseCase get() = account.observeOutgoingCall
    public val isCallRunning: IsCallRunningUseCase get() = account.isCallRunning
    public val observeOngoingCalls: ObserveOngoingCallsUseCase get() = account.observeOngoingCalls
    public val observeJoinableCalls: ObserveJoinableCallsUseCase get() = account.observeJoinableCalls
    public val observeEstablishedCallWithSortedParticipants: ObserveEstablishedCallWithSortedParticipantsUseCase
        get() = account.observeEstablishedCallWithSortedParticipants
    public val observeActiveCalls: ObserveActiveCallsUseCase get() = account.observeActiveCalls
    public val startCall: StartCallUseCase get() = account.startCall
    public val answerCall: AnswerCallUseCase get() = account.answerCall
    public val endCall: EndCallUseCase get() = account.endCall
    public val endCallOnConversationChange: EndCallOnConversationChangeUseCase get() = account.endCallOnConversationChange
    public val rejectCall: RejectCallUseCase get() = account.rejectCall
    public val muteCall: MuteCallUseCase get() = account.muteCall
    public val unMuteCall: UnMuteCallUseCase get() = account.unMuteCall
    public val updateVideoState: UpdateVideoStateUseCase get() = account.updateVideoState
    public val setVideoSendState: SetVideoSendStateUseCase get() = account.setVideoSendState
    public val setVideoPreview: SetVideoPreviewUseCase get() = account.setVideoPreview
    public val setUIRotation: SetUIRotationUseCase get() = account.setUIRotation
    public val flipToFrontCamera: FlipToFrontCameraUseCase get() = account.flipToFrontCamera
    public val flipToBackCamera: FlipToBackCameraUseCase get() = account.flipToBackCamera
    public val setTestVideoType: SetTestVideoTypeUseCase get() = account.setTestVideoType
    public val setTestPreviewActive: SetTestPreviewActiveUseCase get() = account.setTestPreviewActive
    public val setTestRemoteVideoStates: SetTestRemoteVideoStatesUseCase get() = account.setTestRemoteVideoStates
    public val turnLoudSpeakerOff: TurnLoudSpeakerOffUseCase get() = account.turnLoudSpeakerOff
    public val turnLoudSpeakerOn: TurnLoudSpeakerOnUseCase get() = account.turnLoudSpeakerOn
    public val observeSpeaker: ObserveSpeakerUseCase get() = account.observeSpeaker
    public val isLastCallClosed: IsLastCallClosedUseCase get() = account.isLastCallClosed
    public val requestVideoStreams: RequestVideoStreamsUseCase get() = account.requestVideoStreams
    public val isEligibleToStartCall: IsEligibleToStartCallUseCase get() = account.isEligibleToStartCall
    public val observeConferenceCallingEnabled: ObserveConferenceCallingEnabledUseCase get() = account.observeConferenceCallingEnabled
    public val observeEndCallDueToDegradationDialog: ObserveEndCallDueToConversationDegradationUseCase
        get() = account.observeEndCallDueToDegradationDialog
    public val observeAskCallFeedbackUseCase: ObserveAskCallFeedbackUseCase get() = account.observeAskCallFeedbackUseCase
    public val updateNextTimeCallFeedback: UpdateNextTimeCallFeedbackUseCase get() = account.updateNextTimeCallFeedback
    public val observeRecentlyEndedCallMetadata: ObserveRecentlyEndedCallMetadataUseCase get() = account.observeRecentlyEndedCallMetadata
    public val observeInCallReactions: ObserveInCallReactionsUseCase get() = account.observeInCallReactions
    public val observeLastActiveCallWithSortedParticipants: ObserveLastActiveCallWithSortedParticipantsUseCase
        get() = account.observeLastActiveCallWithSortedParticipants
    public val setBackground: SetBackgroundUseCase get() = account.setBackground
    public val observeCallQualityData: ObserveCallQualityDataUseCase get() = account.observeCallQualityData
    public val setCallQualityInterval: SetCallQualityIntervalUseCase get() = account.setCallQualityInterval
    public val observeCallModerationActions: ObserveCallModerationActionsUseCase get() = account.observeCallModerationActions
    public val observeStaleOpenCallsCleanup: ObserveStaleOpenCallsCleanupUseCase get() = account.observeStaleOpenCallsCleanup
}

/** What [CallsScope] reads from the account graph. Each read creates only the object that is read. */
internal interface CallsAccessors {
    val setHandRaised: SetCallHandRaisedUseCase
    val allCallsWithSortedParticipants: ObserveEstablishedCallWithSortedParticipantsUseCase
    val establishedCall: ObserveEstablishedCallsUseCase
    val getIncomingCalls: GetIncomingCallsUseCase
    val observeOutgoingCall: ObserveOutgoingCallUseCase
    val isCallRunning: IsCallRunningUseCase
    val observeOngoingCalls: ObserveOngoingCallsUseCase
    val observeJoinableCalls: ObserveJoinableCallsUseCase
    val observeEstablishedCallWithSortedParticipants: ObserveEstablishedCallWithSortedParticipantsUseCase
    val observeActiveCalls: ObserveActiveCallsUseCase
    val startCall: StartCallUseCase
    val answerCall: AnswerCallUseCase
    val endCall: EndCallUseCase
    val endCallOnConversationChange: EndCallOnConversationChangeUseCase
    val rejectCall: RejectCallUseCase
    val muteCall: MuteCallUseCase
    val unMuteCall: UnMuteCallUseCase
    val updateVideoState: UpdateVideoStateUseCase
    val setVideoSendState: SetVideoSendStateUseCase
    val setVideoPreview: SetVideoPreviewUseCase
    val setUIRotation: SetUIRotationUseCase
    val flipToFrontCamera: FlipToFrontCameraUseCase
    val flipToBackCamera: FlipToBackCameraUseCase
    val setTestVideoType: SetTestVideoTypeUseCase
    val setTestPreviewActive: SetTestPreviewActiveUseCase
    val setTestRemoteVideoStates: SetTestRemoteVideoStatesUseCase
    val turnLoudSpeakerOff: TurnLoudSpeakerOffUseCase
    val turnLoudSpeakerOn: TurnLoudSpeakerOnUseCase
    val observeSpeaker: ObserveSpeakerUseCase
    val isLastCallClosed: IsLastCallClosedUseCase
    val requestVideoStreams: RequestVideoStreamsUseCase
    val isEligibleToStartCall: IsEligibleToStartCallUseCase
    val observeConferenceCallingEnabled: ObserveConferenceCallingEnabledUseCase
    val observeEndCallDueToDegradationDialog: ObserveEndCallDueToConversationDegradationUseCase
    val observeAskCallFeedbackUseCase: ObserveAskCallFeedbackUseCase
    val updateNextTimeCallFeedback: UpdateNextTimeCallFeedbackUseCase
    val observeRecentlyEndedCallMetadata: ObserveRecentlyEndedCallMetadataUseCase
    val observeInCallReactions: ObserveInCallReactionsUseCase
    val observeLastActiveCallWithSortedParticipants: ObserveLastActiveCallWithSortedParticipantsUseCase
    val setBackground: SetBackgroundUseCase
    val observeCallQualityData: ObserveCallQualityDataUseCase
    val setCallQualityInterval: SetCallQualityIntervalUseCase
    val observeCallModerationActions: ObserveCallModerationActionsUseCase
    val observeStaleOpenCallsCleanup: ObserveStaleOpenCallsCleanupUseCase
}
