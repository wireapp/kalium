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

package com.wire.kalium.logic.sync.incremental

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logger.KaliumLogger.Companion.ApplicationFlow.SYNC
import com.wire.kalium.logger.obfuscateId
import com.wire.kalium.logic.data.event.EventEnvelope
import com.wire.kalium.logic.data.event.EventRepository
import com.wire.kalium.logic.sync.KaliumSyncException
import com.wire.kalium.logic.util.ServerTimeHandler
import com.wire.kalium.logic.util.ServerTimeHandlerImpl
import com.wire.kalium.network.api.base.authenticated.notification.WebSocketEvent
import com.wire.kalium.network.exceptions.KaliumException
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.errors.IOException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.cancellable
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.toInstant

/**
 * Responsible for fetching events from a remote source, orchestrating between events missed since
 * the last time we gathered events and new events being received in real time.
 */
internal interface EventGatherer {

    /**
     * Fetches events from remote sources, handling websocket opening and duplication of events from multiple sources.
     * - Opens Websocket
     * - Fetches missed events since last time online
     * - Emits missed events
     * - Updates status to Online
     * - Emits Websocket events as they come, omitting duplications.
     *
     */
    suspend fun gatherEvents(): Flow<EventEnvelope>

    val currentSource: StateFlow<EventSource>
}

internal class EventGathererImpl(
    private val eventRepository: EventRepository,
    private val serverTimeHandler: ServerTimeHandler = ServerTimeHandlerImpl(),
    private val clock: Clock = Clock.System,
    logger: KaliumLogger = kaliumLogger,
) : EventGatherer {

    private val _currentSource = MutableStateFlow(EventSource.PENDING)
    // TODO: Refactor so currentSource is emitted through the gatherEvents flow, instead of having two separated flows
    override val currentSource: StateFlow<EventSource> get() = _currentSource.asStateFlow()

    private val offlineEventBuffer = EventProcessingHistory()

    // Set when gathering starts without a last processed event ID because the notification stream was empty.
    private var emptyNotificationStreamConnectingAt: Instant? = null
    private val logger = logger.withFeatureId(SYNC)

    override suspend fun gatherEvents(): Flow<EventEnvelope> = flow {
        offlineEventBuffer.clear()
        _currentSource.value = EventSource.PENDING
        emptyNotificationStreamConnectingAt = null
        try {
            liveEventsFromLastProcessedEvent().onSuccess { webSocketEventFlow ->
                emitEvents(webSocketEventFlow)
            }.onFailure {
                // throw so it is handled by coroutineExceptionHandler
                throw KaliumSyncException("Failure when gathering events", it)
            }
        } finally {
            // When it ends or fails (e.g. the websocket closed), reset source back to PENDING,
            // so the next attempt doesn't start from a stale LIVE.
            _currentSource.value = EventSource.PENDING
        }
    }

    private suspend fun liveEventsFromLastProcessedEvent(): Either<CoreFailure, Flow<WebSocketEvent<EventEnvelope>>> =
        eventRepository.lastProcessedEventId().fold({ failure ->
            when {
                failure !is StorageFailure.DataNotFound -> Either.Left(failure)
                eventRepository.hasRecentEmptyNotificationStreamMarker(clock.now()) -> {
                    // Pending events are fetched from the beginning of the stream.
                    emptyNotificationStreamConnectingAt = clock.now()
                    eventRepository.liveEvents()
                }
                // last processed event ID not found, perform slow sync again to get it
                else -> Either.Left(CoreFailure.SyncEventOrClientNotFound)
            }
        }, {
            eventRepository.liveEvents()
        })

    /**
     * If the pending events still provide no cursor, the marker is refreshed so its age measures
     * time spent offline, not time since the last slow sync.
     */
    private suspend fun refreshEmptyNotificationStreamMarkerIfNeeded() {
        val connectingAt = emptyNotificationStreamConnectingAt ?: return
        emptyNotificationStreamConnectingAt = null
        val hasNoCursor = eventRepository.lastProcessedEventId().fold({ it is StorageFailure.DataNotFound }, { false })
        if (hasNoCursor) {
            eventRepository.markNotificationStreamEmpty(connectingAt)
                .onFailure { logger.w("Unable to refresh the empty notification stream marker: $it") }
        }
    }

    private suspend fun FlowCollector<EventEnvelope>.emitEvents(
        webSocketEventFlow: Flow<WebSocketEvent<EventEnvelope>>
    ) = webSocketEventFlow
        .buffer(Channel.UNLIMITED)
        .distinctUntilChanged()
        .cancellable()
        .collect { handleWebsocketEvent(it) }

    private suspend fun FlowCollector<EventEnvelope>.handleWebsocketEvent(
        webSocketEvent: WebSocketEvent<EventEnvelope>
    ) = when (webSocketEvent) {
        is WebSocketEvent.Open -> onWebSocketOpen()
        is WebSocketEvent.BinaryPayloadReceived -> onWebSocketEventReceived(webSocketEvent)
        is WebSocketEvent.Close -> handleWebSocketClosure(webSocketEvent)
        is WebSocketEvent.NonBinaryPayloadReceived -> logger.w("Non binary event received on Websocket")
    }

    @Suppress("ThrowsCount")
    private fun handleWebSocketClosure(webSocketEvent: WebSocketEvent.Close<EventEnvelope>): Nothing =
        when (val cause = webSocketEvent.cause) {
            null -> {
                logger.i("Websocket closed normally, will retry to keep connection alive")
                throw KaliumSyncException("Websocket closed normally", CoreFailure.Unknown(null))
            }

            is IOException ->
                throw KaliumSyncException("Websocket disconnected", NetworkFailure.NoNetworkConnection(cause))

            else ->
                throw KaliumSyncException("Unknown Websocket error: $cause, message: ${cause.message}", CoreFailure.Unknown(cause))
        }

    private suspend fun FlowCollector<EventEnvelope>.onWebSocketEventReceived(
        webSocketEvent: WebSocketEvent.BinaryPayloadReceived<EventEnvelope>
    ) {
        logger.i("Websocket Received binary payload")
        val envelope = webSocketEvent.payload
        val obfuscatedId = envelope.event.id.obfuscateId()
        if (offlineEventBuffer.contains(envelope.event)) {
            if (offlineEventBuffer.clearHistoryIfLastEventEquals(envelope.event)) {
                // Really live
                logger.d("Removed most recent event from offlineEventBuffer: '$obfuscatedId'")
            } else {
                // Really live
                logger.d("Removing event from offlineEventBuffer: $obfuscatedId")
                offlineEventBuffer.remove(envelope.event)
            }
            logger
                .d("Skipping emit of event from WebSocket because already emitted as offline event $obfuscatedId")
        } else {
            logger.d("Event never seen before $obfuscatedId - We are live")
            emit(envelope)
        }
    }

    private suspend fun FlowCollector<EventEnvelope>.onWebSocketOpen() {
        logger.i("Websocket Open")
        handleTimeDrift()
        eventRepository
            .pendingEvents()
            .onEach { result ->
                result.onFailure(::throwPendingEventException)
            }
            .filterIsInstance<Either.Right<EventEnvelope>>()
            .map { offlineEvent -> offlineEvent.value }
            .collect {
                logger.i("Collecting offline event: ${it.event.id.obfuscateId()}")
                offlineEventBuffer.add(it.event)
                emit(it)
            }
        logger.i("Offline events collection finished. Collecting Live events.")
        refreshEmptyNotificationStreamMarkerIfNeeded()
        _currentSource.value = EventSource.LIVE
    }

    private suspend fun handleTimeDrift() {
        eventRepository.fetchServerTime()?.let {
            serverTimeHandler.computeTimeOffset(it.toInstant().epochSeconds)
        }
    }

    private fun throwPendingEventException(failure: CoreFailure) {
        val networkCause = (failure as? NetworkFailure.ServerMiscommunication)?.rootCause
        val isEventNotFound = networkCause is KaliumException.InvalidRequestError
                && networkCause.errorResponse.code == HttpStatusCode.NotFound.value
        throw KaliumSyncException(
            message = "Failure to fetch pending events, aborting Incremental Sync",
            coreFailureCause = if (isEventNotFound) CoreFailure.SyncEventOrClientNotFound else failure
        )
    }
}
