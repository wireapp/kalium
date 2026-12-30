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

import kotlinx.coroutines.flow.Flow

interface EventDAO {
    companion object {
        const val DEFAULT_UNPROCESSED_EVENTS_LIMIT = 500L
    }

    fun observeEvents(fromIdExclusive: Long): Flow<List<EventEntity>>
    suspend fun insertEvents(events: List<NewEventEntity>)

    /** App REST page persistence, including its last nontransient cursor, in one transaction. */
    suspend fun storeFetchedPage(events: List<NewEventEntity>)

    suspend fun deleteProcessedEventsBefore(id: Long)
    suspend fun deleteAllProcessedEvents()
    suspend fun getEventById(id: String): EventEntity?
    suspend fun markEventAsProcessed(eventId: String)
    fun observeUnprocessedEvents(limit: Long = DEFAULT_UNPROCESSED_EVENTS_LIMIT): Flow<List<EventEntity>>

    /**
     * Emit additions to the first [limit] pending events. An empty emission means the queue has drained.
     * Each collection starts at the oldest unprocessed event, including after cancellation.
     */
    fun observeNewUnprocessedEvents(limit: Long = DEFAULT_UNPROCESSED_EVENTS_LIMIT): Flow<List<EventEntity>>

    suspend fun setAllUnprocessedEventsAsPending()
    suspend fun deleteUnprocessedLiveEventsByIds(ids: List<String>)
    suspend fun markEventsAsProcessed(eventIds: List<String>)
}
