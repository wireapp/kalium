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

package com.wire.kalium.logic.sync.receiving

import com.wire.kalium.common.functional.Either
import com.wire.kalium.cryptography.MLSClient
import com.wire.kalium.cryptography.MlsCoreCryptoContext
import com.wire.kalium.cryptography.ProteusClient
import com.wire.kalium.cryptography.ProteusCoreCryptoContext
import com.wire.kalium.logic.data.event.Event
import com.wire.kalium.logic.data.event.fromEventContentDTO
import com.wire.kalium.logic.data.event.metadataSystemMessageId
import com.wire.kalium.logic.data.id.toApi
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.id.toModel
import com.wire.kalium.logic.data.notification.LocalNotification
import com.wire.kalium.logic.sync.KaliumSyncException
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import com.wire.kalium.persistence.dao.pendingaction.PendingActionType
import kotlin.time.Clock
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.sync.receiver.conversation.message.ProteusMessageFailureHandler
import com.wire.kalium.logic.sync.receiver.conversation.message.ProteusMessageFailureResolution
import com.wire.kalium.logic.sync.receiver.conversation.message.ProteusMessageUnpackerImpl
import com.wire.kalium.logic.sync.receiver.handler.SessionRefreshSuggestedEventHandler
import com.wire.kalium.network.api.authenticated.notification.EventContentDTO
import com.wire.kalium.network.api.authenticated.notification.EventResponseToStore
import com.wire.kalium.persistence.dao.event.EventEntity
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** First bounded server-ordered path. The app retains its gathered-batch transaction boundary. */
@Suppress("LongParameterList", "LargeClass", "TooManyFunctions")
class NotificationProcessor(
    private val database: UserDatabaseBuilder,
    private val clientId: String,
    private val selfUserId: UserId,
    private val proteus: ProteusClient,
    private val mls: MLSClient?,
    private val options: ReceivingOptions,
    private val serverConfigLinks: com.wire.kalium.logic.configuration.server.ServerConfig.Links,
    private val sessionRefresh: SessionRefreshSuggestedEventHandler? = null,
    private val userDetailsApi: com.wire.kalium.network.api.base.authenticated.userDetails.UserDetailsApi,
    private val conversationApi: com.wire.kalium.network.api.base.authenticated.conversation.ConversationApi,
    private val meetingApi: com.wire.kalium.network.api.base.authenticated.meeting.MeetingApi,
    private val teamsApi: com.wire.kalium.network.api.base.authenticated.TeamsApi,
    private val deleteFile: (String) -> Unit,
    private val clientApi: com.wire.kalium.network.api.base.authenticated.client.ClientApi,
    private val apiVersion: Int,
    private val selfApi: com.wire.kalium.network.api.base.authenticated.self.SelfApi,
    private val hasMLSCredential: suspend (com.wire.kalium.cryptography.MLSCiphersuite) -> Boolean,
    private val invalidateReceiving: suspend () -> Unit,
    private val evaluateCalls: suspend (List<ReceivedCallEvent>) -> List<ReceivedCallResult>,
    private val diagnostics: ReceivingDiagnostics? = null,
    private val recovery: MLSReceiveRecovery? = null,
    private val nowEpochMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private var accountInvalidated = false
    private val unpacker = ProteusMessageUnpackerImpl(selfUserId)
    private val events = database.notificationEventStore

    /**
     * Sync-to-live scan after a bounded catch-up: processes every stored pending event without fetching,
     * until the queue ends, an ordering barrier or app handoff stops it, or [shouldStop] asks to stop
     * before the next event. The reached target supplies presentation; later messages remain eligible for unnotified alerts.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun processToLive(targetId: String?, shouldStop: () -> Boolean): ReceivedNotificationResult = try {
        processIsolatedEvents(targetId, QueueEnd(shouldStop))
    } catch (failure: Throwable) {
        if (failure !is kotlinx.coroutines.CancellationException) diagnostics?.failed(failure)
        throw failure
    }

    private suspend fun terminalAccountResult(): ReceivedNotificationResult? {
        if (!accountInvalidated && pendingAccountInvalidation(database, selfUserId, clientId) == null) return null
        if (!accountInvalidated) {
            invalidateReceiving()
            accountInvalidated = true
            com.wire.kalium.common.logger.kaliumLogger.i("NSE_EVENT stage=account_invalidated")
        }
        return ReceivedNotificationResult(
            null,
            presentationReason = "APP_WORK_PENDING",
            appWorkPending = NotificationAppWork.ACCOUNT_INVALIDATION
        )
    }

    /**
     * NSE-only scan: a deferred row remains pending while unrelated messages may pass it.
     * Continues past the target to the end of the stored queue; catch-up owns all network fetching.
     */
    @Suppress(
        "ReturnCount",
        "LongMethod",
        "CyclomaticComplexMethod",
        "LoopWithTooManyJumpStatements",
        "ComplexCondition",
        "NestedBlockDepth",
    )
    private suspend fun processIsolatedEvents(targetId: String?, queueEnd: QueueEnd): ReceivedNotificationResult {
        diagnostics?.stage = "LOAD_QUEUE"
        terminalAccountResult()?.let { return it }
        cleanupConversations()
        database.eventDAO.setAllUnprocessedEventsAsPending()
        var scannedId = 0L
        val deferred = mutableSetOf<NotificationDependency>()
        while (true) {
            currentCoroutineContext().ensureActive()
            val next = events.nextPendingAfter(scannedId)
            if (next == null) {
                // Every event committed; one retried after its native commit decrypted a duplicate and left its signal unready.
                if (deferred.isEmpty()) CallSignalJournal(database).markAllSignalsReady()
                return queueEnd.result("QUEUE_END", deferred.isEmpty())
            }
            if (queueEnd.shouldStop()) return queueEnd.result("BUDGET", deferred.isEmpty())
            if (database.metadataDAO.hasPendingLegalHoldTransitions()) {
                return queueEnd.stopped("LEGAL_HOLD_REQUIRES_APP", NotificationAppWork.LEGAL_HOLD)
            }
            scannedId = next.id
            val payload = EventResponseToStore(next.eventId, next.payload, next.transient).toEventResponse().payload
            check(!payload.isNullOrEmpty()) { "A payload is required" }
            val dependencies = dependencies(payload)
            if (deferred.isNotEmpty() && dependencies == null) {
                return queueEnd.stopped("DEFERRED_ORDERING_BARRIER")
            }
            val retryIn = (events.deferredUntil(next.eventId) ?: 0L) - nowEpochMillis()
            val coolingDown = retryIn in 1..DEFERRED_RETRY_MILLIS
            if (dependencies != null && (coolingDown || dependencies.any { it in deferred })) {
                deferred += dependencies
                if (next.eventId == targetId) {
                    queueEnd.reached(null, deferredTargetReason(dependencies))
                }
                continue
            }
            diagnostics?.beginEvent(next.eventId == targetId, next.eventId)
            val effects = try {
                withConfirmedNotificationRollback { processNotification(next, dependencies != null, deferred.isNotEmpty()) }
            } catch (_: DeferredNotification) {
                // The strict native boundary restores this control signal only after confirmed rollback.
                // A commit or rollback failure stops the whole receive attempt.
                currentCoroutineContext().ensureActive()
                events.defer(next.eventId, nowEpochMillis() + DEFERRED_RETRY_MILLIS)
                deferred += checkNotNull(dependencies)
                if (next.eventId == targetId) {
                    queueEnd.reached(null, deferredTargetReason(dependencies))
                }
                continue
            } catch (_: NotificationOrderingBarrier) {
                return queueEnd.stopped("DEFERRED_ORDERING_BARRIER")
            } catch (handoff: NotificationAppHandoff) {
                return queueEnd.stopped("${handoff.work}_REQUIRES_APP", handoff.work)
            }
            currentCoroutineContext().ensureActive()
            diagnostics?.stage = "MARK_PROCESSED"
            CallSignalJournal(database).committed(effects.calls)
            queueEnd.meetings += effects.meetings
            cleanupConversations()
            events.markProcessed(listOf(next.eventId))
            if (next.eventId == targetId) {
                queueEnd.reached(effects.message, "DEFERRED_PRESENTATION_POLICY".takeIf { deferred.isNotEmpty() })
            } else if (effects.message?.let { it.shouldNotify && it.type != ReceivedNotificationType.MESSAGE } == true) {
                queueEnd.droppedAlert = true
            }
        }
    }

    /** Sync-to-live progress: the target's presentation once reached, and when to stop. */
    private inner class QueueEnd(val shouldStop: () -> Boolean) {
        private var message: ReceivedMessageResult? = null
        private var suppression: String? = null
        val meetings = mutableListOf<LocalNotification.Meeting>()
        var droppedAlert = false

        fun reached(message: ReceivedMessageResult?, suppression: String?) {
            this.message = message
            this.suppression = suppression
        }

        /** Calls are evaluated only when no deferred prefix can hide a self-control. */
        suspend fun result(stop: String, completePrefix: Boolean): ReceivedNotificationResult {
            val presented = suppression?.let { withoutPresentation(message, it) }
            return when {
                presented != null -> presented
                completePrefix -> withPendingCalls(message)
                else -> withoutCalls(message)
            }.copy(stoppedReason = stop, meetings = meetings.toList(), droppedAlert = droppedAlert)
        }

        suspend fun stopped(stop: String, work: NotificationAppWork? = null): ReceivedNotificationResult =
            (suppression?.let { withoutPresentation(message, it) } ?: withoutCalls(message))
                .copy(stoppedReason = stop, appWorkPending = work, meetings = meetings.toList(), droppedAlert = droppedAlert)
    }

    private suspend fun withoutCalls(message: ReceivedMessageResult?) = ReceivedNotificationResult(
        message = message,
        callSignalsPending = CallSignalJournal(database).pendingNotificationSignals().isNotEmpty(),
    )

    /** An opaque MLS payload may hide a buffered self-control (availability or call rejection).
     * Independent canonical writes are safe; alerts and AVS evaluation need the complete prefix.
     */
    private suspend fun withoutPresentation(message: ReceivedMessageResult?, reason: String) = ReceivedNotificationResult(
        message = message?.copy(shouldNotify = false, mayPreview = false, text = null, suppressionReason = reason),
        presentationReason = reason,
        callSignalsPending = CallSignalJournal(database).pendingNotificationSignals().isNotEmpty(),
    )

    @Suppress("ReturnCount") // Every unknown dependency fails closed before any speculative transaction.
    private suspend fun dependencies(payload: List<EventContentDTO>): Set<NotificationDependency>? {
        val dependencies = notificationDependencies(payload)?.toMutableSet() ?: return null
        dependencies.filterIsInstance<NotificationDependency.Conversation>().forEach { dependency ->
            val conversation = database.conversationDAO.getConversationById(dependency.id.toModel().toDao()) ?: return null
            // Unknown and self conversations cannot prove independence from other conversations.
            if (conversation.type == ConversationEntity.Type.SELF) return null
            (conversation.protocolInfo as? ConversationEntity.ProtocolInfo.MLSCapable)?.let {
                dependencies += NotificationDependency.MLSGroup(it.groupId)
            }
        }
        return dependencies
    }

    // As in Notification.sq, these conversations alert no ordinary message, so the NSE asks for no generic alert.
    private suspend fun deferredTargetReason(dependencies: Set<NotificationDependency>): String {
        val statuses = dependencies.filterIsInstance<NotificationDependency.Conversation>().map {
            database.conversationDAO.getConversationById(it.id.toModel().toDao())?.mutedStatus
        }
        val silent = setOf(ConversationEntity.MutedStatus.ALL_MUTED, ConversationEntity.MutedStatus.ONLY_MENTIONS_AND_REPLIES_ALLOWED)
        val muted = statuses.isNotEmpty() && statuses.all { it in silent }
        return if (muted) "DEFERRED_MUTED_CONVERSATION" else "DEFERRED_CONVERSATION"
    }

    private suspend fun cleanupConversations() {
        val cleanup = PendingConversationCleanup(database, deleteFile)
        cleanup.discardLegacyRequests()
        cleanup.discardLegacyReceiveRecovery()
        if (database.pendingActionDAO.getByActionType(
                PendingActionType.WIPE_MLS_GROUP
            ).isEmpty()
        ) return
        val pending = if (mls != null) mls.transaction("nse-local-conversation-cleanup") { cleanup.wipePending(it) }
            else cleanup.wipePending(null)
        cleanup.committed(pending)
    }

    private suspend fun withPendingCalls(message: ReceivedMessageResult?, reason: String? = null): ReceivedNotificationResult {
        diagnostics?.stage = "PRESENTATION"
        val pending = CallSignalJournal(database).pendingNotificationSignals()
        val events = pending.map {
            ReceivedCallEvent(
                it.payload,
                com.wire.kalium.persistence.dao.QualifiedIDEntity(it.conversationValue, it.conversationDomain),
                com.wire.kalium.persistence.dao.QualifiedIDEntity(it.senderValue, it.senderDomain),
                it.senderClientId,
                kotlin.time.Instant.fromEpochMilliseconds(it.timeMillis),
                it.isGroup,
                it.isMLS,
                it.messageId
            )
        }
        val results = if (events.isEmpty()) emptyList() else evaluateCalls(events)
        return ReceivedNotificationResult(message, results, reason, pending.isNotEmpty(), prefixComplete = true)
    }

    private suspend fun processNotification(
        event: EventEntity,
        canDefer: Boolean = false,
        crossesGap: Boolean = false,
    ): NotificationEffectsResult {
        check(!event.isLive) { "Notification must be pending before processing" }
        val payload = EventResponseToStore(event.eventId, event.payload, event.transient).toEventResponse().payload
        check(!payload.isNullOrEmpty()) { "A payload is required" }
        val receivingContext = currentCoroutineContext()
        // Match the app's transaction order over both prepared stores.
        // SQL commits once; replay handles each native store committing separately.
        return proteus.transaction("nse-notification") { proteusContext ->
            if (mls != null) mls.transaction("nse-notification") { mlsContext ->
                // CoreCrypto 10.4 makes its whole transaction NonCancellable. Restore the owned
                // attempt for our work; cancellation aborts SQL and then unwinds both native stores.
                withContext(receivingContext) {
                    decodeAndPersist(event.eventId, payload, proteusContext, mlsContext, canDefer, crossesGap)
                }
            } else withContext(receivingContext) {
                decodeAndPersist(event.eventId, payload, proteusContext, canDefer = canDefer, crossesGap = crossesGap)
            }
        }
    }

    @Suppress("LongMethod", "ThrowsCount") // Keep the pre-persistence failure boundary separate from writes and native commit.
    private suspend fun decodeAndPersist(
        eventId: String,
        payload: List<EventContentDTO>,
        proteusContext: ProteusCoreCryptoContext? = null,
        mlsContext: MlsCoreCryptoContext? = null,
        canDefer: Boolean = false,
        crossesGap: Boolean = false,
    ): NotificationEffectsResult {
        val users = MembershipUserLoader(database.userDAO, userDetailsApi, teamsApi, selfUserId, database.clientDAO)
        val conversations = ReceivedConversationHandler(database, selfUserId, users, conversationApi)
        val mlsHandler = ReceivedMLSHandler(database, selfUserId, conversations, recovery)
        val oneOnOnes = ReceivedOneOnOneHandler(selfUserId, conversations, users, mlsHandler)
        val configuration = ReceivedMLSConfigurationHandler(
            database = database,
            users = users,
            self = selfUserId,
            clientId = com.wire.kalium.logic.data.conversation.ClientId(clientId),
            clientApi = clientApi,
            selfApi = selfApi,
            oneOnOnes = oneOnOnes,
            mlsSupported = com.wire.kalium.logic.feature.user.isMLSApiSupported(apiVersion),
            hasCredential = hasMLSCredential,
        )
        var deferrable = canDefer
        val (decoded, verifications) = try {
            val decoded = decode(
                eventId, payload, mlsHandler, users, conversations, oneOnOnes, configuration, proteusContext, mlsContext,
            ) { effects ->
                if (effects.any { !it.canCrossNotificationGap() }) {
                    deferrable = false
                    if (crossesGap) throw NotificationOrderingBarrier()
                }
            }.toMutableList()
            diagnostics?.stage = "MLS_VERIFICATION"
            val verifications = mlsHandler.verificationUpdates()
            diagnostics?.stage = "LOAD_PROFILES"
            decoded += ReceivedPayload.Profiles(users.load(verifications.flatMap { it.identities.keys }.toSet()))
            decoded to verifications
        } catch (failure: KaliumSyncException) {
            if (deferrable && failure.coreFailureCause.canDeferNotification()) throw DeferredNotification(failure)
            throw failure
        }
        diagnostics?.stage = "PERSIST"
        return NotificationEffects(
            database = database,
            selfUserId = selfUserId,
            mlsEnabled = mls != null,
            options = options,
            deleteFile = deleteFile,
            serverConfigLinks = serverConfigLinks,
        ).persist(decoded, verifications)
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod", "LongParameterList")
    private suspend fun decode(
        eventId: String,
        payload: List<EventContentDTO>,
        mlsHandler: ReceivedMLSHandler,
        users: MembershipUserLoader,
        conversations: ReceivedConversationHandler,
        oneOnOnes: ReceivedOneOnOneHandler,
        configuration: ReceivedMLSConfigurationHandler,
        proteusContext: ProteusCoreCryptoContext? = null,
        mlsContext: MlsCoreCryptoContext? = null,
        onDecoded: (List<ReceivedPayload>) -> Unit = {},
    ): List<ReceivedPayload> = payload.flatMapIndexed { index, content ->
        currentCoroutineContext().ensureActive()
        diagnostics?.decoding(content)
        // These events get the payload's system message ID here and the event ID in the app; they differ from the second payload on.
        val mappedId = when (content) {
            is EventContentDTO.Conversation.NewConversationDTO,
            is EventContentDTO.Conversation.NewMeetingConversationDTO,
            is EventContentDTO.Conversation.MemberUpdateDTO,
            is EventContentDTO.Conversation.SystemMemberUpdateDTO,
            is EventContentDTO.Conversation.DeletedConversationDTO,
            is EventContentDTO.Conversation.SystemDeletedConversationDTO,
            is EventContentDTO.Conversation.DeletedMeetingConversationDTO,
            is EventContentDTO.Conversation.AccessUpdate,
            is EventContentDTO.Team.MemberLeave,
            is EventContentDTO.Federation -> metadataSystemMessageId(eventId, index)
            else -> eventId
        }
        // The app refreshes the user's clients before it updates conversations and writes the notices.
        // Hand off before mapping, which would reject a malformed user ID the app is left to judge.
        if (content is EventContentDTO.User.LegalHoldEnabledDTO || content is EventContentDTO.User.LegalHoldDisabledDTO) {
            throw NotificationAppHandoff(NotificationAppWork.LEGAL_HOLD)
        }
        val event = fromEventContentDTO(selfUserId, mappedId, content, index)
        val metadataId = when (event) {
            is Event.Conversation.RenamedConversation,
            is Event.Conversation.ConversationReceiptMode,
            is Event.Conversation.ConversationMessageTimer,
            is Event.Conversation.MemberLeave,
            is Event.Conversation.AdminlessDeleteReminder,
            is Event.Conversation.MemberChanged.MemberMutedStatusChanged,
            is Event.Conversation.MemberChanged.MemberArchivedStatusChanged -> event.conversationId
            else -> null
        }
        val requiredMetadata = if (metadataId == null) emptyList() else {
            diagnostics?.stage = "EVENT_FETCH_CONVERSATION"
            conversations.fetchMissingConversation(metadataId, mlsContext)
                ?: return@flatMapIndexed emptyList()
        }
        val decoded = requiredMetadata + when (event) {
            is Event.Conversation.NewConversation ->
                conversations.create(event) + oneOnOnes.resolve(event.conversationId, metadataSystemMessageId(eventId, index), mlsContext)
            is Event.Conversation.MLSWelcome -> {
                val id = event.conversationId
                diagnostics?.stage = "WELCOME_FETCH_CONVERSATION"
                val metadata = conversations.fetchForWelcome(id, mlsHandler.hasJoined(id))
                    ?: return@flatMapIndexed emptyList()
                val payloadId = metadataSystemMessageId(eventId, index)
                // The handler reads the Welcome's time, which the event does not carry.
                val welcome = content as EventContentDTO.Conversation.MLSWelcomeDTO
                val welcomed = mlsHandler.welcome(checkNotNull(mlsContext), welcome, payloadId) {
                    oneOnOnes.resolve(id, payloadId, mlsContext)
                }
                metadata + (welcomed ?: listOf(ReceivedPayload.JoinPendingMLSConversations))
            }
            is Event.Conversation.NewMessage -> {
                // The event does not carry the recipient client.
                val recipient = (content as EventContentDTO.Conversation.NewMessageDTO).data.recipient
                check(recipient == clientId) { "Notification belongs to another client" }
                val result = unpacker.unpackProteusMessage(checkNotNull(proteusContext), event) { it }
                when (result) {
                    is Either.Right -> listOf(ReceivedPayload.Application(result.value))
                    is Either.Left -> if (
                        ProteusMessageFailureHandler.handleFailure(result.value) == ProteusMessageFailureResolution.Ignore
                    ) {
                        emptyList()
                    } else listOf(receivedProteusDecryptionFailure(event, result.value, selfUserId))
                }
            }
            is Event.Conversation.NewMLSMessage -> {
                diagnostics?.stage = "MLS_FETCH_CONVERSATION"
                val context = checkNotNull(mlsContext)
                val metadata = conversations.fetchMissingConversation(event.conversationId, context)
                    ?: return@flatMapIndexed emptyList()
                metadata + mlsHandler.decrypt(context, event, metadataSystemMessageId(eventId, index))
            }
            is Event.Conversation.DeletedConversation -> listOf(ReceivedPayload.Deletion(event))
            is Event.Conversation.MLSReset -> listOf(mlsHandler.reset(checkNotNull(mlsContext), event))
            is Event.Conversation.ConversationProtocol ->
                conversations.updateProtocol(event, metadataSystemMessageId(eventId, index), mlsContext)
            is Event.Conversation.MemberJoin -> {
                diagnostics?.stage = "JOIN_REFRESH_CONVERSATION"
                val metadata = conversations.refreshForJoin(event.conversationId, mlsContext)
                    ?: return@flatMapIndexed emptyList()
                checkNotNull(
                    conversations.conversation(event.conversationId)
                ) { "Conversation must already exist" }
                mlsHandler.join(event)
                metadata + ReceivedPayload.Membership(event, users.load(event.members.map { it.id }.toSet()))
            }
            is Event.Conversation.MemberLeave -> {
                val profiles = users.load(event.removedList.toSet())
                mlsHandler.leave(mlsContext, event)
                listOf(ReceivedPayload.Membership(event, profiles))
            }
            // Like the app, only the self user's request is stored, for the app's request dialog.
            is Event.User.LegalHoldRequest ->
                if (event.userId != selfUserId) emptyList()
                else listOf(ReceivedPayload.LegalHoldRequest(event.clientId.value, event.lastPreKey.id, event.lastPreKey.key))
            // Handed off before mapping above.
            is Event.User.LegalHoldEnabled,
            is Event.User.LegalHoldDisabled -> throw NotificationAppHandoff(NotificationAppWork.LEGAL_HOLD)
            // Match the app event mapper: an event type introduced by a newer backend is
            // acknowledged without effects so it cannot hold up later supported events.
            is Event.Unknown -> emptyList()
            // Typing is transient app UI state; it must not hold up durable receiving.
            is Event.Conversation.TypingIndicator -> emptyList()
            is Event.Conversation.AccessUpdate,
            is Event.Conversation.CodeUpdated,
            is Event.Conversation.CodeDeleted,
            is Event.Conversation.ConversationChannelAddPermission,
            is Event.Conversation.RenamedConversation,
            is Event.Conversation.ConversationReceiptMode,
            is Event.Conversation.ConversationMessageTimer,
            is Event.Conversation.AdminlessDeleteReminder,
            is Event.Conversation.MemberChanged.MemberMutedStatusChanged,
            is Event.Conversation.MemberChanged.MemberArchivedStatusChanged -> listOf(ReceivedPayload.Metadata(event))
            is Event.Conversation.MemberChanged.MemberChangedRole -> {
                diagnostics?.stage = "EVENT_FETCH_CONVERSATION"
                val metadata = conversations.fetchMissingConversation(event.conversationId, mlsContext)
                    ?: return@flatMapIndexed emptyList()
                // Compare the old role before the fetched member list is persisted.
                listOf(ReceivedPayload.MemberRole(event, (metadata.singleOrNull() as? ReceivedPayload.Creation)?.creation))
            }
            is Event.Conversation.MemberChanged.IgnoredMemberChanged -> emptyList()
            is Event.User.Update -> {
                users.update(event)
                listOf(ReceivedPayload.UserUpdate(event))
            }
            is Event.User.NewClient ->
                if (event.client.id.value == clientId) emptyList() else listOf(ReceivedPayload.NewClient(event.client))
            is Event.User.NewConnection -> {
                val connection = event.connection.toEntity()
                val peer = event.connection.qualifiedToId
                val id = metadataSystemMessageId(eventId, index)
                val profiles = users.connectionPeer(peer)
                val lifecycle = when (connection.status) {
                    com.wire.kalium.persistence.dao.ConnectionEntity.State.PENDING -> {
                        conversations.pendingConnection(connection)
                        emptyList()
                    }
                    com.wire.kalium.persistence.dao.ConnectionEntity.State.SENT ->
                        conversations.sentConnection(connection.qualifiedConversationId.toModel(), mlsContext)
                    com.wire.kalium.persistence.dao.ConnectionEntity.State.ACCEPTED -> {
                        conversations.acceptedConnection(connection)
                        oneOnOnes.resolvePeer(peer, id, mlsContext)
                    }
                    else -> emptyList()
                }
                listOf(ReceivedPayload.Connection(connection, profiles)) + lifecycle
            }
            is Event.User.SessionRefreshSuggested -> {
                checkNotNull(sessionRefresh) { "Session refresh requires owned authenticated transport" }
                    .handle(event).orThrow()
                emptyList()
            }
            is Event.User.ClientRemove -> {
                check(event.clientId.value != clientId) { "Current-client removal requires account invalidation" }
                emptyList()
            }
            is Event.User.UserDelete -> {
                check(event.userId != selfUserId) { "Self-account deletion requires account invalidation" }
                users.markDeleted(event.userId)
                listOf(ReceivedPayload.UserDeleted(event.userId))
            }
            is Event.Team.MemberJoin -> listOf(ReceivedPayload.Profiles(users.load(setOf(UserId(event.memberId, selfUserId.domain)))))
            is Event.Team.MemberLeave -> {
                users.markDeleted(UserId(event.memberId, selfUserId.domain))
                listOf(ReceivedPayload.TeamLeave(event))
            }
            is Event.Federation -> listOf(ReceivedPayload.Federation(event))
            is Event.Meeting.Create -> fetchReceivedMeeting(event.meetingId.toApi(), meetingApi, users)
            is Event.Meeting.Update -> fetchReceivedMeeting(event.meetingId.toApi(), meetingApi, users, event)
            is Event.Meeting.MemberAdd -> fetchReceivedMeeting(event.meetingId.toApi(), meetingApi, users, event)
            is Event.Meeting.Delete -> listOf(ReceivedPayload.MeetingDelete(event))
            is Event.UserProperty -> listOf(ReceivedPayload.UserProperty(event))
            is Event.FeatureConfig.UnknownFeatureUpdated -> return@flatMapIndexed emptyList()
            is Event.FeatureConfig.MLSUpdated -> listOf(configuration.handle(event, metadataSystemMessageId(eventId, index), mlsContext))
            is Event.FeatureConfig.MLSMigrationUpdated ->
                listOf(configuration.handle(event, metadataSystemMessageId(eventId, index), mlsContext))
            is Event.FeatureConfig -> listOf(ReceivedPayload.Configuration(event))
        }
        onDecoded(decoded)
        decoded
    }

    private companion object {
        private const val DEFERRED_RETRY_MILLIS = 30_000L
    }
}
