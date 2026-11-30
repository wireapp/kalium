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

import app.cash.turbine.test
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.client.IsClientAsyncNotificationsCapableProvider
import com.wire.kalium.logic.data.event.EventEnvelope
import com.wire.kalium.logic.data.event.EventRepository
import com.wire.kalium.logic.framework.TestEvent
import com.wire.kalium.logic.framework.TestEvent.wrapInEnvelope
import com.wire.kalium.logic.sync.KaliumSyncException
import com.wire.kalium.logic.sync.incremental.EventGathererTest.Arrangement.Companion.testScope
import com.wire.kalium.logic.test_util.TestKaliumDispatcher
import com.wire.kalium.logic.util.ServerTimeHandler
import com.wire.kalium.network.api.base.authenticated.notification.WebSocketEvent
import dev.mokkery.answering.returns
import dev.mokkery.answering.sequentiallyReturns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verify
import dev.mokkery.verifySuspend
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertIs
import kotlin.time.Clock
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class EventGathererTest {

    @Test
    fun givenSomeEvents_whenGathering_thenShouldReceiveEvents() = runTest(testScope) {
        val event = TestEvent.memberJoin().wrapInEnvelope()
        val eventList = listOf(event)
        val localEventsFlow = flowOf(listOf(event))

        val (_, eventGatherer) = Arrangement()
            .withLocalEventsReturning(localEventsFlow)
            .withLastEventIdReturning(Either.Right("lastEventId"))
            .withLiveEventsReturning(Either.Right(flowOf(IncrementalSyncPhase.ReadyToProcess)))
            .arrange()

        eventGatherer.gatherEvents().test {
            val firstItem = awaitItem()
            assertIs<EventStreamData.NewEvents>(firstItem)
            assertContentEquals(eventList, firstItem.eventList)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenNoMoreEvents_whenGathering_thenShouldReceiveUpToDate() = runTest(testScope) {
        val webSocketEventFlow = channelFlow<List<EventEnvelope>> {
            send(listOf())
            awaitCancellation()
        }

        val (_, eventGatherer) = Arrangement()
            .withLocalEventsReturning(webSocketEventFlow)
            .withLastEventIdReturning(Either.Right("lastEventId"))
            .withLiveEventsReturning(Either.Right(flowOf(IncrementalSyncPhase.ReadyToProcess)))
            .arrange()

        eventGatherer.gatherEvents().test {
            val item = awaitItem()
            assertIs<EventStreamData.IsUpToDate>(item)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenNoMoreEvents_whenGathering_thenShouldReceiveUpToDateOnlyAfterWebsocketIsConnected() = runTest(testScope) {
        val localEvents = flowOf<List<EventEnvelope>>(listOf())
        val websocketEvents = Channel<IncrementalSyncPhase>(capacity = Channel.UNLIMITED)

        val (_, eventGatherer) = Arrangement()
            .withLocalEventsReturning(localEvents)
            .withLastEventIdReturning(Either.Right("lastEventId"))
            .withLiveEventsReturning(Either.Right(websocketEvents.consumeAsFlow()))
            .arrange()

        eventGatherer.gatherEvents().test {
            expectNoEvents()
            websocketEvents.send(IncrementalSyncPhase.ReadyToProcess)
            assertIs<EventStreamData.IsUpToDate>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

//     @Test
//     fun givenWebSocketOpensAndFetchingPendingEventsFail_whenGathering_thenGatheringShouldFailWithSyncException() = runTest(testScope) {
//         val liveEventsChannel = Channel<WebSocketEvent<EventVersion>>(capacity = Channel.UNLIMITED)
//
//         val failureCause = NetworkFailure.ServerMiscommunication(IOException())
//         val (_, eventGatherer) = Arrangement()
//             .withLastEventIdReturning(Either.Right("lastEventId"))
//             .withLiveEventsReturning(Either.Right(liveEventsChannel.consumeAsFlow()))
//             .withFetchServerTimeReturning(null)
//             .arrange()
//
//         eventGatherer.receiveEvents().test {
//             // Open Websocket should trigger fetching pending events
//             liveEventsChannel.send(WebSocketEvent.Open())
//             advanceUntilIdle()
//
//             val error = awaitError()
//             assertIs<KaliumSyncException>(error)
//             assertEquals(failureCause, error.coreFailureCause)
//             cancelAndIgnoreRemainingEvents()
//         }
//     }

//     @Test
//     fun givenWebSocketReceivesEventsAndFetchingPendingEventsFail_whenGathering_thenEventsShouldNotBeEmitted() = runTest(testScope) {
//         val liveEventsChannel = Channel<WebSocketEvent<EventVersion>>(capacity = Channel.UNLIMITED)
//
//         val failureCause = NetworkFailure.ServerMiscommunication(IOException())
//         val (_, eventGatherer) = Arrangement()
//             .withLastEventIdReturning(Either.Right("lastEventId"))
//             .withLiveEventsReturning(Either.Right(liveEventsChannel.receiveAsFlow()))
//             .withFetchServerTimeReturning(null)
//             .arrange()
//
//         eventGatherer.receiveEvents().test {
//             // Open Websocket should trigger fetching pending events
//             liveEventsChannel.send(WebSocketEvent.Open())
//             liveEventsChannel.send(WebSocketEvent.BinaryPayloadReceived(EventVersion.LEGACY))
//
//             advanceUntilIdle()
//
//             awaitError()
//             cancelAndIgnoreRemainingEvents()
//         }
//     }

    @Test
    fun givenWebSocketOpens_whenGatheringAndAsyncNotificationsCapable_thenShouldNotFetchLastEvent() = runTest(testScope) {
        val liveEventsChannel = Channel<WebSocketEvent<IncrementalSyncPhase>>(capacity = Channel.UNLIMITED)

        val (arrangement, eventGatherer) = Arrangement()
            .withIsClientAsyncNotificationsCapableReturning(true)
            .withLastEventIdReturning(Either.Right("lastEventId"))
            .withLiveEventsReturning(Either.Right(flowOf(IncrementalSyncPhase.CatchingUp)))
            .arrange()

        eventGatherer.gatherEvents().test {
            verify(VerifyMode.exactly(1)) {
                arrangement.isClientAsyncNotificationsCapableProvider.isClientAsyncNotificationsCapable()
            }

            advanceUntilIdle()

            // Open Websocket should trigger fetching pending events
            liveEventsChannel.send(WebSocketEvent.Open(shouldProcessPendingEvents = false))

            advanceUntilIdle()

            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.eventRepository.liveEvents()
            }

            verifySuspend(VerifyMode.not) {
                arrangement.eventRepository.lastSavedEventId()
            }

            verifySuspend(VerifyMode.not) {
                arrangement.serverTimeHandler.computeTimeOffset(any())
            }

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenNoLastSavedEventId_whenGettingReceiveEventsWithoutAsyncNotifications_thenReturnSyncEventOrClientNotFoundToRecover() =
        runTest(testScope) {
            val (_, eventGatherer) = Arrangement()
                .withIsClientAsyncNotificationsCapableReturning(false)
                .withLastEventIdReturning(Either.Right("lastEventId"))
                .withLastEventIdReturning(Either.Left(StorageFailure.DataNotFound))
                .arrange()

            eventGatherer.gatherEvents().test {
                advanceUntilIdle()
                awaitError().let {
                    assertIs<KaliumSyncException>(it).also {
                        assertIs<CoreFailure.SyncEventOrClientNotFound>(it.coreFailureCause)
                    }
                }
            }
        }

    @Test
    fun givenNoLastSavedEventIdAndRecentEmptyStreamMarker_whenGathering_thenShouldReceiveLiveEventsAndRefreshMarker() =
        runTest(testScope) {
            val (arrangement, eventGatherer) = Arrangement()
                .withLastEventIdReturning(Either.Left(StorageFailure.DataNotFound))
                .withRecentEmptyNotificationStreamMarker(true)
                .withMarkNotificationStreamEmptyReturning(Either.Right(Unit))
                .withLocalEventsReturning(flowOf(listOf()))
                .withLiveEventsReturning(Either.Right(flowOf(IncrementalSyncPhase.ReadyToProcess)))
                .arrange()

            eventGatherer.gatherEvents().test {
                assertIs<EventStreamData.IsUpToDate>(awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.eventRepository.liveEvents()
            }
            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.eventRepository.markNotificationStreamEmpty(Arrangement.NOW)
            }
        }

    @Test
    fun givenPendingEventsProvideCursor_whenConnectingFromEmptyStream_thenShouldNotRefreshMarker() = runTest(testScope) {
        val (arrangement, eventGatherer) = Arrangement()
            .withLastEventIdReturningSequentially(
                Either.Left(StorageFailure.DataNotFound),
                Either.Right("firstPendingEventId"),
            )
            .withRecentEmptyNotificationStreamMarker(true)
            .withLocalEventsReturning(flowOf(listOf()))
            .withLiveEventsReturning(Either.Right(flowOf(IncrementalSyncPhase.ReadyToProcess)))
            .arrange()

        eventGatherer.gatherEvents().test {
            assertIs<EventStreamData.IsUpToDate>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }

        verifySuspend(VerifyMode.not) {
            arrangement.eventRepository.markNotificationStreamEmpty(any())
        }
    }

    @Test
    fun givenSomeEventsThenNoEvents_whenGathering_thenUpToDateIsEmitted() = runTest {
        val event1 = TestEvent.memberJoin().wrapInEnvelope()

        val localEventsChannel = Channel<List<EventEnvelope>>(capacity = Channel.UNLIMITED)

        val (_, eventGatherer) = Arrangement()
            .withIsClientAsyncNotificationsCapableReturning(false)
            .withLastEventIdReturning(Either.Right("lastEventId"))
            .withLocalEventsReturning(localEventsChannel.consumeAsFlow())
            .withLiveEventsReturning(Either.Right(flowOf(IncrementalSyncPhase.ReadyToProcess)))
            .arrange()

        eventGatherer.gatherEvents().test {
            localEventsChannel.send(listOf(event1))
            assertIs<EventStreamData.NewEvents>(awaitItem())
            localEventsChannel.send(listOf())
            assertIs<EventStreamData.IsUpToDate>(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }


    private class Arrangement {

        companion object {
            val testScope = TestKaliumDispatcher.main
            val NOW: Instant = Instant.fromEpochMilliseconds(1_796_000_000_000)
        }

        val eventRepository = mock<EventRepository>()
        val isClientAsyncNotificationsCapableProvider = mock<IsClientAsyncNotificationsCapableProvider>()
        val serverTimeHandler = mock<ServerTimeHandler>()

        init {
            runBlocking {
                withIsClientAsyncNotificationsCapableReturning(false)
                withRecentEmptyNotificationStreamMarker(false)
            }
        }

        suspend fun withRecentEmptyNotificationStreamMarker(result: Boolean) = apply {
            everySuspend {
                eventRepository.hasRecentEmptyNotificationStreamMarker(any())
            } returns result
        }

        suspend fun withMarkNotificationStreamEmptyReturning(either: Either<StorageFailure, Unit>) = apply {
            everySuspend {
                eventRepository.markNotificationStreamEmpty(any())
            } returns either
        }

        suspend fun withLastEventIdReturningSequentially(vararg results: Either<StorageFailure, String>) = apply {
            everySuspend {
                eventRepository.lastSavedEventId()
            } sequentiallyReturns results.toList()
        }

        fun withIsClientAsyncNotificationsCapableReturning(value: Boolean) = apply {
            every {
                isClientAsyncNotificationsCapableProvider.isClientAsyncNotificationsCapable()
            } returns value
        }

        suspend fun withLocalEventsReturning(flow: Flow<List<EventEnvelope>>) = apply {
            everySuspend {
                eventRepository.observeEvents()
            } returns flow
        }

        suspend fun withLiveEventsReturning(either: Either<CoreFailure, Flow<IncrementalSyncPhase>>) = apply {
            everySuspend {
                eventRepository.liveEvents()
            } returns either
        }

        suspend fun withLastEventIdReturning(either: Either<StorageFailure, String>) = apply {
            everySuspend {
                eventRepository.lastSavedEventId()
            } returns either
        }

        fun arrange() = this to EventGathererImpl(
            isClientAsyncNotificationsCapableProvider = isClientAsyncNotificationsCapableProvider,
            eventRepository = eventRepository,
            clock = object : Clock {
                override fun now(): Instant = NOW
            },
        )
    }
}
