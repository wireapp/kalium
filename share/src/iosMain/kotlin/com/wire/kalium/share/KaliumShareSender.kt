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

package com.wire.kalium.share

import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.functional.mapLeft
import com.wire.kalium.logic.configuration.MessageContentPreference
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.message.mention.MessageMention
import com.wire.kalium.logic.data.message.mention.rankMentionCandidates
import com.wire.kalium.logic.data.notification.NotificationMessageKind
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.featureFlags.BuildFileRestrictionState
import com.wire.kalium.logic.sync.receiving.AccountRuntimeFailure
import com.wire.kalium.logic.sync.receiving.AppleAccountRuntime
import com.wire.kalium.logic.sync.receiving.CatchUpOutcome
import com.wire.kalium.logic.sync.receiving.NotificationProcessor
import com.wire.kalium.logic.sync.receiving.PendingMessageAlerts
import com.wire.kalium.logic.sync.receiving.PreparedAccount
import com.wire.kalium.logic.sync.receiving.UnheldAccountSession
import com.wire.kalium.logic.sync.receiving.UnnotifiedMessageAlerts
import com.wire.kalium.logic.sync.receiving.ReceivedMessageResult
import com.wire.kalium.logic.sync.receiving.ReceivedNotificationResult
import com.wire.kalium.logic.sync.receiving.ReceivingOptions
import com.wire.kalium.logic.sync.receiving.cryptoTransactions
import com.wire.kalium.logic.sync.receiving.deliverMessageAlerts
import com.wire.kalium.logic.sync.receiving.holdLive
import com.wire.kalium.logic.sync.receiving.notificationProcessor
import com.wire.kalium.network.WireClientInfo
import com.wire.kalium.network.networkContainer.AuthenticatedNetworkContainer
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.message.NotificationMessageKey
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import com.wire.kalium.persistence.kmmSettings.ApplePersistenceConfig
import com.wire.kalium.persistence.kmmSettings.KeychainAccessibility
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.FileSystem
import okio.Path.Companion.toPath
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Shared configuration must exactly match app preparation, including the canonical App Group root. */
public data class KaliumShareConfiguration(
    public val rootPath: String,
    public val keychainService: String,
    public val keychainAccessGroup: String?,
    public val keychainAccessibility: KaliumShareKeychainAccessibility,
    public val userAgent: String,
    public val certificatePins: Map<String, List<String>>,
    /** Must match the app's KaliumConfigs build switches; events received while sending are processed with them. */
    public val guestRoomLink: Boolean = true,
    public val selfDeletingMessages: Boolean = true,
    public val drivePermissionsEnabled: Boolean = false,
    /** Null allows all file types; a list must match the app's BuildFileRestrictionState.AllowSome. */
    public val allowedFileExtensions: List<String>? = null,
    public val appLockUnlocked: Boolean = false,
    public val wireClientInfo: WireClientInfo? = null,
)

public enum class KaliumShareKeychainAccessibility {
    WHEN_UNLOCKED,
    AFTER_FIRST_UNLOCK,
    AFTER_FIRST_UNLOCK_THIS_DEVICE_ONLY,
    WHEN_UNLOCKED_THIS_DEVICE_ONLY,
    WHEN_PASSCODE_SET_THIS_DEVICE_ONLY,
}

/** A conversation the extension can send to, most recently active first. */
public data class KaliumShareConversation(
    public val conversationValue: String,
    public val conversationDomain: String,
    public val name: String?,
    public val isGroup: Boolean,
    /** Whether the current destination supports files. */
    public val acceptsFiles: Boolean,
    /** The other participant's profile photo for a one-on-one conversation. */
    public val avatar: KaliumShareAvatar? = null,
)

public data class KaliumShareAvatar(
    public val assetValue: String,
    public val assetDomain: String,
    public val cachedPath: String?,
)

/** [failureReason] is set, and the list empty, when the account could not be opened or its team enforces App Lock. */
public data class KaliumShareConversations(
    public val conversations: List<KaliumShareConversation>,
    /** The account's own name, to tell accounts apart. */
    public val selfName: String? = null,
    public val failureReason: String? = null,
    /** What the account may share as files; null when its team disabled file sharing or the setting cannot be read. */
    public val files: KaliumShareFiles? = null,
)

/** The account's file rules, as the app applies them. [send] checks them again. */
public data class KaliumShareFiles(
    /** Null allows every file type; otherwise the file name's extension must be listed, matching case. */
    public val allowedExtensions: List<String>?,
    public val fileSizeLimitBytes: Long,
    /** Images Wire displays (JPEG, PNG, GIF, WebP) have their own limit, whatever the team. */
    public val imageSizeLimitBytes: Long,
) {
    /** `FILE_TYPE_RESTRICTED` or `FILE_TOO_LARGE` when the account refuses the file, or null. */
    public fun refusal(name: String, mimeType: String, sizeInBytes: Long): String? =
        SharePolicy(allowedExtensions, fileSizeLimitBytes).refusal(name, mimeType, sizeInBytes)?.name
}

/**
 * A file to share, prepared by the host. Kalium reads [path] while [KaliumShareSender.send] runs and never moves
 * or deletes it. Dimensions and duration are 0 when unknown.
 */
public data class KaliumShareAttachment(
    public val path: String,
    /** Sent as the file's name; its extension decides file type restrictions. */
    public val name: String,
    public val mimeType: String,
    /** Images and videos. */
    public val width: Int = 0,
    public val height: Int = 0,
    /** Videos and audio. */
    public val durationMs: Long = 0,
)

/** A conversation member the user can mention. */
public data class KaliumShareMember(
    public val userValue: String,
    public val userDomain: String,
    public val name: String?,
    public val handle: String?,
)

/** [failureReason] is set, and the list empty, when the account could not be read; `BUSY` can mean the app owns it. */
public data class KaliumShareMembers(
    public val conversationValue: String,
    public val conversationDomain: String,
    /** Without the user. */
    public val members: List<KaliumShareMember>,
    public val failureReason: String? = null,
) {
    /** The members a typed mention finds, best first, as the app's composer orders them. */
    public fun search(query: String): List<KaliumShareMember> =
        rankMentionCandidates(members, query, name = { it.name }, handle = { it.handle })
}

/** A mention in [KaliumShareRequest.text], in UTF-16 offsets. Without a user, it mentions everyone in a group. */
public data class KaliumShareMention(
    public val start: Int,
    public val length: Int,
    public val userValue: String?,
    public val userDomain: String?,
)

/** Upload progress over the plain size of all attachments; called from a background thread. */
public fun interface KaliumShareProgress {
    public fun uploaded(bytes: Long, totalBytes: Long)
}

/** [text] may be blank when there are attachments; each attachment is sent as its own message, then the text. */
public data class KaliumShareRequest(
    public val userValue: String,
    public val userDomain: String,
    public val conversationValue: String,
    public val conversationDomain: String,
    public val text: String,
    public val attachments: List<KaliumShareAttachment>,
    /** Additional host message-preview restriction for alerts; the saved account choice is read for each request. */
    public val showMessageContent: Boolean,
    /** Bounds the live hold that sends; uploads run before it, with a budget of their own that grows with the files' size. */
    public val budgetMilliseconds: Long,
    /** Mentions of members of the conversation, or of everyone in a group, stay mentions; any other is sent as plain text. */
    public val mentions: List<KaliumShareMention> = emptyList(),
)

public enum class KaliumShareStatus {
    /** The backend accepted the message. */
    SENT,

    /** The message is stored as failed; the user can retry it in Wire. */
    FAILED,

    /**
     * The account could not reach the backend, or its WebSocket did not go live, so nothing was sent.
     * A stored message is failed, as for [FAILED].
     */
    OFFLINE,

    /** Sending needs the app: consent, verification, MLS work, recovery or an account in use. */
    OPEN_APP,
}

public data class KaliumShareResult(
    public val status: KaliumShareStatus,
    /**
     * A stored message, when one was created: the first one not sent, or else the last one sent. Messages after
     * one that was not sent are kept in Wire as failed too.
     */
    public val messageId: String? = null,
    /** Diagnostic code only; never contains account data or message content. */
    public val failureReason: String? = null,
    /** Events may have arrived that could not be processed in time; the host shows a generic alert. */
    public val presentGenericAlert: Boolean = false,
)

/**
 * Posts a message alert using only the supplied alert and native notification APIs, never account resources, under
 * the identity the app and the notification extension use for the message. Cancellation may release the account
 * before this callback completes; the account's next owner then posts the alert again.
 */
public interface KaliumShareMessageDelivery {
    public suspend fun deliver(userValue: String, userDomain: String, alert: KaliumShareAlert): Boolean
}

/** Text and names are present only when preview is allowed. */
public data class KaliumShareAlert(
    public val messageId: String,
    public val conversationValue: String,
    public val conversationDomain: String,
    public val text: String?,
    public val conversationName: String?,
    public val senderName: String?,
    public val isGroupConversation: Boolean,
    /** Labels a picture, file, ping, location or missed call as the notification extension does. */
    public val messageKind: NotificationMessageKind? = null,
)

/**
 * Sends shared text and files from the share extension through the app's sender (ADR 12). It uploads files
 * first, without holding the account, then holds the account and keeps it live over the WebSocket while it sends,
 * then processes what arrived and posts unnotified message alerts through [delivery] before it releases the account.
 */
@Suppress("TooManyFunctions") // The extension's one entry point: listing, members, sending and the account hand-over.
public class KaliumShareSender(
    private val configuration: KaliumShareConfiguration,
    private val delivery: KaliumShareMessageDelivery,
) {

    /** Completes once another process wants the account; see [yieldAccount]. */
    private val accountWanted = Job()

    /**
     * Another process needs the account (ADR 12): a [send] that has not stored a message yet stops uploading or
     * catching up, releases the account if it holds it and returns [KaliumShareStatus.OPEN_APP] with `ACCOUNT_WANTED`,
     * for the host to hand the share to the app; it still posts its alerts. A send that stores messages finishes within
     * its budget. Later sends return `ACCOUNT_WANTED` without taking the account.
     */
    public fun yieldAccount() {
        accountWanted.complete()
    }

    /** `BUSY` as [KaliumShareConversations.failureReason] can mean the app owns the account: ask it instead. */
    @Throws(CancellationException::class)
    public suspend fun conversations(userValue: String, userDomain: String): KaliumShareConversations {
        // Listing reads only the database, so it holds the account without opening CoreCrypto or the network.
        val userId = UserId(userValue, userDomain)
        val result = AppleAccountRuntime.useDatabase(configuration.rootPath, userId, persistence) { database, prepared ->
            database.sharePicker(prepared.userId, options().fileRestrictionState)
        }
        return when (result) {
            is Either.Left -> KaliumShareConversations(emptyList(), failureReason = result.value.name)
            is Either.Right -> result.value.toKalium(configuration.appLockUnlocked)
        }
    }

    /** Members of a conversation to mention; `BUSY` as [KaliumShareMembers.failureReason] can mean the app owns the account. */
    @Throws(CancellationException::class)
    public suspend fun members(
        userValue: String,
        userDomain: String,
        conversationValue: String,
        conversationDomain: String,
    ): KaliumShareMembers {
        val conversationId = ConversationId(conversationValue, conversationDomain)
        val userId = UserId(userValue, userDomain)
        val result = AppleAccountRuntime.useDatabase(configuration.rootPath, userId, persistence) { database, prepared ->
            if (database.appLockBlocksSharing(configuration.appLockUnlocked, options().fileRestrictionState)) null
            else database.shareMembers(prepared.userId, conversationId)
        }
        return when (result) {
            is Either.Left -> KaliumShareMembers(conversationValue, conversationDomain, emptyList(), result.value.name)
            is Either.Right -> result.value?.toKalium()
                ?: KaliumShareMembers(conversationValue, conversationDomain, emptyList(), APP_LOCK)
        }
    }

    /**
     * Uploads the attachments, reporting [progress], then sends within [KaliumShareRequest.budgetMilliseconds].
     * Uploads hold the account only to read where the files go, so the app and the notification extension can take it
     * meanwhile. They end when they finish or fail, or when the host cancels or calls [yieldAccount]; nothing is stored
     * before every upload succeeded.
     *
     * Each time the send takes the account, it waits for another app extension that holds it, which gives it up within
     * its own budget. `OPEN_APP` with `BUSY` means the app holds the account, or an extension kept it past that wait:
     * the host hands the share to the app, as for `ACCOUNT_WANTED`.
     */
    @Suppress("CyclomaticComplexMethod", "ReturnCount") // Keep the request and account guards before taking the account.
    @Throws(CancellationException::class)
    public suspend fun send(request: KaliumShareRequest, progress: KaliumShareProgress?): KaliumShareResult {
        val files = request.attachments.map { it.toShareFile() }
        val invalid = when {
            request.budgetMilliseconds !in 1..MAX_BUDGET_MS || request.attachments.size > MAX_ATTACHMENTS -> "INVALID_REQUEST"
            request.text.isBlank() && request.attachments.isEmpty() -> "INVALID_REQUEST"
            null in files -> "FILE_UNREADABLE"
            else -> null
        }
        if (invalid != null) return failure(invalid)
        // The account is another process's now; taking it again would keep that process waiting.
        if (accountWanted.isCompleted) return KaliumShareResult(KaliumShareStatus.OPEN_APP, failureReason = ACCOUNT_WANTED)
        val userId = UserId(request.userValue, request.userDomain)
        val uploaded = if (request.attachments.isEmpty()) null else {
            val result = yieldingUploads<Uploaded>(accountWanted, discard = { it.discard() }) {
                upload(userId, request, files.filterNotNull(), progress)
            }
            when (result) {
                is Either.Left -> return result.value.toResult()
                is Either.Right -> result.value
            }
        }
        // A result produced before the budget ends survives a slow or failed runtime close: its message alerts are marked notified.
        var produced: KaliumShareResult? = null
        var stored = false
        return try {
            // The app asked for the account while the files uploaded: it uploads them again.
            if (accountWanted.isCompleted) return KaliumShareResult(KaliumShareStatus.OPEN_APP, failureReason = ACCOUNT_WANTED)
            val result = use(userId, request.budgetMilliseconds.milliseconds) { runtime ->
                shareHolding(runtime, request, uploaded?.items.orEmpty(), { stored = true }) { produced = it }
            }
            when (result) {
                is Either.Left -> produced ?: KaliumShareResult(KaliumShareStatus.OPEN_APP, failureReason = result.value.name)
                is Either.Right -> result.value
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (@Suppress("TooGenericExceptionCaught") cleanup: Exception) {
            // Sending finished and marked its message alerts notified; only closing the runtime failed.
            produced ?: throw cleanup
        } finally {
            // A stored message owns its uploads, and the app can retry publishing them.
            if (!stored) uploaded?.discard?.invoke()
        }
    }

    /**
     * Holds the account only to read where [files] go, then uploads them without holding it (ADR 12): uploading needs
     * the account's token, and neither its database nor CoreCrypto.
     */
    private suspend fun upload(
        userId: UserId,
        request: KaliumShareRequest,
        files: List<ShareFile>,
        progress: KaliumShareProgress?,
    ): Either<ShareOutcome, Uploaded> {
        val conversationId = ConversationId(request.conversationValue, request.conversationDomain)
        val restriction = options().fileRestrictionState
        // Waiting for an app extension to give the account up never takes longer than the send's own budget.
        val extensionWait = minOf(EXTENSION_WAIT, request.budgetMilliseconds.milliseconds)
        val read = AppleAccountRuntime.useDatabase(
            configuration.rootPath,
            userId,
            persistence,
            busyRetry = APP_WAIT,
            busyRetryForExtension = extensionWait,
        ) { database, prepared ->
            if (database.appLockBlocksSharing(configuration.appLockUnlocked, restriction)) {
                Either.Left(ShareOutcome(ShareStatus.OPEN_APP, APP_LOCK))
            } else {
                database.shareUploadTarget(prepared.userId, prepared.serverConfig.links, conversationId, files, restriction)
                    .map { prepared to it }
            }
        }
        val (prepared, target) = when (val checked = read.outcome()) {
            is Either.Left -> return checked
            is Either.Right -> checked.value
        }
        val cellsUrl = (target as? UploadTarget.Cells)?.cellsUrl
        return unheld(prepared, extensionWait) { network, session ->
            target.upload(network, session, conversationId, files) { bytes, total -> progress?.uploaded(bytes, total) }
                // Another process kept the account a token refresh needed: as when it is busy, the app takes the share.
                .mapLeft { if (session.refreshBlocked) ShareOutcome(ShareStatus.OPEN_APP, AccountRuntimeFailure.BUSY.name) else it }
        }.outcome().map { items ->
            Uploaded(items) {
                // Only Cells uploads are drafts to cancel; that needs the account as little as uploading them did.
                if (cellsUrl != null) withContext(NonCancellable) {
                    unheld(prepared, extensionWait) { network, session -> discardSharedDrafts(network, session, cellsUrl, items) }
                }
            }
        }
    }

    /** Files uploaded without the account, and how to discard them while no stored message owns them. */
    private class Uploaded(val items: List<ShareItem>, val discard: suspend () -> Unit)

    /** Authenticated networking for [prepared] without holding its account; a token refresh takes it for that moment. */
    private suspend fun <T> unheld(
        prepared: PreparedAccount,
        extensionWait: Duration,
        block: suspend (AuthenticatedNetworkContainer, UnheldAccountSession) -> T,
    ) = AppleAccountRuntime.useUnheld(
        configuration.rootPath,
        prepared,
        persistence,
        configuration.userAgent,
        configuration.certificatePins,
        configuration.wireClientInfo,
        refreshWait = APP_WAIT,
        refreshWaitForExtension = extensionWait,
        block = block,
    )

    /** Catches up and sends [uploads] and the text while holding the account; [stored] once a message owns the uploads. */
    private suspend fun shareHolding(
        runtime: AppleAccountRuntime,
        request: KaliumShareRequest,
        uploads: List<ShareItem>,
        stored: () -> Unit,
        produced: (KaliumShareResult) -> Unit,
    ): KaliumShareResult {
        // The team's rule can change while the files upload.
        if (runtime.database.appLockBlocksSharing(configuration.appLockUnlocked, options().fileRestrictionState)) {
            return KaliumShareResult(KaliumShareStatus.OPEN_APP, failureReason = APP_LOCK)
        }
        val budget = request.budgetMilliseconds.milliseconds
        val started = TimeSource.Monotonic.markNow()
        val sending = ShareSending(runtime, runtime.cryptoTransactions(), options().fileRestrictionState)
        // Messages stored before the deadline stay in Wire as failed, and the result says so.
        return try {
            withTimeoutOrNull(budget) {
                share(runtime, request, sending, uploads, budget, started).also(produced)
            } ?: failure("TIMEOUT").copy(presentGenericAlert = true, messageId = sending.firstStoredId)
        } finally {
            if (sending.firstStoredId != null) stored()
        }
    }

    @Suppress("LongParameterList")
    private suspend fun share(
        runtime: AppleAccountRuntime,
        request: KaliumShareRequest,
        sending: ShareSending,
        uploads: List<ShareItem>,
        budget: Duration,
        started: TimeSource.Monotonic.ValueTimeMark,
    ): KaliumShareResult {
        val processor = runtime.notificationProcessor(options())
        val held = runtime.holdLive(budget * CONNECT_SHARE) { hold ->
            when (hold) {
                // As the app's sender waits for live, the extension sends only over a live socket.
                CatchUpOutcome.LIVE -> catchUpAndSend(
                    runtime = runtime,
                    processor = processor,
                    sending = sending,
                    request = request,
                    // The text follows the files, as a caption does.
                    items = sharedItems(uploads, request.text, request.mentions.mapNotNull { it.toMessageMention() }),
                    shouldStopCatchingUp = { started.elapsedNow() > budget * SEND_BY_SHARE || accountWanted.isCompleted },
                    shouldStopSending = { started.elapsedNow() > budget * SENT_BY_SHARE },
                )
                // Recovering missed events needs slow sync, which only the app runs.
                CatchUpOutcome.NEEDS_SLOW_SYNC -> ShareOutcome(ShareStatus.OPEN_APP, hold.name) to emptyList()
                else -> ShareOutcome(ShareStatus.OFFLINE, "CATCH_UP_${hold.name}") to emptyList()
            }
        }
        // The backend sent no push for events delivered over the open socket, so present unnotified messages.
        val processed = processor.processToLive(null) {
            started.elapsedNow() > budget * PROCESS_SHARE || accountWanted.isCompleted
        }
        val (outcome, unnotifiedBeforeSending) = held.value
        val unnotified = unnotifiedBeforeSending + runtime.takeUnnotifiedAlerts(processed)
        if (unnotified.isNotEmpty()) {
            runtime.database.messageDAO.rememberNotificationMessages(
                unnotified.map { NotificationMessageKey(it.messageId, QualifiedIDEntity(it.conversationValue, it.conversationDomain)) }
            )
        }
        val preference = runtime.readMessageContentPreference()
        val alerts = unnotified.map { alert(it, request.showMessageContent, preference) }
        // A slow host must not turn a decided send or handoff into a timeout: alerts it has not accepted by this
        // soft deadline stay pending for the account's next owner.
        withTimeoutOrNull(budget * DELIVER_SHARE - started.elapsedNow()) {
            delivery.deliverAll(runtime.prepared.userId, alerts, UnnotifiedMessageAlerts(runtime.database, runtime.prepared.userId).pending)
        }
        // Events may remain unpresented when the socket ended on its own after going live, or when processing
        // deferred or left them for the app. A hold that never went live sent nothing and asks for no alert.
        val unpresented = held.started == CatchUpOutcome.LIVE && held.closed != CatchUpOutcome.LIVE ||
            processed.stoppedReason != QUEUE_END || processed.appWorkPending != null ||
            runtime.database.eventDAO.observeUnprocessedEvents(limit = 1).first().isNotEmpty()
        return KaliumShareResult(
            status = outcome.status.toKalium(),
            messageId = outcome.messageId,
            failureReason = outcome.reason,
            presentGenericAlert = unpresented && alerts.isEmpty(),
        )
    }

    /** Returns the send's outcome and the unnotified alerts from before the outgoing messages were stored. */
    @Suppress("LongParameterList")
    private suspend fun catchUpAndSend(
        runtime: AppleAccountRuntime,
        processor: NotificationProcessor,
        sending: ShareSending,
        request: KaliumShareRequest,
        items: List<ShareItem>,
        shouldStopCatchingUp: () -> Boolean,
        shouldStopSending: () -> Boolean,
    ): Pair<ShareOutcome, List<ReceivedMessageResult>> {
        // A stale MLS epoch or client list fails the send, so bring the account current first.
        val processed = processor.processToLive(null, shouldStopCatchingUp)
        // Storing the outgoing message marks earlier messages notified, so take their alerts first.
        val unnotified = runtime.takeUnnotifiedAlerts(processed)
        val unfinished = processed.appWorkPending?.name ?: processed.stoppedReason.takeIf { it != QUEUE_END }
        val outcome = when {
            // Nothing is stored yet, so the app can take the share over.
            accountWanted.isCompleted -> ShareOutcome(ShareStatus.OPEN_APP, ACCOUNT_WANTED)
            // Unapplied events can carry consent or membership changes; sending would ignore them.
            unfinished != null -> ShareOutcome(ShareStatus.OPEN_APP, "PROCESSING_$unfinished")
            // Catching up can bring the team's App Lock rule.
            runtime.database.appLockBlocksSharing(configuration.appLockUnlocked, options().fileRestrictionState) ->
                ShareOutcome(ShareStatus.OPEN_APP, APP_LOCK)
            else -> sending.send(ConversationId(request.conversationValue, request.conversationDomain), items, shouldStopSending)
        }
        return outcome to unnotified
    }

    private suspend fun <T> use(userId: UserId, budget: Duration, block: suspend (AppleAccountRuntime) -> T) = AppleAccountRuntime.use(
        configuration.rootPath,
        userId,
        persistence,
        configuration.userAgent,
        configuration.certificatePins,
        configuration.wireClientInfo,
        busyRetry = APP_WAIT,
        busyRetryForExtension = minOf(EXTENSION_WAIT, budget),
        block = block,
    )

    private val persistence get() = ApplePersistenceConfig(
        serviceName = configuration.keychainService,
        keychainAccessibility = configuration.keychainAccessibility.toApple(),
        accessGroup = configuration.keychainAccessGroup,
    )

    private fun options() = ReceivingOptions(
        guestRoomLink = configuration.guestRoomLink,
        selfDeletingMessages = configuration.selfDeletingMessages,
        drivePermissionsEnabled = configuration.drivePermissionsEnabled,
        fileRestrictionState = configuration.allowedFileExtensions?.let {
            BuildFileRestrictionState.AllowSome(it)
        } ?: BuildFileRestrictionState.NoRestriction
    )

    internal fun alert(
        message: ReceivedMessageResult,
        showContent: Boolean,
        preference: Either<StorageFailure, MessageContentPreference>,
    ): KaliumShareAlert {
        val canPreview = showContent && preference.allowsPreview() && message.mayPreview
        return KaliumShareAlert(
            messageId = message.messageId,
            conversationValue = message.conversationValue,
            conversationDomain = message.conversationDomain,
            text = message.text?.takeIf { canPreview },
            conversationName = message.conversationName?.takeIf { canPreview },
            senderName = message.senderName?.takeIf { canPreview },
            isGroupConversation = canPreview && message.isGroupConversation,
            messageKind = message.messageKind?.takeIf { canPreview },
        )
    }

    private fun Either<StorageFailure, MessageContentPreference>.allowsPreview() = when (this) {
        is Either.Left -> false
        is Either.Right -> when (value) {
            MessageContentPreference.Unset, MessageContentPreference.Enabled -> true
            MessageContentPreference.Disabled -> false
        }
    }

    private fun KaliumShareKeychainAccessibility.toApple(): KeychainAccessibility = when (this) {
        KaliumShareKeychainAccessibility.WHEN_UNLOCKED -> KeychainAccessibility.WhenUnlocked
        KaliumShareKeychainAccessibility.WHEN_UNLOCKED_THIS_DEVICE_ONLY -> KeychainAccessibility.WhenUnlockedThisDeviceOnly
        KaliumShareKeychainAccessibility.AFTER_FIRST_UNLOCK -> KeychainAccessibility.AfterFirstUnlock
        KaliumShareKeychainAccessibility.AFTER_FIRST_UNLOCK_THIS_DEVICE_ONLY -> KeychainAccessibility.AfterFirstUnlockThisDeviceOnly
        KaliumShareKeychainAccessibility.WHEN_PASSCODE_SET_THIS_DEVICE_ONLY -> KeychainAccessibility.WhenPasscodeSetThisDeviceOnly
    }

    public companion object {
        /**
         * Closing an account failed in this process, so it keeps that account's lease until it exits: neither the
         * app nor the notification extension can open the account. End the process once the request ended.
         */
        public val hasQuarantinedAccount: Boolean get() = AppleAccountRuntime.hasQuarantinedRuntime

        private const val MAX_BUDGET_MS = 60_000L

        private const val QUEUE_END = "QUEUE_END"

        // Soft deadlines: connect, catch up, send, then close and process what arrived, and post its alerts.
        private const val CONNECT_SHARE = 0.25
        private const val SEND_BY_SHARE = 0.45
        private const val SENT_BY_SHARE = 0.7
        private const val PROCESS_SHARE = 0.85
        private const val DELIVER_SHARE = 0.95

        /** How long a send waits for an account the app holds, in case the app is giving it up, before the app takes the share. */
        private val APP_WAIT = 3.seconds

        /** The notification extension's budget: an app extension holds the account about this long at most. */
        private val EXTENSION_WAIT = 20.seconds
    }
}

/** The app sends at most this many files at once. */
internal const val MAX_ATTACHMENTS = 20

/** Acknowledges each alert the host accepted; any other stays pending, and the account's next owner posts it. */
internal suspend fun KaliumShareMessageDelivery.deliverAll(user: UserId, alerts: List<KaliumShareAlert>, pending: PendingMessageAlerts) =
    deliverMessageAlerts(alerts, { deliver(user.value, user.domain, it) }) {
        pending.acknowledge(listOf(NotificationMessageKey(it.messageId, QualifiedIDEntity(it.conversationValue, it.conversationDomain))))
    }

private const val APP_LOCK = "APP_LOCK"

/** Null when the file cannot be read. */
internal fun KaliumShareAttachment.toShareFile(): ShareFile? {
    val size = FileSystem.SYSTEM.metadataOrNull(path.toPath())?.takeIf { it.isRegularFile }?.size ?: return null
    return ShareFile(
        path = path,
        name = name,
        mimeType = mimeType,
        sizeInBytes = size,
        width = width.takeIf { it > 0 },
        height = height.takeIf { it > 0 },
        durationMs = durationMs.takeIf { it > 0 },
    )
}

private suspend fun UserDatabaseBuilder.appLockBlocksSharing(appLockUnlocked: Boolean, restriction: BuildFileRestrictionState) =
    !appLockUnlocked && appLockEnforcedByTeam(restriction)

internal fun SharePicker.toKalium(appLockUnlocked: Boolean) = if (appLock && !appLockUnlocked) {
    KaliumShareConversations(emptyList(), selfName, APP_LOCK)
} else {
    KaliumShareConversations(
        conversations = conversations.map {
            KaliumShareConversation(
                it.value,
                it.domain,
                it.name,
                it.isGroup,
                acceptsFiles = it.acceptsFiles,
                avatar = it.avatar?.let { avatar -> KaliumShareAvatar(avatar.value, avatar.domain, avatar.cachedPath) },
            )
        },
        selfName = selfName,
        files = files?.let { KaliumShareFiles(it.allowedExtensions, it.fileSizeLimitBytes, it.imageSizeLimitBytes) },
    )
}

/** Stored alerts may be presented only after the queued prefix was processed without deferral or handoff. */
private suspend fun AppleAccountRuntime.takeUnnotifiedAlerts(processed: ReceivedNotificationResult): List<ReceivedMessageResult> =
    if (!processed.prefixComplete) emptyList()
    else UnnotifiedMessageAlerts(database, prepared.userId).take()

internal fun ShareMembers.toKalium() = KaliumShareMembers(
    conversationValue,
    conversationDomain,
    members.map { KaliumShareMember(it.value, it.domain, it.name, it.handle) },
)

/** Null when only half of the user is given, so it never becomes a mention of everyone. */
internal fun KaliumShareMention.toMessageMention(): MessageMention? {
    if ((userValue == null) != (userDomain == null)) return null
    val user = if (userValue != null && userDomain != null) UserId(userValue, userDomain) else null
    return MessageMention(start = start, length = length, userId = user, isSelfMention = false)
}

private fun failure(reason: String) = KaliumShareResult(KaliumShareStatus.FAILED, failureReason = reason)

private fun ShareOutcome.toResult() = KaliumShareResult(status.toKalium(), failureReason = reason)

/** An account that cannot be taken is the app's to send from, as a conversation the app must unblock is. */
private fun <T> Either<AccountRuntimeFailure, Either<ShareOutcome, T>>.outcome(): Either<ShareOutcome, T> = when (this) {
    is Either.Left -> Either.Left(ShareOutcome(ShareStatus.OPEN_APP, value.name))
    is Either.Right -> value
}

private fun ShareStatus.toKalium() = when (this) {
    ShareStatus.SENT -> KaliumShareStatus.SENT
    ShareStatus.FAILED -> KaliumShareStatus.FAILED
    ShareStatus.OFFLINE -> KaliumShareStatus.OFFLINE
    ShareStatus.OPEN_APP -> KaliumShareStatus.OPEN_APP
}
