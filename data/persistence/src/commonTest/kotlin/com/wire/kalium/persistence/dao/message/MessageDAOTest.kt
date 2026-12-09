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

import app.cash.turbine.test
import com.wire.kalium.persistence.BaseDatabaseTest
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.UserDAO
import com.wire.kalium.persistence.dao.UserIDEntity
import com.wire.kalium.persistence.dao.asset.AssetDAO
import com.wire.kalium.persistence.dao.asset.AssetEntity
import com.wire.kalium.persistence.dao.asset.AssetTransferStatusEntity
import com.wire.kalium.persistence.dao.conversation.ConversationDAO
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import com.wire.kalium.persistence.dao.message.attachment.MessageAttachmentEntity
import com.wire.kalium.persistence.dao.reaction.ReactionDAO
import com.wire.kalium.persistence.dao.receipt.ReceiptDAO
import com.wire.kalium.persistence.dao.receipt.ReceiptTypeEntity
import com.wire.kalium.persistence.dao.unread.UnreadEventTypeEntity
import com.wire.kalium.persistence.utils.IgnoreIOS
import com.wire.kalium.persistence.utils.stubs.allMessageEntities
import com.wire.kalium.persistence.utils.stubs.newConversationEntity
import com.wire.kalium.persistence.utils.stubs.newRegularMessageEntity
import com.wire.kalium.persistence.utils.stubs.newSystemMessageEntity
import com.wire.kalium.persistence.utils.stubs.newUserDetailsEntity
import com.wire.kalium.persistence.utils.stubs.newUserEntity
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

@Suppress("LargeClass")
class MessageDAOTest : BaseDatabaseTest() {

    @Test
    fun forwardOriginCandidatesObserveEditsAndConversationVisibility() = runTest {
        insertInitialData()
        val date = Instant.fromEpochMilliseconds(1000)
        val original = createMessage("original", conversationEntity1.id, date).copy(status = MessageEntity.Status.SENT)
        messageDAO.insertOrIgnoreMessages(listOf(original))
        val observedIds = messageDAO.observeForwardOriginCandidates(original.id)
            .map { candidates -> candidates.map { it.id } }
            .distinctUntilChanged()
        observedIds.test {
            assertEquals(listOf("original"), awaitItem())
            editForwardOrigin(conversationEntity1.id, "original", "first-edit")
            assertEquals(listOf("first-edit"), awaitItem())
            editForwardOrigin(conversationEntity1.id, "first-edit", "second-edit")
            assertEquals(listOf("second-edit"), awaitItem())
            assertEquals(listOf("second-edit"), messageDAO.observeForwardOriginCandidates("first-edit").first().map { it.id })

            conversationDAO.setConversationDeletedLocally(conversationEntity1.id, true)
            assertEquals(emptyList(), awaitItem())
            conversationDAO.setConversationDeletedLocally(conversationEntity1.id, false)
            assertEquals(listOf("second-edit"), awaitItem())
            messageDAO.markMessageAsDeleted("second-edit", conversationEntity1.id)
            assertEquals(emptyList(), awaitItem())
        }
    }

    @Test
    fun forwardOriginAliasRollsBackOnIdCollisionAndIsPurgedWithHistory() = runTest {
        insertInitialData()
        val date = Instant.fromEpochMilliseconds(1000)
        val original = createMessage("original", conversationEntity1.id, date).copy(status = MessageEntity.Status.SENT)
        val occupied = original.copy(id = "occupied")
        messageDAO.insertOrIgnoreMessages(listOf(original, occupied))
        assertFails { editForwardOrigin(conversationEntity1.id, original.id, occupied.id) }
        assertEquals(original.content, messageDAO.getMessageById(original.id, conversationEntity1.id)?.content)
        assertEquals(listOf(original.id), messageDAO.observeForwardOriginCandidates(original.id).first().map { it.id })

        editForwardOrigin(conversationEntity1.id, original.id, "edited")
        conversationDAO.clearContent(conversationEntity1.id)
        messageDAO.insertOrIgnoreMessages(listOf(original.copy(id = "edited")))
        assertTrue(messageDAO.observeForwardOriginCandidates(original.id).first().isEmpty())
    }

    @Test
    fun searchedPositionUsesQualifiedIdAndThePagerTieBreak() = runTest {
        insertInitialData()
        val date = Instant.fromEpochMilliseconds(1000)
        val target = createMessage("message-b", conversationEntity2.id, date)
        messageDAO.insertOrIgnoreMessages(
            listOf(
                target.copy(conversationId = conversationEntity1.id, date = date + 2.seconds),
                target,
                target.copy(id = "message-a"),
                target.copy(id = "message-c"),
            )
        )
        assertEquals(2, messageDAO.getSearchedConversationMessagePosition(conversationEntity2.id, target.id))
    }

    private suspend fun editForwardOrigin(conversationId: QualifiedIDEntity, oldId: String, newId: String) {
        messageDAO.updateTextMessageContent(
            editInstant = Instant.fromEpochMilliseconds(2000),
            conversationId = conversationId,
            currentMessageId = oldId,
            newTextContent = MessageEntityContent.Text(newId),
            newMessageId = newId,
        )
    }

    @Test
    fun pendingPolicyRefreshUpdatesOnlyVisibleUneditedPendingTextAndNeverRecreatesDeletedMessages() = runTest {
        insertInitialData()
        val pending = newRegularMessageEntity(
            id = "policy-pending", conversationId = conversationEntity1.id, senderUserId = userEntity1.id,
            status = MessageEntity.Status.PENDING,
        )
        val protected = listOf(
            pending.copy(id = "policy-sent", status = MessageEntity.Status.SENT),
            pending.copy(id = "policy-failed", status = MessageEntity.Status.FAILED),
            pending.copy(id = "policy-edited", editStatus = MessageEntity.EditStatus.Edited(Instant.fromEpochSeconds(1))),
            pending.copy(id = "policy-started", selfDeletionEndDate = Instant.fromEpochSeconds(100)),
        )
        messageDAO.insertOrIgnoreMessages(protected + listOf(
            pending, pending.copy(id = "policy-deleted"), pending.copy(id = "policy-hidden"),
        ))
        messageDAO.deleteMessage("policy-deleted", conversationEntity1.id)
        messageDAO.markMessageAsDeleted("policy-hidden", conversationEntity1.id)
        val ids = protected.map { it.id } + listOf(pending.id, "policy-deleted", "policy-hidden")
        for (id in ids) messageDAO.updatePendingTextPolicy(conversationEntity1.id, id, 60_000L, true)

        val refreshed = assertIs<MessageEntity.Regular>(messageDAO.getMessageById(pending.id, conversationEntity1.id))
        assertEquals(60_000L, refreshed.expireAfterMs)
        assertTrue(refreshed.expectsReadConfirmation)
        assertNull(messageDAO.getMessageById("policy-deleted", conversationEntity1.id))
        for (id in protected.map { it.id } + "policy-hidden") {
            val unchanged = assertIs<MessageEntity.Regular>(messageDAO.getMessageById(id, conversationEntity1.id))
            assertNull(unchanged.expireAfterMs)
            assertFalse(unchanged.expectsReadConfirmation)
        }
        messageDAO.updatePendingTextPolicy(conversationEntity1.id, pending.id, null, false)
        val disabled = assertIs<MessageEntity.Regular>(messageDAO.getMessageById(pending.id, conversationEntity1.id))
        assertNull(disabled.expireAfterMs)
        assertFalse(disabled.expectsReadConfirmation)
    }

    @Test
    fun givenRestorePageWithDuplicates_whenImporting_thenKeepExistingContentAndInsertNewKeysAcrossConversations() = runTest {
        conversationDAO.insertConversation(conversationEntity1)
        conversationDAO.insertConversation(conversationEntity2)
        userDAO.upsertUser(userEntity1)
        val original = newRegularMessageEntity("same-id", conversationId = conversationEntity1.id, senderUserId = userEntity1.id)
        messageDAO.insertOrIgnoreMessages(listOf(original))
        val otherConversation = original.copy(conversationId = conversationEntity2.id)
        // Exercise query chunking as well as equal IDs in different conversations.
        val newMessages = (1..1001).map { original.copy(id = "new-$it") }
        val page = listOf(original.copy(status = MessageEntity.Status.FAILED), otherConversation) + newMessages

        repeat(2) { messageDAO.insertOrIgnoreMessages(page, withUnreadEvents = false, checkAssetUpdate = false) }

        assertEquals(original.status, messageDAO.getMessageById(original.id, original.conversationId)?.status)
        assertEquals(original.content, messageDAO.getMessageById(original.id, original.conversationId)?.content)
        assertNotNull(messageDAO.getMessageById(otherConversation.id, otherConversation.conversationId))
        newMessages.forEach { assertNotNull(messageDAO.getMessageById(it.id, it.conversationId)) }
        assertEquals(1003L, messageDAO.countMessagesForBackup(MessageEntity.ContentType.entries))
    }

    @Test
    fun previewOnlyUpdateRetainsOriginalKeysAndSurvivesReloadAndFileCleanup() = runTest {
        insertInitialData()
        val original = MessageEntityContent.Asset(
            assetSizeInBytes = 100_000, assetName = "video.mp4", assetMimeType = "video/mp4",
            assetOtrKey = byteArrayOf(1, 2), assetSha256Key = byteArrayOf(3, 4), assetId = "video-id",
            assetEncryptionAlgorithm = "AES_CBC", assetWidth = 1920, assetHeight = 1080,
        )
        val message = newRegularMessageEntity(
            id = "video-preview-test", conversationId = conversationEntity1.id,
            senderUserId = userEntity1.id, content = original,
        )
        messageDAO.insertOrIgnoreMessages(listOf(message))
        val withPreview = original.copy(
            assetOtrKey = byteArrayOf(), assetSha256Key = byteArrayOf(),
            assetPreview = typedPreview(),
        )
        messageDAO.insertOrIgnoreMessages(listOf(message.copy(content = withPreview)))
        val reloaded = messageDAO.getMessageById(message.id, message.conversationId)!!.content as MessageEntityContent.Asset
        assertContentEquals(original.assetOtrKey, reloaded.assetOtrKey)
        assertContentEquals(original.assetSha256Key, reloaded.assetSha256Key)
        assertEquals(original.assetSizeInBytes, reloaded.assetSizeInBytes)
        assertEquals(withPreview.assetPreview, reloaded.assetPreview)
        assertEquals("preview-id", reloaded.assetPreview?.id)
        assertEquals("preview.domain", reloaded.assetPreview?.domain)
        // Equal binary values from a second decode must compare by content and leave the original keys intact.
        messageDAO.insertOrIgnoreMessages(listOf(message.copy(content = withPreview.copy(assetPreview = typedPreview()))))
        val duplicate = messageDAO.getMessageById(message.id, message.conversationId)!!.content as MessageEntityContent.Asset
        assertEquals(reloaded.assetPreview, duplicate.assetPreview)
        assertContentEquals(original.assetOtrKey, duplicate.assetOtrKey)
        assetDao.insertAsset(AssetEntity("video-id", "domain", "/video.mp4", 100_000, downloadedDate = null))
        assetDao.insertAsset(AssetEntity("preview-id", "preview.domain", "/preview.jpg", 1024, downloadedDate = null))
        val files = mutableListOf<String>()
        assetDao.deleteMessageFiles(message.conversationId, message.id) { files.add(it) }
        assertEquals(setOf("/video.mp4", "/preview.jpg"), files.toSet())
        assertNull(assetDao.getAssetByKey("preview-id").first())
    }

    @Test
    fun previewCleanupMatchesNormalizedDomainAndPreservesSameKeyInOtherDomain() = runTest {
        insertInitialData()
        val original = MessageEntityContent.Asset(
            assetSizeInBytes = 100_000, assetMimeType = "video/mp4", assetOtrKey = byteArrayOf(1),
            assetSha256Key = byteArrayOf(2), assetId = "video-id", assetEncryptionAlgorithm = "AES_CBC",
        )
        val message = newRegularMessageEntity(
            id = "preview-domain-test", conversationId = conversationEntity1.id, senderUserId = userEntity1.id,
            content = original.copy(assetPreview = typedPreview().copy(id = "same-key", domain = "remote.domain")),
        )
        messageDAO.insertOrIgnoreMessages(listOf(message))
        assetDao.insertAsset(AssetEntity("same-key", "local.domain", "/unrelated.jpg", 123, downloadedDate = null))

        assertEquals(emptyList(), messageDAO.getAllMessageAssetIdsForConversationId(message.conversationId))
        val files = mutableListOf<String>()
        assetDao.deleteMessageFiles(message.conversationId, message.id) { files.add(it) }
        assertTrue(files.isEmpty())
        assertNotNull(assetDao.getAssetByKey("same-key").first())

        val local = message.copy(
            id = "local-preview",
            content = original.copy(assetPreview = typedPreview().copy(id = "same-key", domain = null)),
        )
        messageDAO.insertOrIgnoreMessages(listOf(local))
        assertEquals(emptyList(), messageDAO.getAllMessageAssetIdsForConversationId(message.conversationId))
        assetDao.deleteMessageFiles(local.conversationId, local.id) { files.add(it) }
        assertTrue(files.isEmpty())
        assertNotNull(assetDao.getAssetByKey("same-key").first())

        assetDao.deleteAsset("same-key")
        assetDao.insertAsset(AssetEntity("same-key", null, "/local.jpg", 123, downloadedDate = null))
        assertEquals(listOf("same-key"), messageDAO.getAllMessageAssetIdsForConversationId(message.conversationId))
        assetDao.deleteMessageFiles(local.conversationId, local.id) { files.add(it) }
        assertEquals(listOf("/local.jpg"), files)
        assertNull(assetDao.getAssetByKey("same-key").first())
    }

    @Test
    fun previewUpdateFromDifferentClientCannotChangeCompletedAsset() = runTest {
        insertInitialData()
        val original = MessageEntityContent.Asset(
            assetSizeInBytes = 100_000, assetMimeType = "video/mp4", assetOtrKey = byteArrayOf(1),
            assetSha256Key = byteArrayOf(2), assetId = "video-id", assetEncryptionAlgorithm = "AES_CBC",
        )
        val message = newRegularMessageEntity(
            id = "video-preview-security", conversationId = conversationEntity1.id,
            senderUserId = userEntity1.id, senderClientId = "sender-client", content = original,
        )
        messageDAO.insertOrIgnoreMessages(listOf(message))
        messageDAO.insertOrIgnoreMessages(listOf(message.copy(senderClientId = "other-client", content = original.copy(
            assetPreview = typedPreview().copy(id = "spoofed-preview"),
        ))))
        val reloaded = messageDAO.getMessageById(message.id, message.conversationId)!!.content as MessageEntityContent.Asset
        assertNull(reloaded.assetPreview)
    }

    private fun typedPreview() = AssetPreviewEntity(
        mimeType = "image/jpeg", size = 1024, width = 512, height = 288,
        id = "preview-id", domain = "preview.domain", token = "preview-token",
        otrKey = byteArrayOf(5, 6), sha256 = byteArrayOf(7, 8), encryptionAlgorithm = "AES_GCM",
    )

    private lateinit var messageDAO: MessageDAO
    private lateinit var conversationDAO: ConversationDAO
    private lateinit var userDAO: UserDAO
    private lateinit var receiptDao: ReceiptDAO
    private lateinit var assetDao: AssetDAO
    private lateinit var reactionDao: ReactionDAO

    private val conversationEntity1 = newConversationEntity("Test1")
    private val conversationEntity2 = newConversationEntity("Test2")
    private val conversationEntity3 = newConversationEntity("Test3")
    private val userEntity1 = newUserEntity("userEntity1")
    private val userEntity2 = newUserEntity("userEntity2")
    private val userDetailsEntity1 = newUserDetailsEntity("userEntity1")
    private val userDetailsEntity2 = newUserDetailsEntity("userEntity2")
    private val selfUserId = UserIDEntity("selfValue", "selfDomain")

    @BeforeTest
    fun setUp() {
        deleteDatabase(selfUserId)
        val db = createDatabase(selfUserId, encryptedDBSecret, true)
        messageDAO = db.messageDAO
        conversationDAO = db.conversationDAO
        userDAO = db.userDAO
        receiptDao = db.receiptDAO
        assetDao = db.assetDAO
        reactionDao = db.reactionDAO
    }

    @Test
    fun givenSameMessageIdInDifferentConversations_whenLoadingBatches_thenAttachmentsStayInTheirConversation() = runTest {
        insertInitialData()
        val expectedAttachments = mapOf(
            conversationEntity1.id to listOf("asset-1", "asset-2"),
            conversationEntity2.id to listOf("asset-3"),
            conversationEntity3.id to emptyList()
        )
        expectedAttachments.forEach { (conversationId, assetIds) ->
            messageDAO.insertOrIgnoreMessage(
                newRegularMessageEntity(
                    id = "shared-message-id",
                    conversationId = conversationId,
                    senderUserId = userEntity1.id,
                    status = MessageEntity.Status.PENDING,
                    content = MessageEntityContent.Multipart(
                        messageBody = "multipart",
                        attachments = assetIds.mapIndexed { index, assetId ->
                            MessageAttachmentEntity(
                                assetId = assetId,
                                cellAsset = true,
                                mimeType = "image/png",
                                assetPath = null,
                                assetSize = 128,
                                assetWidth = 64,
                                assetHeight = 64,
                                assetDuration = null,
                                assetTransferStatus = "NOT_DOWNLOADED",
                                assetIndex = index,
                                isEditSupported = false
                            )
                        }
                    )
                )
            )
        }

        val pendingMessages = messageDAO.getAllPendingMessagesFromUser(userEntity1.id).associateBy { it.conversationId }
        assertEquals(expectedAttachments.keys, pendingMessages.keys)
        expectedAttachments.forEach { (conversationId, assetIds) ->
            val pendingContent = assertIs<MessageEntityContent.Multipart>(pendingMessages.getValue(conversationId).content)
            assertEquals(assetIds, pendingContent.attachments.map { it.assetId })

            val messages = messageDAO.getMessagesByConversationAndVisibility(
                conversationId, limit = 20, offset = 0, visibility = listOf(MessageEntity.Visibility.VISIBLE)
            ).first()
            val content = assertIs<MessageEntityContent.Multipart>(messages.single().content)
            assertEquals(assetIds, content.attachments.map { it.assetId })
        }
    }

    @Test
    fun givenMessagesAreInserted_whenGettingPendingMessagesByUser_thenOnlyRelevantMessagesAreReturned() = runTest {
        insertInitialData()

        val userInQuestion = userDetailsEntity1
        val otherUser = userDetailsEntity2

        val expectedMessages = listOf(
            newRegularMessageEntity(
                "1",
                conversationId = conversationEntity1.id,
                senderUserId = userInQuestion.id,
                status = MessageEntity.Status.PENDING,
                senderName = userInQuestion.name!!,
                sender = userInQuestion
            ),
            newRegularMessageEntity(
                "2",
                conversationId = conversationEntity1.id,
                senderUserId = userInQuestion.id,
                status = MessageEntity.Status.PENDING,
                senderName = userInQuestion.name,
                sender = userInQuestion
            )
        )

        val allMessages = expectedMessages + listOf(
            newRegularMessageEntity(
                "3",
                conversationId = conversationEntity1.id,
                senderUserId = userInQuestion.id,
                // Different status
                status = MessageEntity.Status.READ,
                senderName = userInQuestion.name,
                sender = userInQuestion
            ),
            newRegularMessageEntity(
                "4",
                conversationId = conversationEntity1.id,
                // Different user
                senderUserId = otherUser.id,
                status = MessageEntity.Status.PENDING,
                senderName = otherUser.name!!,
                sender = otherUser
            )
        )

        messageDAO.insertOrIgnoreMessages(allMessages)

        val result = messageDAO.getAllPendingMessagesFromUser(userInQuestion.id)

        assertContentEquals(expectedMessages, result)
    }

    @Test
    fun givenMessageIsInserted_whenInsertingAgainSameIdAndConversationId_thenShouldKeepOriginalData() = runTest {
        insertInitialData()
        val messageId = "testMessageId"
        val originalUser = userEntity1
        val replacementUser = userEntity2

        val originalMessage = newRegularMessageEntity(
            id = messageId,
            conversationId = conversationEntity1.id,
            senderUserId = originalUser.id,
            senderClientId = "initialClientId",
            content = MessageEntityContent.Text("Howdy"),
            date = Instant.DISTANT_FUTURE - 5.days,
            visibility = MessageEntity.Visibility.VISIBLE
        )

        messageDAO.insertOrIgnoreMessage(originalMessage)

        val replacementMessage = newRegularMessageEntity(
            id = originalMessage.id,
            conversationId = originalMessage.conversationId,
            senderUserId = replacementUser.id,
            senderClientId = "replacementClientId",
            content = MessageEntityContent.Knock(true),
            date = Instant.DISTANT_FUTURE,
            visibility = MessageEntity.Visibility.DELETED
        )

        messageDAO.insertOrIgnoreMessage(replacementMessage)

        val result = messageDAO.getMessageById(originalMessage.id, originalMessage.conversationId)

        assertNotNull(result)
        assertIs<MessageEntity.Regular>(result)
        assertEquals(originalMessage.id, result.id)
        assertEquals(originalMessage.conversationId, result.conversationId)
        assertEquals(originalMessage.senderUserId, result.senderUserId)
        assertEquals(originalMessage.senderClientId, result.senderClientId)
        assertEquals(originalMessage.content, result.content)
        assertEquals(originalMessage.date, result.date)
        assertEquals(originalMessage.visibility, result.visibility)
    }

    @Test
    fun givenMessagesNoRelevantMessagesAreInserted_whenGettingPendingMessagesByUser_thenAnEmptyListIsReturned() = runTest {
        insertInitialData()

        val userInQuestion = userEntity1
        val otherUser = userEntity2

        val allMessages = listOf(
            newRegularMessageEntity(
                "3",
                conversationId = conversationEntity1.id,
                senderUserId = userInQuestion.id,
                // Different status
                status = MessageEntity.Status.READ
            ),
            newRegularMessageEntity(
                "4",
                conversationId = conversationEntity1.id,
                // Different user
                senderUserId = otherUser.id,
                status = MessageEntity.Status.PENDING
            )
        )

        messageDAO.insertOrIgnoreMessages(allMessages)

        val result = messageDAO.getAllPendingMessagesFromUser(userInQuestion.id)

        assertTrue { result.isEmpty() }
    }

    @Test
    fun givenListOfMessages_WhenMarkMessageAsDeleted_OnlyTheTargetedMessageVisibilityIsDeleted() = runTest {
        insertInitialData()
        val userInQuestion = userEntity1
        val otherUser = userEntity2

        val deleteMessageUuid = "3"
        val deleteMessageConversationId = conversationEntity1.id
        val visibleMessageUuid = "4"
        val visibleMessageConversationId = conversationEntity2.id

        val allMessages = listOf(
            newRegularMessageEntity(
                deleteMessageUuid,
                conversationId = deleteMessageConversationId,
                senderUserId = userInQuestion.id,
                // Different status
                status = MessageEntity.Status.SENT
            ),
            newRegularMessageEntity(
                visibleMessageUuid,
                conversationId = visibleMessageConversationId,
                // Different user
                senderUserId = otherUser.id,
                status = MessageEntity.Status.SENT
            )
        )
        messageDAO.insertOrIgnoreMessages(allMessages)

        messageDAO.markMessageAsDeleted(deleteMessageUuid, deleteMessageConversationId)

        val resultDeletedMessage = messageDAO.getMessageById(deleteMessageUuid, deleteMessageConversationId)

        assertTrue { resultDeletedMessage?.visibility == MessageEntity.Visibility.DELETED }

        val notDeletedMessage = messageDAO.getMessageById(visibleMessageUuid, visibleMessageConversationId)
        assertTrue { notDeletedMessage?.visibility == MessageEntity.Visibility.VISIBLE }
    }

    @Test
    fun givenMessagesAreDeleted_whenGettingMessagesById_thenShouldHaveContentRemoved() = runTest {
        insertInitialData()
        val userInQuestion = userEntity1

        val deleteMessageConversationId = conversationEntity1.id
        val textMessage = newRegularMessageEntity(
            id = "1",
            content = MessageEntityContent.Text("Howdy"),
            conversationId = deleteMessageConversationId,
            senderUserId = userInQuestion.id,
            // Different status
            status = MessageEntity.Status.SENT
        )
        val assetMessage = textMessage.copy(
            id = "2",
            content = MessageEntityContent.Asset(
                42L,
                assetMimeType = "",
                assetOtrKey = byteArrayOf(),
                assetId = "a",
                assetSha256Key = byteArrayOf(),
                assetEncryptionAlgorithm = "",
            ),
        )
        val locationMessage = textMessage.copy(
            id = "3",
            content = MessageEntityContent.Location(latitude = 42f, longitude = 34f),
        )

        val messages = listOf(textMessage, assetMessage, locationMessage)
        messageDAO.insertOrIgnoreMessages(messages)

        messages.forEach { message ->
            messageDAO.markMessageAsDeleted(message.id, message.conversationId)
            val result = messageDAO.getMessageById(message.id, message.conversationId)
            assertNotNull(result)
            val content = result.content
            assertIs<MessageEntityContent.Unknown>(content)
        }
    }

    @Test
    fun givenMessagesBySameMessageIdDifferentConvId_WhenMarkMessageAsDeleted_OnlyTheMessageWithCorrectConIdVisibilityIsDeleted() = runTest {
        insertInitialData()
        val userInQuestion = userEntity1
        val otherUser = userEntity2

        val messageUuid = "sameMessageUUID"
        val deleteMessageConversationId = conversationEntity1.id
        val visibleMessageConversationId = conversationEntity2.id

        val allMessages = listOf(
            newRegularMessageEntity(
                messageUuid,
                conversationId = deleteMessageConversationId,
                senderUserId = userInQuestion.id,
                // Different status
                status = MessageEntity.Status.SENT
            ),
            newRegularMessageEntity(
                messageUuid,
                conversationId = visibleMessageConversationId,
                // Different user
                senderUserId = otherUser.id,
                status = MessageEntity.Status.SENT
            )
        )

        messageDAO.insertOrIgnoreMessages(allMessages)

        messageDAO.markMessageAsDeleted(messageUuid, deleteMessageConversationId)

        val resultDeletedMessage = messageDAO.getMessageById(messageUuid, deleteMessageConversationId)

        assertTrue { resultDeletedMessage?.visibility == MessageEntity.Visibility.DELETED }

        val notDeletedMessage = messageDAO.getMessageById(messageUuid, visibleMessageConversationId)
        assertTrue { notDeletedMessage?.visibility == MessageEntity.Visibility.VISIBLE }

        assertFalse { messageDAO.observeUnreadEvents().first().containsKey(deleteMessageConversationId) }
    }

    @Test
    fun givenMessagesAreInserted_whenGettingMessagesByConversation_thenOnlyRelevantMessagesAreReturned() = runTest {
        insertInitialData()

        val conversationInQuestion = conversationEntity1
        val otherConversation = conversationEntity2

        val visibilityInQuestion = MessageEntity.Visibility.VISIBLE
        val otherVisibility = MessageEntity.Visibility.HIDDEN

        val baseInstant = Instant.parse("2022-01-01T00:00:00.000Z")
        val expectedMessages = listOf(
            newRegularMessageEntity(
                "1",
                conversationId = conversationInQuestion.id,
                senderUserId = userEntity1.id,
                status = MessageEntity.Status.PENDING,
                visibility = visibilityInQuestion,
                senderName = userEntity1.name!!,
                date = baseInstant + 10.seconds,
                sender = userDetailsEntity1
            ),
            newRegularMessageEntity(
                "2",
                conversationId = conversationInQuestion.id,
                senderUserId = userEntity1.id,
                status = MessageEntity.Status.PENDING,
                visibility = visibilityInQuestion,
                senderName = userEntity1.name,
                date = baseInstant + 5.seconds,
                sender = userDetailsEntity1
            )
        )

        val allMessages = expectedMessages + listOf(
            newRegularMessageEntity(
                "3",
                // different conversation
                conversationId = otherConversation.id,
                senderUserId = userEntity1.id,
                status = MessageEntity.Status.READ,
                visibility = visibilityInQuestion,
                senderName = userEntity1.name,
                sender = userDetailsEntity1
            ),
            newRegularMessageEntity(
                "4",
                // different conversation, different visibility
                conversationId = otherConversation.id,
                senderUserId = userEntity1.id,
                status = MessageEntity.Status.PENDING,
                visibility = visibilityInQuestion,
                senderName = userEntity1.name,
                sender = userDetailsEntity1
            ),
            newRegularMessageEntity(
                "5",
                // same conversation, different visibility
                conversationId = conversationInQuestion.id,
                senderUserId = userEntity1.id,
                status = MessageEntity.Status.PENDING,
                visibility = otherVisibility,
                senderName = userEntity1.name,
                sender = userDetailsEntity1
            )
        )

        messageDAO.insertOrIgnoreMessages(allMessages)
        val result = messageDAO.getMessagesByConversationAndVisibility(
            conversationId = conversationInQuestion.id,
            limit = 10,
            offset = 0,
            visibility = listOf(visibilityInQuestion)
        )
        assertContentEquals(expectedMessages, result.first())
    }

    @Test
    fun givenMessagesAreInserted_whenGettingMessagesByConversationAfterDate_thenOnlyRelevantMessagesAreReturned() = runTest {
        insertInitialData()

        val conversationInQuestion = conversationEntity1
        val dateInQuestion = "2022-03-30T15:36:00.000Z"

        val expectedMessages = listOf(
            newRegularMessageEntity(
                "1",
                conversationId = conversationInQuestion.id,
                senderUserId = userEntity1.id,
                status = MessageEntity.Status.PENDING,
                // date after
                date = Instant.parse("2022-03-30T15:37:00.000Z"),
                senderName = userEntity1.name!!,
                sender = userDetailsEntity1
            )
        )

        val allMessages = expectedMessages + listOf(
            newRegularMessageEntity(
                "2",
                conversationId = conversationInQuestion.id,
                senderUserId = userEntity1.id,
                status = MessageEntity.Status.READ,
                // date before
                date = Instant.parse("2022-03-30T15:35:00.000Z"),
                senderName = userEntity1.name,
                sender = userDetailsEntity1
            )
        )

        messageDAO.insertOrIgnoreMessages(allMessages)
        val result = messageDAO.observeMessagesByConversationAndVisibilityAfterDate(conversationInQuestion.id, dateInQuestion)
        assertContentEquals(expectedMessages, result.first())
    }

    @Test
    fun givenUnreadMessageAssetContentType_WhenGettingUnreadMessageCount_ThenCounterShouldContainAssetContentType() = runTest {
        // given
        val conversationId = QualifiedIDEntity("1", "someDomain")
        val messageId = "assetMessage"
        conversationDAO.insertConversation(
            newConversationEntity(
                id = conversationId,
                lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
            )
        )

        userDAO.upsertUser(userEntity1)

        messageDAO.insertOrIgnoreMessages(
            listOf(
                newRegularMessageEntity(
                    id = messageId,
                    date = Instant.parse("2000-01-01T13:00:00.000Z"),
                    conversationId = conversationId,
                    senderUserId = userEntity1.id,
                    content = MessageEntityContent.Asset(
                        1000,
                        assetName = "test name",
                        assetMimeType = "MP4",
                        assetOtrKey = byteArrayOf(1),
                        assetSha256Key = byteArrayOf(1),
                        assetId = "assetId",
                        assetToken = "",
                        assetDomain = "domain",
                        assetEncryptionAlgorithm = "",
                        assetWidth = 111,
                        assetHeight = 111,
                        assetDurationMs = 10,
                        assetNormalizedLoudness = byteArrayOf(1),
                    )
                )
            )
        )

        // when
        val messageTypes = messageDAO.observeUnreadEvents()
            .map { it[conversationId]!!.map { event -> event.type } }
            .first()
        // then
        assertContains(messageTypes, UnreadEventTypeEntity.MESSAGE)
    }

    @Test
    fun givenAssetMessageWithMimeType_WhenGettingAssetMessages_ThenListShouldContainAssetMessageWithMimeType() = runTest {
        // given
        val domain = "domain"
        val conversationId = QualifiedIDEntity("1", domain)
        val assetId = "assetId"
        val messageId = "assetMessage"
        val mimeType = "image/png"
        conversationDAO.insertConversation(
            newConversationEntity(id = conversationId)
        )

        userDAO.upsertUser(userEntity1)

        messageDAO.insertOrIgnoreMessages(
            listOf(
                // only valid asset
                newRegularMessageEntity(
                    id = messageId,
                    date = Instant.parse("2000-01-01T13:00:00.000Z"),
                    conversationId = conversationId,
                    senderUserId = userEntity1.id,
                    content = MessageEntityContent.Asset(
                        1000,
                        assetName = "test name",
                        assetMimeType = mimeType,
                        assetOtrKey = byteArrayOf(1),
                        assetSha256Key = byteArrayOf(1),
                        assetId = assetId,
                        assetToken = "",
                        assetDomain = domain,
                        assetEncryptionAlgorithm = "",
                        assetWidth = 111,
                        assetHeight = 111,
                    )
                ),
                // asset with different mime type
                newRegularMessageEntity(
                    id = messageId + "1",
                    date = Instant.parse("2000-01-01T13:00:00.000Z"),
                    conversationId = conversationId,
                    senderUserId = userEntity1.id,
                    content = MessageEntityContent.Asset(
                        1000,
                        assetName = "test name",
                        assetMimeType = "image/jpeg",
                        assetOtrKey = byteArrayOf(1),
                        assetSha256Key = byteArrayOf(1),
                        assetId = assetId,
                        assetToken = "",
                        assetDomain = domain,
                        assetEncryptionAlgorithm = "",
                        assetWidth = 111,
                        assetHeight = 111,
                    )
                ),
                // ephemeral message asset
                newRegularMessageEntity(
                    id = messageId + "2",
                    date = Instant.parse("2000-01-01T13:00:00.000Z"),
                    conversationId = conversationId,
                    senderUserId = userEntity1.id,
                    expireAfterMs = 2000,
                    content = MessageEntityContent.Asset(
                        1000,
                        assetName = "test name",
                        assetMimeType = "image/png",
                        assetOtrKey = byteArrayOf(1),
                        assetSha256Key = byteArrayOf(1),
                        assetId = assetId,
                        assetToken = "",
                        assetDomain = domain,
                        assetEncryptionAlgorithm = "",
                        assetWidth = 111,
                        assetHeight = 111,
                    )
                ),
                // asset with null or 0 width/height
                newRegularMessageEntity(
                    id = messageId + "3",
                    date = Instant.parse("2000-01-01T13:00:00.000Z"),
                    conversationId = conversationId,
                    senderUserId = userEntity1.id,
                    expireAfterMs = 2000,
                    content = MessageEntityContent.Asset(
                        1000,
                        assetName = "test name",
                        assetMimeType = "image/png",
                        assetOtrKey = byteArrayOf(1),
                        assetSha256Key = byteArrayOf(1),
                        assetId = assetId,
                        assetToken = "",
                        assetDomain = domain,
                        assetEncryptionAlgorithm = "",
                        assetWidth = null,
                        assetHeight = 0,
                    )
                ),
            )
        )

        assetDao.insertAsset(
            AssetEntity(
                key = assetId,
                dataSize = 123,
                dataPath = "dataPath",
                domain = domain,
                downloadedDate = null
            )
        )

        // when
        val assetMessages = messageDAO.getImageMessageAssets(conversationId, setOf(mimeType), 100, 0)

        // then
        assertEquals(1, assetMessages.size)
        assertEquals(assetId, assetMessages.first().assetId)
    }

    @Test
    fun givenUnreadMessageMissedCallContentType_WhenGettingUnreadMessageCount_ThenCounterShouldContainMissedCallContentType() = runTest {
        // given
        val conversationId = QualifiedIDEntity("1", "someDomain")
        val messageId = "missedCall"
        conversationDAO.insertConversation(
            newConversationEntity(
                id = conversationId,
                lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
            )
        )

        userDAO.upsertUser(userEntity1)

        messageDAO.insertOrIgnoreMessages(
            listOf(
                newSystemMessageEntity(
                    id = messageId,
                    date = Instant.parse("2000-01-01T13:00:00.000Z"),
                    conversationId = conversationId,
                    senderUserId = userEntity1.id,
                    content = MessageEntityContent.MissedCall
                )
            )
        )

        // when
        val messageTypes = messageDAO.observeUnreadEvents()
            .map { it[conversationId]!!.map { event -> event.type } }
            .first()
        // then
        assertContains(messageTypes, UnreadEventTypeEntity.MISSED_CALL)
    }

    @Test
    fun givenMessagesArrivedBeforeUserSawTheConversation_whenGettingUnreadMessageCount_thenReturnZeroUnreadCount() = runTest {
        // given
        val conversationId = QualifiedIDEntity("1", "someDomain")

        conversationDAO.insertConversation(
            newConversationEntity(
                id = conversationId,
                lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
            )
        )

        userDAO.upsertUser(userEntity1)

        val message = buildList {
            // add 9 Message before the lastReadDate
            repeat(9) {
                add(
                    newRegularMessageEntity(
                        id = it.toString(), date = Instant.parse("2000-01-01T11:0$it:00.000Z"),
                        conversationId = conversationId,
                        senderUserId = userEntity1.id,
                    )
                )
            }
        }

        messageDAO.insertOrIgnoreMessages(message)

        // when
        val messageTypes = messageDAO.observeUnreadEvents()
            .map { it[conversationId]?.map { event -> event.type } ?: listOf() }
            .first()
        // then
        assertEquals(0, messageTypes.size)
    }

    @Test
    fun givenMessagesArrivedAfterTheUserSawConversation_WhenGettingUnreadMessageCount_ThenReturnTheExpectedCount() = runTest {
        // given
        val conversationId = QualifiedIDEntity("1", "someDomain")
        conversationDAO.insertConversation(
            newConversationEntity(
                id = conversationId,
                lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
            )
        )

        userDAO.upsertUser(userEntity1)
        val readMessagesCount = 3
        val unreadMessagesCount = 2

        val message = buildList {
            // add 9 Message before the lastReadDate
            repeat(readMessagesCount) {
                add(
                    newRegularMessageEntity(
                        id = "read$it",
                        date = Instant.parse("2000-01-01T11:0$it:00.000Z"),
                        conversationId = conversationId,
                        senderUserId = userEntity1.id,
                    )
                )
            }
            // add 9 Message past the lastReadDate
            repeat(unreadMessagesCount) {
                add(
                    newRegularMessageEntity(
                        id = "unread$it",
                        date = Instant.parse("2000-01-01T13:0$it:00.000Z"),
                        conversationId = conversationId,
                        senderUserId = userEntity1.id,
                    )
                )
            }
        }

        messageDAO.insertOrIgnoreMessages(message)

        // when
        val messageTypes = messageDAO.observeUnreadEvents()
            .map { it[conversationId]!!.map { event -> event.type } }
            .first()
        // then
        assertEquals(unreadMessagesCount, messageTypes.size)
    }

    @Test
    fun givenDifferentUnreadMessageContentTypes_WhenGettingUnreadMessageCount_ThenSystemMessagesShouldBeNotCounted() = runTest {
        // given
        val conversationId = QualifiedIDEntity("1", "someDomain")
        conversationDAO.insertConversation(
            newConversationEntity(
                id = conversationId,
                lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
            )
        )

        userDAO.upsertUser(userEntity1)
        val readMessagesCount = 3
        val unreadMessagesCount = 2

        val message = buildList {
            // add 9 Message before the lastReadDate
            repeat(readMessagesCount) {
                add(
                    newRegularMessageEntity(
                        id = "read$it",
                        date = Instant.parse("2000-01-01T11:0$it:00.000Z"),
                        conversationId = conversationId,
                        senderUserId = userEntity1.id,
                    )
                )
            }
            // add 9 Message past the lastReadDate
            repeat(unreadMessagesCount) {
                add(
                    newRegularMessageEntity(
                        id = "unread$it",
                        date = Instant.parse("2000-01-01T13:0$it:00.000Z"),
                        conversationId = conversationId,
                        senderUserId = userEntity1.id,
                    )
                )
            }
        }

        messageDAO.insertOrIgnoreMessages(message)

        // when
        val messageTypes = messageDAO.observeUnreadEvents()
            .map { it[conversationId]!!.map { event -> event.type } }
            .first()

        // then
        assertEquals(unreadMessagesCount, messageTypes.size)
    }

    @Test
    fun givenUnreadMessageTextContentType_WhenGettingUnreadMessageCount_ThenCounterShouldContainTextContentType() = runTest {
        // given
        val conversationId = QualifiedIDEntity("1", "someDomain")
        val messageId = "textMessage"
        conversationDAO.insertConversation(
            newConversationEntity(
                id = conversationId,
                lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
            )
        )

        userDAO.upsertUser(userEntity1)

        messageDAO.insertOrIgnoreMessages(
            listOf(
                newRegularMessageEntity(
                    id = messageId,
                    date = Instant.parse("2000-01-01T13:00:00.000Z"),
                    conversationId = conversationId,
                    senderUserId = userEntity1.id,
                    content = MessageEntityContent.Text("text")
                )
            )
        )

        // when
        val messageTypes = messageDAO.observeUnreadEvents()
            .map { it[conversationId]!!.map { event -> event.type } }
            .first()
        // then
        assertContains(messageTypes, UnreadEventTypeEntity.MESSAGE)
    }

    @Test
    fun givenUnreadMessages_WhenInsertingSelfMessage_thenReturnZeroUnreadCount() = runTest {
        userDAO.upsertUser(newUserEntity(selfUserId))
        // given
        val conversationId = QualifiedIDEntity("1", "someDomain")
        conversationDAO.insertConversation(
            newConversationEntity(
                id = conversationId,
                lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
            )
        )

        userDAO.upsertUser(userEntity1)
        val unreadMessagesCount = 2

        val message = buildList {
            // add 9 Message past the lastReadDate
            repeat(unreadMessagesCount) {
                add(
                    newRegularMessageEntity(
                        id = "unread$it",
                        date = Instant.parse("2000-01-01T13:0$it:00.000Z"),
                        conversationId = conversationId,
                        senderUserId = userEntity1.id,
                    )
                )
            }
            // add self message past the lastReadDate and other messages
            add(
                newRegularMessageEntity(
                    id = "unreadSelf",
                    date = Instant.parse("2000-01-01T14:00:00.000Z"),
                    conversationId = conversationId,
                    senderUserId = selfUserId,
                ).copy(isSelfMessage = true)
            )
        }

        messageDAO.insertOrIgnoreMessages(message)
        assertNotNull(messageDAO.getMessageById("unreadSelf", conversationId))

        // when
        val messageTypes = messageDAO.observeUnreadEvents()
            .map { it[conversationId]!!.map { event -> event.type } }
            .first()

        // then
        assertEquals(unreadMessagesCount, messageTypes.size)
    }

    @Test
    fun givenMessagesAreInserted_whenGettingConfirmableMessageIds_thenOnlyMessagesWithinDateAreReturned() = runTest {
        insertInitialData()

        val conversationInQuestion = conversationEntity1
        val initialDate = Instant.parse("2022-03-30T15:41:00.000Z")
        val finalDate = initialDate + 60.seconds
        val expectedMessages = listOf(
            newRegularMessageEntity(
                "1",
                conversationId = conversationInQuestion.id,
                senderUserId = userEntity1.id,
                status = MessageEntity.Status.PENDING,
                // date after start
                date = initialDate + 1.seconds,
                senderName = userEntity1.name!!,
                expectsReadConfirmation = true
            ),
            newRegularMessageEntity(
                "5",
                conversationId = conversationInQuestion.id,
                senderUserId = userEntity1.id,
                status = MessageEntity.Status.READ,
                // date matching end
                date = finalDate,
                senderName = userEntity1.name,
                expectsReadConfirmation = true
            ),
            newRegularMessageEntity(
                "6",
                conversationId = conversationInQuestion.id,
                senderUserId = userEntity1.id,
                status = MessageEntity.Status.READ,
                // date beforeEnd
                date = finalDate - 1.seconds,
                senderName = userEntity1.name,
                expectsReadConfirmation = true
            )
        )

        val allMessages = expectedMessages + listOf(
            newRegularMessageEntity(
                "2",
                conversationId = conversationInQuestion.id,
                senderUserId = userEntity1.id,
                status = MessageEntity.Status.READ,
                // date equal start
                date = initialDate,
                senderName = userEntity1.name,
                expectsReadConfirmation = true
            ),
            newRegularMessageEntity(
                "3",
                conversationId = conversationInQuestion.id,
                senderUserId = userEntity1.id,
                status = MessageEntity.Status.READ,
                // date before start
                date = initialDate - 1.seconds,
                senderName = userEntity1.name,
                expectsReadConfirmation = false
            ),
            newRegularMessageEntity(
                "4",
                conversationId = conversationInQuestion.id,
                senderUserId = userEntity1.id,
                status = MessageEntity.Status.READ,
                // date after end
                date = finalDate + 1.seconds,
                senderName = userEntity1.name,
                expectsReadConfirmation = true
            )
        )

        messageDAO.insertOrIgnoreMessages(allMessages)
        val result = messageDAO.getMessageIdsThatExpectReadConfirmationWithinDates(
            conversationInQuestion.id,
            initialDate,
            finalDate
        ).values.flatten().sorted()
        assertContentEquals(expectedMessages.map { it.id }.sorted(), result)
    }

    @Test
    fun givenMessagesAreInserted_whenGettingPendingMessagesByConversationAfterDate_thenMessagesFromSelfAreNotReturned() = runTest {
        insertInitialData()
        userDAO.upsertUser(newUserEntity(selfUserId))

        val conversationInQuestion = conversationEntity1
        val initialDate = Instant.parse("2022-03-30T15:41:00.000Z")
        val finalDate = initialDate + 60.seconds
        val expectedMessages = listOf(
            newRegularMessageEntity(
                // This will return
                "1",
                conversationId = conversationInQuestion.id,
                senderUserId = userEntity1.id,
                status = MessageEntity.Status.PENDING,
                // date after
                date = initialDate + 1.seconds,
                senderName = userEntity1.name!!,
                expectsReadConfirmation = true
            )
        )

        val allMessages = expectedMessages + listOf(
            // Self message
            // This will NOT return
            newRegularMessageEntity(
                "2",
                conversationId = conversationInQuestion.id,
                senderUserId = selfUserId,
                status = MessageEntity.Status.READ,
                // date after
                date = initialDate + 1.seconds,
                senderName = userEntity1.name,
                expectsReadConfirmation = false
            )
        )

        messageDAO.insertOrIgnoreMessages(allMessages)
        val result = messageDAO.getMessageIdsThatExpectReadConfirmationWithinDates(
            conversationInQuestion.id,
            initialDate,
            finalDate
        ).values.flatten()
        assertEquals(expectedMessages.size, result.size)
    }

    @Test
    fun givenMessagesFromMultipleSenders_whenGettingConfirmableMessageIds_thenMessageIdsAreGroupedBySender() = runTest {
        insertInitialData()

        val conversationInQuestion = conversationEntity1
        val initialDate = Instant.parse("2022-03-30T15:41:00.000Z")
        val finalDate = initialDate + 60.seconds
        val messages = listOf(
            newRegularMessageEntity(
                "1",
                conversationId = conversationInQuestion.id,
                senderUserId = userEntity1.id,
                date = initialDate + 1.seconds,
                senderName = userEntity1.name!!,
                expectsReadConfirmation = true
            ),
            newRegularMessageEntity(
                "2",
                conversationId = conversationInQuestion.id,
                senderUserId = userEntity2.id,
                date = initialDate + 2.seconds,
                senderName = userEntity2.name!!,
                expectsReadConfirmation = true
            ),
            newRegularMessageEntity(
                "3",
                conversationId = conversationInQuestion.id,
                senderUserId = userEntity1.id,
                date = initialDate + 3.seconds,
                senderName = userEntity1.name,
                expectsReadConfirmation = true
            )
        )

        messageDAO.insertOrIgnoreMessages(messages)
        val result = messageDAO.getMessageIdsThatExpectReadConfirmationWithinDates(
            conversationInQuestion.id,
            initialDate,
            finalDate
        )

        assertEquals(
            mapOf(
                userEntity1.id to listOf("1", "3"),
                userEntity2.id to listOf("2")
            ),
            result.mapValues { (_, messageIds) -> messageIds.sorted() }
        )
    }

    @Test
    fun givenMessageFailedToDecrypt_WhenMarkingAsResolved_ThenTheValuesShouldBeUpdated() = runTest {
        // given
        val conversationId = QualifiedIDEntity("1", "someDomain")
        val conversationId2 = QualifiedIDEntity("2", "someDomain")

        val messageId = "textMessage"
        val messageId2 = "textMessage2"
        conversationDAO.insertConversation(
            newConversationEntity(id = conversationId)
        )

        conversationDAO.insertConversation(
            newConversationEntity(id = conversationId2)
        )

        userDAO.upsertUser(userEntity1)
        messageDAO.insertOrIgnoreMessages(
            listOf(
                newRegularMessageEntity(
                    id = messageId,
                    date = Instant.parse("2000-01-01T13:00:00.000Z"),
                    conversationId = conversationId,
                    senderUserId = userEntity1.id,
                    senderClientId = "someClient",
                    content = MessageEntityContent.FailedDecryption(null, 333, false, userEntity1.id, "someClient")
                ),
                newRegularMessageEntity(
                    id = messageId2,
                    date = Instant.parse("2000-01-01T13:00:00.000Z"),
                    conversationId = conversationId2,
                    senderUserId = userEntity1.id,
                    senderClientId = "someClient",
                    content = MessageEntityContent.FailedDecryption(null, 333, false, userEntity1.id, "someClient")
                )
            )
        )

        // when
        messageDAO.markProteusMessagesAsDecryptionResolved(userEntity1.id, "someClient")

        // then
        val updatedMessage = messageDAO.getMessageById(messageId, conversationId)
        assertTrue((updatedMessage?.content as MessageEntityContent.FailedDecryption).isDecryptionResolved)
        val updatedMessage2 = messageDAO.getMessageById(messageId2, conversationId2)
        assertTrue((updatedMessage2?.content as MessageEntityContent.FailedDecryption).isDecryptionResolved)
        assertEquals(333, (updatedMessage2.content as MessageEntityContent.FailedDecryption).code)
    }

    @Test
    @IgnoreIOS
    fun givenAPreviewGenericAssetMessageInDB_WhenReceivingAValidUpdateAssetMessage_ThenTheKeysAndVisibilityShouldBeCorrect() = runTest {
        // given
        val conversationId = QualifiedIDEntity("1", "someDomain")
        val messageId = "assetMessageId"
        val senderClientId = "someClient"
        val dummyOtrKey = byteArrayOf(1, 2, 3, 4, 5)
        val dummySha256Key = byteArrayOf(10, 9, 8, 7, 6)
        val previewAssetMessage = newRegularMessageEntity(
            id = messageId,
            date = Instant.parse("2000-01-01T13:00:00.000Z"),
            conversationId = conversationId,
            senderUserId = userEntity1.id,
            senderClientId = senderClientId,
            visibility = MessageEntity.Visibility.HIDDEN,
            content = MessageEntityContent.Asset(
                assetSizeInBytes = 1000,
                assetName = "some-asset.zip",
                assetMimeType = "application/zip",
                assetOtrKey = byteArrayOf(),
                assetSha256Key = byteArrayOf(),
                assetId = "some-asset-id",
                assetEncryptionAlgorithm = "AES/GCM"
            )
        )
        val finalAssetMessage = newRegularMessageEntity(
            id = messageId,
            date = Instant.parse("2000-01-01T13:00:05.000Z"),
            conversationId = conversationId,
            senderUserId = userEntity1.id,
            senderClientId = senderClientId,
            visibility = MessageEntity.Visibility.VISIBLE,
            content = MessageEntityContent.Asset(
                assetSizeInBytes = 0,
                assetMimeType = "*/*",
                assetOtrKey = dummyOtrKey,
                assetSha256Key = dummySha256Key,
                assetId = "some-asset-id",
                assetEncryptionAlgorithm = "AES/GCM"
            )
        )
        conversationDAO.insertConversation(
            newConversationEntity(
                id = conversationId,
                lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z")
            )
        )
        userDAO.upsertUser(userEntity1)
        messageDAO.insertOrIgnoreMessages(listOf(previewAssetMessage))

        // when
        messageDAO.insertOrIgnoreMessages(listOf(finalAssetMessage))

        // then
        val updatedMessage = messageDAO.getMessageById(messageId, conversationId)
        assertTrue((updatedMessage?.content as MessageEntityContent.Asset).assetOtrKey.contentEquals(dummyOtrKey))
        assertTrue((updatedMessage.content as MessageEntityContent.Asset).assetSha256Key.contentEquals(dummySha256Key))
        assertTrue((updatedMessage.visibility == MessageEntity.Visibility.VISIBLE))
    }

    @Test
    @IgnoreIOS
    fun givenAPreviewGenericAssetMessageInDB_WhenReceivingAnAssetUpdateWithWrongKey_ThenTheMessageVisibilityShouldBeHidden() = runTest {
        // given
        val conversationId = QualifiedIDEntity("1", "someDomain")
        val messageId = "assetMessageId"
        val senderClientId = "someClient"
        val invalidOtrKey = byteArrayOf()
        val dummySha256Key = byteArrayOf(10, 9, 8, 7, 6)
        val previewAssetMessage = newRegularMessageEntity(
            id = messageId,
            date = Instant.parse("2000-01-01T13:00:00.000Z"),
            conversationId = conversationId,
            senderUserId = userEntity1.id,
            senderClientId = senderClientId,
            visibility = MessageEntity.Visibility.HIDDEN,
            content = MessageEntityContent.Asset(
                assetSizeInBytes = 1000,
                assetName = "some-asset.zip",
                assetMimeType = "application/zip",
                assetOtrKey = byteArrayOf(),
                assetSha256Key = byteArrayOf(),
                assetId = "some-asset-id",
                assetEncryptionAlgorithm = "AES/GCM"
            )
        )
        val finalAssetMessage = newRegularMessageEntity(
            id = messageId,
            date = Instant.parse("2000-01-01T13:00:05.000Z"),
            conversationId = conversationId,
            senderUserId = userEntity1.id,
            senderClientId = senderClientId,
            visibility = MessageEntity.Visibility.VISIBLE,
            content = MessageEntityContent.Asset(
                assetSizeInBytes = 0,
                assetMimeType = "*/*",
                assetOtrKey = invalidOtrKey,
                assetSha256Key = dummySha256Key,
                assetId = "some-asset-id",
                assetEncryptionAlgorithm = "AES/GCM"
            )
        )
        conversationDAO.insertConversation(
            newConversationEntity(
                id = conversationId,
                lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z")
            )
        )
        userDAO.upsertUser(userEntity1)
        messageDAO.insertOrIgnoreMessages(listOf(previewAssetMessage))

        // when
        messageDAO.insertOrIgnoreMessages(listOf(finalAssetMessage))

        // then
        val updatedMessage = messageDAO.getMessageById(messageId, conversationId)
        assertTrue((updatedMessage?.visibility == MessageEntity.Visibility.HIDDEN))
    }

    @Test
    @IgnoreIOS
    fun givenAPreviewGenericAssetMessageInDB_WhenReceivingAnAssetUpdateFromDifferentSender_ThenTheMessageVisibilityShouldBeHidden() =
        runTest {
            // given
            val conversationId = QualifiedIDEntity("1", "someDomain")
            val messageId = "assetMessageId"
            val senderClientId = "someClient"
            val dummyOtrKey = byteArrayOf(1, 2, 3)
            val dummySha256Key = byteArrayOf(10, 9, 8, 7, 6)
            val previewAssetMessage = newRegularMessageEntity(
                id = messageId,
                date = Instant.parse("2000-01-01T13:00:00.000Z"),
                conversationId = conversationId,
                senderUserId = userEntity1.id,
                senderClientId = senderClientId,
                visibility = MessageEntity.Visibility.HIDDEN,
                content = MessageEntityContent.Asset(
                    assetSizeInBytes = 1000,
                    assetName = "some-asset.zip",
                    assetMimeType = "application/zip",
                    assetOtrKey = byteArrayOf(),
                    assetSha256Key = byteArrayOf(),
                    assetId = "some-asset-id",
                    assetEncryptionAlgorithm = "AES/GCM"
                )
            )
            val finalAssetMessage = newRegularMessageEntity(
                id = messageId,
                date = Instant.parse("2000-01-01T13:00:05.000Z"),
                conversationId = conversationId,
                senderUserId = userEntity2.id,
                senderClientId = "impostorSenderClientId",
                visibility = MessageEntity.Visibility.VISIBLE,
                content = MessageEntityContent.Asset(
                    assetSizeInBytes = 0,
                    assetMimeType = "*/*",
                    assetOtrKey = dummyOtrKey,
                    assetSha256Key = dummySha256Key,
                    assetId = "some-asset-id",
                    assetEncryptionAlgorithm = "AES/GCM"
                )
            )
            conversationDAO.insertConversation(
                newConversationEntity(
                    id = conversationId,
                    lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z")
                )
            )
            userDAO.upsertUser(userEntity1)
            messageDAO.insertOrIgnoreMessages(listOf(previewAssetMessage))

            // when
            messageDAO.insertOrIgnoreMessages(listOf(finalAssetMessage))

            // then
            val updatedMessage = messageDAO.getMessageById(messageId, conversationId)
            assertTrue((updatedMessage?.visibility == MessageEntity.Visibility.HIDDEN))
        }

    @Suppress("LongMethod")
    @Test
    @IgnoreIOS
    fun givenAnAssetMessageInDB_WhenTryingAnAssetUpdate_thenIgnore() = runTest {
        // given
        val conversationId = QualifiedIDEntity("1", "someDomain")
        val messageId = "assetMessageId"
        val senderClientId = "someClient"
        val dummyOtrKey = byteArrayOf(1, 2, 3)
        val dummySha256Key = byteArrayOf(10, 9, 8, 7, 6)
        val initialAssetSize = 1000L
        val updatedAssetSize = 2000L
        val initialAssetName = "Some asset name.zip"
        val updatedAssetName = "updated asset name.svg"
        val initialAssetId = "some-id-124567"
        val updatedAssetId = "some-updated-id-0000"
        val initialDomain = "some@domain.com"
        val updatedAssetDomain = "some@future-domain.com"
        val initialMimeType = "application/zip"
        val updatedMimeType = "image/svg"
        val initialAssetEncryption = "AES/GCM"
        val updatedAssetEncryption = "AES/CBC"
        val initialAssetToken = "Some-token"
        val updatedAssetToken = "updated-token"
        val initialMetadataWidth = 100
        val initialMetadataHeight = 300
        val updatedMetadataHeight = null
        val updatedMetadataWidth = null

        val initialAssetMessage = newRegularMessageEntity(
            id = messageId,
            date = Instant.parse("2000-01-01T13:00:00.000Z"),
            conversationId = conversationId,
            senderUserId = userEntity1.id,
            senderClientId = senderClientId,
            visibility = MessageEntity.Visibility.VISIBLE,
            content = MessageEntityContent.Asset(
                assetSizeInBytes = initialAssetSize,
                assetName = initialAssetName,
                assetMimeType = initialMimeType,
                assetOtrKey = dummyOtrKey,
                assetSha256Key = dummySha256Key,
                assetId = initialAssetId,
                assetDomain = initialDomain,
                assetEncryptionAlgorithm = initialAssetEncryption,
                assetToken = initialAssetToken,
                assetWidth = initialMetadataWidth,
                assetHeight = initialMetadataHeight
            )
        )
        val updatedAssetMessage = initialAssetMessage.copy(
            content = (initialAssetMessage.content as MessageEntityContent.Asset).copy(
                assetSizeInBytes = updatedAssetSize,
                assetName = updatedAssetName,
                assetMimeType = updatedMimeType,
                assetOtrKey = dummyOtrKey,
                assetSha256Key = dummySha256Key,
                assetId = updatedAssetId,
                assetDomain = updatedAssetDomain,
                assetEncryptionAlgorithm = updatedAssetEncryption,
                assetToken = updatedAssetToken,
                assetWidth = updatedMetadataWidth,
                assetHeight = updatedMetadataHeight
            )
        )
        conversationDAO.insertConversation(
            newConversationEntity(
                id = conversationId,
                lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z")
            )
        )
        userDAO.upsertUser(userEntity1)
        messageDAO.insertOrIgnoreMessage(initialAssetMessage)

        // when
        messageDAO.insertOrIgnoreMessage(updatedAssetMessage)

        // then
        val updatedMessage = messageDAO.getMessageById(messageId, conversationId)
        val updatedMessageContent = updatedMessage?.content

        // asset values that should not be updated
        assertTrue((updatedMessage?.visibility == MessageEntity.Visibility.VISIBLE))
        assertTrue(updatedMessageContent is MessageEntityContent.Asset)
        assertEquals(initialAssetSize, updatedMessageContent.assetSizeInBytes)
        assertEquals(initialAssetName, updatedMessageContent.assetName)
        assertEquals(initialMimeType, updatedMessageContent.assetMimeType)
        assertEquals(initialAssetEncryption, updatedMessageContent.assetEncryptionAlgorithm)
        assertEquals(initialAssetToken, updatedMessageContent.assetToken)
        assertEquals(initialAssetId, updatedMessageContent.assetId)
        assertEquals(initialDomain, updatedMessageContent.assetDomain)
        assertTrue(updatedMessageContent.assetOtrKey.contentEquals(dummyOtrKey))
        assertTrue(updatedMessageContent.assetSha256Key.contentEquals(dummySha256Key))
        assertEquals(initialMetadataWidth, updatedMessageContent.assetWidth)
        assertEquals(initialMetadataHeight, updatedMessageContent.assetHeight)
    }

    @Test
    fun givenMultipleMessagesWithTheSameIdFromTheSameUser_whenInserting_theOnlyTheFirstOneIsInserted() = runTest {
        // given
        val conversationId = QualifiedIDEntity("1", "someDomain")
        val messageId = "textMessage"
        conversationDAO.insertConversation(
            newConversationEntity(
                id = conversationId,
                lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
            )
        )
        userDAO.upsertUser(userEntity1)

        val message1 = newRegularMessageEntity(
            id = messageId,
            date = Instant.parse("2000-01-01T13:00:00.000Z"),
            conversationId = conversationId,
            senderUserId = userEntity1.id,
            senderName = userEntity1.name!!,
            sender = userDetailsEntity1,
            senderClientId = "someClient",
            content = MessageEntityContent.Text("hello, world!", emptyList())
        )

        val message2 = message1.copy(content = MessageEntityContent.Text("new message content", emptyList()))
        messageDAO.insertOrIgnoreMessages(
            listOf(message1, message2)
        )

        // when
        messageDAO.getMessageById(messageId, conversationId).also {
            assertEquals(message1, it)
        }
    }

    @Test
    fun givenMultipleMessagesWithTheSameIdFromDifferentUsers_whenInserting_theOnlyTheFirstOneIsInserted() = runTest {
        // given
        val conversationId = QualifiedIDEntity("1", "someDomain")
        val messageId = "textMessage"
        conversationDAO.insertConversation(
            newConversationEntity(
                id = conversationId,
                lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
            )
        )
        userDAO.upsertUser(userEntity1)
        userDAO.upsertUser(userEntity2)

        val messageFromUser1 = newRegularMessageEntity(
            id = messageId,
            date = Instant.parse("2000-01-01T13:00:00.000Z"),
            conversationId = conversationId,
            senderUserId = userEntity1.id,
            senderName = userEntity1.name!!,
            senderClientId = "someClient",
            content = MessageEntityContent.Text("hello, world!", emptyList()),
            sender = userDetailsEntity1
        )

        val messageFromUser2 = messageFromUser1.copy(
            senderName = userEntity2.name!!,
            senderUserId = userEntity2.id,
            content = MessageEntityContent.Text("new message content", emptyList()),
            sender = userDetailsEntity1
        )
        messageDAO.insertOrIgnoreMessages(
            listOf(messageFromUser1, messageFromUser2)
        )

        // when
        messageDAO.getMessageById(messageId, conversationId).also {
            assertEquals(messageFromUser1, it)
        }
    }

    @Test
    fun whenUpdatingMessagesTableAfterSendingAMessage_thenMessageIsMarkedAsSentDateIsUpdatedAndPendingMessagesTimeIsAdjusted() = runTest {
        val messageToSend = newRegularMessageEntity(
            id = "messageToSend",
            conversationId = conversationEntity1.id,
            senderUserId = userEntity1.id,
            date = Instant.fromEpochMilliseconds(123),
            expectsReadConfirmation = true,
            status = MessageEntity.Status.PENDING
        ).copy(isSelfMessage = true)

        val pendingMessage = newRegularMessageEntity(
            id = "pendingMessage",
            conversationId = conversationEntity1.id,
            senderUserId = userEntity1.id,
            date = Instant.fromEpochMilliseconds(125),
            expectsReadConfirmation = true,
            status = MessageEntity.Status.PENDING
        ).copy(isSelfMessage = true)

        conversationDAO.insertConversation(conversationEntity1)
        userDAO.upsertUsers(listOf(userEntity1))
        messageDAO.insertOrIgnoreMessages(listOf(messageToSend, pendingMessage))

        messageDAO.promoteMessageToSentUpdatingServerTime(
            conversationEntity1.id, messageToSend.id, Instant.fromEpochMilliseconds(124), 1, clientCreatedAtMillis = 123
        )

        messageDAO.getMessageById(messageToSend.id, conversationEntity1.id).also {
            assertIs<MessageEntity.Regular>(it)
            assertEquals(MessageEntity.Status.SENT, it.status)
            assertEquals(Instant.fromEpochMilliseconds(124), it.date)
            assertEquals(123L, it.clientCreatedAtMillis)
        }

        messageDAO.getMessageById(pendingMessage.id, conversationEntity1.id).also {
            assertIs<MessageEntity.Regular>(it)
            assertEquals(MessageEntity.Status.PENDING, it.status)
            assertEquals(Instant.fromEpochMilliseconds(125 + 1), it.date)
            assertEquals(125L, it.clientCreatedAtMillis)
        }
    }

    @Test
    fun whenUpdatingMessagesTableAfterSendingAMessageAndServerTimeIsNull_thenMessageIsMarkedAsSentAndPendingMessagesTimeIsAdjusted() =
        runTest {
            val messageToSend = newRegularMessageEntity(
                id = "messageToSend",
                conversationId = conversationEntity1.id,
                senderUserId = userEntity1.id,
                date = Instant.fromEpochMilliseconds(123),
                expectsReadConfirmation = true,
                status = MessageEntity.Status.PENDING
            )

            val pendingMessage = newRegularMessageEntity(
                id = "pendingMessage",
                conversationId = conversationEntity1.id,
                senderUserId = userEntity1.id,
                date = Instant.fromEpochMilliseconds(125),
                expectsReadConfirmation = true,
                status = MessageEntity.Status.PENDING
            )

            conversationDAO.insertConversation(conversationEntity1)
            userDAO.upsertUsers(listOf(userEntity1))
            messageDAO.insertOrIgnoreMessages(listOf(messageToSend, pendingMessage))

            messageDAO.promoteMessageToSentUpdatingServerTime(conversationEntity1.id, messageToSend.id, null, 1)

            messageDAO.getMessageById(messageToSend.id, conversationEntity1.id).also {
                assertNotNull(it)
                assertEquals(MessageEntity.Status.SENT, it.status)
                assertEquals(Instant.fromEpochMilliseconds(123), it.date)
            }

            messageDAO.getMessageById(pendingMessage.id, conversationEntity1.id).also {
                assertNotNull(it)
                assertEquals(MessageEntity.Status.PENDING, it.status)
                assertEquals(Instant.fromEpochMilliseconds(125 + 1), it.date)
            }
        }

    @Test
    fun givenConversationReceiptModeChangedContentType_WhenGettingMessageById_ThenContentShouldBeAsInserted() = runTest {
        // given
        val conversationId = QualifiedIDEntity("1", "someDomain")
        val messageId = "ConversationReceiptModeChanged Message"
        conversationDAO.insertConversation(newConversationEntity(id = conversationId))
        userDAO.upsertUser(userEntity1)

        // when
        messageDAO.insertOrIgnoreMessages(
            listOf(
                newSystemMessageEntity(
                    id = messageId,
                    date = Instant.parse("2000-01-01T13:00:00.000Z"),
                    conversationId = conversationId,
                    senderUserId = userEntity1.id,
                    content = MessageEntityContent.ConversationReceiptModeChanged(
                        receiptMode = true
                    )
                )
            )
        )

        // then
        val result = messageDAO.getMessageById(
            id = messageId,
            conversationId = conversationId
        )
        assertTrue {
            result?.content == MessageEntityContent.ConversationReceiptModeChanged(receiptMode = true)
        }
    }

    @Test
    fun givenOneOnOneConversations_WhenPersistSystemMessageInBulk_ThenPersistedForAllConversations() = runTest {
        // given
        val conversationId1 = QualifiedIDEntity("1", "someDomain")
        conversationDAO.insertConversation(newConversationEntity(id = conversationId1))
        val conversationId2 = QualifiedIDEntity("2", "someDomain")
        conversationDAO.insertConversation(newConversationEntity(id = conversationId2))

        val messageId = "systemMessage"
        userDAO.upsertUser(userEntity1)

        // when
        messageDAO.persistSystemMessageToAllConversations(
            newSystemMessageEntity(
                id = messageId,
                date = Instant.parse("2000-01-01T13:00:00.000Z"),
                conversationId = conversationId1,
                senderUserId = userEntity1.id,
                content = MessageEntityContent.HistoryLost
            )
        )

        // then
        val result1 = messageDAO.getMessageById(
            id = messageId,
            conversationId = conversationId1
        )
        val result2 = messageDAO.getMessageById(
            id = messageId,
            conversationId = conversationId2
        )
        assertTrue {
            result1?.content == MessageEntityContent.HistoryLost &&
                    result2?.content == MessageEntityContent.HistoryLost
        }
    }

    @Test
    fun givenMixedTypeOfConversations_WhenPersistSystemMessageInBulk_ThenMessageShouldPersistedOnlyForOneOnOneAndGroups() = runTest {
        // given
        val selfConversation = QualifiedIDEntity("selfConversation", "someDomain")
        conversationDAO.insertConversation(
            newConversationEntity(id = selfConversation).copy(
                type = ConversationEntity.Type.SELF
            )
        )
        val oneOnOneConversation = QualifiedIDEntity("oneOnOneConversation", "someDomain")
        conversationDAO.insertConversation(
            newConversationEntity(id = oneOnOneConversation).copy(
                type = ConversationEntity.Type.ONE_ON_ONE
            )
        )
        val groupConversation = QualifiedIDEntity("groupConversation", "someDomain")
        conversationDAO.insertConversation(
            newConversationEntity(id = groupConversation).copy(
                type = ConversationEntity.Type.GROUP
            )
        )
        val connectionPendingConversation = QualifiedIDEntity("connectionPendingConversation", "someDomain")
        conversationDAO.insertConversation(
            newConversationEntity(id = connectionPendingConversation).copy(
                type = ConversationEntity.Type.CONNECTION_PENDING
            )
        )
        val messageId = "systemMessage"
        userDAO.upsertUser(userEntity1)

        // when
        messageDAO.persistSystemMessageToAllConversations(
            newSystemMessageEntity(
                id = messageId,
                date = Instant.parse("2000-01-01T13:00:00.000Z"),
                conversationId = selfConversation,
                senderUserId = userEntity1.id,
                content = MessageEntityContent.HistoryLost
            )
        )

        // then
        val resultForSelfConversation = messageDAO.getMessageById(
            id = messageId,
            conversationId = selfConversation
        )
        val resultForOneOnOneConversation = messageDAO.getMessageById(
            id = messageId,
            conversationId = oneOnOneConversation
        )
        val resultForGroupConversation = messageDAO.getMessageById(
            id = messageId,
            conversationId = groupConversation
        )
        val resultForConnectionPendingConversation = messageDAO.getMessageById(
            id = messageId,
            conversationId = connectionPendingConversation
        )

        assertTrue {
            resultForSelfConversation == null &&
                    resultForOneOnOneConversation?.content == MessageEntityContent.HistoryLost &&
                    resultForGroupConversation?.content == MessageEntityContent.HistoryLost &&
                    resultForConnectionPendingConversation == null
        }
    }

    @Test
    fun givenReplyMessage_WhenQuotedMessageExist_MessageShouldContainQuotedDetails() = runTest {
        insertInitialData()
        val quotedUser = userEntity1
        val otherUser = userEntity2
        val conversationId = conversationEntity1.id

        val quotedMessageId = "quotedId"
        val replyMessageId = "replyId"

        val allMessages = listOf(
            newRegularMessageEntity(
                id = quotedMessageId,
                conversationId = conversationId,
                senderUserId = quotedUser.id,
            ),
            newRegularMessageEntity(
                id = replyMessageId,
                senderUserId = otherUser.id,
                conversationId = conversationId,
                content = MessageEntityContent.Text(quotedMessageId = quotedMessageId, messageBody = "Sure")
            )
        )
        messageDAO.insertOrIgnoreMessages(allMessages)

        val replyMessage = messageDAO.getMessageById(replyMessageId, conversationId)
        assertTrue {
            replyMessage != null
                    && replyMessage.content is MessageEntityContent.Text
                    && (replyMessage.content as MessageEntityContent.Text).quotedMessage?.id == quotedMessageId
        }
    }

    @Test
    fun givenReplyMessage_WhenQuotedMessageNotExist_MessageShouldContainOnlyQuotedMessageId() = runTest {
        insertInitialData()
        val otherUser = userEntity2
        val conversationId = conversationEntity1.id

        val quotedMessageId = "quotedId"
        val replyMessageId = "replyId"

        val allMessages = listOf(
            newRegularMessageEntity(
                id = replyMessageId,
                senderUserId = otherUser.id,
                conversationId = conversationId,
                content = MessageEntityContent.Text(quotedMessageId = quotedMessageId, messageBody = "Sure")
            )
        )
        messageDAO.insertOrIgnoreMessages(allMessages)

        val replyMessage = messageDAO.getMessageById(replyMessageId, conversationId)
        assertTrue {
            replyMessage != null
                    && replyMessage.content is MessageEntityContent.Text
                    && (replyMessage.content as MessageEntityContent.Text).quotedMessageId == quotedMessageId
                    && (replyMessage.content as MessageEntityContent.Text).quotedMessage == null
        }
    }

    @Test
    fun givenAFederatedConversation_WhenSendingAMessageWithPartialSuccess_ThenTheUsersIdsWithFailuresShouldBeInserted() = runTest {
        // given
        val conversationId = QualifiedIDEntity("1", "someDomain")
        val messageId = "Conversation MessageSent With Partial Success"
        conversationDAO.insertConversation(newConversationEntity(id = conversationId))
        userDAO.upsertUser(userEntity1)
        userDAO.upsertUser(userEntity2)

        messageDAO.insertOrIgnoreMessages(
            listOf(
                newRegularMessageEntity(
                    messageId,
                    conversationId = conversationId,
                    senderUserId = userEntity1.id,
                    status = MessageEntity.Status.PENDING,
                    // date after
                    date = Instant.parse("2022-03-30T15:37:00.000Z"),
                    senderName = userEntity1.name!!,
                    expectsReadConfirmation = true
                )
            )
        )

        // when
        messageDAO.insertFailedRecipientDelivery(
            messageId, conversationId, listOf(userEntity1.id, userEntity2.id), RecipientFailureTypeEntity.MESSAGE_DELIVERY_FAILED
        )

        // then
        val result = messageDAO.getMessageById(
            id = messageId,
            conversationId = conversationId
        )

        assertTrue {
            ((result as MessageEntity.Regular).deliveryStatus as DeliveryStatusEntity.PartialDelivery)
                .recipientsFailedDelivery.size == 2
        }
    }

    @Test
    fun givenAMultipleReadReceiptForAMessage_whenQueryingTheMessage_thenTheMessageHasExpectedStatus() = runTest {
        // given
        val usersReadTheMessage = listOf(newUserEntity("2"), newUserEntity("3"), newUserEntity("4"))

        userDAO.upsertUsers(listOf(userEntity1) + usersReadTheMessage)
        conversationDAO.insertConversation(
            conversationEntity1.copy(
                lastReadDate = Instant.parse("2022-03-30T15:40:00.000Z")
            )
        )

        val message =
            newRegularMessageEntity(
                "1",
                conversationId = conversationEntity1.id,
                senderUserId = userEntity1.id,
                status = MessageEntity.Status.READ,
                // date before
                date = Instant.parse("2022-03-30T15:38:00.000Z"),
                senderName = userEntity1.name!!,
                expectsReadConfirmation = false
            )
        messageDAO.insertOrIgnoreMessage(message)

        usersReadTheMessage.forEach {
            receiptDao.insertReceipts(
                userId = it.id,
                conversationId = conversationEntity1.id,
                date = Instant.DISTANT_FUTURE,
                type = ReceiptTypeEntity.READ,
                messageIds = listOf(
                    "1"
                )
            )
        }

        // when
        val result = messageDAO.getMessageById(message.id, conversationEntity1.id)

        // then
        assertNotNull(result)
        assertEquals(result.status, MessageEntity.Status.READ)
        assertTrue(result.readCount == 3L)
    }

    @Test
    fun givenADeliveryReceiptForAMessage_whenQueryingTheMessage_thenTheMessageHasExpectedStatus() = runTest {
        // given
        userDAO.upsertUsers(listOf(userEntity1))
        conversationDAO.insertConversation(
            conversationEntity1.copy(
                lastReadDate = Instant.parse("2022-03-30T15:40:00.000Z")
            )
        )

        val message =
            newRegularMessageEntity(
                "1",
                conversationId = conversationEntity1.id,
                senderUserId = userEntity1.id,
                status = MessageEntity.Status.DELIVERED,
                // date before
                date = Instant.parse("2022-03-30T15:38:00.000Z"),
                senderName = userEntity1.name!!,
                expectsReadConfirmation = false
            )
        messageDAO.insertOrIgnoreMessage(message)
        receiptDao.insertReceipts(
            userId = userEntity1.id,
            conversationId = conversationEntity1.id,
            date = Instant.DISTANT_FUTURE,
            type = ReceiptTypeEntity.DELIVERY,
            messageIds = listOf(
                "1"
            )
        )

        // when
        val result = messageDAO.getMessageById(message.id, conversationEntity1.id)

        // then
        assertNotNull(result)
        assertEquals(MessageEntity.Status.DELIVERED, result.status)
        assertTrue(result.readCount == 0L)
    }

    @Test
    fun givenExistingMessagesAtSource_whenMovingMessages_thenMessagesAreAccessibleAtDestination() = runTest {
        // given
        val source = conversationEntity1
        val destination = conversationEntity2
        userDAO.upsertUsers(listOf(userEntity1, userEntity2))
        conversationDAO.insertConversation(source)
        conversationDAO.insertConversation(destination)

        val allMessages = listOf(
            newRegularMessageEntity(
                id = "1",
                senderUserId = userEntity1.id,
                conversationId = source.id,
                content = MessageEntityContent.Text(messageBody = "Message 1")
            ),
            newRegularMessageEntity(
                id = "2",
                senderUserId = userEntity1.id,
                conversationId = source.id,
                content = MessageEntityContent.Text(messageBody = "Message 2")
            )
        )
        messageDAO.insertOrIgnoreMessages(allMessages)

        // when
        messageDAO.moveMessages(source.id, destination.id)

        // then
        val retrievedMessages = messageDAO.getMessagesByConversationAndVisibility(
            destination.id,
            10,
            0,
            listOf(MessageEntity.Visibility.VISIBLE)
        ).first()

        assertEquals(
            allMessages.map { it.content }.toSet(),
            retrievedMessages.map { it.content }.toSet()
        )
    }

    @Test
    fun givenExistingMessagesAtSourceAndDestination_whenMovingMessages_thenMessagesAreAccessibleAtDestination() = runTest {
        // given
        val source = conversationEntity1
        val destination = conversationEntity2
        userDAO.upsertUsers(listOf(userEntity1, userEntity2))
        conversationDAO.insertConversation(source)
        conversationDAO.insertConversation(destination)

        val allMessages = listOf(
            newRegularMessageEntity(
                id = "1",
                senderUserId = userEntity1.id,
                conversationId = source.id,
                content = MessageEntityContent.Text(messageBody = "Message 1")
            ),
            newRegularMessageEntity(
                id = "2",
                senderUserId = userEntity1.id,
                conversationId = destination.id,
                content = MessageEntityContent.Text(messageBody = "Message 2")
            )
        )
        messageDAO.insertOrIgnoreMessages(allMessages)

        // when
        messageDAO.moveMessages(source.id, destination.id)

        // then
        val retrievedMessages = messageDAO.getMessagesByConversationAndVisibility(
            destination.id,
            10,
            0,
            listOf(MessageEntity.Visibility.VISIBLE)
        ).first()

        assertEquals(
            allMessages.map { it.content }.toSet(),
            retrievedMessages.map { it.content }.toSet()
        )
    }

    @Test
    fun givenNoExistingMessagesAtSource_whenMovingMessages_thenExistingMessagesAreAccessibleAtDestination() = runTest {
        // given
        val source = conversationEntity1
        val destination = conversationEntity2
        userDAO.upsertUsers(listOf(userEntity1, userEntity2))
        conversationDAO.insertConversation(source)
        conversationDAO.insertConversation(destination)

        val allMessages = listOf(
            newRegularMessageEntity(
                id = "1",
                senderUserId = userEntity1.id,
                conversationId = destination.id,
                content = MessageEntityContent.Text(messageBody = "Message 1")
            ),
            newRegularMessageEntity(
                id = "2",
                senderUserId = userEntity1.id,
                conversationId = destination.id,
                content = MessageEntityContent.Text(messageBody = "Message 2")
            )
        )
        messageDAO.insertOrIgnoreMessages(allMessages)

        // when
        messageDAO.moveMessages(source.id, destination.id)

        // then
        val retrievedMessages = messageDAO.getMessagesByConversationAndVisibility(
            destination.id,
            10,
            0,
            listOf(MessageEntity.Visibility.VISIBLE)
        ).first()

        assertEquals(
            allMessages.map { it.content }.toSet(),
            retrievedMessages.map { it.content }.toSet()
        )
    }

    @Test
    fun givenMessagesAreInserted_whenMessageIsSelected_thenReturnMessagePosition() = runTest {
        // given
        insertInitialData()

        val otherUser = userEntity2

        val expectedPosition = 1

        val message1 = newRegularMessageEntity(
            "1",
            conversationId = conversationEntity1.id,
            status = MessageEntity.Status.SENT,
            senderUserId = otherUser.id,
            senderName = otherUser.name!!,
            content = MessageEntityContent.Text("message1"),
            date = Instant.parse("2022-03-30T15:36:00.000Z")
        )
        val message2 = newRegularMessageEntity(
            "2",
            conversationId = conversationEntity1.id,
            status = MessageEntity.Status.SENT,
            senderUserId = otherUser.id,
            senderName = otherUser.name,
            content = MessageEntityContent.Text("message2"),
            date = Instant.parse("2022-03-30T15:36:01.000Z")
        )
        val message3 = newRegularMessageEntity(
            "3",
            conversationId = conversationEntity1.id,
            status = MessageEntity.Status.SENT,
            senderUserId = otherUser.id,
            senderName = otherUser.name,
            content = MessageEntityContent.Text("message3"),
            date = Instant.parse("2022-03-30T15:36:02.000Z")
        )

        val messages = listOf(
            message1,
            message2,
            message3
        )

        messageDAO.insertOrIgnoreMessages(messages)

        // when
        val result = messageDAO.getSearchedConversationMessagePosition(
            conversationId = conversationEntity1.id,
            messageId = message3.id
        )

        // then
        assertEquals(expectedPosition, result)
    }

    @Test
    fun givenNewerSelfDeletingMessages_whenMessageIsSelected_thenPositionCountsThemAsTheListShowsThem() = runTest {
        // given
        insertInitialData()
        val otherUser = userEntity2
        val target = newRegularMessageEntity(
            "1",
            conversationId = conversationEntity1.id,
            senderUserId = otherUser.id,
            senderName = otherUser.name!!,
            date = Instant.parse("2022-03-30T15:36:00.000Z")
        )
        // More than the app's initial page: an under-count would omit the live target entirely.
        val selfDeleting = (2..101).map { index ->
            newRegularMessageEntity(
                "$index",
                conversationId = conversationEntity1.id,
                senderUserId = otherUser.id,
                senderName = otherUser.name,
                date = Instant.parse("2022-03-30T15:36:00.000Z") + index.seconds,
                expireAfterMs = 1.seconds.inWholeMilliseconds
            )
        }
        messageDAO.insertOrIgnoreMessages(listOf(target) + selfDeleting)

        // when
        val targetPosition = messageDAO.getSearchedConversationMessagePosition(conversationEntity1.id, target.id)
        val selfDeletingPosition = messageDAO.getSearchedConversationMessagePosition(conversationEntity1.id, selfDeleting.first().id)

        // then
        assertEquals(101, targetPosition)
        assertEquals(100, selfDeletingPosition)
    }

    @Test
    fun givenMessagesAreInserted_whenGettingLastMessagesByConversations_thenOnlyLastMessagesForEachConversationAreReturned() = runTest {
        // given
        insertInitialData()
        val baseInstant = Instant.parse("2022-01-01T00:00:00.000Z")
        val messages = listOf(
            createMessage(id = "1A", conversationId = conversationEntity1.id, date = baseInstant),
            createMessage(id = "2A", conversationId = conversationEntity2.id, date = baseInstant + 5.seconds),
            createMessage(id = "1B", conversationId = conversationEntity1.id, date = baseInstant + 1.seconds),
        )
        messageDAO.insertOrIgnoreMessages(messages)
        // when
        val result = messageDAO.getLastMessagesByConversations(
            listOf(conversationEntity1.id, conversationEntity2.id, conversationEntity3.id)
        )
        // then
        assertEquals(messages[2], result[conversationEntity1.id])
        assertEquals(messages[1], result[conversationEntity2.id])
        assertEquals(null, result[conversationEntity3.id])
    }


    @Test
    fun givenNewMessageIsInserted_whenGettingLastMessagesByConversations_thenReturnProperLastMessages() = runTest {
        // given
        insertInitialData()
        val baseInstant = Instant.parse("2022-01-01T00:00:00.000Z")
        val lastMessage = createMessage(id = "1", conversationId = conversationEntity1.id, date = baseInstant)
        val newMessage = createMessage(id = "2", conversationId = conversationEntity1.id, date = baseInstant + 1.seconds)
        messageDAO.insertOrIgnoreMessages(listOf(lastMessage))
        // when
        val resultBefore = messageDAO.getLastMessagesByConversations(listOf(conversationEntity1.id))
        messageDAO.insertOrIgnoreMessages(listOf(newMessage))
        val resultAfter = messageDAO.getLastMessagesByConversations(listOf(conversationEntity1.id))
        // then
        assertEquals(lastMessage.id, resultBefore[conversationEntity1.id]?.id)
        assertEquals(newMessage.id, resultAfter[conversationEntity1.id]?.id)
    }

    @Test
    fun givenLastMessageIsDeleted_whenGettingLastMessagesByConversations_thenReturnProperLastMessages() = runTest {
        // given
        insertInitialData()
        val baseInstant = Instant.parse("2022-01-01T00:00:00.000Z")
        val olderMessage = createMessage(id = "1", conversationId = conversationEntity1.id, date = baseInstant)
        val lastMessage = createMessage(id = "2", conversationId = conversationEntity1.id, date = baseInstant + 1.seconds)
        messageDAO.insertOrIgnoreMessages(listOf(olderMessage, lastMessage))
        // when
        val resultBefore = messageDAO.getLastMessagesByConversations(listOf(conversationEntity1.id))
        messageDAO.deleteMessage(lastMessage.id, conversationEntity1.id)
        val resultAfter = messageDAO.getLastMessagesByConversations(listOf(conversationEntity1.id))
        // then
        assertEquals(lastMessage.id, resultBefore[conversationEntity1.id]?.id)
        assertEquals(olderMessage.id, resultAfter[conversationEntity1.id]?.id)
    }

    @Test
    fun givenLastMessageIsMovedToAnotherConversation_whenGettingLastMessagesByConversations_thenReturnProperLastMessages() = runTest {
        // given
        insertInitialData()
        val baseInstant = Instant.parse("2022-01-01T00:00:00.000Z")
        val lastMessageConversation1 = createMessage(id = "1", conversationId = conversationEntity1.id, date = baseInstant)
        val lastMessageConversation2 = createMessage(id = "2", conversationId = conversationEntity2.id, date = baseInstant + 1.seconds)
        messageDAO.insertOrIgnoreMessages(listOf(lastMessageConversation1, lastMessageConversation2))
        // when
        val resultBefore = messageDAO.getLastMessagesByConversations(listOf(conversationEntity1.id, conversationEntity2.id))
        messageDAO.moveMessages(conversationEntity2.id, conversationEntity1.id)
        val resultAfter = messageDAO.getLastMessagesByConversations(listOf(conversationEntity1.id, conversationEntity2.id))
        // then
        assertEquals(lastMessageConversation1.id, resultBefore[conversationEntity1.id]?.id)
        assertEquals(lastMessageConversation2.id, resultBefore[conversationEntity2.id]?.id)

        assertEquals(lastMessageConversation2.id, resultAfter[conversationEntity1.id]?.id)
        assertEquals(null, resultAfter[conversationEntity2.id]?.id) // conversation 2 should be empty - all messages are moved to 1
    }

    @Test
    fun givenLastMessageIsEdited_whenGettingLastMessagesByConversations_thenReturnProperLastMessages() = runTest {
        // given
        insertInitialData()
        val baseInstant = Instant.parse("2022-01-01T00:00:00.000Z")
        val lastMessageTextContent = MessageEntityContent.Text("message")
        val lastMessage = createMessage(id = "2", conversationId = conversationEntity1.id, date = baseInstant + 1.seconds)
            .copy(content = lastMessageTextContent)
        val editedLastMessageId = lastMessage.id + "_edit"
        messageDAO.insertOrIgnoreMessages(listOf(lastMessage))
        // when
        val resultBefore = messageDAO.getLastMessagesByConversations(listOf(conversationEntity1.id))
        messageDAO.updateTextMessageContent(
            editInstant = baseInstant + 2.seconds,
            conversationId = conversationEntity1.id,
            currentMessageId = lastMessage.id,
            newTextContent = lastMessageTextContent.copy(messageBody = "edited"),
            newMessageId = editedLastMessageId,
        )
        val resultAfter = messageDAO.getLastMessagesByConversations(listOf(conversationEntity1.id))
        // then
        assertEquals(lastMessage.id, resultBefore[conversationEntity1.id]?.id)
        assertEquals(editedLastMessageId, resultAfter[conversationEntity1.id]?.id)
    }

    @Test
    fun givenNewAssetMessageWithIncompleteDataIsInserted_whenGettingLastMessagesByConversations_thenReturnProperLastMessages() = runTest {
        // given
        insertInitialData()
        val baseInstant = Instant.parse("2022-01-01T00:00:00.000Z")
        val currentLastVisibleMessage = createMessage(id = "1", conversationId = conversationEntity1.id, date = baseInstant)
        val newerAssetMessageIncompleteData =
            createImageAssetMessage(id = "2", conversationId = conversationEntity1.id, date = baseInstant + 1.seconds, isComplete = false)
        messageDAO.insertOrIgnoreMessages(listOf(currentLastVisibleMessage))
        // when
        val resultBefore = messageDAO.getLastMessagesByConversations(listOf(conversationEntity1.id))
        messageDAO.insertOrIgnoreMessage(newerAssetMessageIncompleteData)
        val resultAfter = messageDAO.getLastMessagesByConversations(listOf(conversationEntity1.id))
        // then
        assertEquals(currentLastVisibleMessage.id, resultBefore[conversationEntity1.id]?.id)
        assertEquals(currentLastVisibleMessage.id, resultAfter[conversationEntity1.id]?.id)
    }

    @Test
    fun givenLastAssetMessageRemoteDataUpdated_whenGettingLastMessagesByConversations_thenReturnProperLastMessages() = runTest {
        // given
        insertInitialData()
        val baseInstant = Instant.parse("2022-01-01T00:00:00.000Z")
        val currentLastVisibleMessage = createMessage(id = "1", conversationId = conversationEntity1.id, date = baseInstant)
        val newerAssetMessageIncompleteData =
            createImageAssetMessage(id = "2", conversationId = conversationEntity1.id, date = baseInstant + 1.seconds, isComplete = false)
        val newerAssetMessageCompleteData =
            createImageAssetMessage(id = "2", conversationId = conversationEntity1.id, date = baseInstant + 1.seconds, isComplete = true)
        messageDAO.insertOrIgnoreMessages(listOf(currentLastVisibleMessage, newerAssetMessageIncompleteData))
        // when
        val resultBefore = messageDAO.getLastMessagesByConversations(listOf(conversationEntity1.id))
        messageDAO.insertOrIgnoreMessage(newerAssetMessageCompleteData)
        val resultAfter = messageDAO.getLastMessagesByConversations(listOf(conversationEntity1.id))
        // then
        assertEquals(currentLastVisibleMessage.id, resultBefore[conversationEntity1.id]?.id)
        assertEquals(newerAssetMessageCompleteData.id, resultAfter[conversationEntity1.id]?.id)
    }

    @Test
    fun givenMessagesAreInserted_whenGettingAlreadyEndedEphemeraMessages_thenOnlyRelevantMessagesAreReturned() = runTest {
        insertInitialData()
        val alreadyEndedEphemeralMessage = newRegularMessageEntity(
            "1",
            conversationId = conversationEntity1.id,
            senderUserId = userEntity1.id,
            status = MessageEntity.Status.SENT,
            senderName = userEntity1.name!!,
            selfDeletionEndDate = Instant.DISTANT_PAST,
            expireAfterMs = 1.seconds.inWholeSeconds
        )
        val pendingEphemeralMessage = newRegularMessageEntity(
            "2",
            conversationId = conversationEntity1.id,
            senderUserId = userEntity1.id,
            status = MessageEntity.Status.SENT,
            senderName = userEntity1.name,
            selfDeletionEndDate = Instant.DISTANT_FUTURE,
            expireAfterMs = 1.seconds.inWholeSeconds
        )
        val nonEphemeralMessage = newRegularMessageEntity(
            "3",
            conversationId = conversationEntity1.id,
            senderUserId = userEntity1.id,
            status = MessageEntity.Status.SENT,
            senderName = userEntity1.name,
        )
        val notYetStartedEphemeralMessage = newRegularMessageEntity(
            "4",
            conversationId = conversationEntity1.id,
            senderUserId = userEntity1.id,
            status = MessageEntity.Status.SENT,
            senderName = userEntity1.name,
            selfDeletionEndDate = null,
            expireAfterMs = 1.seconds.inWholeSeconds
        )
        val expectedMessages = listOf(pendingEphemeralMessage)
        val allMessages = expectedMessages + listOf(alreadyEndedEphemeralMessage, nonEphemeralMessage, notYetStartedEphemeralMessage)

        messageDAO.insertOrIgnoreMessages(allMessages)

        messageDAO.updateSelfDeletionEndDate(
            conversationId = conversationEntity1.id,
            messageId = "1",
            selfDeletionEndDate = Instant.DISTANT_PAST.plus(1.seconds)
        )

        val result = messageDAO.getAllAlreadyEndedEphemeralMessages()

        assertEquals(result.size, 1)
        assertEquals(result.first().id, alreadyEndedEphemeralMessage.id)
    }

    @Test
    fun givenMessagesAreInserted_whenGettingPendingEphemeraMessages_thenOnlyRelevantMessagesAreReturned() = runTest {
        insertInitialData()
        val alreadyEndedEphemeralMessage = newRegularMessageEntity(
            "1",
            conversationId = conversationEntity1.id,
            senderUserId = userEntity1.id,
            status = MessageEntity.Status.SENT,
            senderName = userEntity1.name!!,
            selfDeletionEndDate = Instant.DISTANT_PAST,
            expireAfterMs = 1.seconds.inWholeSeconds
        )
        val pendingEphemeralMessage = newRegularMessageEntity(
            "2",
            conversationId = conversationEntity1.id,
            senderUserId = userEntity1.id,
            status = MessageEntity.Status.SENT,
            senderName = userEntity1.name,
            selfDeletionEndDate = Instant.DISTANT_FUTURE,
            expireAfterMs = 1.seconds.inWholeSeconds
        )
        val nonEphemeralMessage = newRegularMessageEntity(
            "3",
            conversationId = conversationEntity1.id,
            senderUserId = userEntity1.id,
            status = MessageEntity.Status.SENT,
            senderName = userEntity1.name,
        )
        val expectedMessages = listOf(pendingEphemeralMessage)
        val allMessages = expectedMessages + listOf(alreadyEndedEphemeralMessage, nonEphemeralMessage)

        messageDAO.insertOrIgnoreMessages(allMessages)

        messageDAO.updateSelfDeletionEndDate(
            conversationId = conversationEntity1.id,
            messageId = "1",
            selfDeletionEndDate = Instant.DISTANT_PAST.plus(1.seconds)
        )

        val result = messageDAO.getAllPendingEphemeralMessages()

        assertEquals(result.size, 1)
        assertEquals(result.first().id, pendingEphemeralMessage.id)
    }

    @Test
    fun givenAssetTransferStatusInProgress_whenResettingAssetTransferStatus_thenTransferStatusesAreRemoved() = runTest {
        // given
        val source = conversationEntity1
        val destination = conversationEntity2
        userDAO.upsertUsers(listOf(userEntity1, userEntity2))
        conversationDAO.insertConversation(source)
        conversationDAO.insertConversation(destination)
        val messageId = "messageid"
        val message2Id = "messageid2"
        val messages = listOf(
            newRegularMessageEntity(
                id = messageId,
                date = Instant.parse("2000-01-01T13:00:00.000Z"),
                conversationId = conversationEntity1.id,
                senderUserId = userEntity1.id,
                expireAfterMs = 2000,
                content = MessageEntityContent.Asset(
                    1000,
                    assetName = "test name",
                    assetMimeType = "image/png",
                    assetOtrKey = byteArrayOf(1),
                    assetSha256Key = byteArrayOf(1),
                    assetId = "assetId",
                    assetToken = "",
                    assetDomain = "",
                    assetEncryptionAlgorithm = "",
                    assetWidth = 20,
                    assetHeight = 20,
                )
            ),
            newRegularMessageEntity(
                id = message2Id,
                date = Instant.parse("2000-01-01T13:00:00.000Z"),
                conversationId = conversationEntity1.id,
                senderUserId = userEntity1.id,
                expireAfterMs = 2000,
                content = MessageEntityContent.Asset(
                    1000,
                    assetName = "test name2",
                    assetMimeType = "image/png",
                    assetOtrKey = byteArrayOf(1),
                    assetSha256Key = byteArrayOf(1),
                    assetId = "assetId2",
                    assetToken = "",
                    assetDomain = "",
                    assetEncryptionAlgorithm = "",
                    assetWidth = 20,
                    assetHeight = 20,
                )
            )
        )

        messageDAO.insertOrIgnoreMessages(messages)

        messageDAO.updateAssetTransferStatus(AssetTransferStatusEntity.DOWNLOAD_IN_PROGRESS, messageId, conversationEntity1.id)
        messageDAO.updateAssetTransferStatus(AssetTransferStatusEntity.UPLOAD_IN_PROGRESS, message2Id, conversationEntity1.id)

        // when
        messageDAO.resetAssetTransferStatus()

        // then
        val assetStatuses = messageDAO.observeAssetStatuses(conversationEntity1.id).first()

        assertTrue(assetStatuses.isEmpty())
    }

    @Test
    fun givenEmptyAssetTransferStatus_whenUpdatingMessageAssetTransferStatus_thenSourceIsProperlyPropagated() = runTest {
        // given
        val source = conversationEntity1
        val destination = conversationEntity2
        userDAO.upsertUsers(listOf(userEntity1, userEntity2))
        conversationDAO.insertConversation(source)
        conversationDAO.insertConversation(destination)
        val messageId = "messageid"
        val message2Id = "messageid2"
        val messages = listOf(
            newRegularMessageEntity(
                id = messageId,
                date = Instant.parse("2000-01-01T13:00:00.000Z"),
                conversationId = conversationEntity1.id,
                senderUserId = userEntity1.id,
                expireAfterMs = 2000,
                content = MessageEntityContent.Asset(
                    1000,
                    assetName = "test name",
                    assetMimeType = "image/png",
                    assetOtrKey = byteArrayOf(1),
                    assetSha256Key = byteArrayOf(1),
                    assetId = "assetId",
                    assetToken = "",
                    assetDomain = "",
                    assetEncryptionAlgorithm = "",
                    assetWidth = 20,
                    assetHeight = 20,
                )
            ),
            newRegularMessageEntity(
                id = message2Id,
                date = Instant.parse("2000-01-01T13:00:00.000Z"),
                conversationId = conversationEntity1.id,
                senderUserId = userEntity1.id,
                expireAfterMs = 2000,
                content = MessageEntityContent.Asset(
                    1000,
                    assetName = "test name2",
                    assetMimeType = "image/png",
                    assetOtrKey = byteArrayOf(1),
                    assetSha256Key = byteArrayOf(1),
                    assetId = "assetId2",
                    assetToken = "",
                    assetDomain = "",
                    assetEncryptionAlgorithm = "",
                    assetWidth = 20,
                    assetHeight = 20,
                )
            )
        )

        messageDAO.insertOrIgnoreMessages(messages)

        // when
        messageDAO.updateAssetTransferStatus(AssetTransferStatusEntity.DOWNLOAD_IN_PROGRESS, messageId, conversationEntity1.id)
        messageDAO.updateAssetTransferStatus(AssetTransferStatusEntity.UPLOAD_IN_PROGRESS, message2Id, conversationEntity1.id)

        // then
        val assetStatuses = messageDAO.observeAssetStatuses(conversationEntity1.id).first()

        assertEquals(messages.size, assetStatuses.size)
    }

    @Test
    fun givenMessagesAndUsersAreInserted_whenGettingSenderNameByMessageId_thenOnlyRelevantNameReturned() = runTest {
        insertInitialData()

        val userInQuestion = userDetailsEntity1
        val otherUser = userDetailsEntity2

        val insertingMessages = listOf(
            newRegularMessageEntity(
                "1",
                conversationId = conversationEntity1.id,
                senderUserId = userInQuestion.id,
                status = MessageEntity.Status.PENDING,
                senderName = userInQuestion.name!!,
                sender = userInQuestion
            ),
            newRegularMessageEntity(
                "2",
                conversationId = conversationEntity1.id,
                senderUserId = otherUser.id,
                status = MessageEntity.Status.PENDING,
                senderName = otherUser.name!!,
                sender = otherUser
            )
        )
        messageDAO.insertOrIgnoreMessages(insertingMessages)

        val result = messageDAO.getSenderNameById("1", conversationEntity1.id)

        assertEquals(userDetailsEntity1.name, result)
    }

    @Test
    fun givenMessagesAreInserted_whenGettingSenderNameByMessageId_thenOnlyRelevantNameReturned() = runTest {
        insertInitialData()

        val insertingMessages = listOf(
            newRegularMessageEntity(
                "1",
                conversationId = conversationEntity1.id,
                senderUserId = userDetailsEntity1.id,
                status = MessageEntity.Status.PENDING,
                senderName = userDetailsEntity1.name!!,
                sender = userDetailsEntity1
            ),
            newRegularMessageEntity(
                "2",
                conversationId = conversationEntity1.id,
                senderUserId = userDetailsEntity2.id,
                status = MessageEntity.Status.PENDING,
                senderName = userDetailsEntity2.name!!,
                sender = userDetailsEntity2
            )
        )
        messageDAO.insertOrIgnoreMessages(insertingMessages)

        val result = messageDAO.getSenderNameById("1", conversationEntity1.id)

        assertEquals(userDetailsEntity1.name, result)
    }

    @Test
    fun givenMessageHasMissingSender_whenInsertingBatch_thenFailureRollsBackBatch() = runTest {
        insertInitialData()

        val insertingMessages = listOf(
            newRegularMessageEntity(
                "1",
                conversationId = conversationEntity1.id,
                senderUserId = userDetailsEntity1.id.copy(value = "absolutely_another_value"),
                status = MessageEntity.Status.PENDING,
                senderName = "s",
                sender = userDetailsEntity1.copy(name = "s", id = userDetailsEntity1.id.copy(value = "absolutely_another_value"))
            ),
            newRegularMessageEntity(
                "2",
                conversationId = conversationEntity1.id,
                senderUserId = userDetailsEntity2.id,
                status = MessageEntity.Status.PENDING,
                senderName = userDetailsEntity2.name!!,
                sender = userDetailsEntity2
            )
        )
        assertFails { messageDAO.insertOrIgnoreMessages(insertingMessages.reversed()) }
        assertNull(messageDAO.getMessageById("1", conversationEntity1.id))
        assertNull(messageDAO.getMessageById("2", conversationEntity1.id))
    }

    @Test
    fun givenAudioMessagesAreInserted_whenGettingNextAudioMessageAfterTheLastOne_thenNullIdReturned() = runTest {
        insertInitialData()
        messageDAO.insertOrIgnoreMessages(listOfMessageWithAudioAssets())

        val result = messageDAO.getNextAudioMessageInConversation("4", conversationEntity1.id)

        assertEquals(null, result)
    }

    @Test
    fun givenAudioMessagesAreInserted_whenGettingNextAudioMessageAfterTheFirstOne_thenCorrespondingIdReturned() = runTest {
        insertInitialData()
        messageDAO.insertOrIgnoreMessages(listOfMessageWithAudioAssets())

        val result = messageDAO.getNextAudioMessageInConversation("1", conversationEntity1.id)

        assertEquals("3", result)
    }

    @Test
    fun givenAllTypesOfMessages_whenMovingToAnotherConversation_thenItSucceeds() = runTest {
        // Given
        insertInitialData()
        val messages = allMessageEntities(conversationId = conversationEntity1.id, senderUserId = userEntity1.id)
        val firstEmoji = "🫡"
        messageDAO.insertOrIgnoreMessages(messages)
        reactionDao.insertReaction(
            messages.first().id,
            messages.first().conversationId,
            userEntity1.id,
            Instant.DISTANT_PAST,
            firstEmoji
        )

        // When
        val exception = kotlin.runCatching {
            messageDAO.moveMessages(conversationEntity1.id, conversationEntity2.id)
        }.exceptionOrNull()

        // Then
        assertNull(exception, "Expected no exception but got: ${exception?.message}")
        val result = messageDAO.getMessagesByConversationAndVisibility(conversationEntity2.id, 100, 0).first()
        assertEquals(messages.size, result.size)
    }

    @Test
    fun givenMessageExists_whenObservingById_thenEmitMessage() = runTest {
        insertInitialData()
        val message = newRegularMessageEntity(
            conversationId = conversationEntity1.id,
            senderUserId = userDetailsEntity1.id,
            sender = userDetailsEntity1
        )
        messageDAO.insertOrIgnoreMessage(message)

        messageDAO.observeMessageById(message.id, message.conversationId).test {
            awaitItem().let {
                assertNotNull(it)
                assertEquals(message.id, it.id)
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenMessageDoesNotExist_whenObservingById_thenEmitNull() = runTest {
        insertInitialData()

        messageDAO.observeMessageById("non_existing_message_id", conversationEntity1.id).test {
            assertNull(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenMessageChanged_whenObservingById_thenEmitUpdatedMessage() = runTest {
        insertInitialData()
        val message = newRegularMessageEntity(
            conversationId = conversationEntity1.id,
            senderUserId = userDetailsEntity1.id,
            sender = userDetailsEntity1,
            status = MessageEntity.Status.SENT,
        )
        messageDAO.insertOrIgnoreMessage(message)

        messageDAO.observeMessageById(message.id, message.conversationId).test {
            awaitItem().let {
                assertNotNull(it)
                assertEquals(MessageEntity.Status.SENT, it.status)
            }

            // update the message
            messageDAO.updateMessageStatus(MessageEntity.Status.READ, message.id, message.conversationId)

            awaitItem().let {
                assertNotNull(it)
                assertEquals(MessageEntity.Status.READ, it.status)
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenMessageRemoved_whenObservingById_thenEmitNull() = runTest {
        insertInitialData()
        val message = newRegularMessageEntity(
            conversationId = conversationEntity1.id,
            senderUserId = userDetailsEntity1.id,
            sender = userDetailsEntity1
        )
        messageDAO.insertOrIgnoreMessage(message)

        messageDAO.observeMessageById(message.id, message.conversationId).test {
            val firstObservedMessage = awaitItem()
            assertNotNull(firstObservedMessage)
            assertEquals(message.content, firstObservedMessage.content)

            // remove the message
            messageDAO.deleteMessage(message.id, message.conversationId)

            assertNull(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenCompositeMessageIsEdited_whenPerformingEditionIndDb_thenExecuteCleanupAndInsertNewContent() = runTest {
        // given
        insertInitialData()
        val initialButtons = listOf(ButtonEntity(text = "button1", id = "Button 1", isSelected = false))
        val modifiedButtons = listOf(
            ButtonEntity(text = "button a", id = "Button 1", isSelected = false),
            ButtonEntity(text = "button b", id = "Button 2", isSelected = false)
        )
        val baseInstant = Instant.parse("2022-01-01T00:00:00.000Z")
        val lastMessageTextContent = MessageEntityContent.Text("message")
        val lastMessageCompositeContent = MessageEntityContent.Composite(lastMessageTextContent, initialButtons)
        val lastMessage = createMessage(id = "2", conversationId = conversationEntity1.id, date = baseInstant + 1.seconds)
            .copy(content = lastMessageCompositeContent)
        val editedLastMessageId = lastMessage.id + "_edit"
        messageDAO.insertOrIgnoreMessages(listOf(lastMessage))

        // when
        val resultBefore = messageDAO.getLastMessagesByConversations(listOf(conversationEntity1.id))
        messageDAO.updateCompositeMessageContent(
            editInstant = baseInstant + 2.seconds,
            conversationId = conversationEntity1.id,
            currentMessageId = lastMessage.id,
            newCompositeContent = lastMessageCompositeContent.copy(
                text = lastMessageTextContent.copy(messageBody = "edited"),
                buttonList = modifiedButtons,
            ),
            newMessageId = editedLastMessageId,
        )

        val resultAfter = messageDAO.getLastMessagesByConversations(listOf(conversationEntity1.id))
        // then
        assertEquals(lastMessage.id, resultBefore[conversationEntity1.id]?.id)
        assertEquals(editedLastMessageId, resultAfter[conversationEntity1.id]?.id)
        assertEquals(
            modifiedButtons.size,
            (resultAfter[conversationEntity1.id]?.content as? MessageEntityContent.Composite)?.buttonList?.size
        )
    }

    private suspend fun insertInitialData() {
        userDAO.upsertUsers(listOf(userEntity1, userEntity2))
        conversationDAO.insertConversation(
            conversationEntity1.copy(
                lastReadDate = Instant.parse("2022-03-30T15:40:00.000Z")
            )
        )
        conversationDAO.insertConversation(conversationEntity2)
        conversationDAO.insertConversation(conversationEntity3)
    }

    private fun createMessage(id: String, conversationId: QualifiedIDEntity, date: Instant) = newRegularMessageEntity(
        id = id,
        conversationId = conversationId,
        date = date,
        senderUserId = userEntity1.id,
        senderName = userEntity1.name!!,
        sender = userDetailsEntity1,
    )

    private fun createImageAssetMessage(id: String, conversationId: QualifiedIDEntity, date: Instant, isComplete: Boolean) =
        newRegularMessageEntity(
            id = id,
            conversationId = conversationId,
            date = date,
            senderUserId = userEntity1.id,
            senderName = userEntity1.name!!,
            sender = userDetailsEntity1,
            content = MessageEntityContent.Asset(
                assetSizeInBytes = if (isComplete) 100000L else 0L,
                assetName = "test name",
                assetMimeType = "JPG",
                assetId = if (isComplete) "assetId" else "",
                assetOtrKey = if (isComplete) byteArrayOf(1) else byteArrayOf(),
                assetSha256Key = if (isComplete) byteArrayOf(1) else byteArrayOf(),
                assetToken = "",
                assetDomain = "domain",
                assetEncryptionAlgorithm = "",
                assetWidth = if (isComplete) 100 else null,
                assetHeight = if (isComplete) 100 else null,
                assetDurationMs = null,
                assetNormalizedLoudness = null,
            ),
            visibility = if (isComplete) MessageEntity.Visibility.VISIBLE else MessageEntity.Visibility.HIDDEN
        )

    private fun listOfMessageWithAudioAssets(): List<MessageEntity> {
        val messageTemplate = newRegularMessageEntity(
            conversationId = conversationEntity1.id,
            senderUserId = userDetailsEntity1.id,
            status = MessageEntity.Status.DELIVERED,
            sender = userDetailsEntity1,
            content = MessageEntityContent.Asset(
                assetSizeInBytes = 1000,
                assetMimeType = "audio/mp4",
                assetOtrKey = byteArrayOf(1),
                assetSha256Key = byteArrayOf(1),
                assetId = "assetId",
                assetEncryptionAlgorithm = "",
                assetDurationMs = 10
            )
        )

        return listOf(
            messageTemplate.copy(id = "1", date = messageTemplate.date.plus(10.seconds)),
            messageTemplate.copy(
                id = "2",
                date = messageTemplate.date.plus(20.seconds),
                content = MessageEntityContent.Text("Test Text")
            ),
            messageTemplate.copy(id = "3", date = messageTemplate.date.plus(30.seconds)),
            messageTemplate.copy(id = "4", date = messageTemplate.date.plus(40.seconds)),
            newRegularMessageEntity(
                id = "5",
                conversationId = conversationEntity1.id,
                senderUserId = userDetailsEntity1.id,
                status = MessageEntity.Status.DELIVERED,
                sender = userDetailsEntity1,
                date = messageTemplate.date.plus(50.seconds)
            ),
            messageTemplate.copy(
                id = "6",
                date = messageTemplate.date.plus(60.seconds),
                content = MessageEntityContent.Asset(
                    assetSizeInBytes = 1000,
                    assetMimeType = "video/mp4",
                    assetOtrKey = byteArrayOf(1),
                    assetSha256Key = byteArrayOf(1),
                    assetId = "assetId",
                    assetEncryptionAlgorithm = "",
                    assetDurationMs = 10
                )
            )
        )
    }
}
