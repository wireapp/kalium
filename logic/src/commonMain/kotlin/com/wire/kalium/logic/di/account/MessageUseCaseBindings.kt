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

import com.wire.kalium.cells.domain.MessageAttachmentDraftRepository
import com.wire.kalium.cells.domain.usecase.DeleteMessageAttachmentsUseCase
import com.wire.kalium.cells.domain.usecase.GetMessageAttachmentsUseCase
import com.wire.kalium.cells.domain.usecase.PublishAttachmentsUseCase
import com.wire.kalium.cells.domain.usecase.RemoveAttachmentDraftsUseCase
import com.wire.kalium.logic.cache.SelfConversationIdProvider
import com.wire.kalium.logic.data.asset.AssetRepository
import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.client.CryptoTransactionProvider
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.message.CompositeMessageRepository
import com.wire.kalium.logic.data.message.MessageMetadataRepository
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.data.message.PollMessageRepository
import com.wire.kalium.logic.data.message.draft.MessageDraftDataSource
import com.wire.kalium.logic.data.message.draft.MessageDraftRepository
import com.wire.kalium.logic.data.message.linkpreview.LinkPreviewRepository
import com.wire.kalium.logic.data.message.linkpreview.LinkPreviewRepositoryImpl
import com.wire.kalium.logic.data.message.reaction.ReactionRepository
import com.wire.kalium.logic.data.message.timeline.MessageTimelineRepository
import com.wire.kalium.logic.data.properties.UserPropertyRepository
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.asset.GetAssetMessageTransferStatusUseCase
import com.wire.kalium.logic.feature.asset.UpdateAssetMessageTransferStatusUseCase
import com.wire.kalium.logic.feature.asset.upload.ScheduleNewAssetMessageUseCase
import com.wire.kalium.logic.feature.incallreaction.SendInCallReactionUseCase
import com.wire.kalium.logic.feature.message.DeleteMessageUseCase
import com.wire.kalium.logic.feature.message.GetMessageByIdUseCase
import com.wire.kalium.logic.feature.message.GetNextAudioMessageInConversationUseCase
import com.wire.kalium.logic.feature.message.GetNotificationsUseCase
import com.wire.kalium.logic.feature.message.GetNotificationsUseCaseImpl
import com.wire.kalium.logic.feature.message.GetPaginatedFlowOfMessageListItemsUseCase
import com.wire.kalium.logic.feature.message.GetRecentMessagesUseCase
import com.wire.kalium.logic.feature.message.GetSearchedConversationMessagePositionUseCase
import com.wire.kalium.logic.feature.message.GetSearchedConversationMessagePositionUseCaseImpl
import com.wire.kalium.logic.feature.message.GetSenderNameByMessageIdUseCase
import com.wire.kalium.logic.feature.message.MarkMessagesAsNotifiedUseCase
import com.wire.kalium.logic.feature.message.ObserveMessageByIdUseCase
import com.wire.kalium.logic.feature.message.ObserveMessageReactionsUseCase
import com.wire.kalium.logic.feature.message.ObserveMessageReactionsUseCaseImpl
import com.wire.kalium.logic.feature.message.ObserveMessageReceiptsUseCase
import com.wire.kalium.logic.feature.message.ObserveMessageReceiptsUseCaseImpl
import com.wire.kalium.logic.feature.message.OpenMessageTimelineUseCase
import com.wire.kalium.logic.feature.message.RetryFailedMessageAndAwaitUseCase
import com.wire.kalium.logic.feature.message.RetryFailedMessageUseCase
import com.wire.kalium.logic.feature.message.SearchMessagesGloballyUseCase
import com.wire.kalium.logic.feature.message.SearchMessagesGloballyUseCaseImpl
import com.wire.kalium.logic.feature.message.SearchMessagesInConversationUseCase
import com.wire.kalium.logic.feature.message.SearchMessagesInConversationUseCaseImpl
import com.wire.kalium.logic.feature.message.SendEditMultipartMessageUseCase
import com.wire.kalium.logic.feature.message.SendEditTextMessageUseCase
import com.wire.kalium.logic.feature.message.SendKnockUseCase
import com.wire.kalium.logic.feature.message.SendLocationUseCase
import com.wire.kalium.logic.feature.message.SendMultipartMessageUseCase
import com.wire.kalium.logic.feature.message.SendTextMessageUseCase
import com.wire.kalium.logic.feature.message.SessionResetSender
import com.wire.kalium.logic.feature.message.SessionResetSenderImpl
import com.wire.kalium.logic.feature.message.ToggleReactionUseCase
import com.wire.kalium.logic.feature.message.composite.SendButtonActionConfirmationMessageUseCase
import com.wire.kalium.logic.feature.message.composite.SendButtonActionMessageUseCase
import com.wire.kalium.logic.feature.message.composite.SendButtonMessageUseCase
import com.wire.kalium.logic.feature.message.draft.GetMessageDraftUseCase
import com.wire.kalium.logic.feature.message.draft.GetMessageDraftUseCaseImpl
import com.wire.kalium.logic.feature.message.draft.RemoveMessageDraftUseCase
import com.wire.kalium.logic.feature.message.draft.RemoveMessageDraftUseCaseImpl
import com.wire.kalium.logic.feature.message.draft.SaveMessageDraftUseCase
import com.wire.kalium.logic.feature.message.draft.SaveMessageDraftUseCaseImpl
import com.wire.kalium.logic.feature.message.ephemeral.DeleteEphemeralMessagesAfterEndDateUseCase
import com.wire.kalium.logic.feature.message.ephemeral.DeleteEphemeralMessagesAfterEndDateUseCaseImpl
import com.wire.kalium.logic.feature.message.ephemeral.EnqueueMessageSelfDeletionUseCase
import com.wire.kalium.logic.feature.message.ephemeral.EnqueueMessageSelfDeletionUseCaseImpl
import com.wire.kalium.logic.feature.message.linkpreview.DetectLinkPreviewTargetUseCase
import com.wire.kalium.logic.feature.message.linkpreview.DetectLinkPreviewTargetUseCaseImpl
import com.wire.kalium.logic.feature.message.linkpreview.GenerateLinkPreviewUseCase
import com.wire.kalium.logic.feature.message.linkpreview.GenerateLinkPreviewUseCaseImpl
import com.wire.kalium.logic.feature.message.linkpreview.ResolveLinkPreviewImagesUseCase
import com.wire.kalium.logic.feature.message.linkpreview.ResolveLinkPreviewImagesUseCaseImpl
import com.wire.kalium.logic.feature.message.poll.SendPollMessageUseCase
import com.wire.kalium.logic.feature.message.poll.SendPollVoteUseCase
import com.wire.kalium.logic.feature.message.receipt.SendConfirmationUseCase
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveSelfDeletionTimerSettingsForConversationUseCase
import com.wire.kalium.logic.feature.sessionreset.ResetSessionUseCase
import com.wire.kalium.logic.feature.sessionreset.ResetSessionUseCaseImpl
import com.wire.kalium.logic.featureFlags.FeatureSupport
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.sync.SendPendingMessagesUseCase
import com.wire.kalium.logic.sync.SendPendingMessagesUseCaseImpl
import com.wire.kalium.logic.sync.SyncStateObserver
import com.wire.kalium.logic.sync.receiving.UnnotifiedMessageAlerts
import com.wire.kalium.messaging.sending.MessageSendFailureHandler
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import com.wire.kalium.util.InternalKaliumApi
import com.wire.kalium.util.KaliumDispatcher
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope

/** The use cases of `MessageScope`. */
@OptIn(InternalKaliumApi::class)
@BindingContainer
internal interface MessageUseCaseBindings {
    @Binds val EnqueueMessageSelfDeletionUseCaseImpl.bind: EnqueueMessageSelfDeletionUseCase
    @Binds val DeleteEphemeralMessagesAfterEndDateUseCaseImpl.bind: DeleteEphemeralMessagesAfterEndDateUseCase
    @Binds val MessageDraftDataSource.bind: MessageDraftRepository
    @Binds val SaveMessageDraftUseCaseImpl.bind: SaveMessageDraftUseCase
    @Binds val GetMessageDraftUseCaseImpl.bind: GetMessageDraftUseCase
    @Binds val RemoveMessageDraftUseCaseImpl.bind: RemoveMessageDraftUseCase
    @Binds val ObserveMessageReactionsUseCaseImpl.bind: ObserveMessageReactionsUseCase
    @Binds val ObserveMessageReceiptsUseCaseImpl.bind: ObserveMessageReceiptsUseCase
    @Binds val GetNotificationsUseCaseImpl.bind: GetNotificationsUseCase
    @Binds val SessionResetSenderImpl.bind: SessionResetSender
    @Binds val ResetSessionUseCaseImpl.bind: ResetSessionUseCase
    @Binds val GetSearchedConversationMessagePositionUseCaseImpl.bind: GetSearchedConversationMessagePositionUseCase
    @Binds val SearchMessagesInConversationUseCaseImpl.bind: SearchMessagesInConversationUseCase
    @Binds val SearchMessagesGloballyUseCaseImpl.bind: SearchMessagesGloballyUseCase
    @Binds val DetectLinkPreviewTargetUseCaseImpl.bind: DetectLinkPreviewTargetUseCase
    @Binds val SendPendingMessagesUseCaseImpl.bind: SendPendingMessagesUseCase

    companion object {
        @Provides
        fun openMessageTimeline(repository: MessageTimelineRepository): OpenMessageTimelineUseCase = OpenMessageTimelineUseCase(repository)

        @Provides
        fun getPaginatedFlowOfMessageListItems(repository: MessageTimelineRepository): GetPaginatedFlowOfMessageListItemsUseCase =
            GetPaginatedFlowOfMessageListItemsUseCase(repository)

        @Provides
        @SingleIn(AccountScope::class)
        fun sendTextMessage(
            persistMessage: PersistMessageUseCase,
            messageDraftRepository: MessageDraftRepository,
            @SelfUserId selfUserId: UserId,
            provideClientId: CurrentClientIdProvider,
            assetDataSource: AssetRepository,
            slowSyncRepository: SlowSyncRepository,
            messageSender: MessageSender,
            messageSendFailureHandler: MessageSendFailureHandler,
            userPropertyRepository: UserPropertyRepository,
            selfDeleteTimer: ObserveSelfDeletionTimerSettingsForConversationUseCase,
            @AccountCoroutineScope scope: CoroutineScope,
        ): SendTextMessageUseCase = SendTextMessageUseCase(
            persistMessage = persistMessage,
            messageDraftRepository = messageDraftRepository,
            selfUserId = selfUserId,
            provideClientId = provideClientId,
            assetDataSource = assetDataSource,
            slowSyncRepository = slowSyncRepository,
            messageSender = messageSender,
            messageSendFailureHandler = messageSendFailureHandler,
            userPropertyRepository = userPropertyRepository,
            selfDeleteTimer = selfDeleteTimer,
            scope = scope,
        )

        @Provides
        fun sendMultipartMessage(
            persistMessage: PersistMessageUseCase,
            @SelfUserId selfUserId: UserId,
            provideClientId: CurrentClientIdProvider,
            assetDataSource: AssetRepository,
            slowSyncRepository: SlowSyncRepository,
            messageSender: MessageSender,
            messageSendFailureHandler: MessageSendFailureHandler,
            userPropertyRepository: UserPropertyRepository,
            conversationRepository: ConversationRepository,
            attachmentsRepository: MessageAttachmentDraftRepository,
            selfDeleteTimer: ObserveSelfDeletionTimerSettingsForConversationUseCase,
            publishAttachments: PublishAttachmentsUseCase,
            removeAttachmentDrafts: RemoveAttachmentDraftsUseCase,
            sendAssetMessage: ScheduleNewAssetMessageUseCase,
            @AccountCoroutineScope scope: CoroutineScope,
        ): SendMultipartMessageUseCase = SendMultipartMessageUseCase(
            persistMessage = persistMessage,
            selfUserId = selfUserId,
            provideClientId = provideClientId,
            assetDataSource = assetDataSource,
            slowSyncRepository = slowSyncRepository,
            messageSender = messageSender,
            messageSendFailureHandler = messageSendFailureHandler,
            userPropertyRepository = userPropertyRepository,
            conversationRepository = conversationRepository,
            attachmentsRepository = attachmentsRepository,
            selfDeleteTimer = selfDeleteTimer,
            publishAttachments = publishAttachments,
            removeAttachmentDrafts = removeAttachmentDrafts,
            sendAssetMessage = sendAssetMessage,
            scope = scope,
        )

        @Provides
        fun sendEditTextMessage(
            messageRepository: MessageRepository,
            @SelfUserId selfUserId: UserId,
            provideClientId: CurrentClientIdProvider,
            slowSyncRepository: SlowSyncRepository,
            messageSender: MessageSender,
            transactionProvider: CryptoTransactionProvider,
            messageSendFailureHandler: MessageSendFailureHandler,
        ): SendEditTextMessageUseCase = SendEditTextMessageUseCase(
            messageRepository,
            selfUserId,
            provideClientId,
            slowSyncRepository,
            messageSender,
            transactionProvider,
            messageSendFailureHandler,
        )

        @Provides
        fun sendEditMultipartMessage(
            messageRepository: MessageRepository,
            @SelfUserId selfUserId: UserId,
            provideClientId: CurrentClientIdProvider,
            slowSyncRepository: SlowSyncRepository,
            messageSender: MessageSender,
            messageSendFailureHandler: MessageSendFailureHandler,
            getMessageAttachments: GetMessageAttachmentsUseCase,
        ): SendEditMultipartMessageUseCase = SendEditMultipartMessageUseCase(
            messageRepository,
            selfUserId,
            provideClientId,
            slowSyncRepository,
            messageSender,
            messageSendFailureHandler,
            getMessageAttachments,
        )

        @Provides
        fun retryFailedMessage(
            messageRepository: MessageRepository,
            assetRepository: AssetRepository,
            conversationRepository: ConversationRepository,
            persistMessage: PersistMessageUseCase,
            publishAttachments: PublishAttachmentsUseCase,
            @AccountCoroutineScope scope: CoroutineScope,
            dispatcher: KaliumDispatcher,
            messageSender: MessageSender,
            updateAssetMessageTransferStatus: UpdateAssetMessageTransferStatusUseCase,
            getAssetMessageTransferStatusUseCase: GetAssetMessageTransferStatusUseCase,
        ): RetryFailedMessageUseCase = RetryFailedMessageUseCase(
            messageRepository = messageRepository,
            assetRepository = assetRepository,
            conversationRepository = conversationRepository,
            persistMessage = persistMessage,
            publishAttachments = publishAttachments,
            scope = scope,
            dispatcher = dispatcher,
            messageSender = messageSender,
            updateAssetMessageTransferStatus = updateAssetMessageTransferStatus,
            getAssetMessageTransferStatusUseCase = getAssetMessageTransferStatusUseCase,
        )

        @Provides
        fun retryFailedMessageAndAwait(retryFailedMessage: RetryFailedMessageUseCase): RetryFailedMessageAndAwaitUseCase =
            RetryFailedMessageAndAwaitUseCase(retryFailedMessage)

        @Provides
        fun getMessageById(messageRepository: MessageRepository): GetMessageByIdUseCase = GetMessageByIdUseCase(messageRepository)

        @Provides
        fun observeMessageById(messageRepository: MessageRepository): ObserveMessageByIdUseCase =
            ObserveMessageByIdUseCase(messageRepository)

        @Provides
        fun getRecentMessages(messageRepository: MessageRepository, slowSyncRepository: SlowSyncRepository): GetRecentMessagesUseCase =
            GetRecentMessagesUseCase(messageRepository, slowSyncRepository)

        @Provides
        fun deleteMessage(
            messageRepository: MessageRepository,
            assetRepository: AssetRepository,
            slowSyncRepository: SlowSyncRepository,
            messageSender: MessageSender,
            @SelfUserId selfUserId: UserId,
            currentClientIdProvider: CurrentClientIdProvider,
            selfConversationIdProvider: SelfConversationIdProvider,
            deleteAttachments: DeleteMessageAttachmentsUseCase,
        ): DeleteMessageUseCase = DeleteMessageUseCase(
            messageRepository = messageRepository,
            assetRepository = assetRepository,
            slowSyncRepository = slowSyncRepository,
            messageSender = messageSender,
            selfUserId = selfUserId,
            currentClientIdProvider = currentClientIdProvider,
            selfConversationIdProvider = selfConversationIdProvider,
            deleteAttachments = deleteAttachments,
        )

        @Provides
        fun toggleReaction(
            currentClientIdProvider: CurrentClientIdProvider,
            @SelfUserId userId: UserId,
            slowSyncRepository: SlowSyncRepository,
            reactionRepository: ReactionRepository,
            messageSender: MessageSender,
        ): ToggleReactionUseCase = ToggleReactionUseCase(
            currentClientIdProvider,
            userId,
            slowSyncRepository,
            reactionRepository,
            messageSender,
        )

        @Provides
        fun sendKnock(
            persistMessage: PersistMessageUseCase,
            @SelfUserId selfUserId: UserId,
            currentClientIdProvider: CurrentClientIdProvider,
            slowSyncRepository: SlowSyncRepository,
            messageSender: MessageSender,
            messageSendFailureHandler: MessageSendFailureHandler,
            selfDeleteTimer: ObserveSelfDeletionTimerSettingsForConversationUseCase,
        ): SendKnockUseCase = SendKnockUseCase(
            persistMessage,
            selfUserId,
            currentClientIdProvider,
            slowSyncRepository,
            messageSender,
            messageSendFailureHandler,
            selfDeleteTimer,
        )

        @Provides
        fun sendLocation(
            persistMessage: PersistMessageUseCase,
            @SelfUserId selfUserId: UserId,
            currentClientIdProvider: CurrentClientIdProvider,
            slowSyncRepository: SlowSyncRepository,
            messageSender: MessageSender,
            messageSendFailureHandler: MessageSendFailureHandler,
            selfDeleteTimer: ObserveSelfDeletionTimerSettingsForConversationUseCase,
        ): SendLocationUseCase = SendLocationUseCase(
            persistMessage,
            selfUserId,
            currentClientIdProvider,
            slowSyncRepository,
            messageSender,
            messageSendFailureHandler,
            selfDeleteTimer,
        )

        @Provides
        fun markMessagesAsNotified(conversationRepository: ConversationRepository): MarkMessagesAsNotifiedUseCase =
            MarkMessagesAsNotifiedUseCase(conversationRepository)

        @Provides
        fun sendButtonActionConfirmationMessage(
            messageSender: MessageSender,
            syncManager: SyncStateObserver,
            currentClientIdProvider: CurrentClientIdProvider,
            @SelfUserId selfUserId: UserId,
        ): SendButtonActionConfirmationMessageUseCase = SendButtonActionConfirmationMessageUseCase(
            messageSender,
            syncManager,
            currentClientIdProvider,
            selfUserId,
        )

        @Provides
        fun sendButtonActionMessage(
            messageSender: MessageSender,
            compositeMessageRepository: CompositeMessageRepository,
            messageMetadataRepository: MessageMetadataRepository,
            syncManager: SyncStateObserver,
            currentClientIdProvider: CurrentClientIdProvider,
            @SelfUserId selfUserId: UserId,
        ): SendButtonActionMessageUseCase = SendButtonActionMessageUseCase(
            messageSender,
            compositeMessageRepository,
            messageMetadataRepository,
            syncManager,
            currentClientIdProvider,
            selfUserId,
        )

        @Provides
        fun sendButtonMessage(
            persistMessage: PersistMessageUseCase,
            @SelfUserId selfUserId: UserId,
            provideClientId: CurrentClientIdProvider,
            slowSyncRepository: SlowSyncRepository,
            messageSender: MessageSender,
            messageSendFailureHandler: MessageSendFailureHandler,
            userPropertyRepository: UserPropertyRepository,
            @AccountCoroutineScope scope: CoroutineScope,
        ): SendButtonMessageUseCase = SendButtonMessageUseCase(
            persistMessage = persistMessage,
            selfUserId = selfUserId,
            provideClientId = provideClientId,
            slowSyncRepository = slowSyncRepository,
            messageSender = messageSender,
            messageSendFailureHandler = messageSendFailureHandler,
            userPropertyRepository = userPropertyRepository,
            scope = scope,
        )

        @Provides
        fun sendPollMessage(
            persistMessage: PersistMessageUseCase,
            @SelfUserId selfUserId: UserId,
            currentClientIdProvider: CurrentClientIdProvider,
            slowSyncRepository: SlowSyncRepository,
            messageSender: MessageSender,
            messageSendFailureHandler: MessageSendFailureHandler,
            userPropertyRepository: UserPropertyRepository,
            @AccountCoroutineScope scope: CoroutineScope,
        ): SendPollMessageUseCase = SendPollMessageUseCase(
            persistMessage = persistMessage,
            selfUserId = selfUserId,
            currentClientIdProvider = currentClientIdProvider,
            slowSyncRepository = slowSyncRepository,
            messageSender = messageSender,
            messageSendFailureHandler = messageSendFailureHandler,
            userPropertyRepository = userPropertyRepository,
            scope = scope,
        )

        @Provides
        fun sendPollVote(
            messageSender: MessageSender,
            pollMessageRepository: PollMessageRepository,
            syncManager: SyncStateObserver,
            currentClientIdProvider: CurrentClientIdProvider,
            @SelfUserId selfUserId: UserId,
        ): SendPollVoteUseCase = SendPollVoteUseCase(messageSender, pollMessageRepository, syncManager, currentClientIdProvider, selfUserId)

        @Provides
        fun sendInCallReaction(
            @SelfUserId selfUserId: UserId,
            provideClientId: CurrentClientIdProvider,
            messageSender: MessageSender,
            @AccountCoroutineScope scope: CoroutineScope,
        ): SendInCallReactionUseCase = SendInCallReactionUseCase(selfUserId, provideClientId, messageSender, scope = scope)

        @Provides
        fun getSenderNameByMessageId(messageRepository: MessageRepository): GetSenderNameByMessageIdUseCase =
            GetSenderNameByMessageIdUseCase(messageRepository)

        @Provides
        fun getNextAudioMessageInConversation(messageRepository: MessageRepository): GetNextAudioMessageInConversationUseCase =
            GetNextAudioMessageInConversationUseCase(messageRepository)

        @Provides
        fun sendConfirmation(
            currentClientIdProvider: CurrentClientIdProvider,
            syncManager: SyncStateObserver,
            messageSender: MessageSender,
            @SelfUserId selfUserId: UserId,
            conversationRepository: ConversationRepository,
            messageRepository: MessageRepository,
            userPropertyRepository: UserPropertyRepository,
            featureSupport: FeatureSupport,
        ): SendConfirmationUseCase = SendConfirmationUseCase(
            currentClientIdProvider,
            syncManager,
            messageSender,
            selfUserId,
            conversationRepository,
            messageRepository,
            userPropertyRepository,
            featureSupport,
        )

        @Provides
        @SingleIn(AccountScope::class)
        fun linkPreviewRepository(fileSystem: KaliumFileSystem): LinkPreviewRepository = LinkPreviewRepositoryImpl(fileSystem)

        @Provides
        fun generateLinkPreview(
            repository: LinkPreviewRepository,
            userPropertyRepository: UserPropertyRepository,
            kaliumConfigs: KaliumConfigs,
            @AccountCoroutineScope scope: CoroutineScope,
            detectLinkPreviewTarget: DetectLinkPreviewTargetUseCase,
        ): GenerateLinkPreviewUseCase = GenerateLinkPreviewUseCaseImpl(
            repository,
            userPropertyRepository,
            kaliumConfigs.linkPreviewEnabled,
            scope,
            detectLinkPreviewTarget,
        )

        @Provides
        fun resolveLinkPreviewImages(
            messageRepository: MessageRepository,
            assetRepository: AssetRepository,
            kaliumConfigs: KaliumConfigs,
            dispatcher: KaliumDispatcher,
        ): ResolveLinkPreviewImagesUseCase =
            ResolveLinkPreviewImagesUseCaseImpl(messageRepository, assetRepository, kaliumConfigs.linkPreviewEnabled, dispatcher)

        @Provides
        @SingleIn(AccountScope::class)
        fun unnotifiedMessageAlerts(database: UserDatabaseBuilder, @SelfUserId selfUserId: UserId): UnnotifiedMessageAlerts =
            UnnotifiedMessageAlerts(database, selfUserId)
    }
}
