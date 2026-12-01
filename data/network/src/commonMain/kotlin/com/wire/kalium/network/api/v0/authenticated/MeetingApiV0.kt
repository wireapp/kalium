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

package com.wire.kalium.network.api.v0.authenticated

import com.wire.kalium.network.api.authenticated.meeting.MeetingInvitationsRequest
import com.wire.kalium.network.api.authenticated.meeting.RotateMeetingLinkRequest
import com.wire.kalium.network.api.authenticated.meeting.CreateMeetingRequest
import com.wire.kalium.network.api.authenticated.meeting.MeetingDTO
import com.wire.kalium.network.api.authenticated.meeting.UpdateMeetingRequest
import com.wire.kalium.network.api.authenticated.meeting.UpsertMeetingResponse
import com.wire.kalium.network.api.base.authenticated.meeting.MeetingApi
import com.wire.kalium.network.api.base.authenticated.meeting.MeetingApi.Companion.MIN_API_VERSION_MEETINGS
import com.wire.kalium.network.api.base.authenticated.meeting.MeetingApi.Companion.MIN_API_VERSION_MEETINGS_GUESTS_LINKS
import com.wire.kalium.network.api.model.MeetingId
import com.wire.kalium.network.utils.NetworkResponse

@Suppress("TooManyFunctions")
internal open class MeetingApiV0 internal constructor() : MeetingApi {
    override suspend fun fetchMeetings(): NetworkResponse<List<MeetingDTO>> =
        getApiNotSupportedError("fetchMeetings", MIN_API_VERSION_MEETINGS)

    override suspend fun fetchMeeting(meetingId: MeetingId): NetworkResponse<MeetingDTO> =
        getApiNotSupportedError("fetchMeeting", MIN_API_VERSION_MEETINGS)

    override suspend fun deleteMeeting(meetingId: MeetingId): NetworkResponse<Unit> =
        getApiNotSupportedError("deleteMeeting", MIN_API_VERSION_MEETINGS)

    override suspend fun createNewMeeting(request: CreateMeetingRequest): NetworkResponse<UpsertMeetingResponse> =
        getApiNotSupportedError("createNewMeeting", MIN_API_VERSION_MEETINGS)

    override suspend fun updateMeeting(meetingId: MeetingId, request: UpdateMeetingRequest): NetworkResponse<UpsertMeetingResponse> =
        getApiNotSupportedError("updateMeeting", MIN_API_VERSION_MEETINGS)

    override suspend fun rotateMeetingLink(
        meetingId: MeetingId,
        request: RotateMeetingLinkRequest
    ): NetworkResponse<UpsertMeetingResponse> =
        getApiNotSupportedError("rotateMeetingLink", MeetingApi.MIN_API_VERSION_MEETINGS_GUESTS_LINKS)

    override suspend fun addInvitations(meetingId: MeetingId, request: MeetingInvitationsRequest): NetworkResponse<Unit> =
        getApiNotSupportedError("addInvitations", MIN_API_VERSION_MEETINGS_GUESTS_LINKS)

    override suspend fun deleteInvitations(meetingId: MeetingId, request: MeetingInvitationsRequest): NetworkResponse<Unit> =
        getApiNotSupportedError("deleteInvitations", MIN_API_VERSION_MEETINGS_GUESTS_LINKS)

    override suspend fun joinViaCode(domain: String, key: String, code: String, password: String?): NetworkResponse<UpsertMeetingResponse> =
        getApiNotSupportedError("joinViaCode", MeetingApi.MIN_API_VERSION_MEETINGS_GUESTS_LINKS)
}
