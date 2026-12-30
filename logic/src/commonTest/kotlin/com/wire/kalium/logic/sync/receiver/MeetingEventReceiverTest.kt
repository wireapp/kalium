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
package com.wire.kalium.logic.sync.receiver

import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.framework.TestEvent
import com.wire.kalium.logic.framework.TestEvent.meetingCreateEvent
import com.wire.kalium.logic.framework.TestEvent.meetingDeleteEvent
import com.wire.kalium.logic.framework.TestEvent.meetingMemberAddEvent
import com.wire.kalium.logic.framework.TestEvent.meetingUpdateEvent
import com.wire.kalium.logic.sync.receiver.meeting.MeetingCreateEventHandler
import com.wire.kalium.logic.sync.receiver.meeting.MeetingDeleteEventHandler
import com.wire.kalium.logic.sync.receiver.meeting.MeetingMemberAddEventHandler
import com.wire.kalium.logic.sync.receiver.meeting.MeetingUpdateEventHandler
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementMokkeryImpl
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class MeetingEventReceiverTest {

    @Test
    fun givenHandlerResult_whenProcessingItsEvent_thenHandlerIsInvokedOnceAndItsResultIsReturned() = runTest {
        listOf(Either.Right(Unit), Either.Left(StorageFailure.Generic(Exception("failure")))).forEach { result ->
            val createEvent = meetingCreateEvent()
            val deleteEvent = meetingDeleteEvent()
            val updateEvent = meetingUpdateEvent()
            val memberAddEvent = meetingMemberAddEvent()
            val createHandler = mock<MeetingCreateEventHandler>()
            val deleteHandler = mock<MeetingDeleteEventHandler>()
            val updateHandler = mock<MeetingUpdateEventHandler>()
            val memberAddHandler = mock<MeetingMemberAddEventHandler>()
            everySuspend { createHandler.handle(createEvent) } returns result
            everySuspend { deleteHandler.handle(deleteEvent) } returns result
            everySuspend { updateHandler.handle(updateEvent) } returns result
            everySuspend { memberAddHandler.handle(memberAddEvent) } returns result
            val transactionContext = CryptoTransactionProviderArrangementMokkeryImpl().transactionContext
            val eventReceiver = MeetingEventReceiverImpl(
                meetingCreateEventHandler = createHandler,
                meetingDeleteEventHandler = deleteHandler,
                meetingUpdateEventHandler = updateHandler,
                meetingMemberAddEventHandler = memberAddHandler,
            )

            listOf(createEvent, deleteEvent, updateEvent, memberAddEvent).forEach { event ->
                assertEquals(result, eventReceiver.onEvent(transactionContext, event, TestEvent.liveDeliveryInfo), "$event")
            }

            verifySuspend(VerifyMode.exactly(1)) {
                createHandler.handle(createEvent)
                deleteHandler.handle(deleteEvent)
                updateHandler.handle(updateEvent)
                memberAddHandler.handle(memberAddEvent)
            }
        }
    }
}
