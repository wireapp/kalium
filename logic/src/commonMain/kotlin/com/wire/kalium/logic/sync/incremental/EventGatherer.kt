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
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logger.KaliumLogger.Companion.ApplicationFlow.SYNC
import com.wire.kalium.logic.data.client.IsClientAsyncNotificationsCapableProvider
import com.wire.kalium.logic.data.event.EventRepository
import com.wire.kalium.logic.sync.KaliumSyncException
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.OptionalBinding
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.cancellable
import kotlinx.coroutines.flow.flatMapConcat
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.transform
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Orchestrates the reception of events from remote sources,
 * coordinating between historical (pending) and real-time (live) event delivery modes.
 *
 * In environments with async notifications enabled, it emits only real-time events from WebSocket.
 * In legacy environments, it first fetches pending events and then transitions to live updates.
 *
 */
internal interface EventGatherer {

    /**
     * Establishes a WebSocket connection and starts receiving events in real time.
     * Waits until an initial connection is established before starting
     * to emit all unprocessed events stored locally.
     *
     * This flow is hot and updated based on the internal event trigger mechanism.
     *
     * Once the local event storage is exhausted, it will emit [EventStreamData.IsUpToDate], signaling
     * that the app is up-to-date with the remote sources.
     */
    suspend fun gatherEvents(): Flow<EventStreamData>

}

@Inject
internal class EventGathererImpl(
    private val isClientAsyncNotificationsCapableProvider: IsClientAsyncNotificationsCapableProvider,
    private val eventRepository: EventRepository,
    @OptionalBinding private val clock: Clock = Clock.System,
    logger: KaliumLogger = kaliumLogger,
) : EventGatherer {

    private val logger = logger.withFeatureId(SYNC)

    @OptIn(ExperimentalCoroutinesApi::class)
    override suspend fun gatherEvents(): Flow<EventStreamData> {
        var hasEmitted = false

        // TODO(refactor): stop emitting Unit, emit status of the underlying event fetching for clarity
        return receiveEventsFromRemoteAndInsertIntoLocalStorage().transform { syncPhase ->
            if (syncPhase == IncrementalSyncPhase.CatchingUp || hasEmitted) return@transform
            hasEmitted = true
            emit(Unit)
        }.flatMapConcat { eventRepository.observeEvents() }.onEach { events ->
            logger.d("$TAG gathering ${events.size} events")
        }.map { events ->
            if (events.isEmpty()) {
                EventStreamData.IsUpToDate
            } else {
                EventStreamData.NewEvents(events)
            }
        }
    }

    private suspend fun receiveEventsFromRemoteAndInsertIntoLocalStorage(): Flow<IncrementalSyncPhase> = flow {
        /**
         * Fetches and saves live events and pending based on whether the client supports async notifications.
         * Throws [KaliumSyncException] if event retrieval fails.
         */
        val isAsyncNotifications = isClientAsyncNotificationsCapableProvider.isClientAsyncNotificationsCapable()
        fetchEventFlow(isAsyncNotifications)
            .onSuccess { emitEvents(it) }
            .onFailure { throw KaliumSyncException("Failure when receiving events", it) }
    }

    /**
     * Retrieves the event flow based on async notification capability.
     */
    private suspend fun fetchEventFlow(isAsyncNotifications: Boolean) = if (isAsyncNotifications) {
        eventRepository.liveEvents()
    } else {
        // in the old system we fetch pending events from the notification stream based on last saved event id
        eventRepository.lastSavedEventId().fold({ failure ->
            when {
                failure !is StorageFailure.DataNotFound -> Either.Left(failure)
                eventRepository.hasRecentEmptyNotificationStreamMarker(clock.now()) -> liveEventsFromEmptyNotificationStream()
                // last saved event ID not found, perform slow sync again to get it
                else -> Either.Left(CoreFailure.SyncEventOrClientNotFound)
            }
        }, {
            eventRepository.liveEvents()
        })
    }

    /**
     * Pending events are fetched from the beginning of the stream. If they still provide no cursor, the marker
     * is refreshed so its age measures time spent offline, not time since the last slow sync.
     */
    private suspend fun liveEventsFromEmptyNotificationStream(): Either<CoreFailure, Flow<IncrementalSyncPhase>> {
        val connectingAt = clock.now()
        var hasRefreshedMarker = false
        return eventRepository.liveEvents().map { phases ->
            phases.onEach { phase ->
                if (phase == IncrementalSyncPhase.ReadyToProcess && !hasRefreshedMarker) {
                    hasRefreshedMarker = true
                    refreshEmptyNotificationStreamMarker(connectingAt)
                }
            }
        }
    }

    private suspend fun refreshEmptyNotificationStreamMarker(connectingAt: Instant) {
        val hasNoCursor = eventRepository.lastSavedEventId().fold({ it is StorageFailure.DataNotFound }, { false })
        if (hasNoCursor) {
            eventRepository.markNotificationStreamEmpty(connectingAt)
                .onFailure { logger.w("$TAG Unable to refresh the empty notification stream marker: $it") }
        }
    }

    private suspend fun FlowCollector<IncrementalSyncPhase>.emitEvents(
        webSocketEventFlow: Flow<IncrementalSyncPhase>
    ) = webSocketEventFlow
        .buffer(Channel.UNLIMITED)
        .cancellable()
        .collect { emit(it) }

    companion object {
        const val TAG = "[EventGatherer]"
    }
}
