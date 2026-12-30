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

import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import app.cash.sqldelight.SuspendingTransacterImpl
import app.cash.sqldelight.async.coroutines.awaitCreate
import app.cash.sqldelight.async.coroutines.awaitMigrate
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.wire.kalium.persistence.UserDatabase
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.asset.AssetTransferStatusEntity
import com.wire.kalium.persistence.dao.conversation.ConversationExtensions
import com.wire.kalium.persistence.dao.conversation.ConversationFilterEntity
import com.wire.kalium.persistence.dao.message.AssetPreviewEntity
import com.wire.kalium.persistence.dao.message.ButtonEntity
import com.wire.kalium.persistence.dao.message.KaliumPager
import com.wire.kalium.persistence.dao.message.MessageEntity
import com.wire.kalium.persistence.dao.message.MessageEntityContent
import com.wire.kalium.persistence.dao.message.MessageTimelineLoadResultEntity
import com.wire.kalium.persistence.dao.message.MessageTimelineRequestEntity
import com.wire.kalium.persistence.dao.message.PollVoteEntity
import com.wire.kalium.persistence.dao.message.RecipientFailureTypeEntity
import com.wire.kalium.persistence.dao.message.draft.MessageDraftEntity
import com.wire.kalium.persistence.dao.reaction.MessageReactionUserEntity
import com.wire.kalium.persistence.dao.reaction.MessageReactionsEntity
import com.wire.kalium.persistence.dao.receipt.ReceiptTypeEntity
import com.wire.kalium.persistence.db.DbInvalidationController
import com.wire.kalium.persistence.db.PlatformDatabaseData
import com.wire.kalium.persistence.db.StorageData
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import com.wire.kalium.persistence.golden.GoldenAccount.SHARED_ID
import com.wire.kalium.persistence.golden.GoldenAccount.alice
import com.wire.kalium.persistence.golden.GoldenAccount.archived
import com.wire.kalium.persistence.golden.GoldenAccount.at
import com.wire.kalium.persistence.golden.GoldenAccount.bob
import com.wire.kalium.persistence.golden.GoldenAccount.channel
import com.wire.kalium.persistence.golden.GoldenAccount.conversations
import com.wire.kalium.persistence.golden.GoldenAccount.deleted
import com.wire.kalium.persistence.golden.GoldenAccount.empty
import com.wire.kalium.persistence.golden.GoldenAccount.federatedAlice
import com.wire.kalium.persistence.golden.GoldenAccount.federatedGroup
import com.wire.kalium.persistence.golden.GoldenAccount.group
import com.wire.kalium.persistence.golden.GoldenAccount.oneOnOne
import com.wire.kalium.persistence.golden.GoldenAccount.reader
import com.wire.kalium.persistence.golden.GoldenAccount.sameDates
import com.wire.kalium.persistence.golden.GoldenAccount.self
import com.wire.kalium.persistence.golden.GoldenAccount.unknown
import com.wire.kalium.persistence.golden.GoldenPrinter.AnyOrder
import com.wire.kalium.persistence.utils.stubs.newRegularMessageEntity
import com.wire.kalium.persistence.utils.stubs.newSystemMessageEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Reads [GoldenAccount] through the message queries and compares the results with the checked-in text files, once
 * for a new database and once for a version 174 database that is migrated to the current version.
 *
 * Changing how messages are stored must not change these files. When a query is meant to return something else,
 * copy the new text from `data/persistence/build/golden` and review the difference.
 */
class MessageQueriesGoldenTest {

    @Test
    fun givenNewDatabase_whenReadingMessages_thenResultsAreUnchanged() = runTest {
        withDatabase(migrated = false) { check(it, "new") }
    }

    @Test
    fun givenMigratedDatabase_whenReadingMessages_thenResultsAreUnchanged() = runTest {
        withDatabase(migrated = true) { check(it, "migrated") }
    }

    private suspend fun check(db: UserDatabaseBuilder, variant: String) {
        val afterSeed = read(db)
        val afterWrites = GoldenPrinter().apply { write(db) }.text() + "\n" + read(db)
        val results = listOf("messages.txt" to afterSeed, "messages-after-writes.txt" to afterWrites)
        val different = results.filter { (name, actual) ->
            File("build/golden/$variant").apply { mkdirs() }.resolve(name).writeText(actual)
            File("$GOLDEN_FILES/$name").takeIf { it.exists() }?.readText() != actual
        }
        different.forEach { (name, actual) ->
            assertEquals(File("$GOLDEN_FILES/$name").takeIf { it.exists() }?.readText(), actual, "$name differs")
        }
    }

    private suspend fun TestScope.withDatabase(migrated: Boolean, block: suspend (UserDatabaseBuilder) -> Unit) {
        val file = Files.createTempFile("golden", ".db").toFile()
        if (migrated) {
            GZIPInputStream(File("$GOLDEN_FILES/174.db.gz").inputStream()).use { input -> file.outputStream().use(input::copyTo) }
        }
        // The app also migrates with foreign keys on, so dropping a table deletes the rows that depend on it.
        val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}?foreign_keys=on")
        try {
            if (migrated) {
                object : SuspendingTransacterImpl(driver) {}.transaction {
                    UserDatabase.Schema.awaitMigrate(driver, 174, UserDatabase.Schema.version)
                }
            } else {
                UserDatabase.Schema.awaitCreate(driver)
            }
            val db = UserDatabaseBuilder(
                self, driver, StandardTestDispatcher(testScheduler), PlatformDatabaseData(StorageData.FileBacked(file)), false,
                DbInvalidationController(false) { driver.notifyListeners(it) },
            )
            if (!migrated) GoldenAccount.seed(db)
            driver.assertForeignKeysAreValid()
            block(db)
            driver.assertForeignKeysAreValid()
        } finally {
            driver.close()
            file.delete()
        }
    }

    private fun JdbcSqliteDriver.assertForeignKeysAreValid() {
        val valid = executeQuery(null, "PRAGMA foreign_key_check", { QueryResult.Value(!it.next().value) }, 0).value
        assertTrue(valid, "A row refers to something that isn't stored")
    }

    /** Runs [block] and records whether an open message list of [conversation] is told to load again. */
    private suspend fun GoldenPrinter.updates(
        db: UserDatabaseBuilder,
        name: String,
        conversation: QualifiedIDEntity = group,
        block: suspend () -> Unit
    ) = db.messageTimelineDAO.open(conversation).use { session ->
        session.load(MessageTimelineRequestEntity.Latest, PAGE)
        block()
        value("$name updates the open message list", session.invalidated.value)
    }

    /** Every write that refers to a stored message, conversation or user. */
    @Suppress("LongMethod")
    private suspend fun GoldenPrinter.write(db: UserDatabaseBuilder) {
        section("Writes that refer to something that isn't stored")
        val missing = QualifiedIDEntity("missing", "wire.com")
        val message = newRegularMessageEntity("new", conversationId = group, senderUserId = alice, date = at(210))
        suspend fun fails(name: String, block: suspend () -> Unit) = value("$name fails", runCatching { block() }.isFailure)
        fails("message in a missing conversation") { db.messageDAO.insertOrIgnoreMessage(message.copy(conversationId = missing)) }
        fails("message from a missing user") { db.messageDAO.insertOrIgnoreMessage(message.copy(senderUserId = missing)) }
        fails("reaction to a missing message") { db.reactionDAO.insertReaction("missing", group, alice, at(210), "👍") }
        fails("reactions to a missing message") { db.reactionDAO.updateReactions("missing", group, alice, at(210), setOf("👍")) }
        fails("reaction from a missing user") { db.reactionDAO.insertReaction("text", group, missing, at(210), "👍") }
        fails("receipt from a missing user") {
            db.receiptDAO.insertReceipts(missing, group, at(210), ReceiptTypeEntity.READ, listOf("text"))
        }
        fails("delivery failure of a missing user") {
            db.messageDAO.insertFailedRecipientDelivery("text", group, listOf(missing), RecipientFailureTypeEntity.NO_CLIENTS_TO_DELIVER)
        }
        fails("draft in a missing conversation") {
            db.messageDraftDAO.upsertMessageDraft(MessageDraftEntity(missing, "draft", null, null, emptyList()))
        }

        fails("deleting a user who sent messages") { db.userDAO.deleteUserByQualifiedID(deleted) }

        with(db.messageDAO) {
            updates(db, "new message") { insertOrIgnoreMessage(message) }
            insertOrIgnoreMessage(message.copy(content = MessageEntityContent.Text("same id again"), date = at(211)))
            insertOrIgnoreMessage(message.copy(id = "late", content = MessageEntityContent.Text("the quoted message"), date = at(2)))
            insertOrIgnoreMessages(
                listOf(message.copy(date = at(212)), message.copy(id = "restored", date = at(213))),
                withUnreadEvents = false, checkAssetUpdate = false
            )
            val rename = MessageEntityContent.ConversationRenamed("renamed here")
            insertOrIgnoreMessage(GoldenAccount.systemMessage("remote-id", 37, rename, self, group))
            val withoutKeys = getMessageById("asset-without-keys", group) as MessageEntity.Regular
            val asset = withoutKeys.content as MessageEntityContent.Asset
            val preview = AssetPreviewEntity("image/png", 5, 1, 2, "p", null, null, byteArrayOf(5), byteArrayOf(6), null)
            val completed = asset.copy(assetId = "completed", assetOtrKey = byteArrayOf(1), assetSha256Key = byteArrayOf(2))
            insertReceivedMessage(withoutKeys.copy(content = completed, visibility = MessageEntity.Visibility.VISIBLE), true)
            insertReceivedMessage(withoutKeys.copy(content = completed.copy(assetPreview = preview)), true)
            persistSystemMessageToAllConversations(
                newSystemMessageEntity("everywhere", MessageEntityContent.HistoryLost, senderUserId = self, date = at(212))
            )
            updateLinkPreviewImageLocalPath(group, "text-with-details", 14, "path")
            updateMessageStatusIfNotAcknowledged(MessageEntity.Status.FAILED, "own-text", group)
            updatePendingTextPolicy(group, "own-pending", 9_000, true)
            updates(db, "edited message") {
                updateTextMessageContent(at(200), group, "text", MessageEntityContent.Text("edited"), "text-edited")
            }
            value("notification id of the edited message", resolveNotificationMessage("text", group))
            updateTextMessageContent(at(200), archived, "archived-text", MessageEntityContent.Text("edited"), "archived-edited")
            updateTextMessageContent(channel, SHARED_ID, MessageEntityContent.Text("edited, same id"))
            updateCompositeMessageContent(
                group, "composite", at(201),
                MessageEntityContent.Composite(MessageEntityContent.Text("again"), listOf(ButtonEntity("Maybe", "maybe", false))),
                "composite-edited"
            )
            updates(db, "deleted for everyone") { markMessageAsDeleted("text-with-details", group) }
            db.assetDAO.deleteMessageFiles(group, "image") { value("deleted file", it) }
            updates(db, "deleted for me") { deleteMessage("image", group) }
            moveMessages(oneOnOne, empty)
            updates(db, "status") { updateMessageStatus(MessageEntity.Status.READ, "own-text", group) }
            value("claimed for retry", claimFailedMessageForRetry("own-failed", group))
            value("claimed again", claimFailedMessageForRetry("own-failed", group))
            updateMessagesStatusIfNotRead(MessageEntity.Status.DELIVERED, group, listOf("own-text", "own-failed"))
            promoteMessageToSentUpdatingServerTime(group, "own-pending", at(202), 5_000)
            markProteusMessagesAsDecryptionResolved(alice, "client-alice")
            updateSelfDeletionEndDate(empty, "not-started", at(203))
            deleteClearedMessage(group, "location")
            resetAssetTransferStatus()
            updates(db, "asset status") { updateAssetTransferStatus(AssetTransferStatusEntity.UPLOADED, "audio-1", group) }
            updateAudioMessageNormalizedLoudness(group, "audio-2", byteArrayOf(3))
            updateLegalHoldMessageMembers(channel, "system-10", listOf(bob))
        }
        db.reactionDAO.insertOrIgnoreReactions(
            listOf(MessageReactionsEntity("own-text", group, listOf(bob, alice).map { MessageReactionUserEntity("👀", it) })),
            at(204)
        )
        updates(db, "reaction") { db.reactionDAO.updateReactions("text-edited", group, alice, at(204), setOf("🚀")) }
        updates(db, "removed reaction") { db.reactionDAO.deleteReaction("own-text", group, bob, "👀") }
        updates(db, "receipt") {
            db.receiptDAO.insertReceipts(alice, group, at(205), ReceiptTypeEntity.READ, listOf("own-text", "missing", "own-failed"))
        }
        updates(db, "selected button") { db.compositeMessageDAO.markAsSelected("composite-edited", group, "maybe") }
        updates(db, "vote") { db.pollMessageDAO.recordVote(group, "poll", PollVoteEntity(alice, listOf("b"), at(206))) }
        val unknownVote = PollVoteEntity(unknown, listOf("a", "b"), at(60))
        db.pollMessageDAO.revertVote(group, "poll", unknownVote, null)
        db.pollMessageDAO.revertVote(group, "poll", PollVoteEntity(self, listOf("a"), at(59)), PollVoteEntity(self, listOf("b"), at(58)))
        with(db.messageAttachments) {
            setLocalPath("cell-1", "local")
            setPreviewUrl("cell-1", "url")
            setTransferStatus("cell-1", "SAVED_INTERNALLY")
            setAssetPath("cell-2", "moved")
            updateAttachment("cell-3", "url", 1, "new hash", "remote", true)
        }
        value("group has unread events", db.conversationDAO.updateReadDateAndGetHasUnreadEvents(group, at(26)))
        value(
            "others have unread events",
            db.conversationDAO.updateReadDatesAndGetHasUnreadEvents(mapOf(channel to at(41), empty to at(500)))
        )
        updates(db, "cleared conversation", sameDates) { db.conversationDAO.clearContent(sameDates) }
        db.conversationDAO.deleteConversationByQualifiedID(federatedGroup)
        db.messageDraftDAO.removeMessageDraft(channel)
        db.userDAO.deleteUserByQualifiedID(reader)
    }

    private suspend fun read(db: UserDatabaseBuilder): String = GoldenPrinter().apply {
        readSingleMessages(db)
        readConversationMessages(db)
        readTimelines(db)
        readAcrossConversations(db)
        readDetails(db)
        readConversations(db)
    }.text()

    private suspend fun GoldenPrinter.readSingleMessages(db: UserDatabaseBuilder) {
        section("Messages by id")
        val dao = db.messageDAO
        allMessages(db).forEach { (id, conversation) ->
            define("$id in $conversation", dao.getMessageById(id, conversation))
        }
        section("Message lookups")
        allMessages(db).forEach { (id, conversation) ->
            value(
                "$id in $conversation",
                listOf(
                    dao.observeMessageVisibility(id, conversation).first(), dao.needsToBeNotified(id, conversation),
                    dao.getSenderNameById(id, conversation), db.messageMetaDataDAO.originalSenderId(conversation, id),
                    dao.resolveNotificationMessage(id, conversation), dao.getNextAudioMessageInConversation(id, conversation),
                )
            )
        }
        list("conversations with $SHARED_ID", dao.getConversationIdsWithMessage(SHARED_ID), ordered = false)
        value("missing", dao.getMessageById("missing", group))
        value("message of another conversation", dao.getMessageById("text", channel))
    }

    /** Reads all ids from the paged list, so that it also covers messages created or renamed by [write]. */
    private suspend fun allMessages(db: UserDatabaseBuilder) = conversations.flatMap { conversation ->
        db.messageDAO.getMessagesByConversationAndVisibility(conversation, 200, 0).first()
            .map { it.id to conversation }.sortedBy { it.first }
    }

    private suspend fun GoldenPrinter.readConversationMessages(db: UserDatabaseBuilder) {
        val dao = db.messageDAO
        val visible = listOf(MessageEntity.Visibility.VISIBLE)
        val images = setOf("image/png", "image/jpeg")
        // Messages with the same date have no fixed order here, only in the timeline.
        conversations.forEach { conversation ->
            section("Conversation $conversation")
            val ordered = conversation != sameDates
            list("all", dao.getMessagesByConversationAndVisibility(conversation, 200, 0).first(), ordered)
            if (ordered) list("visible page", dao.getMessagesByConversationAndVisibility(conversation, 5, 3, visible).first())
            list(
                "after date", dao.observeMessagesByConversationAndVisibilityAfterDate(conversation, at(15).toString()).first(), ordered
            )
            list("ids through", dao.getMessageIdsThrough(conversation, at(25), 100), ordered)
            list("search", dao.searchMessagesByText(conversation, "hello", 10, 0))
            list("search escaped", dao.searchMessagesByText(conversation, "100%_", 10, 0))
            val someId = dao.getMessagesByConversationAndVisibility(conversation, 200, 0).first()
                .map { it.id }.filterNot(::isShared).getOrNull(2)
            // Finds the date by message id only, so it isn't asked for an id that several conversations have.
            if (ordered && someId != null) {
                value("search position of $someId", dao.getSearchedConversationMessagePosition(conversation, someId))
            }
            value(
                "expect read confirmation",
                dao.getMessageIdsThatExpectReadConfirmationWithinDates(conversation, at(0), at(300)).mapValues { AnyOrder(it.value) }
            )
            list("images", dao.getImageMessageAssets(conversation, images, 10, 0))
            list("asset ids", dao.getAllMessageAssetIdsForConversationId(conversation), ordered = false)
            val statuses = dao.observeAssetStatuses(conversation).first().sortedBy { it.id }
            list("asset statuses", statuses)
            statuses.forEach { value("asset status of ${it.id}", dao.getMessageAssetTransferStatus(it.id, conversation)) }
            value("unread events", dao.getConversationUnreadEventsCount(conversation))
            value("draft", db.messageDraftDAO.getMessageDraft(conversation))

            val pagers = dao.platformExtensions
            val config = PagingConfig(PAGE)
            if (ordered) list("pager", pagers.getPagerForConversation(conversation, MessageEntity.Visibility.entries, config, 0).load())
            list("search pager", pagers.getPagerForMessagesSearch("e", conversation, config, 0).load(), ordered)
            list("files pager", pagers.getPagerForMessageAssetsWithoutImage(conversation, images, config, 0).load())
            list("media pager", pagers.getPagerForMediaMessages(conversation, config, 0).load())
            list("images pager", pagers.getPagerForMessageAssetImage(conversation, images, config, 0).load())
        }
    }

    private suspend fun GoldenPrinter.readTimelines(db: UserDatabaseBuilder) = conversations.forEach { conversation ->
        section("Timeline $conversation")
        for (includeDeleted in listOf(true, false)) {
            db.messageTimelineDAO.open(conversation, includeDeleted).use { session ->
                suspend fun page(request: MessageTimelineRequestEntity, limit: Int = 6) = session.load(request, limit)
                var result = page(MessageTimelineRequestEntity.Latest)
                var number = 0
                while (true) {
                    val page = assertIs<MessageTimelineLoadResultEntity.Success>(result).page
                    if (includeDeleted) {
                        list("page ${number++}", page.rows)
                        listOf(
                            "mentions" to page.mentions, "previews" to page.previews,
                            "buttons" to page.buttons, "polls" to page.polls,
                            "reactions" to page.reactions.mapValues { AnyOrder(it.value) },
                            "read counts" to page.readCounts, "failures" to page.failures.mapValues { AnyOrder(it.value) },
                            "attachments" to page.attachments, "system" to page.systemContents, "users" to page.users,
                        ).filter { it.second.isNotEmpty() }.forEach { (name, details) -> value("  $name", details) }
                    } else {
                        list("page ${number++} without deleted", page.rows.map { it.id })
                    }
                    result = page(MessageTimelineRequestEntity.Older(page.olderCursor ?: break))
                }
                for (id in listOf(SHARED_ID, "same-date-c", "missing")) {
                    value("around $id", page(MessageTimelineRequestEntity.AroundMessage(id), 5).ids())
                }
                value("at read boundary", page(MessageTimelineRequestEntity.AtReadBoundary(at(20)), 5).ids())
            }
        }
    }

    private fun MessageTimelineLoadResultEntity.ids() = when (this) {
        is MessageTimelineLoadResultEntity.Success -> page.anchorMessageId to page.rows.map { it.id }
        else -> toString()
    }

    private suspend fun GoldenPrinter.readAcrossConversations(db: UserDatabaseBuilder) {
        section("Across conversations")
        val dao = db.messageDAO
        val types = MessageEntity.ContentType.entries
        val lastMessages = dao.getLastMessagesByConversations(conversations).mapValues { it.value.id }
        value("last messages by conversation", lastMessages)
        // Also returns older messages that share their id with the last message of another conversation.
        list("last messages", dao.observeLastMessages().first().filter { lastMessages[it.conversationId] == it.id }, ordered = false)
        list(
            "notifications",
            dao.getNotificationMessage().filter { it.conversationId != sameDates }
        )
        list("pending", dao.getAllPendingMessagesFromUser(self), ordered = false)
        list("pending ephemeral", dao.getAllPendingEphemeralMessages(), ordered = false)
        list("ended ephemeral", dao.getAllAlreadyEndedEphemeralMessages(), ordered = false)
        list("search", dao.searchMessagesByTextGlobally("e", 50, 0).filter { it.conversationId != sameDates })
        value("backup count", dao.countMessagesForBackup(types))
        list("backup", dao.getPagedMessagesFlow(types, 200).toList().flatten(), ordered = false)
        // Skips messages that share their id with the last one of the previous page.
        list("backup in small pages", dao.getPagedMessagesFlow(types, PAGE).toList().flatten().map { it.id }.filterNot(::isShared))
        value("backup reaction count", db.reactionDAO.countMessageReactionsBackup())
        list("backup reactions", db.reactionDAO.getPagedReactionsFlow(2).toList().flatten(), ordered = false)
        list("unread by conversation", dao.observeConversationsUnreadEvents().first(), ordered = false)
        value("unread events", dao.observeUnreadEvents().first().mapValues { events -> events.value.map { it.type }.sorted() })
        value("unread messages", dao.observeUnreadMessageCounter().first())
        list("asset statuses", dao.observeAssetStatuses().first(), ordered = false)
        list(
            "notifications to remove",
            dao.observeNotificationRemovalCandidates(listOf("text", "text-with-details", SHARED_ID, "missing")).first(), ordered = false
        )
        list("drafts", db.messageDraftDAO.observeMessageDrafts().first(), ordered = false)
        list("attachments", db.messageAttachments.observeAttachments().first(), ordered = false)
    }

    private suspend fun GoldenPrinter.readDetails(db: UserDatabaseBuilder) {
        section("Message details")
        allMessages(db).forEach { (id, conversation) ->
            val name = "$id in $conversation"
            val reactions = db.reactionDAO.observeMessageReactions(conversation, id).first()
            if (reactions.isNotEmpty()) {
                list("reactions to $name", reactions, ordered = false)
                value("emoji order of $name", reactions.map { it.emoji })
                value("own reactions to $name", db.reactionDAO.getReaction(id, conversation, self))
            }
            ReceiptTypeEntity.entries.forEach { type ->
                val receipts = db.receiptDAO.observeDetailedReceiptsForMessage(conversation, id, type).first()
                if (receipts.isNotEmpty()) list("$type receipts of $name", receipts)
            }
            db.messageAttachments.getAttachments(id, conversation).takeIf { it.isNotEmpty() }?.let { list("attachments of $name", it) }
        }
        listOf(self, alice, unknown).forEach { value("vote of $it", db.pollMessageDAO.getVote(group, "poll", it)) }
    }

    private suspend fun GoldenPrinter.readConversations(db: UserDatabaseBuilder) {
        section("Conversation list")
        val dao = db.conversationDAO
        for (fromArchive in listOf(false, true)) {
            val query = ConversationExtensions.QueryConfig(fromArchive = fromArchive, newActivitiesOnTop = !fromArchive)
            list(
                "details with events, archive=$fromArchive",
                dao.platformExtensions.getPagerForConversationDetailsWithEventsSearch(query, PagingConfig(PAGE)).load()
            )
            list(
                "details, archive=$fromArchive",
                dao.getAllConversationDetails(fromArchive, ConversationFilterEntity.ALL).first()
            )
        }
        conversations.forEach { value("details of $it", dao.observeConversationDetailsById(it).first()) }
        value("details of the 1:1 with alice", dao.observeOneOnOneConversationDetailsWithOtherUser(alice).first())
        value("unread conversations", dao.observeUnreadConversationBadgeCount().first())
        value("unread archived conversations", dao.observeUnreadArchivedConversationsCount().first())
        conversations.forEach { value("who removed self from $it", dao.whoDeletedMeInConversation(it, self.toString())) }
    }

    private fun isShared(id: String) = id in setOf(SHARED_ID, "shared-system", "everywhere")

    private suspend fun <T : Any> KaliumPager<T>.load(): List<T> {
        val rows = mutableListOf<T>()
        var params: PagingSource.LoadParams<Int> = PagingSource.LoadParams.Refresh(null, PAGE, false)
        while (true) {
            when (val result = pagingSource.load(params)) {
                is PagingSource.LoadResult.Page -> {
                    rows += result.data
                    params = PagingSource.LoadParams.Append(result.nextKey ?: return rows, PAGE, false)
                }
                is PagingSource.LoadResult.Error -> throw result.throwable
                is PagingSource.LoadResult.Invalid -> fail("The page became invalid")
            }
        }
    }

    private companion object {
        const val GOLDEN_FILES = "src/jvmTest/resources/golden"
        const val PAGE = 7
    }
}
