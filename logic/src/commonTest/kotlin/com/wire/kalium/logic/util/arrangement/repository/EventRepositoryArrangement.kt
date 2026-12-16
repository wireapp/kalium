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
package com.wire.kalium.logic.util.arrangement.repository

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.event.EventRepository
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any as mokkeryAny
import dev.mokkery.mock as mokkeryMock
import dev.mokkery.matcher.any
import dev.mokkery.everySuspend
import dev.mokkery.MockMode
import dev.mokkery.mock

internal interface EventRepositoryArrangement {
    val eventRepository: EventRepository

    suspend fun withOldestEventIdReturning(result: Either<CoreFailure, String>)

    suspend fun withClearLastEventIdReturning(result: Either<StorageFailure, Unit>)

    suspend fun withFetchMostRecentEventReturning(result: Either<CoreFailure, String>)

    suspend fun withLastSavedEventIdReturning(result: Either<StorageFailure, String>)

    suspend fun withUpdateLastSavedEventIdReturning(result: Either<StorageFailure, Unit>)

    suspend fun withUpdateLastProcessedEventIdReturning(result: Either<StorageFailure, Unit>)

    suspend fun withRecentEmptyNotificationStreamMarker(result: Boolean)

    suspend fun withEmptyNotificationStreamMarker(result: Either<StorageFailure, Boolean>)

    suspend fun withMarkNotificationStreamEmptyReturning(result: Either<StorageFailure, Unit>)
}

internal class EventRepositoryArrangementMokkeryImpl : EventRepositoryArrangement {

    override val eventRepository: EventRepository = mokkeryMock()

    override suspend fun withOldestEventIdReturning(result: Either<CoreFailure, String>) {
        everySuspend {
            eventRepository.fetchOldestAvailableEventId()
        } returns result
    }

    override suspend fun withClearLastEventIdReturning(result: Either<StorageFailure, Unit>) {
        everySuspend {
            eventRepository.clearLastSavedEventId()
        } returns result
    }

    override suspend fun withFetchMostRecentEventReturning(result: Either<CoreFailure, String>) {
        everySuspend {
            eventRepository.fetchMostRecentEventId()
        } returns result
    }

    override suspend fun withLastSavedEventIdReturning(result: Either<StorageFailure, String>) {
        everySuspend {
            eventRepository.lastSavedEventId()
        } returns result
    }

    override suspend fun withUpdateLastSavedEventIdReturning(result: Either<StorageFailure, Unit>) {
        everySuspend {
            eventRepository.updateLastSavedEventId(mokkeryAny())
        } returns result
    }

    override suspend fun withUpdateLastProcessedEventIdReturning(result: Either<StorageFailure, Unit>) {
        everySuspend {
            eventRepository.setEventAsProcessed(mokkeryAny())
        } returns result
    }

    override suspend fun withRecentEmptyNotificationStreamMarker(result: Boolean) {
        everySuspend {
            eventRepository.hasRecentEmptyNotificationStreamMarker(mokkeryAny())
        } returns result
    }

    override suspend fun withEmptyNotificationStreamMarker(result: Either<StorageFailure, Boolean>) {
        everySuspend {
            eventRepository.hasEmptyNotificationStreamMarker()
        } returns result
    }

    override suspend fun withMarkNotificationStreamEmptyReturning(result: Either<StorageFailure, Unit>) {
        everySuspend {
            eventRepository.markNotificationStreamEmpty(mokkeryAny())
        } returns result
    }
}

internal class EventRepositoryArrangementImpl : EventRepositoryArrangement {

    override val eventRepository = mock<EventRepository>(mode = MockMode.autoUnit)

    override suspend fun withOldestEventIdReturning(result: Either<CoreFailure, String>) {
        everySuspend {
            eventRepository.fetchOldestAvailableEventId()
        }.returns(result)
    }

    override suspend fun withClearLastEventIdReturning(result: Either<StorageFailure, Unit>) {
        everySuspend {
            eventRepository.clearLastSavedEventId()
        }.returns(result)
    }

    override suspend fun withFetchMostRecentEventReturning(result: Either<CoreFailure, String>) {
        everySuspend {
            eventRepository.fetchMostRecentEventId()
        }.returns(result)
    }

    override suspend fun withLastSavedEventIdReturning(result: Either<StorageFailure, String>) {
        everySuspend {
            eventRepository.lastSavedEventId()
        }.returns(result)
    }

    override suspend fun withUpdateLastSavedEventIdReturning(result: Either<StorageFailure, Unit>) {
        everySuspend {
            eventRepository.updateLastSavedEventId(any())
        }.returns(result)
    }

    override suspend fun withUpdateLastProcessedEventIdReturning(result: Either<StorageFailure, Unit>) {
        everySuspend {
            eventRepository.setEventAsProcessed(any())
        }.returns(result)
    }

    override suspend fun withRecentEmptyNotificationStreamMarker(result: Boolean) {
        everySuspend {
            eventRepository.hasRecentEmptyNotificationStreamMarker(any())
        } returns result
    }

    override suspend fun withEmptyNotificationStreamMarker(result: Either<StorageFailure, Boolean>) {
        everySuspend {
            eventRepository.hasEmptyNotificationStreamMarker()
        } returns result
    }

    override suspend fun withMarkNotificationStreamEmptyReturning(result: Either<StorageFailure, Unit>) {
        everySuspend {
            eventRepository.markNotificationStreamEmpty(any())
        } returns result
    }
}
