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

import com.wire.kalium.logic.feature.asset.GetImageAssetMessagesForConversationUseCase
import com.wire.kalium.logic.feature.asset.GetMessageAssetPreviewUseCase
import com.wire.kalium.logic.feature.asset.GetMessageAssetUseCase
import com.wire.kalium.logic.feature.asset.GetPaginatedFlowOfAssetMessageByConversationIdUseCase
import com.wire.kalium.logic.feature.asset.ObserveAssetStatusesUseCase
import com.wire.kalium.logic.feature.asset.ObserveAssetUploadStateUseCase
import com.wire.kalium.logic.feature.asset.ObservePaginatedAssetImageMessages
import com.wire.kalium.logic.feature.asset.ObservePaginatedMediaMessages
import com.wire.kalium.logic.feature.asset.UpdateAssetMessageTransferStatusUseCase
import com.wire.kalium.logic.feature.asset.UpdateAudioMessageNormalizedLoudnessUseCase
import com.wire.kalium.logic.feature.asset.upload.ScheduleNewAssetMessageUseCase
import com.wire.kalium.logic.feature.asset.upload.ScheduleNewAssetMessageUseCaseImpl
import com.wire.kalium.logic.feature.asset.upload.StartTrackedAssetUploadUseCase
import com.wire.kalium.logic.feature.incallreaction.SendInCallReactionUseCase
import com.wire.kalium.logic.feature.message.composite.SendButtonActionConfirmationMessageUseCase
import com.wire.kalium.logic.feature.message.composite.SendButtonActionMessageUseCase
import com.wire.kalium.logic.feature.message.composite.SendButtonMessageUseCase
import com.wire.kalium.logic.feature.message.draft.GetMessageDraftUseCase
import com.wire.kalium.logic.feature.message.draft.RemoveMessageDraftUseCase
import com.wire.kalium.logic.feature.message.draft.SaveMessageDraftUseCase
import com.wire.kalium.logic.feature.message.ephemeral.DeleteEphemeralMessagesAfterEndDateUseCase
import com.wire.kalium.logic.feature.message.ephemeral.EnqueueMessageSelfDeletionUseCase
import com.wire.kalium.logic.feature.message.linkpreview.DetectLinkPreviewTargetUseCase
import com.wire.kalium.logic.feature.message.linkpreview.GenerateLinkPreviewUseCase
import com.wire.kalium.logic.feature.message.linkpreview.ResolveLinkPreviewImagesUseCase
import com.wire.kalium.logic.feature.message.poll.SendPollMessageUseCase
import com.wire.kalium.logic.feature.message.poll.SendPollVoteUseCase
import com.wire.kalium.logic.feature.sessionreset.ResetSessionUseCase
import com.wire.kalium.util.InternalKaliumApi

public class MessageScope internal constructor(internal val account: MessageAccessors) {
    public val openMessageTimeline: OpenMessageTimelineUseCase get() = account.openMessageTimeline
    public val getPaginatedFlowOfMessageListItems: GetPaginatedFlowOfMessageListItemsUseCase
        get() = account.getPaginatedFlowOfMessageListItems
    public val enqueueMessageSelfDeletion: EnqueueMessageSelfDeletionUseCase get() = account.enqueueMessageSelfDeletion
    public val deleteEphemeralMessageEndDate: DeleteEphemeralMessagesAfterEndDateUseCase get() = account.deleteEphemeralMessageEndDate
    public val sendTextMessage: SendTextMessageUseCase get() = account.sendTextMessage
    public val sendMultipartMessage: SendMultipartMessageUseCase get() = account.sendMultipartMessage
    public val sendEditTextMessage: SendEditTextMessageUseCase get() = account.sendEditTextMessage
    public val sendEditMultipartMessage: SendEditMultipartMessageUseCase get() = account.sendEditMultipartMessage
    public val retryFailedMessage: RetryFailedMessageUseCase get() = account.retryFailedMessage
    public val retryFailedMessageAndAwait: RetryFailedMessageAndAwaitUseCase get() = account.retryFailedMessageAndAwait
    public val getMessageById: GetMessageByIdUseCase get() = account.getMessageById
    public val observeMessageById: ObserveMessageByIdUseCase get() = account.observeMessageById
    public val sendAssetMessage: ScheduleNewAssetMessageUseCase get() = account.sendAssetMessage
    public val startTrackedAssetUpload: StartTrackedAssetUploadUseCase get() = account.startTrackedAssetUpload
    internal val scheduleAssetMessage: ScheduleNewAssetMessageUseCaseImpl get() = account.scheduleAssetMessage
    public val getAssetMessagePreview: GetMessageAssetPreviewUseCase get() = account.getAssetMessagePreview
    public val getAssetMessage: GetMessageAssetUseCase get() = account.getAssetMessage
    public val getImageAssetMessagesByConversation: GetImageAssetMessagesForConversationUseCase
        get() = account.getImageAssetMessagesByConversation
    public val getRecentMessages: GetRecentMessagesUseCase get() = account.getRecentMessages
    public val deleteMessage: DeleteMessageUseCase get() = account.deleteMessage
    public val toggleReaction: ToggleReactionUseCase get() = account.toggleReaction
    public val observeMessageReactions: ObserveMessageReactionsUseCase get() = account.observeMessageReactions
    public val observeMessageReceipts: ObserveMessageReceiptsUseCase get() = account.observeMessageReceipts
    public val sendKnock: SendKnockUseCase get() = account.sendKnock
    public val sendLocation: SendLocationUseCase get() = account.sendLocation
    public val markMessagesAsNotified: MarkMessagesAsNotifiedUseCase get() = account.markMessagesAsNotified
    public val updateAssetMessageTransferStatus: UpdateAssetMessageTransferStatusUseCase get() = account.updateAssetMessageTransferStatus
    public val getNotifications: GetNotificationsUseCase get() = account.getNotifications
    public val resetSession: ResetSessionUseCase get() = account.resetSession
    public val sendButtonActionConfirmationMessage: SendButtonActionConfirmationMessageUseCase
        get() = account.sendButtonActionConfirmationMessage
    public val sendButtonActionMessage: SendButtonActionMessageUseCase get() = account.sendButtonActionMessage

    @OptIn(InternalKaliumApi::class)
    public val sendButtonMessage: SendButtonMessageUseCase get() = account.sendButtonMessage

    public val sendPollMessage: SendPollMessageUseCase get() = account.sendPollMessage
    public val sendPollVote: SendPollVoteUseCase get() = account.sendPollVote
    public val getSearchedConversationMessagePosition: GetSearchedConversationMessagePositionUseCase
        get() = account.getSearchedConversationMessagePosition
    public val searchMessagesInConversation: SearchMessagesInConversationUseCase get() = account.searchMessagesInConversation
    public val searchMessagesGlobally: SearchMessagesGloballyUseCase get() = account.searchMessagesGlobally
    public val observeAssetStatuses: ObserveAssetStatusesUseCase get() = account.observeAssetStatuses
    public val saveMessageDraftUseCase: SaveMessageDraftUseCase get() = account.saveMessageDraftUseCase
    public val getMessageDraftUseCase: GetMessageDraftUseCase get() = account.getMessageDraftUseCase
    public val removeMessageDraftUseCase: RemoveMessageDraftUseCase get() = account.removeMessageDraftUseCase
    public val sendInCallReactionUseCase: SendInCallReactionUseCase get() = account.sendInCallReactionUseCase
    public val getSenderNameByMessageId: GetSenderNameByMessageIdUseCase get() = account.getSenderNameByMessageId
    public val getNextAudioMessageInConversation: GetNextAudioMessageInConversationUseCase get() = account.getNextAudioMessageInConversation
    public val observeAssetUploadState: ObserveAssetUploadStateUseCase get() = account.observeAssetUploadState
    public val updateAudioMessageNormalizedLoudnessUseCase: UpdateAudioMessageNormalizedLoudnessUseCase
        get() = account.updateAudioMessageNormalizedLoudnessUseCase
    public val generateLinkPreview: GenerateLinkPreviewUseCase get() = account.generateLinkPreview
    public val detectLinkPreviewTarget: DetectLinkPreviewTargetUseCase get() = account.detectLinkPreviewTarget
    public val resolveLinkPreviewImages: ResolveLinkPreviewImagesUseCase get() = account.resolveLinkPreviewImages
}

/** What [MessageScope] reads from the account graph. */
@OptIn(InternalKaliumApi::class)
internal interface MessageAccessors {
    val openMessageTimeline: OpenMessageTimelineUseCase
    val getPaginatedFlowOfMessageListItems: GetPaginatedFlowOfMessageListItemsUseCase
    val enqueueMessageSelfDeletion: EnqueueMessageSelfDeletionUseCase
    val deleteEphemeralMessageEndDate: DeleteEphemeralMessagesAfterEndDateUseCase
    val sendTextMessage: SendTextMessageUseCase
    val sendMultipartMessage: SendMultipartMessageUseCase
    val sendEditTextMessage: SendEditTextMessageUseCase
    val sendEditMultipartMessage: SendEditMultipartMessageUseCase
    val retryFailedMessage: RetryFailedMessageUseCase
    val retryFailedMessageAndAwait: RetryFailedMessageAndAwaitUseCase
    val getMessageById: GetMessageByIdUseCase
    val observeMessageById: ObserveMessageByIdUseCase
    val sendAssetMessage: ScheduleNewAssetMessageUseCase
    val startTrackedAssetUpload: StartTrackedAssetUploadUseCase
    val scheduleAssetMessage: ScheduleNewAssetMessageUseCaseImpl
    val getAssetMessagePreview: GetMessageAssetPreviewUseCase
    val getAssetMessage: GetMessageAssetUseCase
    val getImageAssetMessagesByConversation: GetImageAssetMessagesForConversationUseCase
    val getRecentMessages: GetRecentMessagesUseCase
    val deleteMessage: DeleteMessageUseCase
    val toggleReaction: ToggleReactionUseCase
    val observeMessageReactions: ObserveMessageReactionsUseCase
    val observeMessageReceipts: ObserveMessageReceiptsUseCase
    val sendKnock: SendKnockUseCase
    val sendLocation: SendLocationUseCase
    val markMessagesAsNotified: MarkMessagesAsNotifiedUseCase
    val updateAssetMessageTransferStatus: UpdateAssetMessageTransferStatusUseCase
    val getNotifications: GetNotificationsUseCase
    val resetSession: ResetSessionUseCase
    val sendButtonActionConfirmationMessage: SendButtonActionConfirmationMessageUseCase
    val sendButtonActionMessage: SendButtonActionMessageUseCase
    val sendButtonMessage: SendButtonMessageUseCase
    val sendPollMessage: SendPollMessageUseCase
    val sendPollVote: SendPollVoteUseCase
    val getSearchedConversationMessagePosition: GetSearchedConversationMessagePositionUseCase
    val searchMessagesInConversation: SearchMessagesInConversationUseCase
    val searchMessagesGlobally: SearchMessagesGloballyUseCase
    val observeAssetStatuses: ObserveAssetStatusesUseCase
    val saveMessageDraftUseCase: SaveMessageDraftUseCase
    val getMessageDraftUseCase: GetMessageDraftUseCase
    val removeMessageDraftUseCase: RemoveMessageDraftUseCase
    val sendInCallReactionUseCase: SendInCallReactionUseCase
    val getSenderNameByMessageId: GetSenderNameByMessageIdUseCase
    val getNextAudioMessageInConversation: GetNextAudioMessageInConversationUseCase
    val observeAssetUploadState: ObserveAssetUploadStateUseCase
    val updateAudioMessageNormalizedLoudnessUseCase: UpdateAudioMessageNormalizedLoudnessUseCase
    val generateLinkPreview: GenerateLinkPreviewUseCase
    val detectLinkPreviewTarget: DetectLinkPreviewTargetUseCase
    val resolveLinkPreviewImages: ResolveLinkPreviewImagesUseCase
    val getPaginatedFlowOfMessagesByConversation: GetPaginatedFlowOfMessagesByConversationUseCase
    val getPaginatedFlowOfMessagesBySearchQueryAndConversation: GetPaginatedFlowOfMessagesBySearchQueryAndConversationIdUseCase
    val getPaginatedFlowOfAssetMessageByConversationId: GetPaginatedFlowOfAssetMessageByConversationIdUseCase
    val observePaginatedImageAssetMessageByConversationId: ObservePaginatedAssetImageMessages
    val observePaginatedMediaMessages: ObservePaginatedMediaMessages
}
