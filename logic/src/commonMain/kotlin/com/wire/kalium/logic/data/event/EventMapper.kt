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

package com.wire.kalium.logic.data.event

import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.sync.incremental.EventSource
import com.wire.kalium.network.api.authenticated.notification.AcknowledgeType
import com.wire.kalium.network.api.authenticated.notification.EventAcknowledgeRequest
import com.wire.kalium.network.api.authenticated.notification.EventContentDTO
import com.wire.kalium.network.api.authenticated.notification.EventResponse

internal class EventMapper(private val selfUserId: UserId) {
    internal fun fromDTO(eventResponse: EventResponse, isLive: Boolean): List<EventEnvelope> {
        // TODO(edge-case): Multiple payloads in the same event have the same ID, is this an issue when marking lastProcessedEventId?
        val id = eventResponse.id
        return eventResponse.payload?.mapIndexed { payloadIndex, eventContentDTO ->
            val eventSource = if (isLive) EventSource.LIVE else EventSource.PENDING
            EventEnvelope(
                fromEventContentDTO(id, eventContentDTO, payloadIndex),
                EventDeliveryInfo(eventSource)
            )
        } ?: listOf()
    }

    internal fun fromStoredDTO(eventId: String, payload: List<EventContentDTO>?, isLive: Boolean): List<EventEnvelope> {
        // TODO(edge-case): Multiple payloads in the same event have the same ID, is this an issue when marking lastProcessedEventId?
        val id = eventId

        return payload?.mapIndexed { payloadIndex, eventContentDTO ->
            val eventSource = if (isLive) EventSource.LIVE else EventSource.PENDING
            EventEnvelope(
                fromEventContentDTO(id, eventContentDTO, payloadIndex),
                EventDeliveryInfo(eventSource),
            )
        } ?: listOf()
    }

    internal companion object {
        /**
         * Full sync acknowledge request for notifications missed.
         */
        val FULL_ACKNOWLEDGE_REQUEST: EventAcknowledgeRequest =
            EventAcknowledgeRequest(type = AcknowledgeType.ACK_FULL_SYNC)
    }

    internal fun fromEventContentDTO(id: String, eventContentDTO: EventContentDTO, payloadIndex: Int = 0): Event =
        com.wire.kalium.logic.data.event.fromEventContentDTO(selfUserId, id, eventContentDTO, payloadIndex)

    internal fun conversationMessageTimerUpdate(
        id: String,
        eventContentDTO: EventContentDTO.Conversation.MessageTimerUpdate,
        payloadIndex: Int = 0,
    ) =
        com.wire.kalium.logic.data.event.conversationMessageTimerUpdate(id, eventContentDTO, payloadIndex)

    internal fun legalHoldRequest(id: String, eventContentDTO: EventContentDTO.User.NewLegalHoldRequestDTO) =
        com.wire.kalium.logic.data.event.legalHoldRequest(selfUserId, id, eventContentDTO)

    internal fun legalHoldEnabled(id: String, eventContentDTO: EventContentDTO.User.LegalHoldEnabledDTO) =
        com.wire.kalium.logic.data.event.legalHoldEnabled(selfUserId, id, eventContentDTO)

    internal fun legalHoldDisabled(id: String, eventContentDTO: EventContentDTO.User.LegalHoldDisabledDTO) =
        com.wire.kalium.logic.data.event.legalHoldDisabled(selfUserId, id, eventContentDTO)

    internal fun conversationRenamed(
        id: String,
        event: EventContentDTO.Conversation.ConversationRenameDTO,
        payloadIndex: Int = 0,
    ) =
        com.wire.kalium.logic.data.event.conversationRenamed(id, event, payloadIndex)
}
