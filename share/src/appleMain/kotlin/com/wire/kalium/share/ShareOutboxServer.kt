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

@file:OptIn(ExperimentalObjCRefinement::class)

package com.wire.kalium.share

import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.message.mention.MessageMention
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.featureFlags.BuildFileRestrictionState
import com.wire.kalium.persistence.dao.conversation.ConversationViewEntity
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import com.wire.kalium.util.InternalKaliumApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * How the app stores a handed-off share: with its own use cases, as the composer would, under [messageId]. Each returns
 * null once the message is stored, whether it is sent yet or not, or why it stored nothing.
 */
@InternalKaliumApi
// The app uses these from Kotlin; the extension's Swift never does.
@HiddenFromObjC
public interface ShareOutboxSending {
    public companion object {
        public const val UNAVAILABLE: String = "UNAVAILABLE"
        public const val UPLOAD_FAILED: String = "UPLOAD_FAILED"
        public const val FAILED: String = "FAILED"
    }

    /** Returns once incremental sync has processed pending events and reached live, or failed, before checking import rules. */
    public suspend fun awaitSynced()
    public suspend fun file(conversationId: ConversationId, file: ShareOutboxFile, messageId: String): String?
    public suspend fun cells(
        conversationId: ConversationId,
        files: List<ShareOutboxFile>,
        text: String,
        mentions: List<MessageMention>,
        messageId: String,
    ): String?
    public suspend fun text(conversationId: ConversationId, text: String, mentions: List<MessageMention>, messageId: String): String?
}

/** A handed-off file. The app's storage takes [path] over: it moves the file. */
@InternalKaliumApi
@HiddenFromObjC
public data class ShareOutboxFile(
    public val path: String,
    public val name: String,
    public val mimeType: String,
    public val sizeInBytes: Long,
    public val width: Int?,
    public val height: Int?,
    public val durationMs: Long?,
)

/**
 * The app's side of an account's share outbox (ADR 13). Run [serve] only while the app owns the account, and
 * one server per account at a time: it claims what it imports.
 */
@InternalKaliumApi
@HiddenFromObjC
public class ShareOutboxServer(
    rootPath: String,
    private val selfUserId: UserId,
    private val database: UserDatabaseBuilder,
    private val restriction: BuildFileRestrictionState,
    private val sending: ShareOutboxSending,
    /**
     * Tells the user why the app stored no more of a share: the extension hears nothing back. The reason is a share
     * rule, as `send` reports them, or `FAILED`.
     */
    private val refused: suspend (conversationId: ConversationId, conversationName: String?, reason: String) -> Unit,
) {
    private val outbox = ShareOutbox(rootPath, selfUserId)

    /**
     * Answers the extension now, then whenever [doorbell] rings, until cancelled. Requests for conversations are
     * answered on their own, so a share being imported never keeps a sheet waiting for its list. Shares are claimed
     * on every ring, so a sheet sees at once that the app has its share, even while an import waits for the account
     * to catch up; one import runs at a time. A share whose upload failed is imported again without a ring, less and
     * less often, for as long as it stays claimed.
     */
    public suspend fun serve(doorbell: Flow<Unit>): Unit = coroutineScope {
        guarded("sweep") { outbox.sweep() }
        launch {
            doorbell.onStart { emit(Unit) }.conflate().collect {
                answerConversations()
                answerMembers()
            }
        }
        val imports = Channel<Unit>(Channel.CONFLATED)
        launch {
            var retryIn = Duration.INFINITE
            while (true) {
                // A ring, or the time to upload again what a failed upload left claimed.
                withTimeoutOrNull(retryIn) { imports.receive() }
                retryIn = when {
                    !importShares() -> Duration.INFINITE
                    retryIn.isInfinite() -> FIRST_RETRY
                    else -> (retryIn * 2).coerceAtMost(LAST_RETRY)
                }
            }
        }
        doorbell.onStart { emit(Unit) }.conflate().collect {
            // Claims at once, so a sheet sees the app has its share while an import waits. importShares claims
            // again, which also lists what to import; both are needed.
            guarded("claim") { outbox.claim() }
            imports.send(Unit)
        }
    }

    internal suspend fun answerConversations() {
        guarded("conversations") { outbox.answerIfAsked { database.sharePicker(selfUserId, restriction) } }
    }

    internal suspend fun answerMembers() {
        guarded("members") { outbox.answerMembersIfAsked { database.shareMembers(selfUserId, it) } }
    }

    /** Returns whether a share stays claimed for another upload. */
    internal suspend fun importShares(): Boolean {
        var retry = false
        for (id in guarded("claim") { outbox.claim() }.orEmpty()) {
            val request = outbox.request(id)
            // An import that fails unexpectedly would fail again, so it ends with what it stored.
            kaliumLogger.i("Share handoff stage=IMPORT_START")
            val result = if (request == null) UNREADABLE else guarded("import") { import(id, request) } ?: FAILED
            kaliumLogger.i("Share handoff stage=IMPORT_COMPLETE result=$result")
            // A failed upload stored nothing and the files are still here, so the entry stays claimed and is uploaded
            // again, until the share is a day old: then it ends as failed, and the app says so.
            if (result == ShareOutboxSending.UPLOAD_FAILED && outbox.isRecent(id)) {
                retry = true
                continue
            }
            // An entry that could not be dropped is imported again, and reported then.
            val finished = guarded("finish") { outbox.finish(id) } != null
            if (finished && request != null && result != STORED) {
                // The finished entry is gone, so a report cancelled now could not be retried.
                withContext(NonCancellable) { guarded("report") { report(request, result) } }
            }
        }
        return retry
    }

    private suspend fun report(request: OutboxRequest, reason: String) {
        val conversationId = ConversationId(request.conversationValue, request.conversationDomain)
        refused(conversationId, database.conversationDAO.getConversationDetailsById(conversationId.toDao())?.name, reason)
    }

    /** Stores the share's items in order, skipping those an interrupted import already stored. */
    @Suppress("ReturnCount")
    private suspend fun import(id: String, request: OutboxRequest): String {
        if (request.draftAction != null) return STORED
        // Catching up can change the conversation or the account's file rules, so they are checked after it.
        sending.awaitSynced()
        val conversationId = ConversationId(request.conversationValue, request.conversationDomain)
        val conversation = database.conversationDAO.getConversationDetailsById(conversationId.toDao())
            ?: return ShareBlock.UNAVAILABLE.name
        refusal(conversation, request)?.let { return it }
        val mentions = database.shareMentions(conversation, request.text, request.mentions)
        if (conversation.wireCell != null && request.files.isNotEmpty()) {
            if (stored(conversationId, request.textMessageId)) return STORED
            val files = request.files.mapIndexed { index, file ->
                ShareOutboxFile(
                    outbox.importCopy(id, index),
                    file.name,
                    file.mimeType,
                    file.sizeInBytes,
                    file.width,
                    file.height,
                    file.durationMs
                )
            }
            return sending.cells(conversationId, files, request.text, mentions, request.textMessageId) ?: STORED
        }
        request.files.forEachIndexed { index, file ->
            if (!stored(conversationId, file.messageId)) {
                val shared = ShareOutboxFile(
                    path = outbox.importCopy(id, index),
                    name = file.name,
                    mimeType = file.mimeType,
                    sizeInBytes = file.sizeInBytes,
                    width = file.width,
                    height = file.height,
                    durationMs = file.durationMs,
                )
                sending.file(conversationId, shared, file.messageId)?.let { return it }
            }
        }
        if (request.text.isNotBlank() && !stored(conversationId, request.textMessageId)) {
            sending.text(conversationId, request.text, mentions, request.textMessageId)?.let { return it }
        }
        return STORED
    }

    /** The extension's rules, checked again: the conversation or the account's file rules may have changed since. */
    @Suppress("ReturnCount")
    private suspend fun refusal(conversation: ConversationViewEntity, request: OutboxRequest): String? {
        database.shareBlock(conversation)?.let { return it.name }
        if (request.files.isEmpty()) return null
        val policy = database.sharePolicy(selfUserId, restriction, conversation.wireCell)
        return request.files.firstNotNullOfOrNull { policy.refusal(it.name, it.mimeType, it.sizeInBytes) }?.name
    }

    private suspend fun stored(conversationId: ConversationId, messageId: String) =
        database.messageDAO.getMessageById(messageId, conversationId.toDao()) != null

    /** Null when [block] failed. Cancellation leaves claimed entries for the next server. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun <T> guarded(step: String, block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        kaliumLogger.w("Share outbox step failed: $step", failure)
        null
    }

    private companion object {
        const val STORED = "STORED"
        const val UNREADABLE = "UNREADABLE"
        const val FAILED = "FAILED"
        val FIRST_RETRY = 15.seconds
        val LAST_RETRY = 10.minutes
    }
}
