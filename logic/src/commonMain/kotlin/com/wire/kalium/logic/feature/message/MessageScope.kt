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
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.mapLeft
import com.wire.kalium.logic.sync.SyncStateObserver
import com.wire.kalium.messaging.sending.MessageSendFailureHandler
import com.wire.kalium.messaging.sending.MessageSendFailureHandlerImpl
import com.wire.kalium.messaging.sending.MessageSenderImpl
import com.wire.kalium.persistence.dao.message.MessageTimelineDAO
import com.wire.kalium.cells.domain.MessageAttachmentDraftRepository
import com.wire.kalium.cells.domain.usecase.DeleteMessageAttachmentsUseCase
import com.wire.kalium.cells.domain.usecase.GetMessageAttachmentsUseCase
import com.wire.kalium.cells.domain.usecase.PublishAttachmentsUseCase
import com.wire.kalium.cells.domain.usecase.RemoveAttachmentDraftsUseCase
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logic.cache.SelfConversationIdProvider
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.asset.AssetRepository
import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.client.CryptoTransactionProvider
import com.wire.kalium.logic.data.client.remote.ClientRemoteRepository
import com.wire.kalium.logic.data.connection.ConnectionRepository
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.FetchConversationUseCase
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.logic.data.message.timeline.MessageTimelineRepository
import com.wire.kalium.logic.data.message.CompositeMessageRepository
import com.wire.kalium.logic.data.message.MessageMetadataRepository
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.data.message.PollMessageRepository
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.data.message.PersistMessageUseCaseImpl
import com.wire.kalium.logic.data.message.ProtoContentMapper
import com.wire.kalium.logic.data.message.SessionEstablisher
import com.wire.kalium.logic.data.message.SessionEstablisherImpl
import com.wire.kalium.logic.data.message.draft.MessageDraftRepository
import com.wire.kalium.logic.data.message.linkpreview.LinkPreviewRepository
import com.wire.kalium.logic.data.message.linkpreview.LinkPreviewRepositoryImpl
import com.wire.kalium.logic.data.message.reaction.ReactionRepository
import com.wire.kalium.logic.data.message.receipt.ReceiptRepository
import com.wire.kalium.logic.data.mls.MLSMissingUsersMessageRejectionHandler
import com.wire.kalium.logic.data.notification.NotificationEventsManager
import com.wire.kalium.logic.data.prekey.PreKeyRepository
import com.wire.kalium.logic.data.properties.UserPropertyRepository
import com.wire.kalium.logic.data.sync.IncrementalSyncRepository
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.asset.AudioNormalizedLoudnessBuilder
import com.wire.kalium.logic.feature.asset.GetAssetMessageTransferStatusUseCase
import com.wire.kalium.logic.feature.asset.GetAssetMessageTransferStatusUseCaseImpl
import com.wire.kalium.logic.feature.asset.GetImageAssetMessagesForConversationUseCase
import com.wire.kalium.logic.feature.asset.GetImageAssetMessagesForConversationUseCaseImpl
import com.wire.kalium.logic.feature.asset.GetMessageAssetUseCase
import com.wire.kalium.logic.feature.asset.GetMessageAssetPreviewUseCase
import com.wire.kalium.logic.feature.asset.GetMessageAssetPreviewUseCaseImpl
import com.wire.kalium.logic.feature.asset.GetMessageAssetUseCaseImpl
import com.wire.kalium.logic.feature.asset.ObserveAssetStatusesUseCase
import com.wire.kalium.logic.feature.asset.ObserveAssetStatusesUseCaseImpl
import com.wire.kalium.logic.feature.asset.ObserveAssetUploadStateUseCase
import com.wire.kalium.logic.feature.asset.ObserveAssetUploadStateUseCaseImpl
import com.wire.kalium.logic.feature.asset.UpdateAssetMessageTransferStatusUseCase
import com.wire.kalium.logic.feature.asset.UpdateAssetMessageTransferStatusUseCaseImpl
import com.wire.kalium.logic.feature.asset.UpdateAudioMessageNormalizedLoudnessUseCase
import com.wire.kalium.logic.feature.asset.UpdateAudioMessageNormalizedLoudnessUseCaseImpl
import com.wire.kalium.logic.feature.asset.ValidateAssetFileTypeUseCase
import com.wire.kalium.logic.feature.asset.ValidateAssetFileTypeUseCaseImpl
import com.wire.kalium.logic.feature.asset.upload.PersistNewAssetMessageUseCase
import com.wire.kalium.logic.feature.asset.upload.PersistNewAssetMessageUseCaseImpl
import com.wire.kalium.logic.feature.asset.upload.ScheduleNewAssetMessageResult
import com.wire.kalium.logic.feature.asset.upload.ScheduleNewAssetMessageUseCase
import com.wire.kalium.logic.feature.asset.upload.ScheduleNewAssetMessageUseCaseImpl
import com.wire.kalium.logic.feature.asset.upload.standaloneAsset
import com.wire.kalium.logic.feature.asset.upload.validateAssetSharing
import com.wire.kalium.logic.feature.asset.upload.StartTrackedAssetUploadUseCase
import com.wire.kalium.logic.feature.asset.upload.UploadAssetUseCase
import com.wire.kalium.logic.feature.asset.upload.UploadAssetUseCaseImpl
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.feature.incallreaction.SendInCallReactionUseCase
import com.wire.kalium.logic.feature.message.composite.SendButtonActionConfirmationMessageUseCase
import com.wire.kalium.logic.feature.message.composite.SendButtonActionMessageUseCase
import com.wire.kalium.logic.feature.message.composite.SendButtonMessageUseCase
import com.wire.kalium.logic.feature.message.confirmation.ConfirmationDeliveryHandler
import com.wire.kalium.logic.feature.message.confirmation.ConfirmationDeliveryHandlerImpl
import com.wire.kalium.logic.feature.message.confirmation.SendDeliverSignalUseCase
import com.wire.kalium.logic.feature.message.confirmation.SendDeliverSignalUseCaseImpl
import com.wire.kalium.logic.feature.message.draft.GetMessageDraftUseCase
import com.wire.kalium.logic.feature.message.poll.SendPollMessageUseCase
import com.wire.kalium.logic.feature.message.poll.SendPollVoteUseCase
import com.wire.kalium.logic.feature.message.draft.GetMessageDraftUseCaseImpl
import com.wire.kalium.logic.feature.message.draft.RemoveMessageDraftUseCase
import com.wire.kalium.logic.feature.message.draft.RemoveMessageDraftUseCaseImpl
import com.wire.kalium.logic.feature.message.draft.SaveMessageDraftUseCase
import com.wire.kalium.logic.feature.message.draft.SaveMessageDraftUseCaseImpl
import com.wire.kalium.logic.feature.message.ephemeral.DeleteEphemeralMessageForSelfUserAsReceiverUseCaseImpl
import com.wire.kalium.logic.feature.message.ephemeral.DeleteEphemeralMessageForSelfUserAsSenderUseCaseImpl
import com.wire.kalium.logic.feature.message.ephemeral.DeleteEphemeralMessagesAfterEndDateUseCase
import com.wire.kalium.logic.feature.message.ephemeral.DeleteEphemeralMessagesAfterEndDateUseCaseImpl
import com.wire.kalium.logic.feature.message.ephemeral.EnqueueMessageSelfDeletionUseCase
import com.wire.kalium.logic.feature.message.ephemeral.EnqueueMessageSelfDeletionUseCaseImpl
import com.wire.kalium.logic.feature.message.ephemeral.EphemeralMessageDeletionHandler
import com.wire.kalium.logic.feature.message.ephemeral.EphemeralMessageDeletionHandlerImpl
import com.wire.kalium.logic.feature.message.linkpreview.GenerateLinkPreviewUseCase
import com.wire.kalium.logic.feature.message.linkpreview.GenerateLinkPreviewUseCaseImpl
import com.wire.kalium.logic.feature.message.linkpreview.DetectLinkPreviewTargetUseCase
import com.wire.kalium.logic.feature.message.linkpreview.DetectLinkPreviewTargetUseCaseImpl
import com.wire.kalium.logic.feature.message.linkpreview.ResolveLinkPreviewImagesUseCase
import com.wire.kalium.logic.feature.message.linkpreview.ResolveLinkPreviewImagesUseCaseImpl
import com.wire.kalium.logic.feature.message.receipt.SendConfirmationUseCase
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveSelfDeletionTimerSettingsForConversationUseCase
import com.wire.kalium.logic.feature.sessionreset.ResetSessionUseCase
import com.wire.kalium.logic.feature.sessionreset.ResetSessionUseCaseImpl
import com.wire.kalium.logic.feature.user.ObserveFileSharingStatusUseCase
import com.wire.kalium.logic.featureFlags.FeatureSupport
import com.wire.kalium.logic.sync.SendPendingAssetMessageUseCase
import com.wire.kalium.logic.sync.SendPendingAssetMessageUseCaseImpl
import com.wire.kalium.logic.sync.receiver.asset.AudioNormalizedLoudnessScheduler
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldHandler
import com.wire.kalium.logic.util.MessageContentEncoder
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.util.InternalKaliumApi
import com.wire.kalium.util.KaliumDispatcher
import kotlinx.coroutines.CoroutineScope
import com.wire.kalium.messaging.sending.MessageEnvelopeCreator
import com.wire.kalium.messaging.sending.MessageEnvelopeCreatorImpl
import kotlinx.coroutines.flow.first
import com.wire.kalium.messaging.sending.MLSMessageCreator
import com.wire.kalium.messaging.sending.MLSMessageCreatorImpl

@Suppress("LongParameterList")
public class MessageScope internal constructor(
    private val notificationEventsManager: NotificationEventsManager,
    private val connectionRepository: ConnectionRepository,
    private val messageDraftRepository: MessageDraftRepository,
    private val selfUserId: QualifiedID,
    private val currentClientIdProvider: CurrentClientIdProvider,
    private val selfConversationIdProvider: SelfConversationIdProvider,
    private val selfTeamIdProvider: SelfTeamIdProvider,
    internal val messageRepository: MessageRepository,
    private val conversationRepository: ConversationRepository,
    private val attachmentsRepository: Lazy<MessageAttachmentDraftRepository>,
    private val mlsConversationRepository: MLSConversationRepository,
    private val clientRepository: ClientRepository,
    private val clientRemoteRepository: ClientRemoteRepository,
    private val preKeyRepository: PreKeyRepository,
    private val userRepository: UserRepository,
    private val assetRepository: AssetRepository,
    private val reactionRepository: ReactionRepository,
    private val receiptRepository: ReceiptRepository,
    private val syncManager: SyncStateObserver,
    private val slowSyncRepository: SlowSyncRepository,
    private val messageSendingScheduler: MessageSendingScheduler,
    private val audioNormalizedLoudnessScheduler: AudioNormalizedLoudnessScheduler,
    private val userPropertyRepository: UserPropertyRepository,
    private val incrementalSyncRepository: IncrementalSyncRepository,
    private val kaliumFileSystem: KaliumFileSystem,
    private val protoContentMapper: ProtoContentMapper,
    private val observeSelfDeletingMessages: ObserveSelfDeletionTimerSettingsForConversationUseCase,
    private val messageMetadataRepository: MessageMetadataRepository,
    private val staleEpochVerifier: StaleEpochVerifier,
    private val legalHoldHandler: LegalHoldHandler,
    private val observeFileSharingStatusUseCase: ObserveFileSharingStatusUseCase,
    private val getMessageAttachmentsUseCase: Lazy<GetMessageAttachmentsUseCase>,
    private val publishAttachmentsUseCase: Lazy<PublishAttachmentsUseCase>,
    private val removeAttachmentDraftsUseCase: Lazy<RemoveAttachmentDraftsUseCase>,
    private val deleteMessageAttachmentsUseCase: Lazy<DeleteMessageAttachmentsUseCase>,
    private val fetchConversationUseCase: FetchConversationUseCase,
    private val transactionProvider: CryptoTransactionProvider,
    private val compositeMessageRepository: CompositeMessageRepository,
    private val pollMessageRepository: PollMessageRepository,
    private val joinExistingConversationUseCaseProvider: () -> JoinExistingMLSConversationUseCase,
    private val audioNormalizedLoudnessBuilder: AudioNormalizedLoudnessBuilder,
    private val mlsMissingUsersMessageRejectionHandlerProvider: () -> MLSMissingUsersMessageRejectionHandler,
    private val linkPreviewEnabled: Boolean,
    private val scope: CoroutineScope,
    private val kaliumConfigs: KaliumConfigs,
    kaliumLogger: KaliumLogger,
    internal val dispatcher: KaliumDispatcher,
    private val messageTimelineDAO: MessageTimelineDAO,
    private val featureSupport: FeatureSupport,
) {

    private val messageTimelineRepository = MessageTimelineRepository(messageTimelineDAO, selfUserId)

    public val openMessageTimeline: OpenMessageTimelineUseCase
        get() = OpenMessageTimelineUseCase(messageTimelineRepository)

    public val getPaginatedFlowOfMessageListItems: GetPaginatedFlowOfMessageListItemsUseCase
        get() = GetPaginatedFlowOfMessageListItemsUseCase(messageTimelineRepository)

    internal val messageSendFailureHandler: MessageSendFailureHandler
        get() = MessageSendFailureHandlerImpl(
            recipients = ProteusRecipientsDataSource(
                userRepository,
                clientRepository,
                clientRemoteRepository,
                fetchConversationUseCase
            ),
            updateMessageStatus = messageRepository::updateMessageStatus,
            scheduleResend = messageSendingScheduler::scheduleSendingOfPendingMessages
        )

    private val sessionEstablisher: SessionEstablisher
        get() = SessionEstablisherImpl(preKeyRepository::establishSessions)

    private val messageEnvelopeCreator: MessageEnvelopeCreator
        get() = MessageEnvelopeCreatorImpl(
            legalHoldStatus = { conversationRepository.observeLegalHoldStatus(it).first() },
            selfUserId = selfUserId,
            protoContentMapper = protoContentMapper
        )

    private val mlsMessageCreator: MLSMessageCreator
        get() = MLSMessageCreatorImpl(
            legalHoldStatus = { conversationRepository.observeLegalHoldStatus(it).first() },
            commitPendingProposals = mlsConversationRepository::commitPendingProposals,
            joinConversation = { context, conversationId -> joinExistingConversationUseCaseProvider()(context, conversationId) },
            encrypt = mlsConversationRepository::encryptMessage,
            encryptTransient = mlsConversationRepository::encryptTransientMessage,
            encryptTargeted = mlsConversationRepository::encryptTargetedMessage,
            selfUserId = selfUserId,
            protoContentMapper = protoContentMapper
        )

    private val validateAssetMimeTypeUseCase: ValidateAssetFileTypeUseCase
        get() = ValidateAssetFileTypeUseCaseImpl()

    private val messageContentEncoder = MessageContentEncoder()
    private val validateForwardTarget = ValidateForwardTarget(
        conversationRepository,
        selfTeamIdProvider,
        observeSelfDeletingMessages,
        kaliumConfigs.drivePermissionsEnabled,
    )
    private val refreshPendingTextPolicy: RefreshPendingTextPolicy
        get() = RefreshPendingTextPolicy(messageRepository, userPropertyRepository, observeSelfDeletingMessages)

    private val messageSendingInterceptor: MessageSendingInterceptor
        get() = MessageSendingInterceptorImpl(messageContentEncoder, messageRepository)

    internal val ephemeralMessageDeletionHandler: EphemeralMessageDeletionHandler =
        EphemeralMessageDeletionHandlerImpl(
            userSessionCoroutineScope = scope,
            messageRepository = messageRepository,
            deleteEphemeralMessageForSelfUserAsReceiver = deleteEphemeralMessageForSelfUserAsReceiver,
            deleteEphemeralMessageForSelfUserAsSender = deleteEphemeralMessageForSelfUserAsSender,
            selfUserId = selfUserId,
            kaliumLogger = kaliumLogger
        )

    internal val sendDeliverSignalUseCase: SendDeliverSignalUseCase = SendDeliverSignalUseCaseImpl(
        selfUserId = selfUserId,
        messageSender = messageSender,
        currentClientIdProvider = currentClientIdProvider,
        kaliumLogger = kaliumLogger
    )

    internal val confirmationDeliveryHandler: ConfirmationDeliveryHandler = ConfirmationDeliveryHandlerImpl(
        syncManager = syncManager,
        conversationRepository = conversationRepository,
        sendDeliverSignalUseCase = sendDeliverSignalUseCase,
        kaliumLogger = kaliumLogger,
    )

    public val enqueueMessageSelfDeletion: EnqueueMessageSelfDeletionUseCase = EnqueueMessageSelfDeletionUseCaseImpl(
        ephemeralMessageDeletionHandler = ephemeralMessageDeletionHandler
    )

    public val deleteEphemeralMessageEndDate: DeleteEphemeralMessagesAfterEndDateUseCase = DeleteEphemeralMessagesAfterEndDateUseCaseImpl(
        ephemeralMessageDeletionHandler = ephemeralMessageDeletionHandler
    )

    internal val messageSender: MessageSender
        get() = MessageSenderImpl(
            messages = messageRepository,
            transport = messageRepository,
            conversations = conversationRepository,
            session = SyncedSendingSession(syncManager, transactionProvider),
            messageSendFailureHandler = messageSendFailureHandler,
            sessionEstablisher = sessionEstablisher,
            messageEnvelopeCreator = messageEnvelopeCreator,
            mlsMessageCreator = mlsMessageCreator,
            prepareMessage = { message ->
                validateForwardTarget.prepareForDelivery(message)
                    .flatMap { refreshPendingTextPolicy(it) }
                    .flatMap { messageSendingInterceptor.prepareMessage(it) }
            },
            legalHoldEnabledAfter = legalHoldHandler::handleMessageSendFailure,
            verifyEpoch = { context, conversationId -> staleEpochVerifier.verifyEpoch(context, conversationId) },
            handleGroupOutOfSync = mlsMissingUsersMessageRejectionHandlerProvider()::handle,
            broadcastRecipients = userRepository::getAllRecipients,
            enqueueSelfDeletion = { message, expirationData ->
                ephemeralMessageDeletionHandler.enqueueSelfDeletion(message, expirationData)
            },
            scope = scope,
            targetedAndTransientMLSMessagesEnabled = kaliumConfigs.targetedAndTransientMLSMessagesEnabled
        )

    internal val persistMessage: PersistMessageUseCase
        get() = PersistMessageUseCaseImpl(
            messageRepository = messageRepository,
            selfUserId = selfUserId,
            notificationEventsManager = notificationEventsManager,
        )

    public val sendTextMessage: SendTextMessageUseCase by lazy {
        SendTextMessageUseCase(
            persistMessage = persistMessage,
            messageDraftRepository = messageDraftRepository,
            selfUserId = selfUserId,
            provideClientId = currentClientIdProvider,
            assetDataSource = assetRepository,
            slowSyncRepository = slowSyncRepository,
            messageSender = messageSender,
            messageSendFailureHandler = messageSendFailureHandler,
            userPropertyRepository = userPropertyRepository,
            selfDeleteTimer = observeSelfDeletingMessages,
            scope = scope,
        )
    }

    public val resolveForwardedOrigin: ResolveForwardedOriginUseCase by lazy {
        ResolveForwardedOriginUseCase(messageRepository, messageContentEncoder, dispatcher)
    }

    public val forwardMessage: ForwardMessageUseCase by lazy {
        ForwardMessageUseCase(
            messageRepository = messageRepository,
            validateTarget = validateForwardTarget,
            messageContentEncoder = messageContentEncoder,
            persistMessage = persistMessage,
            selfUserId = selfUserId,
            currentClientIdProvider = currentClientIdProvider,
            slowSyncRepository = slowSyncRepository,
            userPropertyRepository = userPropertyRepository,
            messageSender = messageSender,
            failureHandler = messageSendFailureHandler,
            dispatcher = dispatcher,
            scope = scope,
            forwardAsset = ForwardAssetMessage(
                messageRepository, getAssetMessage, getAssetMessageTransferStatus, scheduleAssetMessage, validateForwardTarget,
            )::invoke,
        )
    }

    public val sendMultipartMessage: SendMultipartMessageUseCase
        get() = SendMultipartMessageUseCase(
            persistMessage = persistMessage,
            selfUserId = selfUserId,
            provideClientId = currentClientIdProvider,
            assetDataSource = assetRepository,
            slowSyncRepository = slowSyncRepository,
            messageSender = messageSender,
            messageSendFailureHandler = messageSendFailureHandler,
            userPropertyRepository = userPropertyRepository,
            conversationRepository = conversationRepository,
            attachmentsRepository = attachmentsRepository.value,
            selfDeleteTimer = observeSelfDeletingMessages,
            publishAttachments = publishAttachmentsUseCase.value,
            removeAttachmentDrafts = removeAttachmentDraftsUseCase.value,
            sendAssetMessage = sendAssetMessage,
            scope = scope
        )

    public val sendEditTextMessage: SendEditTextMessageUseCase
        get() = SendEditTextMessageUseCase(
            messageRepository = messageRepository,
            selfUserId = selfUserId,
            provideClientId = currentClientIdProvider,
            slowSyncRepository = slowSyncRepository,
            messageSender = messageSender,
            transactionProvider = transactionProvider,
            messageSendFailureHandler = messageSendFailureHandler,
        )

    public val sendEditMultipartMessage: SendEditMultipartMessageUseCase
        get() = SendEditMultipartMessageUseCase(
            messageRepository = messageRepository,
            selfUserId = selfUserId,
            provideClientId = currentClientIdProvider,
            slowSyncRepository = slowSyncRepository,
            messageSender = messageSender,
            messageSendFailureHandler = messageSendFailureHandler,
            getMessageAttachments = getMessageAttachmentsUseCase.value,
        )

    internal val getAssetMessageTransferStatus: GetAssetMessageTransferStatusUseCase
        get() = GetAssetMessageTransferStatusUseCaseImpl(
            messageRepository,
            dispatcher
        )

    private suspend fun validateForwardUpload(message: Message.Regular): Either<CoreFailure, Unit> {
        val asset = checkNotNull(message.content.standaloneAsset()).value
        return validateAssetSharing(observeFileSharingStatusUseCase, validateAssetMimeTypeUseCase, asset.name.orEmpty(), asset.mimeType)
            .mapLeft { failure ->
                when (failure) {
                    is ScheduleNewAssetMessageResult.Failure.Generic -> failure.coreFailure
                    else -> CoreFailure.Unknown(IllegalStateException("Forward asset upload blocked by file-sharing policy"))
                }
            }
    }

    internal val sendPendingAssetMessage: SendPendingAssetMessageUseCase
        get() = SendPendingAssetMessageUseCaseImpl(
            assetRepository = assetRepository,
            persistMessage = persistMessage,
            updateAssetMessageTransferStatus = updateAssetMessageTransferStatus,
            getAssetMessageTransferStatus = getAssetMessageTransferStatus,
            messageSender = messageSender,
            messageSendFailureHandler = messageSendFailureHandler,
            audioNormalizedLoudnessBuilder = audioNormalizedLoudnessBuilder,
            validateForwardUpload = ::validateForwardUpload,
        )

    public val retryFailedMessage: RetryFailedMessageUseCase
        get() = RetryFailedMessageUseCase(
            messageRepository,
            assetRepository,
            conversationRepository,
            persistMessage,
            publishAttachmentsUseCase.value,
            scope,
            dispatcher,
            messageSender,
            updateAssetMessageTransferStatus,
            getAssetMessageTransferStatus,
            ::validateForwardUpload,
        )

    public val retryFailedMessageAndAwait: RetryFailedMessageAndAwaitUseCase
        get() = RetryFailedMessageAndAwaitUseCase(retryFailedMessage)

    public val getMessageById: GetMessageByIdUseCase
        get() = GetMessageByIdUseCase(messageRepository)

    public val observeMessageById: ObserveMessageByIdUseCase
        get() = ObserveMessageByIdUseCase(messageRepository)

    private val persistNewAssetMessageUseCase: PersistNewAssetMessageUseCase
        get() = PersistNewAssetMessageUseCaseImpl(
            persistMessage,
            currentClientIdProvider,
            userPropertyRepository,
            observeSelfDeletingMessages,
            assetRepository,
            dispatcher
        )

    private fun uploadAssetUseCase(scheduleResendOnNetworkLoss: Boolean): UploadAssetUseCase = UploadAssetUseCaseImpl(
        assetDataSource = assetRepository,
        messageSender = messageSender,
        messageSendFailureHandler = messageSendFailureHandler,
        updateAssetMessageTransferStatus = updateAssetMessageTransferStatus,
        updateAudioNormalizedLoudness = updateAudioMessageNormalizedLoudnessUseCase,
        persistMessage = persistMessage,
        audioNormalizedLoudnessBuilder = audioNormalizedLoudnessBuilder,
        dispatcher = dispatcher,
        scheduleResendOnNetworkLoss = scheduleResendOnNetworkLoss,
    )

    public val sendAssetMessage: ScheduleNewAssetMessageUseCase
        get() = scheduleAssetMessage

    public val startTrackedAssetUpload: StartTrackedAssetUploadUseCase
        get() = StartTrackedAssetUploadUseCase(createAssetMessageScheduler(scheduleResendOnNetworkLoss = false))

    internal val scheduleAssetMessage: ScheduleNewAssetMessageUseCaseImpl
        get() = createAssetMessageScheduler(scheduleResendOnNetworkLoss = true)

    private fun createAssetMessageScheduler(scheduleResendOnNetworkLoss: Boolean): ScheduleNewAssetMessageUseCaseImpl =
        ScheduleNewAssetMessageUseCaseImpl(
            persistNewAssetMessage = persistNewAssetMessageUseCase,
            uploadAsset = uploadAssetUseCase(scheduleResendOnNetworkLoss),
            updateAssetMessageTransferStatus = updateAssetMessageTransferStatus,
            userId = selfUserId,
            slowSyncRepository = slowSyncRepository,
            messageRepository = messageRepository,
            observeFileSharingStatus = observeFileSharingStatusUseCase,
            validateAssetFileUseCase = validateAssetMimeTypeUseCase,
            messageSendFailureHandler = messageSendFailureHandler,
            scope = scope,
            dispatcher = dispatcher,
            scheduleResendOnNetworkLoss = scheduleResendOnNetworkLoss,
        )

    public val getAssetMessagePreview: GetMessageAssetPreviewUseCase
        get() = GetMessageAssetPreviewUseCaseImpl(assetRepository, messageRepository, scope, dispatcher)

    public val getAssetMessage: GetMessageAssetUseCase
        get() = GetMessageAssetUseCaseImpl(
            assetRepository,
            messageRepository,
            userRepository,
            updateAssetMessageTransferStatus,
            audioNormalizedLoudnessScheduler,
            scope,
            dispatcher
        )

    public val getImageAssetMessagesByConversation: GetImageAssetMessagesForConversationUseCase
        get() = GetImageAssetMessagesForConversationUseCaseImpl(
            dispatcher,
            messageRepository
        )

    public val getRecentMessages: GetRecentMessagesUseCase
        get() = GetRecentMessagesUseCase(
            messageRepository,
            slowSyncRepository
        )

    public val deleteMessage: DeleteMessageUseCase
        get() = DeleteMessageUseCase(
            messageRepository,
            assetRepository,
            slowSyncRepository,
            messageSender,
            selfUserId,
            currentClientIdProvider,
            selfConversationIdProvider,
            deleteMessageAttachmentsUseCase.value,
        )

    public val toggleReaction: ToggleReactionUseCase
        get() = ToggleReactionUseCase(
            currentClientIdProvider,
            selfUserId,
            slowSyncRepository,
            reactionRepository,
            messageSender,
        )

    public val observeMessageReactions: ObserveMessageReactionsUseCase
        get() = ObserveMessageReactionsUseCaseImpl(
            reactionRepository = reactionRepository
        )

    public val observeMessageReceipts: ObserveMessageReceiptsUseCase
        get() = ObserveMessageReceiptsUseCaseImpl(
            receiptRepository = receiptRepository
        )

    public val sendKnock: SendKnockUseCase
        get() = SendKnockUseCase(
            persistMessage,
            selfUserId,
            currentClientIdProvider,
            slowSyncRepository,
            messageSender,
            messageSendFailureHandler,
            observeSelfDeletingMessages
        )

    public val sendLocation: SendLocationUseCase
        get() = SendLocationUseCase(
            persistMessage = persistMessage,
            selfUserId = selfUserId,
            currentClientIdProvider = currentClientIdProvider,
            slowSyncRepository = slowSyncRepository,
            messageSender = messageSender,
            messageSendFailureHandler = messageSendFailureHandler,
            selfDeleteTimer = observeSelfDeletingMessages,
        )

    public val markMessagesAsNotified: MarkMessagesAsNotifiedUseCase
        get() = MarkMessagesAsNotifiedUseCase(conversationRepository)

    public val updateAssetMessageTransferStatus: UpdateAssetMessageTransferStatusUseCase
        get() = UpdateAssetMessageTransferStatusUseCaseImpl(
            messageRepository
        )

    public val getNotifications: GetNotificationsUseCase
        get() = GetNotificationsUseCaseImpl(
            connectionRepository = connectionRepository,
            messageRepository = messageRepository,
            incrementalSyncRepository = incrementalSyncRepository,
            notificationEventsManager = notificationEventsManager
        )

    internal val sendConfirmation: SendConfirmationUseCase
        get() = SendConfirmationUseCase(
            currentClientIdProvider,
            syncManager,
            messageSender,
            selfUserId,
            conversationRepository,
            messageRepository,
            userPropertyRepository,
            featureSupport
        )

    private val sessionResetSender: SessionResetSender
        get() = SessionResetSenderImpl(slowSyncRepository, selfUserId, currentClientIdProvider, messageSender, dispatcher)

    public val resetSession: ResetSessionUseCase
        get() = ResetSessionUseCaseImpl(transactionProvider, sessionResetSender, messageRepository)

    public val sendButtonActionConfirmationMessage: SendButtonActionConfirmationMessageUseCase
        get() = SendButtonActionConfirmationMessageUseCase(
            syncManager = syncManager,
            messageSender = messageSender,
            selfUserId = selfUserId,
            currentClientIdProvider = currentClientIdProvider
        )

    public val sendButtonActionMessage: SendButtonActionMessageUseCase
        get() = SendButtonActionMessageUseCase(
            syncManager = syncManager,
            messageSender = messageSender,
            selfUserId = selfUserId,
            currentClientIdProvider = currentClientIdProvider,
            messageMetadataRepository = messageMetadataRepository,
            compositeMessageRepository = compositeMessageRepository
        )

    @OptIn(InternalKaliumApi::class)
    public val sendButtonMessage: SendButtonMessageUseCase
        get() = SendButtonMessageUseCase(
            persistMessage = persistMessage,
            selfUserId = selfUserId,
            provideClientId = currentClientIdProvider,
            slowSyncRepository = slowSyncRepository,
            messageSender = messageSender,
            messageSendFailureHandler = messageSendFailureHandler,
            userPropertyRepository = userPropertyRepository,
            scope = scope
        )

    public val sendPollMessage: SendPollMessageUseCase
        get() = SendPollMessageUseCase(
            persistMessage = persistMessage,
            selfUserId = selfUserId,
            currentClientIdProvider = currentClientIdProvider,
            slowSyncRepository = slowSyncRepository,
            messageSender = messageSender,
            messageSendFailureHandler = messageSendFailureHandler,
            userPropertyRepository = userPropertyRepository,
            scope = scope
        )

    public val sendPollVote: SendPollVoteUseCase
        get() = SendPollVoteUseCase(
            messageSender = messageSender,
            pollMessageRepository = pollMessageRepository,
            syncManager = syncManager,
            currentClientIdProvider = currentClientIdProvider,
            selfUserId = selfUserId
        )

    private val deleteEphemeralMessageForSelfUserAsSender: DeleteEphemeralMessageForSelfUserAsSenderUseCaseImpl
        get() = DeleteEphemeralMessageForSelfUserAsSenderUseCaseImpl(
            messageRepository = messageRepository,
            assetRepository = assetRepository,
        )

    private val deleteEphemeralMessageForSelfUserAsReceiver: DeleteEphemeralMessageForSelfUserAsReceiverUseCaseImpl
        get() = DeleteEphemeralMessageForSelfUserAsReceiverUseCaseImpl(
            messageRepository = messageRepository,
            assetRepository = assetRepository,
            currentClientIdProvider = currentClientIdProvider,
            messageSender = messageSender,
            selfUserId = selfUserId,
            selfConversationIdProvider = selfConversationIdProvider,
            syncManager = syncManager,
        )

    public val getSearchedConversationMessagePosition: GetSearchedConversationMessagePositionUseCase
        get() = GetSearchedConversationMessagePositionUseCaseImpl(
            messageRepository = messageRepository
        )

    public val searchMessagesInConversation: SearchMessagesInConversationUseCase
        get() = SearchMessagesInConversationUseCaseImpl(
            messageRepository = messageRepository
        )

    public val searchMessagesGlobally: SearchMessagesGloballyUseCase
        get() = SearchMessagesGloballyUseCaseImpl(
            messageRepository = messageRepository
        )

    public val observeAssetStatuses: ObserveAssetStatusesUseCase get() = ObserveAssetStatusesUseCaseImpl(messageRepository)

    public val saveMessageDraftUseCase: SaveMessageDraftUseCase
        get() = SaveMessageDraftUseCaseImpl(messageDraftRepository)

    public val getMessageDraftUseCase: GetMessageDraftUseCase
        get() = GetMessageDraftUseCaseImpl(messageRepository, messageDraftRepository)

    public val removeMessageDraftUseCase: RemoveMessageDraftUseCase
        get() = RemoveMessageDraftUseCaseImpl(messageDraftRepository)

    public val sendInCallReactionUseCase: SendInCallReactionUseCase
        get() = SendInCallReactionUseCase(
            selfUserId = selfUserId,
            provideClientId = currentClientIdProvider,
            messageSender = messageSender,
            dispatchers = dispatcher,
            scope = scope,
        )

    public val getSenderNameByMessageId: GetSenderNameByMessageIdUseCase
        get() = GetSenderNameByMessageIdUseCase(messageRepository)

    public val getNextAudioMessageInConversation: GetNextAudioMessageInConversationUseCase
        get() = GetNextAudioMessageInConversationUseCase(messageRepository)

    public val observeAssetUploadState: ObserveAssetUploadStateUseCase
        get() = ObserveAssetUploadStateUseCaseImpl(messageRepository, attachmentsRepository.value)

    public val updateAudioMessageNormalizedLoudnessUseCase: UpdateAudioMessageNormalizedLoudnessUseCase
        get() = UpdateAudioMessageNormalizedLoudnessUseCaseImpl(messageRepository = messageRepository)

    @OptIn(InternalKaliumApi::class)
    private val linkPreviewRepository: LinkPreviewRepository by lazy {
        LinkPreviewRepositoryImpl(
            kaliumFileSystem = kaliumFileSystem
        )
    }

    public val generateLinkPreview: GenerateLinkPreviewUseCase
        get() = GenerateLinkPreviewUseCaseImpl(
            repository = linkPreviewRepository,
            userPropertyRepository = userPropertyRepository,
            linkPreviewEnabled = linkPreviewEnabled,
            scope = scope
        )

    public val detectLinkPreviewTarget: DetectLinkPreviewTargetUseCase
        get() = DetectLinkPreviewTargetUseCaseImpl()

    public val resolveLinkPreviewImages: ResolveLinkPreviewImagesUseCase
        get() = ResolveLinkPreviewImagesUseCaseImpl(messageRepository, assetRepository, linkPreviewEnabled, dispatcher)
}
