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
package com.wire.kalium.persistence.dao.event

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import app.cash.sqldelight.coroutines.asFlow
import com.wire.kalium.persistence.EventsQueries
import com.wire.kalium.persistence.MetadataQueries
import com.wire.kalium.persistence.db.ReadDispatcher
import com.wire.kalium.persistence.db.WriteDispatcher
import com.wire.kalium.persistence.util.mapToList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.withContext

class EventDAOImpl(
    private val eventsQueries: EventsQueries,
    private val metadataQueries: MetadataQueries,
    private val readDispatcher: ReadDispatcher,
    private val writeDispatcher: WriteDispatcher,
) : EventDAO {

    override fun observeEvents(fromIdExclusive: Long): Flow<List<EventEntity>> {
        return eventsQueries.selectAll(::mapEvent)
            .asFlow()
            .mapToList()
            .flowOn(readDispatcher.value)
    }

    override fun observeUnprocessedEvents(limit: Long): Flow<List<EventEntity>> {
        return eventsQueries.selectUnprocessedEvents(limit, ::mapEvent)
            .asFlow()
            .mapToList()
            .flowOn(readDispatcher.value)
    }

    override fun observeNewUnprocessedEvents(limit: Long): Flow<List<EventEntity>> = flow {
        require(limit > 0)
        var lastEventId: String? = null
        val pages = eventsQueries.selectUnprocessedEvents(limit, ::mapEvent).asFlow()
            .transform { pending ->
                val cursor = lastEventId
                val page = if (cursor == null) {
                    pending.awaitAsList()
                } else {
                    eventsQueries.selectNewUnprocessedEvents(limit, cursor, ::mapEvent).awaitAsList()
                }

                // An unchanged nonempty window must not tell sync that the queue is empty.
                if (page.isNotEmpty() || cursor == null || !eventsQueries.hasUnprocessedEvents().awaitAsOne()) {
                    lastEventId = page.lastOrNull()?.eventId
                    emit(page)
                }
            }
            .flowOn(readDispatcher.value)
        emitAll(pages)
    }

    override suspend fun deleteUnprocessedLiveEventsByIds(ids: List<String>) {
        withContext(writeDispatcher.value) {
            eventsQueries.deleteUnprocessedLiveEventsByIds(ids)
        }
    }

    override suspend fun insertEvents(events: List<NewEventEntity>) {
        withContext(writeDispatcher.value) {
            eventsQueries.transaction {
                events.forEach { event ->
                    eventsQueries.insertOrIgnoreEvent(
                        event_id = event.eventId,
                        is_processed = 0,
                        payload = event.payload,
                        is_live = if (event.isLive) 1L else 0L,
                        transient = event.transient
                    )
                }
            }
        }
    }

    override suspend fun storeFetchedPage(events: List<NewEventEntity>) = withContext(writeDispatcher.value) {
        require(events.none { it.isLive })
        // Preserve the app's existing null-payload policy and overlap behavior.
        val stored = events.filter { it.payload != null }
        eventsQueries.transaction {
            eventsQueries.deleteUnprocessedLiveEventsByIds(stored.map { it.eventId })
            stored.forEach { event ->
                eventsQueries.insertOrIgnoreEvent(event.eventId, 0, event.payload, 0, event.transient)
            }
            events.lastOrNull { !it.transient }?.let {
                metadataQueries.insertValue(NotificationEventStore.FETCH_CURSOR_KEY, it.eventId)
            }
        }
    }

    override suspend fun deleteProcessedEventsBefore(id: Long) {
        withContext(writeDispatcher.value) {
            eventsQueries.deleteProcessedEventsBefore(id)
        }
    }

    override suspend fun deleteAllProcessedEvents() {
        withContext(writeDispatcher.value) {
            eventsQueries.deleteAllProcessedEvents()
        }
    }

    override suspend fun getEventById(id: String): EventEntity? {
        return withContext(readDispatcher.value) {
            eventsQueries.getById(id, ::mapEvent)
                .awaitAsOneOrNull()
        }
    }

    override suspend fun markEventAsProcessed(
        eventId: String,
    ) {
        withContext(writeDispatcher.value) {
            eventsQueries.markEventAsProcessed(eventId)
        }
    }

    override suspend fun markEventsAsProcessed(
        eventIds: List<String>,
    ) {
        withContext(writeDispatcher.value) {
            eventsQueries.transaction {
                eventIds.forEach { eventId ->
                    eventsQueries.markEventAsProcessed(eventId)
                }
            }
        }
    }

    override suspend fun setAllUnprocessedEventsAsPending() {
        withContext(writeDispatcher.value) {
            eventsQueries.setAllUnprocessedEventsAsPending()
        }
    }

    @Suppress("LongParameterList")
    private fun mapEvent(
        id: Long,
        eventId: String,
        isProcessed: Long,
        payload: String?,
        transient: Boolean,
        isLive: Long
    ): EventEntity {
        return EventEntity(
            id = id,
            eventId = eventId,
            isProcessed = isProcessed != 0L,
            payload = payload,
            isLive = isLive != 0L,
            transient = transient
        )
    }
}
