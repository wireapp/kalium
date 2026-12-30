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

package com.wire.kalium.logic.feature.meeting

import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.MeetingId
import com.wire.kalium.logic.data.meeting.Meeting
import com.wire.kalium.logic.data.user.UserId
import kotlin.time.Instant

internal object TestMeeting {
    val MEETING = Meeting(
        meetingId = MeetingId("meetingId", "domain"),
        conversationId = ConversationId("conversationId", "domain"),
        creatorId = UserId("creatorId", "domain"),
        title = "Planning",
        startTime = Instant.parse("2026-10-01T09:00:00Z"),
        endTime = Instant.parse("2026-10-01T10:00:00Z"),
        tzid = "UTC",
        recurrence = null,
    )
}
