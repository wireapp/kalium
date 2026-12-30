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

package com.wire.kalium.logic.data.event

import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.di.MapperProvider
import com.wire.kalium.network.api.authenticated.notification.AdminlessDeleteReminderData
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.network.api.authenticated.conversation.ConversationRoleChange
import com.wire.kalium.network.api.authenticated.conversation.ConversationNameUpdateEvent
import com.wire.kalium.network.api.authenticated.notification.EventContentDTO
import com.wire.kalium.network.api.authenticated.notification.team.TeamMemberIdData
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import com.wire.kalium.logic.data.id.QualifiedID as ModelQualifiedID
import com.wire.kalium.network.api.model.QualifiedID as NetworkQualifiedID

class EventMapperTest {

    @Test
    fun teamMemberJoinPreservesMemberTeamAndTime() {
        val timestamp = Instant.parse("2026-10-28T12:00:00Z")
        val dto = EventContentDTO.Team.MemberJoin(
            teamMember = TeamMemberIdData("member-id"),
            teamId = "team-id",
            time = timestamp,
        )

        val event = assertIs<Event.Team.MemberJoin>(
            MapperProvider.eventMapper(TestUser.SELF.id).fromEventContentDTO("event-id", dto)
        )

        assertEquals("event-id", event.id)
        assertEquals("team-id", event.teamId)
        assertEquals("member-id", event.memberId)
        assertEquals(timestamp, event.dateTime)
    }

    @Test
    fun meetingConversationUsesTheExistingCreationEventAndKeepsItsGroupType() {
        val response = com.wire.kalium.logic.data.MockConversation.CONVERSATION_RESPONSE.copy(
            conversationGroupType = com.wire.kalium.network.api.authenticated.conversation.ConversationResponse.GroupType.Meeting)
        val timestamp = Instant.parse("2026-07-24T12:00:00.000Z")
        val mapper = MapperProvider.eventMapper(TestUser.SELF.id)
        val dto = EventContentDTO.Conversation.NewMeetingConversationDTO(response.id, TestUser.NETWORK_ID, timestamp, response)
        val event = assertIs<Event.Conversation.NewConversation>(mapper.fromEventContentDTO("meeting", dto))
        assertEquals("meeting", event.id)
        assertEquals(ModelQualifiedID(response.id.value, response.id.domain), event.conversationId)
        assertEquals(ModelQualifiedID(TestUser.NETWORK_ID.value, TestUser.NETWORK_ID.domain), event.senderUserId)
        assertEquals(timestamp, event.dateTime)
        assertEquals(response, event.conversation)
    }

    @Test
    fun metadataPayloadsHaveStableDistinctSystemIdentitiesAndKeepTheirQueueIdentity() {
        val mapper = MapperProvider.eventMapper(TestUser.SELF.id)
        val dto = EventContentDTO.Conversation.ConversationRenameDTO(
            NetworkQualifiedID("conversation-id", "domain"), TestUser.NETWORK_ID,
            Instant.parse("2026-07-24T12:00:00.000Z"), ConversationNameUpdateEvent("Renamed")
        )
        val events = mapper.fromStoredDTO("notification", listOf(dto, dto), false).map {
            assertIs<Event.Conversation.RenamedConversation>(it.event)
        }
        assertEquals(listOf("notification", "notification"), events.map { it.id })
        assertEquals(listOf("notification", "notification:1"), events.map { it.systemMessageId })
        assertEquals(events, mapper.fromStoredDTO("notification", listOf(dto, dto), false).map { it.event })
    }

    @Test
    fun givenTargetedAndTransientMLSMessageDTOs_whenMapping_thenNewMLSMessageWithoutSubconversationIsReturned() {
        val mapper = MapperProvider.eventMapper(TestUser.SELF.id)
        val conversationId = NetworkQualifiedID("conversation-id", "domain")
        val timestamp = Instant.parse("2026-03-31T13:05:08.280Z")

        listOf(
            Triple(
                EventContentDTO.Conversation.NewMLSTargetedMessageDTO(conversationId, TestUser.NETWORK_ID, timestamp, "payload"),
                true, false
            ),
            Triple(
                EventContentDTO.Conversation.NewMLSTransientMessageDTO(conversationId, TestUser.NETWORK_ID, timestamp, "payload"),
                false, true
            ),
            Triple(
                EventContentDTO.Conversation.NewMLSTransientTargetedMessageDTO(conversationId, TestUser.NETWORK_ID, timestamp, "payload"),
                true, true
            ),
        ).forEach { (dto, targeted, transient) ->
            val expected = Event.Conversation.NewMLSMessage(
                id = "event-id",
                conversationId = ModelQualifiedID("conversation-id", "domain"),
                subconversationId = null,
                senderUserId = ModelQualifiedID(TestUser.NETWORK_ID.value, TestUser.NETWORK_ID.domain),
                messageInstant = timestamp,
                content = "payload",
                targeted = targeted,
                transient = transient
            )
            assertEquals(expected, mapper.fromEventContentDTO("event-id", dto), "targeted: $targeted, transient: $transient")
        }
    }

    @Test
    fun givenSessionRefreshSuggestedDTO_whenMapping_thenSessionRefreshSuggestedEventIsReturned() {
        val eventId = "event-id"
        val mapper = MapperProvider.eventMapper(TestUser.SELF.id)

        val result = mapper.fromEventContentDTO(eventId, EventContentDTO.User.SessionRefreshSuggestedDTO)

        val event = assertIs<Event.User.SessionRefreshSuggested>(result)
        assertEquals(eventId, event.id)
    }

    @Test
    fun givenDeletedConversationDTO_whenMapping_thenTimestampIsMappedToInstant() {
        val timestamp = Instant.parse("2026-07-24T12:00:00.000Z")
        val mapper = MapperProvider.eventMapper(TestUser.SELF.id)
        val dto = EventContentDTO.Conversation.DeletedConversationDTO(
            qualifiedConversation = NetworkQualifiedID("conversation-id", "domain"),
            qualifiedFrom = TestUser.NETWORK_ID,
            time = timestamp.toString()
        )

        val result = mapper.fromEventContentDTO("event-id", dto)

        val event = assertIs<Event.Conversation.DeletedConversation>(result)
        assertEquals(timestamp, event.dateTime)
    }

    @Test
    fun givenDeletedMeetingConversationDTO_whenMapping_thenDeletedConversationEventIsReturned() {
        val eventId = "event-id"
        val conversationId = NetworkQualifiedID("conversation-id", "domain")
        val senderId = NetworkQualifiedID("sender-id", "domain")
        val timestamp = Instant.parse("2026-07-24T12:00:00.000Z")
        val mapper = MapperProvider.eventMapper(TestUser.SELF.id)
        val dto = EventContentDTO.Conversation.DeletedMeetingConversationDTO(
            qualifiedConversation = conversationId,
            qualifiedFrom = senderId,
            time = timestamp.toString()
        )

        val result = mapper.fromEventContentDTO(eventId, dto)

        val event = assertIs<Event.Conversation.DeletedConversation>(result)
        assertEquals(eventId, event.id)
        assertEquals(ModelQualifiedID(conversationId.value, conversationId.domain), event.conversationId)
        assertEquals(ModelQualifiedID(senderId.value, senderId.domain), event.senderUserId)
        assertEquals(timestamp, event.dateTime)
    }

    @Test
    fun givenMemberRoleUpdateDTO_whenMapping_thenTimestampIsMappedToInstant() {
        val timestamp = Instant.parse("2026-07-24T12:00:00.000Z")
        val mapper = MapperProvider.eventMapper(TestUser.SELF.id)
        val dto = memberUpdate(timestamp, role = "wire_admin")

        val result = mapper.fromEventContentDTO("event-id", dto)

        val event = assertIs<Event.Conversation.MemberChanged.MemberChangedRole>(result)
        assertEquals(timestamp, event.dateTime)
    }

    @Test
    fun givenMutedStatusUpdateDTO_whenMapping_thenMutedReferenceIsMappedToInstant() {
        val eventTimestamp = Instant.parse("2026-07-24T12:00:00.000Z")
        val mutedReference = Instant.parse("2026-07-24T12:01:00.000Z")
        val mapper = MapperProvider.eventMapper(TestUser.SELF.id)
        val dto = memberUpdate(eventTimestamp, mutedRef = mutedReference.toString(), mutedStatus = 3)

        val result = mapper.fromEventContentDTO("event-id", dto)

        val event = assertIs<Event.Conversation.MemberChanged.MemberMutedStatusChanged>(result)
        assertEquals(mutedReference, event.mutedConversationChangedTime)
    }

    @Test
    fun givenArchivedStatusUpdateWithoutReference_whenMapping_thenEventTimestampIsUsed() {
        val eventTimestamp = Instant.parse("2026-07-24T12:00:00.000Z")
        val mapper = MapperProvider.eventMapper(TestUser.SELF.id)
        val dto = memberUpdate(eventTimestamp, isArchiving = true)

        val result = mapper.fromEventContentDTO("event-id", dto)

        val event = assertIs<Event.Conversation.MemberChanged.MemberArchivedStatusChanged>(result)
        assertEquals(eventTimestamp, event.archivedConversationChangedTime)
    }

    @Test
    fun systemMemberUpdateMapsTheAdminRoleWithoutASender() {
        val dto = EventContentDTO.Conversation.SystemMemberUpdateDTO(
            qualifiedConversation = MockConversation.NETWORK_ID, qualifiedFrom = null, time = TIMESTAMP,
            roleChange = ConversationRoleChange(
                user = MockConversation.NETWORK_USER_ID1.value, qualifiedUserId = MockConversation.NETWORK_USER_ID1,
                role = "wire_admin", mutedRef = null, mutedStatus = null, isArchiving = null, archivedRef = null,
            ),
        )
        val result = assertIs<Event.Conversation.MemberChanged.MemberChangedRole>(
            MapperProvider.eventMapper(TestUser.SELF.id).fromEventContentDTO("event-id", dto)
        )
        assertEquals(MockConversation.MEMBER_TEST1, result.member)
        assertEquals(ModelQualifiedID("valueConversation", "domainConversation"), result.conversationId)
        assertEquals(Instant.parse(TIMESTAMP), result.dateTime)
    }

    @Test
    fun systemDeletionMapsWithoutASender() {
        val dto = EventContentDTO.Conversation.SystemDeletedConversationDTO(MockConversation.NETWORK_ID, null, TIMESTAMP)
        assertEquals(
            Event.Conversation.DeletedConversation(
                "event-id", ModelQualifiedID("valueConversation", "domainConversation"), null, Instant.parse(TIMESTAMP),
            ),
            MapperProvider.eventMapper(TestUser.SELF.id).fromEventContentDTO("event-id", dto),
        )
    }

    @Test
    fun regularAndSystemRemindersMapTheScheduledTimeAndOptionalSender() {
        val mapper = MapperProvider.eventMapper(TestUser.SELF.id)
        val data = AdminlessDeleteReminderData(DELETION_TIME)
        val regular = EventContentDTO.Conversation.AdminlessDeleteReminderDTO(
            conversation = MockConversation.NETWORK_ID.value, data = data, from = TestUser.NETWORK_ID.value,
            qualifiedConversation = MockConversation.NETWORK_ID, qualifiedFrom = TestUser.NETWORK_ID,
            time = EVENT_TIME, via = "user",
        )
        val system = EventContentDTO.Conversation.SystemAdminlessDeleteReminderDTO(
            conversation = MockConversation.NETWORK_ID.value, data = data,
            qualifiedConversation = MockConversation.NETWORK_ID, qualifiedFrom = null,
            time = EVENT_TIME, via = "system",
        )
        val expected = Event.Conversation.AdminlessDeleteReminder(
            "event-id", ModelQualifiedID("valueConversation", "domainConversation"), TestUser.USER_ID, EVENT_TIME, DELETION_TIME,
        )
        assertEquals(expected, mapper.fromEventContentDTO("event-id", regular))
        assertEquals(expected.copy(senderUserId = null), mapper.fromEventContentDTO("event-id", system))
    }

    @Test
    fun givenAllMeetingEventsWithOptionalSender_whenMapping_thenPreserveSenderIdentityAndTime() {
        val mapper = MapperProvider.eventMapper(TestUser.SELF.id)
        val id = NetworkQualifiedID("meeting", "example.com")
        listOf(null, NetworkQualifiedID("sender", "example.com")).forEach { sender ->
            val meetingId = ModelQualifiedID("meeting", "example.com")
            val senderId = sender?.let { ModelQualifiedID(it.value, it.domain) }
            listOf(
                EventContentDTO.Meeting.MeetingCreateDTO(id, EVENT_TIME, sender) to
                    Event.Meeting.Create("event", meetingId, EVENT_TIME, senderId),
                EventContentDTO.Meeting.MeetingUpdateDTO(id, EVENT_TIME, sender) to
                    Event.Meeting.Update("event", meetingId, EVENT_TIME, senderId),
                EventContentDTO.Meeting.MeetingDeleteDTO(id, EVENT_TIME, sender) to
                    Event.Meeting.Delete("event", meetingId, EVENT_TIME, senderId),
                EventContentDTO.Meeting.MeetingMemberAddDTO(id, EVENT_TIME, sender) to
                    Event.Meeting.MemberAdd("event", meetingId, EVENT_TIME, senderId),
            ).forEach { (dto, expected) ->
                assertEquals(expected, mapper.fromEventContentDTO("event", dto))
            }
        }
    }

    private fun memberUpdate(
        time: Instant,
        role: String? = null,
        mutedRef: String? = null,
        mutedStatus: Int? = null,
        isArchiving: Boolean? = null,
    ) = EventContentDTO.Conversation.MemberUpdateDTO(
        qualifiedConversation = NetworkQualifiedID("conversation-id", "domain"),
        qualifiedFrom = TestUser.NETWORK_ID,
        time = time.toString(),
        from = TestUser.NETWORK_ID.value,
        roleChange = ConversationRoleChange(
            user = TestUser.NETWORK_ID.value,
            qualifiedUserId = TestUser.NETWORK_ID,
            role = role,
            mutedRef = mutedRef,
            mutedStatus = mutedStatus,
            isArchiving = isArchiving,
            archivedRef = null
        )
    )

    private companion object {
        const val TIMESTAMP = "2026-07-30T10:00:00.000Z"
        val EVENT_TIME = Instant.parse("2026-07-16T12:00:00.000Z")
        val DELETION_TIME = Instant.parse("2026-07-20T12:00:00.000Z")
    }
}
