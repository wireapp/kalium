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
package com.wire.kalium.logic.feature.backup.mapper

import com.wire.backup.data.BackupConversation
import com.wire.backup.data.BackupConversationType
import com.wire.backup.data.BackupMessage
import com.wire.backup.data.BackupMessageContent
import com.wire.backup.data.BackupQualifiedId
import com.wire.backup.data.BackupUser
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.MutedConversationStatus
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.message.AssetContent
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.MessageEncryptionAlgorithm
import com.wire.kalium.logic.data.message.mention.MessageMention
import com.wire.kalium.logic.data.user.OtherUser
import com.wire.kalium.logic.data.user.UserAvailabilityStatus
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.type.UserType
import com.wire.kalium.logic.data.user.type.UserTypeInfo
import com.wire.kalium.util.time.UNIX_FIRST_DATE
import kotlin.time.Instant

internal fun BackupQualifiedId.toQualifiedIdOrNull(context: String): QualifiedID? {
    if (domain.isBlank()) {
        kaliumLogger.e(
            "Skipping malformed backup qualified ID in $context because domain is empty. id=$id"
        )
        return null
    }

    return QualifiedID(
        value = id,
        domain = domain
    )
}

internal fun BackupUser.toUser(): OtherUser? = id.toQualifiedIdOrNull("restore.user")?.let { qualifiedId ->
    OtherUser(
        id = qualifiedId,
        name = name,
        handle = handle,
        accentId = 0,
        teamId = null,
        previewPicture = null,
        completePicture = null,
        userType = UserTypeInfo.Regular(UserType.NONE),
        availabilityStatus = UserAvailabilityStatus.NONE,
        supportedProtocols = null,
        botService = null,
        deleted = true,
        defederated = false,
        isProteusVerified = false,
    )
}

internal fun BackupConversation.toConversation(): Conversation? = id.toQualifiedIdOrNull("restore.conversation")?.let { qualifiedId ->
    Conversation(
        id = qualifiedId,
        name = name,
        type = when (type) {
            BackupConversationType.ONE_ON_ONE -> Conversation.Type.OneOnOne
            BackupConversationType.GROUP -> Conversation.Type.Group.Regular
            BackupConversationType.CHANNEL -> Conversation.Type.Group.Channel
            // Older backups don't say. Guess from the name, which misreads an unnamed group as a 1:1.
            null -> if (name.isBlank()) Conversation.Type.OneOnOne else Conversation.Type.Group.Regular
        },
        teamId = null,
        protocol = Conversation.ProtocolInfo.Proteus,
        mutedStatus = MutedConversationStatus.AllMuted,
        removedBy = null,
        lastNotificationDate = null,
        lastModifiedDate = lastModifiedTime?.instant,
        // Without a saved read time, restore falls back to the newest restored message (BackupRepository.insertMessages).
        lastReadDate = lastReadTime?.instant ?: Instant.UNIX_FIRST_DATE,
        access = emptyList(),
        accessRole = emptyList(),
        creatorId = null,
        receiptMode = Conversation.ReceiptMode.DISABLED,
        messageTimer = null,
        userMessageTimer = null,
        archived = false,
        archivedDateTime = null,
        mlsVerificationStatus = Conversation.VerificationStatus.NOT_VERIFIED,
        proteusVerificationStatus = Conversation.VerificationStatus.NOT_VERIFIED,
        legalHoldStatus = Conversation.LegalHoldStatus.UNKNOWN,
    )
}

/** The participant saved for a 1:1, if the backup has one. */
internal fun BackupConversation.oneOnOnePeerOrNull(): Pair<ConversationId, UserId>? {
    if (type != BackupConversationType.ONE_ON_ONE) return null
    val conversationId = id.toQualifiedIdOrNull("restore.conversation")
    val peerId = oneOnOnePeerId?.toQualifiedIdOrNull("restore.conversation.oneOnOnePeerId")
    return if (conversationId != null && peerId != null) conversationId to peerId else null
}

internal fun BackupMessage.toMessage(selfUserId: UserId): Message.Standalone? =
    conversationId.toQualifiedIdOrNull("restore.message.conversationId")?.let { conversationQualifiedId ->
        senderUserId.toQualifiedIdOrNull("restore.message.senderUserId")?.let { senderQualifiedId ->
            val isSelfMessage = senderQualifiedId == selfUserId
            Message.Regular(
                id = id,
                content = content.toMessageContent(selfUserId),
                conversationId = conversationQualifiedId,
                date = creationDate.instant,
                senderUserId = senderQualifiedId,
                status = if (isSelfMessage) {
                    Message.Status.Sent
                } else {
                    Message.Status.Read(1)
                },
                isSelfMessage = isSelfMessage,
                senderClientId = ClientId(senderClientId),
                editStatus = lastEditTime?.let {
                    Message.EditStatus.Edited(it.instant)
                } ?: Message.EditStatus.NotEdited
            )
        }
    }

private fun BackupMessageContent.toMessageContent(selfUserId: UserId) =
    when (this) {
        is BackupMessageContent.Text -> MessageContent.Text(
            value = text,
            mentions = mentions.mapNotNull { mention ->
                val userId = mention.userId?.let {
                    it.toQualifiedIdOrNull("restore.message.mentionUserId") ?: return@mapNotNull null
                }
                MessageMention(
                    start = mention.start,
                    length = mention.length,
                    userId = userId,
                    isSelfMention = userId == null || userId == selfUserId,
                )
            },
            quotedMessageReference = quotedMessageId?.let {
                MessageContent.QuoteReference(
                    quotedMessageId = it,
                    quotedMessageSha256 = null,
                    isVerified = true,
                )
            }
        )

        is BackupMessageContent.Location -> MessageContent.Location(
            latitude = latitude,
            longitude = longitude,
            name = name,
        )

        is BackupMessageContent.Asset -> MessageContent.Asset(
            value = AssetContent(
                sizeInBytes = size.toLong(),
                name = name,
                mimeType = mimeType,
                metadata = metaData?.toMetadata(),
                remoteData = AssetContent.RemoteData(
                    otrKey = otrKey,
                    sha256 = sha256,
                    assetId = assetId,
                    assetToken = assetToken,
                    assetDomain = assetDomain,
                    encryptionAlgorithm = encryption?.toAlgorithm(),
                ),
            )
        )
    }

private fun BackupMessageContent.Asset.AssetMetadata.toMetadata() = when (this) {
    is BackupMessageContent.Asset.AssetMetadata.Image -> AssetContent.AssetMetadata.Image(
        width = width,
        height = height,
    )

    is BackupMessageContent.Asset.AssetMetadata.Audio -> AssetContent.AssetMetadata.Audio(
        durationMs = duration,
        normalizedLoudness = normalization,
    )

    is BackupMessageContent.Asset.AssetMetadata.Video -> AssetContent.AssetMetadata.Video(
        width = width,
        height = height,
        durationMs = duration,
    )

    else -> null
}

private fun BackupMessageContent.Asset.EncryptionAlgorithm.toAlgorithm() = when (this) {
    BackupMessageContent.Asset.EncryptionAlgorithm.AES_GCM -> MessageEncryptionAlgorithm.AES_GCM
    BackupMessageContent.Asset.EncryptionAlgorithm.AES_CBC -> MessageEncryptionAlgorithm.AES_CBC
}
