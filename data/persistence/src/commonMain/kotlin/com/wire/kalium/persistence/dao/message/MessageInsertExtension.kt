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
package com.wire.kalium.persistence.dao.message

import app.cash.sqldelight.async.coroutines.await
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.wire.kalium.persistence.ConversationsQueries
import com.wire.kalium.persistence.CellFilesQueries
import com.wire.kalium.persistence.MessageAttachmentsQueries
import com.wire.kalium.persistence.MessagesQueries
import com.wire.kalium.persistence.UnreadEventsQueries
import com.wire.kalium.persistence.adapter.QualifiedIDListAdapter
import com.wire.kalium.persistence.adapter.StringListAdapter
import com.wire.kalium.persistence.content.ButtonContentQueries
import com.wire.kalium.persistence.content.PollContentQueries
import com.wire.kalium.persistence.dao.UserIDEntity
import com.wire.kalium.persistence.dao.unread.UnreadEventTypeEntity
import kotlin.time.Instant
import kotlinx.serialization.json.Json

internal fun MessageEntityContent.Asset.hasValidRemoteData() =
    assetId.isNotEmpty() && assetOtrKey.isNotEmpty() && assetSha256Key.isNotEmpty()

/**
 * Explaining that this is mainly used to share a bit of logic between MessageDAO and MigrationDAO
 */
internal interface MessageInsertExtension {
    /** Updates an existing asset from the same sender, returning whether a valid follow-up was applied. */
    suspend fun updateAssetMessageIfValid(message: MessageEntity): Boolean
    fun contentTypeOf(content: MessageEntityContent): MessageEntity.ContentType
    suspend fun insertMessageOrIgnore(message: MessageEntity, withUnreadEvents: Boolean = true)
}

@Suppress("LongParameterList")
internal class MessageInsertExtensionImpl(
    private val messagesQueries: MessagesQueries,
    private val cellFilesQueries: CellFilesQueries,
    private val attachmentQueries: MessageAttachmentsQueries,
    private val unreadEventsQueries: UnreadEventsQueries,
    private val conversationsQueries: ConversationsQueries,
    private val buttonContentQueries: ButtonContentQueries,
    private val pollContentQueries: PollContentQueries,
    private val selfUserIDEntity: UserIDEntity
) : MessageInsertExtension {

    @Suppress("ReturnCount", "CyclomaticComplexMethod")
    override suspend fun updateAssetMessageIfValid(message: MessageEntity): Boolean {
        if (message !is MessageEntity.Regular) return false
        val forward = message.content as? MessageEntityContent.Forward
        val content = (forward?.body ?: message.content) as? MessageEntityContent.Asset ?: return false
        if (forward != null && (message.senderUserId != selfUserIDEntity || !content.hasValidRemoteData())) return false
        if (!content.hasValidRemoteData() && content.assetPreview == null) return false
        // Read only the identity and asset fields, once, while the caller owns the write transaction.
        val existing = messagesQueries.selectAssetMessageUpdateState(message.id, message.conversationId).awaitAsOneOrNull()
            ?: return false
        if (message.senderUserId != existing.sender_user_id || message.senderClientId != existing.sender_client_id) return false
        if (contentTypeOf(message.content) != existing.content_type) return false
        val missingOriginal = existing.asset_id.isEmpty() || existing.asset_otr_key.isEmpty() || existing.asset_sha256.isEmpty()
        if (forward != null && (!missingOriginal || existing.status != MessageEntity.Status.PENDING ||
                existing.visibility != MessageEntity.Visibility.VISIBLE)
        ) return false
        val updateOriginal = content.hasValidRemoteData() && missingOriginal
        val updatePreview = content.assetPreview != null && content.assetId == existing.asset_id &&
            content.assetPreview != assetPreviewEntity(
                existing.preview_asset_mime_type, existing.preview_asset_size,
                existing.preview_asset_width, existing.preview_asset_height,
                existing.preview_asset_id, existing.preview_asset_domain, existing.preview_asset_token,
                existing.preview_asset_otr_key, existing.preview_asset_sha256, existing.preview_asset_encryption_algorithm,
            )
        if (!updateOriginal && !updatePreview) return false
        with(content) {
            if (updateOriginal) {
                // Completed originals are immutable; only an incomplete original may be filled in.
                messagesQueries.updateAssetContent(
                    messageId = message.id,
                    conversationId = message.conversationId,
                    visibility = message.visibility,
                    clientCreatedAtMillis = message.clientCreatedAtMillis,
                    assetId = assetId,
                    assetDomain = assetDomain,
                    assetToken = assetToken,
                    assetSize = assetSizeInBytes,
                    assetMimeType = assetMimeType,
                    assetName = assetName,
                    assetOtrKey = assetOtrKey,
                    assetSha256 = assetSha256Key,
                    assetEncryptionAlgorithm = assetEncryptionAlgorithm,
                    assetNormalizedLoudness = assetNormalizedLoudness,
                ).await()
            }
            // A completed local upload can discard a failed, temporary preview. Remote previews
            // must survive original-only continuations that arrive out of order.
            val discardPendingPreview = updateOriginal && message.senderUserId == selfUserIDEntity &&
                existing.preview_asset_id != null && existing.preview_asset_sha256?.isEmpty() == true
            if (assetPreview != null || discardPendingPreview) updateAssetPreview(message, assetPreview)
        }
        return true
    }

    private suspend fun updateAssetPreview(message: MessageEntity, preview: AssetPreviewEntity?) {
        messagesQueries.updateAssetPreviewContent(
            messageId = message.id,
            conversationId = message.conversationId,
            assetPreviewMimeType = preview?.mimeType,
            assetPreviewSize = preview?.size,
            assetPreviewWidth = preview?.width,
            assetPreviewHeight = preview?.height,
            assetPreviewId = preview?.id,
            assetPreviewDomain = preview?.domain,
            assetPreviewToken = preview?.token,
            assetPreviewOtrKey = preview?.otrKey,
            assetPreviewSha256 = preview?.sha256,
            assetPreviewEncryptionAlgorithm = preview?.encryptionAlgorithm,
        )
    }

    override suspend fun insertMessageOrIgnore(message: MessageEntity, withUnreadEvents: Boolean) {
        // The caller owns one write transaction. Ignore only an existing identity; every other
        // base/content/unread failure must roll back that transaction and reach its caller.
        if (!insertBaseMessage(message)) return
        insertMessageContent(message)
        if (withUnreadEvents) {
            insertUnreadEvent(message)
        }
    }

    private suspend fun insertBaseMessage(message: MessageEntity): Boolean {
        // do not add withContext
        messagesQueries.insertOrIgnoreMessage(
            id = message.id,
            conversation_id = message.conversationId,
            creation_date = message.date,
            sender_user_id = message.senderUserId,
            sender_client_id = if (message is MessageEntity.Regular) message.senderClientId else null,
            visibility = message.visibility,
            last_edit_date =
                if (message is MessageEntity.Regular && message.editStatus is MessageEntity.EditStatus.Edited) message.editStatus.lastDate
                else null,
            status = message.status,
            content_type = contentTypeOf(message.content),
            expects_read_confirmation = if (message is MessageEntity.Regular) message.expectsReadConfirmation else false,
            expire_after_millis = if (message is MessageEntity.Regular) message.expireAfterMs else null,
            self_deletion_end_date = if (message is MessageEntity.Regular) message.selfDeletionEndDate else null,
            client_created_at_millis = (message as? MessageEntity.Regular)?.let { regular ->
                regular.clientCreatedAtMillis ?: regular.date.toEpochMilliseconds().takeIf {
                    regular.isSelfMessage && regular.status == MessageEntity.Status.PENDING
                }
            }
        )
        return messagesQueries.selectChanges().awaitAsOne() > 0
    }

    @Suppress("LongMethod", "ComplexMethod")
    private suspend fun insertMessageContent(message: MessageEntity, content: MessageEntityContent = message.content) {
        when (content) {
            is MessageEntityContent.Forward -> {
                messagesQueries.insertForward(
                    message.id, message.conversationId, content.metadata.bodyType, Json.encodeToString(content.metadata)
                )
                insertMessageContent(message, content.body)
                if (content.body is MessageEntityContent.Asset && !content.body.hasValidRemoteData() &&
                    message.status == MessageEntity.Status.PENDING && message.senderUserId == selfUserIDEntity
                ) {
                    messagesQueries.markStagedForwardAsset(message.id, message.conversationId)
                }
                content.attachments.forEachIndexed { index, asset ->
                    messagesQueries.insertForwardAttachment(
                        message.id,
                        message.conversationId,
                        index.toLong(),
                        asset.assetId,
                        asset.assetDomain.orEmpty(),
                        asset.assetPreview?.id,
                        asset.assetPreview?.domain.orEmpty(),
                        Json.encodeToString(asset),
                    )
                }
            }
            is MessageEntityContent.Text -> {
                messagesQueries.insertMessageTextContent(
                    message_id = message.id,
                    conversation_id = message.conversationId,
                    text_body = content.messageBody,
                    quoted_message_id = content.quotedMessageId,
                    is_quote_verified = content.isQuoteVerified
                )
                content.linkPreview.forEach {
                    messagesQueries.insertMessageLinkPreview(
                        message_id = message.id,
                        conversation_id = message.conversationId,
                        url = it.url,
                        url_offset = it.urlOffset,
                        permanent_url = it.permanentUrl,
                        summary = it.summary,
                        title = it.title,
                        image_local_path = it.imageLocalPath,
                        image_width = it.imageWidth,
                        image_height = it.imageHeight,
                        image_mime_type = it.imageMimeType,
                        image_asset_key = it.imageAssetKey,
                        image_asset_token = it.imageAssetToken,
                        image_asset_domain = it.imageAssetDomain,
                        image_otr_key = it.imageOtrKey,
                        image_sha256 = it.imageSha256,
                        image_encryption_algorithm = it.imageEncryptionAlgorithm
                    )
                }
                content.mentions.forEach {
                    messagesQueries.insertMessageMention(
                        message_id = message.id,
                        conversation_id = message.conversationId,
                        start = it.start,
                        length = it.length,
                        user_id = it.userId
                    )
                }
            }

            is MessageEntityContent.RestrictedAsset -> messagesQueries.insertMessageRestrictedAssetContent(
                message_id = message.id,
                conversation_id = message.conversationId,
                asset_mime_type = content.mimeType,
                asset_size = content.assetSizeInBytes,
                asset_name = content.assetName
            )

            is MessageEntityContent.Asset -> {
                messagesQueries.insertMessageAssetContent(
                    message_id = message.id,
                    conversation_id = message.conversationId,
                    asset_size = content.assetSizeInBytes,
                    asset_name = content.assetName,
                    asset_mime_type = content.assetMimeType,
                    asset_otr_key = content.assetOtrKey,
                    asset_sha256 = content.assetSha256Key,
                    asset_id = content.assetId,
                    asset_token = content.assetToken,
                    asset_domain = content.assetDomain,
                    asset_encryption_algorithm = content.assetEncryptionAlgorithm,
                    asset_width = content.assetWidth,
                    asset_height = content.assetHeight,
                    asset_duration_ms = content.assetDurationMs,
                    asset_normalized_loudness = content.assetNormalizedLoudness,
                    preview_asset_mime_type = content.assetPreview?.mimeType,
                    preview_asset_size = content.assetPreview?.size,
                    preview_asset_width = content.assetPreview?.width,
                    preview_asset_height = content.assetPreview?.height,
                    preview_asset_id = content.assetPreview?.id,
                    preview_asset_domain = content.assetPreview?.domain,
                    preview_asset_token = content.assetPreview?.token,
                    preview_asset_otr_key = content.assetPreview?.otrKey,
                    preview_asset_sha256 = content.assetPreview?.sha256,
                    preview_asset_encryption_algorithm = content.assetPreview?.encryptionAlgorithm,
                )
            }

            is MessageEntityContent.Unknown -> messagesQueries.insertMessageUnknownContent(
                message_id = message.id,
                conversation_id = message.conversationId,
                unknown_encoded_data = content.encodedData,
                unknown_type_name = content.typeName
            )

            is MessageEntityContent.FailedDecryption -> messagesQueries.insertSystemFailedDecryption(
                message_id = message.id,
                conversation_id = message.conversationId,
                unknown_encoded_data = content.encodedData,
                error_code = content.code?.toLong()
            )

            is MessageEntityContent.MemberChange -> messagesQueries.insertSystemMemberChange(
                message_id = message.id,
                conversation_id = message.conversationId,
                member_change_list = QualifiedIDListAdapter.encode(content.memberUserIdList),
                member_change_type = content.memberChangeType.name
            )

            is MessageEntityContent.MissedCall -> messagesQueries.insertMissedCallMessage(
                message_id = message.id,
                conversation_id = message.conversationId,
                caller_id = message.senderUserId
            )

            is MessageEntityContent.Knock -> {
                /** NO-OP. No need to insert any content for Knock messages */
            }

            is MessageEntityContent.ConversationRenamed -> messagesQueries.insertSystemConversationRenamed(
                message_id = message.id,
                conversation_id = message.conversationId,
                conversation_name = content.conversationName
            )

            is MessageEntityContent.TeamMemberRemoved -> {
                /* no-op */
            }

            is MessageEntityContent.CryptoSessionReset -> {
                /* no-op */
            }

            is MessageEntityContent.HistoryLost -> {
                /* no-op */
            }

            is MessageEntityContent.HistoryLostProtocolChanged -> {
                /* no-op */
            }

            is MessageEntityContent.ConversationReceiptModeChanged -> messagesQueries.insertSystemConversationReceiptModeChanged(
                message_id = message.id,
                conversation_id = message.conversationId,
                receipt_mode = content.receiptMode
            )

            is MessageEntityContent.NewConversationReceiptMode -> messagesQueries.insertSystemNewConversationReceiptMode(
                message_id = message.id,
                conversation_id = message.conversationId,
                receipt_mode = content.receiptMode
            )

            is MessageEntityContent.ConversationMessageTimerChanged -> messagesQueries.insertSystemConversationTimerChanged(
                message_id = message.id,
                conversation_id = message.conversationId,
                message_timer = content.messageTimer
            )

            is MessageEntityContent.Composite -> insertCompositeMessage(content, message)
            is MessageEntityContent.Poll -> insertPollMessage(content, message)
            is MessageEntityContent.ConversationCreated,
            is MessageEntityContent.MLSWrongEpochWarning -> {
                /* no-op */
            }

            is MessageEntityContent.ConversationDegradedMLS -> {
                /* no-op */
            }

            is MessageEntityContent.ConversationVerifiedMLS -> {
                /* no-op */
            }

            is MessageEntityContent.ConversationDegradedProteus -> {
                /* no-op */
            }

            is MessageEntityContent.ConversationVerifiedProteus -> {
                /* no-op */
            }

            is MessageEntityContent.Federation -> {
                messagesQueries.insertSystemFederationTerminated(
                    message_id = message.id,
                    conversation_id = message.conversationId,
                    domain_list = StringListAdapter.encode(content.domainList),
                    federation_type = content.type.name
                )
            }

            is MessageEntityContent.ConversationProtocolChanged -> messagesQueries.insertSystemConversationProtocolChanged(
                message_id = message.id,
                conversation_id = message.conversationId,
                protocol = content.protocol.name
            )

            is MessageEntityContent.ConversationProtocolChangedDuringACall -> {
                // No content table needed - message exists only in Message table
            }

            is MessageEntityContent.Location -> messagesQueries.insertLocationMessageContent(
                message_id = message.id,
                conversation_id = message.conversationId,
                latitude = content.latitude,
                longitude = content.longitude,
                name = content.name,
                zoom = content.zoom
            )

            is MessageEntityContent.LegalHold -> messagesQueries.insertSystemLegalHold(
                message_id = message.id,
                conversation_id = message.conversationId,
                legal_hold_member_list = QualifiedIDListAdapter.encode(content.memberUserIdList),
                legal_hold_type = content.type.name
            )

            is MessageEntityContent.Multipart -> {
                messagesQueries.insertMessageTextContent(
                    message_id = message.id,
                    conversation_id = message.conversationId,
                    text_body = content.messageBody,
                    quoted_message_id = content.quotedMessageId,
                    is_quote_verified = content.isQuoteVerified
                )
                content.linkPreview.forEach {
                    messagesQueries.insertMessageLinkPreview(
                        message_id = message.id,
                        conversation_id = message.conversationId,
                        url = it.url,
                        url_offset = it.urlOffset,
                        permanent_url = it.permanentUrl,
                        summary = it.summary,
                        title = it.title,
                        image_local_path = it.imageLocalPath,
                        image_width = it.imageWidth,
                        image_height = it.imageHeight,
                        image_mime_type = it.imageMimeType,
                        image_asset_key = it.imageAssetKey,
                        image_asset_token = it.imageAssetToken,
                        image_asset_domain = it.imageAssetDomain,
                        image_otr_key = it.imageOtrKey,
                        image_sha256 = it.imageSha256,
                        image_encryption_algorithm = it.imageEncryptionAlgorithm
                    )
                }
                content.mentions.forEach {
                    messagesQueries.insertMessageMention(
                        message_id = message.id,
                        conversation_id = message.conversationId,
                        start = it.start,
                        length = it.length,
                        user_id = it.userId
                    )
                }
                content.attachments.forEachIndexed { index, attachment ->
                    cellFilesQueries.upsertAttachmentFile(
                        uuid = attachment.assetId,
                        conversationId = message.conversationId.toString(),
                        localPath = attachment.localPath,
                        size = attachment.assetSize,
                        downloadedAt = message.date.toEpochMilliseconds(),
                        modifiedAt = message.date.toEpochMilliseconds(),
                        isOffline = 0,
                        assetVersionId = attachment.assetVersionId,
                        cellAsset = 1,
                        contentUrl = null,
                        previewUrl = attachment.previewUrl,
                        assetMimeType = attachment.mimeType,
                        assetPath = attachment.assetPath,
                        contentHash = attachment.contentHash,
                        assetWidth = attachment.assetWidth?.toLong(),
                        assetHeight = attachment.assetHeight?.toLong(),
                        assetDurationMs = attachment.assetDuration,
                        assetTransferStatus = attachment.assetTransferStatus,
                        contentUrlExpiresAt = attachment.contentExpiresAt,
                        editSupported = if (attachment.isEditSupported) 1 else 0,
                    )
                    attachmentQueries.insertCellAttachment(
                        asset_id = attachment.assetId,
                        message_id = message.id,
                        conversation_id = message.conversationId,
                        asset_index = index.toLong(),
                    )
                }
            }

            is MessageEntityContent.NewConversationWithCellMessage -> {
                /* no-op */
            }

            is MessageEntityContent.NewConversationWithCellSelfDeleteDisabledMessage -> {
                /* no-op */
            }

            is MessageEntityContent.CellEditorAccessMessage -> {
                /* no-op */
            }

            is MessageEntityContent.CellViewerAccessMessage -> {
                /* no-op */
            }

            is MessageEntityContent.ConversationAppsAccessChanged -> messagesQueries.insertSystemConversationAppsEnabledChanged(
                message_id = message.id,
                conversation_id = message.conversationId,
                is_apps_enabled = content.isEnabled
            )

        }
    }

    @Suppress("LongMethod")
    private suspend fun insertUnreadEvent(message: MessageEntity) {
        val lastRead = conversationsQueries.getConversationLastReadDate(message.conversationId).awaitAsOneOrNull()
            ?: Instant.DISTANT_PAST

        if (!message.isSelfMessage && message.date > lastRead) {
            when (val content = message.content) {
                is MessageEntityContent.Knock -> unreadEventsQueries.insertEvent(
                    message.id,
                    UnreadEventTypeEntity.KNOCK,
                    message.conversationId,
                    message.date
                )

                is MessageEntityContent.Text -> insertUnreadTextContent(
                    message,
                    content
                )

                is MessageEntityContent.Multipart -> {
                    val caption = content
                    if (caption.mentions.any { it.isEveryone } && !caption.messageBody.isNullOrBlank()) {
                        insertUnreadTextContent(
                            message,
                            MessageEntityContent.Text(
                                messageBody = caption.messageBody.orEmpty(),
                                mentions = caption.mentions,
                                quotedMessageId = caption.quotedMessageId
                            )
                        )
                    } else {
                        unreadEventsQueries.insertEvent(message.id, UnreadEventTypeEntity.MESSAGE, message.conversationId, message.date)
                    }
                }

                is MessageEntityContent.Forward,
                is MessageEntityContent.Asset,
                is MessageEntityContent.RestrictedAsset,
                is MessageEntityContent.Composite,
                is MessageEntityContent.Poll,
                is MessageEntityContent.Location,
                is MessageEntityContent.FailedDecryption -> unreadEventsQueries.insertEvent(
                    message.id,
                    UnreadEventTypeEntity.MESSAGE,
                    message.conversationId,
                    message.date
                )

                MessageEntityContent.MissedCall -> unreadEventsQueries.insertEvent(
                    message.id,
                    UnreadEventTypeEntity.MISSED_CALL,
                    message.conversationId,
                    message.date
                )

                is MessageEntityContent.Unknown,
                MessageEntityContent.ConversationCreated,
                is MessageEntityContent.ConversationMessageTimerChanged,
                is MessageEntityContent.ConversationReceiptModeChanged,
                is MessageEntityContent.ConversationRenamed,
                is MessageEntityContent.ConversationProtocolChanged,
                is MessageEntityContent.ConversationProtocolChangedDuringACall,
                MessageEntityContent.CryptoSessionReset,
                MessageEntityContent.HistoryLost,
                MessageEntityContent.HistoryLostProtocolChanged,
                MessageEntityContent.MLSWrongEpochWarning,
                is MessageEntityContent.MemberChange,
                is MessageEntityContent.NewConversationReceiptMode,
                is MessageEntityContent.Federation,
                MessageEntityContent.ConversationDegradedMLS,
                MessageEntityContent.ConversationVerifiedMLS,
                MessageEntityContent.ConversationDegradedProteus,
                MessageEntityContent.ConversationVerifiedProteus,
                is MessageEntityContent.TeamMemberRemoved,
                is MessageEntityContent.LegalHold,
                is MessageEntityContent.NewConversationWithCellMessage,
                is MessageEntityContent.ConversationAppsAccessChanged,
                is MessageEntityContent.NewConversationWithCellSelfDeleteDisabledMessage,
                is MessageEntityContent.CellEditorAccessMessage,
                is MessageEntityContent.CellViewerAccessMessage,
                    -> {
                    /* no-op */
                }
            }
        }
    }

    private suspend fun insertUnreadTextContent(message: MessageEntity, textContent: MessageEntityContent.Text) {
        var isQuotingSelfUser = false
        if (textContent.quotedMessageId != null) {
            val senderId = messagesQueries.getMessageSenderId(
                textContent.quotedMessageId,
                message.conversationId
            )
                .awaitAsOneOrNull()
            isQuotingSelfUser = senderId == selfUserIDEntity
        }
        when {
            isQuotingSelfUser -> unreadEventsQueries.insertEvent(
                message.id,
                UnreadEventTypeEntity.REPLY,
                message.conversationId,
                message.date
            )

            textContent.mentions.any { it.userId == selfUserIDEntity } ||
                (
                    textContent.mentions.any { it.isEveryone } &&
                        conversationsQueries.selectConversationByQualifiedId(message.conversationId)
                            .awaitAsOneOrNull()?.type?.isGroup == true
                ) ->
                unreadEventsQueries.insertEvent(
                    message.id,
                    UnreadEventTypeEntity.MENTION,
                    message.conversationId,
                    message.date
                )

            else -> unreadEventsQueries.insertEvent(
                message.id,
                UnreadEventTypeEntity.MESSAGE,
                message.conversationId,
                message.date
            )
        }
    }

    private suspend fun insertCompositeMessage(
        content: MessageEntityContent.Composite,
        message: MessageEntity
    ) {
        content.text?.let { text ->
            messagesQueries.insertMessageTextContent(
                message_id = message.id,
                conversation_id = message.conversationId,
                text_body = text.messageBody,
                quoted_message_id = text.quotedMessageId,
                is_quote_verified = text.isQuoteVerified
            )
        }
        content.buttonList.forEach { button ->
            buttonContentQueries.insertButton(
                message_id = message.id,
                conversation_id = message.conversationId,
                id = button.id,
                text = button.text
            )
        }
    }

    private suspend fun insertPollMessage(
        content: MessageEntityContent.Poll,
        message: MessageEntity
    ) {
        pollContentQueries.insertPoll(
            message_id = message.id,
            conversation_id = message.conversationId,
            question = content.question,
            options_json = PollContentJson.encodeOptions(content.options),
            allow_multiple_answers = content.allowMultipleAnswers
        )
    }

    @Suppress("ComplexMethod")
    override fun contentTypeOf(content: MessageEntityContent): MessageEntity.ContentType = when (content) {
        is MessageEntityContent.Text -> MessageEntity.ContentType.TEXT
        is MessageEntityContent.Asset -> MessageEntity.ContentType.ASSET
        is MessageEntityContent.Knock -> MessageEntity.ContentType.KNOCK
        is MessageEntityContent.MemberChange -> MessageEntity.ContentType.MEMBER_CHANGE
        is MessageEntityContent.MissedCall -> MessageEntity.ContentType.MISSED_CALL
        is MessageEntityContent.Unknown -> MessageEntity.ContentType.UNKNOWN
        is MessageEntityContent.FailedDecryption -> MessageEntity.ContentType.FAILED_DECRYPTION
        is MessageEntityContent.RestrictedAsset -> MessageEntity.ContentType.RESTRICTED_ASSET
        is MessageEntityContent.ConversationRenamed -> MessageEntity.ContentType.CONVERSATION_RENAMED
        is MessageEntityContent.TeamMemberRemoved -> MessageEntity.ContentType.REMOVED_FROM_TEAM
        is MessageEntityContent.CryptoSessionReset -> MessageEntity.ContentType.CRYPTO_SESSION_RESET
        is MessageEntityContent.NewConversationReceiptMode -> MessageEntity.ContentType.NEW_CONVERSATION_RECEIPT_MODE
        is MessageEntityContent.ConversationReceiptModeChanged -> MessageEntity.ContentType.CONVERSATION_RECEIPT_MODE_CHANGED
        is MessageEntityContent.HistoryLost -> MessageEntity.ContentType.HISTORY_LOST
        is MessageEntityContent.HistoryLostProtocolChanged -> MessageEntity.ContentType.HISTORY_LOST_PROTOCOL_CHANGED
        is MessageEntityContent.ConversationMessageTimerChanged -> MessageEntity.ContentType.CONVERSATION_MESSAGE_TIMER_CHANGED
        is MessageEntityContent.ConversationCreated -> MessageEntity.ContentType.CONVERSATION_CREATED
        is MessageEntityContent.MLSWrongEpochWarning -> MessageEntity.ContentType.MLS_WRONG_EPOCH_WARNING
        is MessageEntityContent.ConversationDegradedMLS -> MessageEntity.ContentType.CONVERSATION_DEGRADED_MLS
        is MessageEntityContent.ConversationDegradedProteus -> MessageEntity.ContentType.CONVERSATION_DEGRADED_PROTEUS
        is MessageEntityContent.Composite -> MessageEntity.ContentType.COMPOSITE
        is MessageEntityContent.Poll -> MessageEntity.ContentType.POLL
        is MessageEntityContent.Forward -> MessageEntity.ContentType.FORWARD
        is MessageEntityContent.Federation -> MessageEntity.ContentType.FEDERATION
        MessageEntityContent.ConversationVerifiedMLS -> MessageEntity.ContentType.CONVERSATION_VERIFIED_MLS
        MessageEntityContent.ConversationVerifiedProteus -> MessageEntity.ContentType.CONVERSATION_VERIFIED_PROTEUS
        is MessageEntityContent.ConversationProtocolChanged -> MessageEntity.ContentType.CONVERSATION_PROTOCOL_CHANGED
        is MessageEntityContent.ConversationProtocolChangedDuringACall ->
            MessageEntity.ContentType.CONVERSATION_PROTOCOL_CHANGED_DURING_CALL

        is MessageEntityContent.Location -> MessageEntity.ContentType.LOCATION
        is MessageEntityContent.LegalHold -> MessageEntity.ContentType.LEGAL_HOLD
        is MessageEntityContent.Multipart -> MessageEntity.ContentType.MULTIPART
        is MessageEntityContent.NewConversationWithCellMessage -> MessageEntity.ContentType.CONVERSATION_WITH_CELL
        is MessageEntityContent.NewConversationWithCellSelfDeleteDisabledMessage ->
            MessageEntity.ContentType.CONVERSATION_WITH_CELL_SELF_DELETE_DISABLED

        is MessageEntityContent.CellEditorAccessMessage -> MessageEntity.ContentType.CELL_EDITOR_ACCESS
        is MessageEntityContent.CellViewerAccessMessage -> MessageEntity.ContentType.CELL_VIEWER_ACCESS

        is MessageEntityContent.ConversationAppsAccessChanged -> MessageEntity.ContentType.CONVERSATION_APPS_ENABLED_CHANGED
    }
}
