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
package com.wire.kalium.persistence.golden

import com.wire.kalium.persistence.dao.ConnectionEntity
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.asset.AssetEntity
import com.wire.kalium.persistence.dao.asset.AssetTransferStatusEntity
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import com.wire.kalium.persistence.dao.member.MemberEntity
import com.wire.kalium.persistence.dao.message.AssetPreviewEntity
import com.wire.kalium.persistence.dao.message.ButtonEntity
import com.wire.kalium.persistence.dao.message.MessageEntity
import com.wire.kalium.persistence.dao.message.MessageEntity.MemberChangeType
import com.wire.kalium.persistence.dao.message.MessageEntityContent
import com.wire.kalium.persistence.dao.message.NotificationMessageKey
import com.wire.kalium.persistence.dao.message.PollOptionEntity
import com.wire.kalium.persistence.dao.message.PollVoteEntity
import com.wire.kalium.persistence.dao.message.RecipientFailureTypeEntity
import com.wire.kalium.persistence.dao.message.attachment.MessageAttachmentEntity
import com.wire.kalium.persistence.dao.message.draft.MessageDraftEntity
import com.wire.kalium.persistence.dao.receipt.ReceiptTypeEntity
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import com.wire.kalium.persistence.utils.stubs.newConversationEntity
import com.wire.kalium.persistence.utils.stubs.newRegularMessageEntity
import com.wire.kalium.persistence.utils.stubs.newSystemMessageEntity
import com.wire.kalium.persistence.utils.stubs.newUserEntity
import kotlin.time.Instant

/**
 * A fixed account with every kind of message and message detail, plus the cases that are easy to break when the
 * way messages are stored changes: equal ids on two domains, one message id in two conversations, equal dates,
 * and references to users that aren't stored.
 */
internal object GoldenAccount {
    val self = QualifiedIDEntity("self", "wire.com")
    val alice = QualifiedIDEntity("alice", "wire.com")
    val federatedAlice = QualifiedIDEntity("alice", "other.com")
    val bob = QualifiedIDEntity("bob", "wire.com")
    val deleted = QualifiedIDEntity("deleted", "wire.com")
    val incomplete = QualifiedIDEntity("incomplete", "wire.com")
    val unknown = QualifiedIDEntity("unknown", "wire.com")
    private val senders = listOf(self, alice, federatedAlice, bob, deleted, incomplete)

    /** Reacted to and read messages, but never sent one, so this is the only user who can be deleted. */
    val reader = QualifiedIDEntity("reader", "wire.com")
    val users = senders + reader

    val group = QualifiedIDEntity("group", "wire.com")
    val federatedGroup = QualifiedIDEntity("group", "other.com")
    val oneOnOne = QualifiedIDEntity("oneOnOne", "wire.com")
    val channel = QualifiedIDEntity("channel", "wire.com")
    val sameDates = QualifiedIDEntity("sameDates", "wire.com")
    val archived = QualifiedIDEntity("archived", "wire.com")
    val empty = QualifiedIDEntity("empty", "wire.com")
    val conversations = listOf(group, federatedGroup, oneOnOne, channel, sameDates, archived, empty)

    const val SHARED_ID = "shared-id"
    const val LOCAL_ID = "local_id_rename"

    fun at(minutes: Int): Instant = Instant.fromEpochMilliseconds(1_700_000_000_000L + minutes * 60_000L)

    suspend fun seed(db: UserDatabaseBuilder) {
        seedUsersAndConversations(db)
        val dao = db.messageDAO
        regularMessages().forEach { dao.insertOrIgnoreMessage(it, updateConversationModifiedDate = true) }
        dao.insertOrIgnoreMessages(systemMessages() + sameDateMessages())
        seedDetails(db)
    }

    private suspend fun seedUsersAndConversations(db: UserDatabaseBuilder) {
        db.userDAO.upsertUsers(
            users.minus(incomplete).map { id ->
                newUserEntity(id, "-${id.value}-${id.domain}").copy(
                    accentId = users.indexOf(id),
                    deleted = id == deleted,
                    connectionStatus = if (id == bob) ConnectionEntity.State.BLOCKED else ConnectionEntity.State.ACCEPTED,
                    previewAssetId = QualifiedIDEntity("picture-${id.value}", id.domain),
                )
            }
        )
        db.userDAO.insertOrIgnoreIncompleteUsers(listOf(incomplete))
        db.conversationDAO.insertConversations(
            conversations.map { id ->
                newConversationEntity(id, lastReadDate = at(20), lastModified = at(0)).copy(
                    name = "name of $id",
                    type = when (id) {
                        oneOnOne -> ConversationEntity.Type.ONE_ON_ONE
                        channel -> ConversationEntity.Type.CHANNEL
                        else -> ConversationEntity.Type.GROUP
                    },
                    receiptMode = ConversationEntity.ReceiptMode.ENABLED,
                    archived = id == archived,
                    lastNotificationDate = at(10),
                    wireCell = "cell".takeIf { id == channel },
                )
            }
        )
        conversations.forEach { conversation ->
            val others = if (conversation == oneOnOne) listOf(alice) else users.minus(self)
            db.memberDAO.insertMembersWithQualifiedId(
                (others + self).map { MemberEntity(it, if (it == self) MemberEntity.Role.Admin else MemberEntity.Role.Member) },
                conversation
            )
        }
        db.userDAO.updateActiveOneOnOneConversation(alice, oneOnOne)
    }

    private fun message(
        id: String,
        minute: Int,
        content: MessageEntityContent.Regular,
        sender: QualifiedIDEntity = alice,
        conversation: QualifiedIDEntity = group,
        status: MessageEntity.Status = MessageEntity.Status.SENT,
    ) = newRegularMessageEntity(
        id = id,
        content = content,
        conversationId = conversation,
        senderUserId = sender,
        senderClientId = "client-${sender.value}",
        status = status,
        date = at(minute),
        expectsReadConfirmation = minute % 2 == 0,
    )

    @Suppress("LongMethod")
    private fun regularMessages(): List<MessageEntity> = listOf(
        message("text", 1, MessageEntityContent.Text("hello world")),
        message(
            "text-with-details", 2, sender = federatedAlice,
            content = MessageEntityContent.Text(
                messageBody = "@self @all see https://wire.com",
                linkPreview = listOf(MessageEntity.LinkPreview("https://wire.com", 14, "https://wire.com/", "Wire", "Summary")),
                mentions = listOf(
                    MessageEntity.Mention(0, 5, self), MessageEntity.Mention(6, 4, null), MessageEntity.Mention(10, 1, unknown)
                ),
                quotedMessageId = "text",
                isQuoteVerified = true,
            )
        ),
        message("quotes-late", 3, MessageEntityContent.Text("too early", quotedMessageId = "late", isQuoteVerified = false)),
        message("own-text", 4, MessageEntityContent.Text("mine"), sender = self, status = MessageEntity.Status.DELIVERED),
        message("own-pending", 5, MessageEntityContent.Text("mine, pending"), sender = self, status = MessageEntity.Status.PENDING),
        message("own-failed", 6, MessageEntityContent.Text("mine, failed"), sender = self, status = MessageEntity.Status.FAILED),
        message("image", 7, asset("image", "image/png").copy(assetWidth = 10, assetHeight = 20), sender = bob),
        message(
            "image-with-preview", 8,
            asset("image-with-preview", "image/jpeg").copy(
                assetWidth = 30, assetHeight = 40,
                assetPreview = AssetPreviewEntity(
                    "image/png", 5, 1, 2, "preview", "wire.com", "token", byteArrayOf(5), byteArrayOf(6), "AES_CBC"
                )
            )
        ),
        message("audio-1", 9, asset("audio-1", "audio/mp4").copy(assetDurationMs = 1_000, assetNormalizedLoudness = byteArrayOf(1, 2))),
        message("file", 10, asset("file", "application/pdf"), sender = deleted),
        message("audio-2", 11, asset("audio-2", "audio/mp4").copy(assetDurationMs = 2_000), sender = bob),
        message("asset-without-keys", 12, asset("", "image/png").copy(assetOtrKey = byteArrayOf(), assetSha256Key = byteArrayOf()))
            .copy(visibility = MessageEntity.Visibility.HIDDEN),
        message("knock", 13, MessageEntityContent.Knock(false), sender = incomplete),
        message("location", 14, MessageEntityContent.Location(1.5f, -2.5f, "place", 3)),
        message("unknown", 15, MessageEntityContent.Unknown("type", byteArrayOf(7, 8))),
        message("failed-decryption", 16, MessageEntityContent.FailedDecryption(byteArrayOf(9), 1, false, alice, "client-alice")),
        message("restricted", 17, MessageEntityContent.RestrictedAsset("video/mp4", 99, "video")),
        message(
            "composite", 18,
            MessageEntityContent.Composite(
                MessageEntityContent.Text("choose", mentions = listOf(MessageEntity.Mention(0, 2, bob))),
                listOf(ButtonEntity("Yes", "yes", false), ButtonEntity("No", "no", false))
            )
        ),
        message(
            "poll", 19,
            MessageEntityContent.Poll("lunch?", listOf(PollOptionEntity("a", "Pizza"), PollOptionEntity("b", "Soup")), true)
        ),
        message(
            "multipart", 21, conversation = channel, sender = bob,
            content = MessageEntityContent.Multipart(
                "files @self", mentions = listOf(MessageEntity.Mention(6, 5, self)), quotedMessageId = SHARED_ID, isQuoteVerified = true,
                attachments = listOf(attachment("cell-1", 0), attachment("cell-2", 1))
            )
        ),
        message("multipart-single", 22, MessageEntityContent.Multipart(null, attachments = listOf(attachment("cell-3", 0))), self, channel),
        message(SHARED_ID, 23, MessageEntityContent.Text("same id, group"), sender = alice),
        message(SHARED_ID, 20, MessageEntityContent.Text("same id, channel"), sender = self, conversation = channel),
        message(SHARED_ID, 24, MessageEntityContent.Knock(true), sender = federatedAlice, conversation = federatedGroup),
        message("reply-to-self", 25, MessageEntityContent.Text("re", quotedMessageId = "own-text", isQuoteVerified = true), sender = bob),
        message("mentions-self", 26, MessageEntityContent.Text("hey @self", mentions = listOf(MessageEntity.Mention(4, 5, self)))),
        message("unread-knock", 27, MessageEntityContent.Knock(false)),
        message("quotes-text", 34, MessageEntityContent.Text("re text", quotedMessageId = "text", isQuoteVerified = true)),
        message("own-pending-2", 35, MessageEntityContent.Text("also pending"), sender = self, status = MessageEntity.Status.PENDING),
        message("unread-text", 28, MessageEntityContent.Text("HELLO again 100%_done")),
        message("ended", 29, MessageEntityContent.Text("gone"), conversation = oneOnOne)
            .copy(expireAfterMs = 1_000, selfDeletionEndDate = at(30)),
        message("ends-in-2100", 30, MessageEntityContent.Text("going"), conversation = oneOnOne)
            .copy(expireAfterMs = 2_000, selfDeletionEndDate = Instant.parse("2100-01-01T00:00:00Z")),
        message("not-started", 31, MessageEntityContent.Text("still here"), conversation = oneOnOne).copy(expireAfterMs = 3_000),
        message("archived-text", 32, MessageEntityContent.Text("in the archive"), conversation = archived),
        message(SHARED_ID, 33, MessageEntityContent.Text("same id, last in the archive"), conversation = archived),
    )

    @Suppress("DEPRECATION")
    private fun systemMessages(): List<MessageEntity> {
        val people = listOf(self, alice, unknown)
        val contents = MemberChangeType.entries.map { MessageEntityContent.MemberChange(people, it) } +
            MessageEntity.LegalHoldType.entries.map { MessageEntityContent.LegalHold(people, it) } +
            MessageEntity.FederationType.entries.map { MessageEntityContent.Federation(listOf("wire.com", "other.com"), it) } +
            listOf(
                MessageEntityContent.MLSWrongEpochWarning,
                MessageEntityContent.CryptoSessionReset,
                MessageEntityContent.ConversationRenamed("new name"),
                MessageEntityContent.TeamMemberRemoved("someone"),
                MessageEntityContent.NewConversationReceiptMode(true),
                MessageEntityContent.ConversationReceiptModeChanged(false),
                MessageEntityContent.ConversationMessageTimerChanged(5_000),
                MessageEntityContent.ConversationMessageTimerChanged(null),
                MessageEntityContent.ConversationProtocolChanged(ConversationEntity.Protocol.MLS),
                MessageEntityContent.ConversationAppsAccessChanged(true),
                MessageEntityContent.ConversationProtocolChangedDuringACall,
                MessageEntityContent.HistoryLostProtocolChanged,
                MessageEntityContent.HistoryLost,
                MessageEntityContent.ConversationCreated,
                MessageEntityContent.ConversationDegradedMLS,
                MessageEntityContent.ConversationVerifiedMLS,
                MessageEntityContent.ConversationDegradedProteus,
                MessageEntityContent.ConversationVerifiedProteus,
                MessageEntityContent.NewConversationWithCellMessage,
                MessageEntityContent.NewConversationWithCellSelfDeleteDisabledMessage,
                MessageEntityContent.CellEditorAccessMessage,
                MessageEntityContent.CellViewerAccessMessage,
                MessageEntityContent.MissedCall,
            )
        val special = listOf(
            // The same id in two conversations, but only removed from one of them.
            systemMessage("shared-system", 36, MessageEntityContent.MemberChange(people, MemberChangeType.ADDED), alice, group),
            systemMessage("shared-system", 90, MessageEntityContent.MemberChange(people, MemberChangeType.REMOVED), bob, channel),
            systemMessage(LOCAL_ID, 37, MessageEntityContent.ConversationRenamed("renamed here"), self, group),
        )
        return special + contents.mapIndexed { index, content ->
            val conversation = if (index % 2 == 0) channel else federatedGroup
            systemMessage("system-$index", 40 + index, content, senders[index % senders.size], conversation)
        }
    }

    fun systemMessage(
        id: String,
        minute: Int,
        content: MessageEntityContent.System,
        sender: QualifiedIDEntity,
        conversation: QualifiedIDEntity
    ) = newSystemMessageEntity(id, content, conversation, sender, MessageEntity.Status.SENT, at(minute))

    private fun sameDateMessages() = listOf("b", "d", "a", "e", "c").map {
        message("same-date-$it", 100, MessageEntityContent.Text(it), conversation = sameDates)
    }

    @Suppress("LongMethod")
    private suspend fun seedDetails(db: UserDatabaseBuilder) {
        val reactions = db.reactionDAO
        reactions.updateReactions("text", group, self, at(50), setOf("👍", "❤️"))
        reactions.updateReactions("text", group, alice, at(51), setOf("👍"))
        reactions.updateReactions("text", group, federatedAlice, at(52), setOf("👍"))
        reactions.updateReactions("text", group, reader, at(52), setOf("👍"))
        reactions.insertReaction(SHARED_ID, channel, bob, at(53), "🎉")
        reactions.insertReaction(SHARED_ID, federatedGroup, incomplete, at(54), "🎉")

        val receipts = db.receiptDAO
        receipts.insertReceipts(alice, group, at(55), ReceiptTypeEntity.READ, listOf("own-text", SHARED_ID))
        receipts.insertReceipts(federatedAlice, group, at(56), ReceiptTypeEntity.READ, listOf("own-text"))
        receipts.insertReceipts(reader, group, at(56), ReceiptTypeEntity.READ, listOf("own-text"))
        receipts.insertReceipts(bob, group, at(57), ReceiptTypeEntity.DELIVERY, listOf("own-text"))
        receipts.insertReceipts(alice, channel, at(58), ReceiptTypeEntity.READ, listOf(SHARED_ID))

        db.compositeMessageDAO.markAsSelected("composite", group, "yes")
        db.pollMessageDAO.recordVote(group, "poll", PollVoteEntity(self, listOf("a"), at(59)))
        db.pollMessageDAO.recordVote(group, "poll", PollVoteEntity(unknown, listOf("a", "b"), at(60)))

        with(db.messageDAO) {
            insertFailedRecipientDelivery("own-text", group, listOf(bob, incomplete), RecipientFailureTypeEntity.MESSAGE_DELIVERY_FAILED)
            insertFailedRecipientDelivery("own-text", group, listOf(deleted), RecipientFailureTypeEntity.NO_CLIENTS_TO_DELIVER)
            updateAssetTransferStatus(AssetTransferStatusEntity.SAVED_INTERNALLY, "image", group)
            updateAssetTransferStatus(AssetTransferStatusEntity.FAILED_DOWNLOAD, "file", group)
            rememberNotificationMessages(listOf(NotificationMessageKey("text", group), NotificationMessageKey(SHARED_ID, channel)))
        }
        db.messageDraftDAO.upsertMessageDraft(
            MessageDraftEntity(group, "draft @bob", "own-text", null, listOf(MessageEntity.Mention(6, 4, bob)))
        )
        db.messageDraftDAO.upsertMessageDraft(MessageDraftEntity(archived, "quotes a message", null, "archived-text", emptyList()))
        db.messageDraftDAO.upsertMessageDraft(MessageDraftEntity(sameDates, "quotes a message", null, "same-date-a", emptyList()))
        db.assetDAO.insertAssets(
            listOf("image", "image-with-preview", "preview").map { AssetEntity(it, "wire.com", "path/$it", 10, null, 1) }
        )
        db.messageDraftDAO.upsertMessageDraft(MessageDraftEntity(channel, "reply draft", null, SHARED_ID, emptyList()))
    }

    private fun asset(id: String, mimeType: String) = MessageEntityContent.Asset(
        assetSizeInBytes = 1_000, assetName = "name of $id", assetMimeType = mimeType, assetOtrKey = byteArrayOf(1, 2),
        assetSha256Key = byteArrayOf(3, 4), assetId = id, assetToken = "token", assetDomain = "wire.com",
        assetEncryptionAlgorithm = "AES_GCM",
    )

    private fun attachment(id: String, index: Int) = MessageAttachmentEntity(
        assetId = id, assetVersionId = "v1", cellAsset = true, mimeType = "image/png", assetPath = "folder/$id", assetSize = 10,
        localPath = null, assetWidth = 1, assetHeight = 2, assetDuration = null, assetTransferStatus = "NOT_DOWNLOADED",
        contentHash = "hash", assetIndex = index, isEditSupported = false,
    )
}
