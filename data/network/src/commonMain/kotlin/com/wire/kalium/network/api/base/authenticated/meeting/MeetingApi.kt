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

package com.wire.kalium.network.api.base.authenticated.meeting

import com.wire.kalium.network.api.authenticated.meeting.MeetingInvitationsRequest
import com.wire.kalium.network.api.authenticated.meeting.RotateMeetingLinkRequest
import com.wire.kalium.network.api.authenticated.meeting.CreateMeetingRequest
import com.wire.kalium.network.api.authenticated.meeting.MeetingDTO
import com.wire.kalium.network.api.authenticated.meeting.UpdateMeetingRequest
import com.wire.kalium.network.api.authenticated.meeting.UpsertMeetingResponse
import com.wire.kalium.network.api.base.authenticated.BaseApi
import com.wire.kalium.network.api.model.MeetingId
import com.wire.kalium.network.utils.NetworkResponse

@Suppress("TooManyFunctions")
interface MeetingApi : BaseApi {
    suspend fun fetchMeetings(): NetworkResponse<List<MeetingDTO>>
    suspend fun fetchMeeting(meetingId: MeetingId): NetworkResponse<MeetingDTO>
    suspend fun deleteMeeting(meetingId: MeetingId): NetworkResponse<Unit>
    suspend fun createNewMeeting(request: CreateMeetingRequest): NetworkResponse<UpsertMeetingResponse>
    suspend fun updateMeeting(meetingId: MeetingId, request: UpdateMeetingRequest): NetworkResponse<UpsertMeetingResponse>
    suspend fun rotateMeetingLink(meetingId: MeetingId, request: RotateMeetingLinkRequest): NetworkResponse<UpsertMeetingResponse>
    suspend fun addInvitations(meetingId: MeetingId, request: MeetingInvitationsRequest): NetworkResponse<Unit>
    suspend fun deleteInvitations(meetingId: MeetingId, request: MeetingInvitationsRequest): NetworkResponse<Unit>

    /** Joins through a guest link. Available from API 19; password is sent as a query parameter. */
    suspend fun joinViaCode(domain: String, key: String, code: String, password: String?): NetworkResponse<UpsertMeetingResponse>

    companion object {
        const val MIN_API_VERSION_MEETINGS = 17
        const val MIN_API_VERSION_MEETINGS_GUESTS_LINKS = 19
    }
}
