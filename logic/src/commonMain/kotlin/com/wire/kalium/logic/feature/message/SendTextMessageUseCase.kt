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
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.cryptography.utils.AES256Key
import com.wire.kalium.cryptography.utils.generateRandomAES256Key
import com.wire.kalium.logic.data.asset.AssetRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.id.toApi
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.data.message.draft.MessageDraftRepository
import com.wire.kalium.logic.data.message.linkpreview.MessageLinkPreview
import com.wire.kalium.logic.data.message.mention.MessageMention
import com.wire.kalium.logic.data.properties.UserPropertyRepository
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.data.sync.SlowSyncStatus
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveSelfDeletionTimerSettingsForConversationUseCase
import com.wire.kalium.messaging.sending.MessageSendFailureHandler
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.util.KaliumDispatcher
import com.wire.kalium.util.KaliumDispatcherImpl
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.uuid.Uuid

/**
 * @sample samples.logic.MessageUseCases.sendingBasicTextMessage
 * @sample samples.logic.MessageUseCases.sendingTextMessageWithMentions
 */
// todo(interface). extract interface for use case
@Suppress("LongParameterList")
public class SendTextMessageUseCase internal constructor(
    private val persistMessage: PersistMessageUseCase,
    private val messageDraftRepository: MessageDraftRepository,
    private val selfUserId: QualifiedID,
    private val provideClientId: CurrentClientIdProvider,
    private val assetDataSource: AssetRepository,
    private val slowSyncRepository: SlowSyncRepository,
    private val messageSender: MessageSender,
    private val messageSendFailureHandler: MessageSendFailureHandler,
    private val userPropertyRepository: UserPropertyRepository,
    private val selfDeleteTimer: ObserveSelfDeletionTimerSettingsForConversationUseCase,
    private val dispatchers: KaliumDispatcher = KaliumDispatcherImpl,
    private val pendingMessagesEnabled: Boolean = true,
    private val scope: CoroutineScope,
) {

    private val submissionsMutex = Mutex()
    private val draftSubmissions = mutableMapOf<Pair<ConversationId, Long>, Deferred<MessageOperationResult>>()

    public suspend operator fun invoke(
        conversationId: ConversationId,
        text: String,
        linkPreviews: List<MessageLinkPreview> = emptyList(),
        mentions: List<MessageMention> = emptyList(),
        quotedMessageId: String? = null,
        draftRevision: Long? = null
    ): MessageOperationResult {
        val key = draftRevision?.let { conversationId to it }
        val submission = submissionsMutex.withLock {
            if (draftRevision != null && messageDraftRepository.isPlainTextConsumed(conversationId, draftRevision)) {
                return@withLock CompletableDeferred<MessageOperationResult>(MessageOperationResult.Success)
            }
            key?.let { draftSubmissions[it] } ?: scope.async(dispatchers.io, start = CoroutineStart.LAZY) {
                send(conversationId, text, linkPreviews, mentions, quotedMessageId, draftRevision)
            }.also { pending ->
                if (key != null) {
                    draftSubmissions[key] = pending
                    pending.invokeOnCompletion {
                        scope.launch {
                            submissionsMutex.withLock {
                                if (draftSubmissions[key] === pending) draftSubmissions.remove(key)
                            }
                        }
                    }
                }
            }
        }
        submission.start()
        return submission.await()
    }

    /**
     * Stores [text] as [messageId] in the caller's coroutine and returns whether it was stored; only sending goes on in
     * the session's scope. Cancelled before the message is stored, it stores and sends nothing. A caller that may
     * repeat itself checks for the message first (ADR 13).
     */
    internal suspend fun store(messageId: String, conversationId: ConversationId, text: String): Boolean =
        withContext(dispatchers.io) {
            send(conversationId, text, emptyList(), emptyList(), null, null, messageId, sendLater = true) ==
                MessageOperationResult.Success
        }

    @Suppress("LongParameterList")
    private suspend fun send(
        conversationId: ConversationId,
        text: String,
        linkPreviews: List<MessageLinkPreview>,
        mentions: List<MessageMention>,
        quotedMessageId: String?,
        draftRevision: Long?,
        generatedMessageUuid: String = Uuid.random().toString(),
        sendLater: Boolean = false,
    ): MessageOperationResult {
        val writtenAtMillis = Clock.System.now().toEpochMilliseconds()
        // Extension storage keeps its existing preparation boundary. In-app sends must be
        // visible locally even while foreground sync is resuming or waiting for crypto.
        if (sendLater) awaitSlowSync()

        val expectsReadConfirmation = userPropertyRepository.getReadReceiptsStatus()
        val messageTimer: Duration? = when (val settings = selfDeleteTimer.getSnapshot(conversationId, true)) {
            is ObserveSelfDeletionTimerSettingsForConversationUseCase.Snapshot.Success -> settings.timer.duration
            is ObserveSelfDeletionTimerSettingsForConversationUseCase.Snapshot.Failure -> {
                return MessageOperationResult.Failure(settings.cause)
            }
        }

        val previews = uploadLinkPreviewImages(linkPreviews, conversationId)

        var persistedMessageId: String? = null
        return provideClientId().flatMap { clientId ->
            val message = Message.Regular(
                id = generatedMessageUuid,
                content = MessageContent.Text(
                    value = text,
                    linkPreviews = previews,
                    mentions = mentions,
                    quotedMessageReference = quotedMessageId?.let { quotedMessageId ->
                        MessageContent.QuoteReference(
                            quotedMessageId = quotedMessageId,
                            quotedMessageSha256 = null,
                            isVerified = true
                        )
                    }
                ),
                expectsReadConfirmation = expectsReadConfirmation,
                conversationId = conversationId,
                date = Clock.System.now(),
                clientCreatedAtMillis = writtenAtMillis,
                senderUserId = selfUserId,
                senderClientId = clientId,
                status = Message.Status.Pending,
                editStatus = Message.EditStatus.NotEdited,
                expirationData = messageTimer?.let { Message.ExpirationData(it) },
                isSelfMessage = true,
                linkPreviews = previews
            )
            persistMessage(message).flatMap {
                persistedMessageId = message.id
                // The persisted message now owns retry, even if the screen has gone away.
                draftRevision?.let { messageDraftRepository.consumePlainText(conversationId, it) }
                if (sendLater) {
                    scope.launch(dispatchers.io) {
                        messageSender.sendMessage(message).onFailure { markFailed(it, conversationId, message.id) }
                    }
                    Either.Right(Unit)
                } else {
                    awaitSlowSync()
                    messageSender.sendMessage(message)
                }
            }
        }.onFailure {
            markFailed(it, conversationId, generatedMessageUuid)
        }.fold(
            { MessageOperationResult.Failure(it, persistedMessageId) },
            { MessageOperationResult.Success }
        )
    }

    private suspend fun awaitSlowSync() {
        slowSyncRepository.slowSyncStatus.first { it is SlowSyncStatus.Complete }
    }

    private suspend fun markFailed(failure: CoreFailure, conversationId: ConversationId, messageId: String) {
        messageSendFailureHandler.handleFailureAndUpdateMessageStatus(
            failure = failure,
            conversationId = conversationId,
            messageId = messageId,
            messageType = TYPE,
            scheduleResendIfNoNetwork = pendingMessagesEnabled,
        )
    }

    internal companion object {
        internal const val TYPE = "Text"
    }

    private suspend fun uploadLinkPreviewImages(
        linkPreviews: List<MessageLinkPreview>,
        conversationId: ConversationId
    ): List<MessageLinkPreview> {
        return linkPreviews.map { linkPreview ->
            val imageCopy = linkPreview.image?.let {
                // Generate the otr asymmetric key that will be used to encrypt the data
                it.otrKey = generateRandomAES256Key().data
                // The assetDataSource will encrypt the data with the provided otrKey and upload it if successful
                it.assetDataPath?.let { assetDataPath ->
                    assetDataSource.uploadAndPersistPrivateAsset(
                        mimeType = it.mimeType,
                        assetDataPath = assetDataPath,
                        otrKey = AES256Key(it.otrKey),
                        extension = null,
                        conversationId = conversationId.toApi(),
                        filename = "link-preview-${linkPreview.url}",
                        filetype = it.mimeType
                    ).onFailure { failure ->
                        // on upload failure we still want link previews being included without image
                        kaliumLogger.e("Upload of link preview asset failed: $failure")
                    }.getOrNull()?.let { (assetId, sha256Key) ->
                        val persistedAssetPath = assetDataSource.fetchDecodedAsset(assetId.key).getOrNull()
                        it.assetToken = assetId.assetToken ?: ""
                        it.assetKey = assetId.key
                        it.assetDomain = assetId.domain
                        it.sha256Key = sha256Key.data
                        it.copy(assetDataPath = persistedAssetPath ?: it.assetDataPath)
                    }
                }
            }
            linkPreview.copy(image = imageCopy)
        }
    }
}
