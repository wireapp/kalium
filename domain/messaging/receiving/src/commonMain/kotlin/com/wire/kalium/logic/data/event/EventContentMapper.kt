/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.logic.data.event

import com.wire.kalium.logic.data.client.clientFromDTO
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.conversation.toModel
import com.wire.kalium.logic.data.featureConfig.FeatureConfigMapperImpl
import com.wire.kalium.logic.data.id.GroupID
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.id.toModel
import com.wire.kalium.logic.data.legalhold.LastPreKey
import com.wire.kalium.logic.data.user.Connection
import com.wire.kalium.logic.data.user.ConnectionState
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.network.api.authenticated.connection.ConnectionDTO
import com.wire.kalium.network.api.authenticated.connection.ConnectionStateDTO
import com.wire.kalium.network.api.authenticated.notification.EventContentDTO
import kotlin.time.Instant

/** The app and the extensions map each backend payload to an [Event] here. */
@Suppress("CyclomaticComplexMethod", "LongMethod")
fun fromEventContentDTO(selfUserId: UserId, id: String, content: EventContentDTO, payloadIndex: Int = 0): Event = when (content) {
    is EventContentDTO.Conversation.NewMessageDTO -> newMessage(id, content)
    is EventContentDTO.Conversation.NewConversationDTO -> newConversation(id, content)
    is EventContentDTO.Conversation.MemberJoinDTO -> conversationMemberJoin(id, content, payloadIndex)
    is EventContentDTO.Conversation.MemberLeaveDTO -> conversationMemberLeave(id, content, payloadIndex)
    is EventContentDTO.Conversation.MemberUpdateDTO -> conversationMemberUpdate(id, content)
    is EventContentDTO.Conversation.SystemMemberUpdateDTO -> conversationMemberUpdate(id, content)
    is EventContentDTO.Conversation.MLSWelcomeDTO ->
        Event.Conversation.MLSWelcome(id, content.qualifiedConversation.toModel(), content.qualifiedFrom.toModel(), content.message)
    is EventContentDTO.Conversation.NewMLSMessageDTO -> newMLSMessage(id, content)
    is EventContentDTO.Conversation.NewMLSTargetedMessageDTO -> newMLSMessage(id, content)
    is EventContentDTO.Conversation.NewMLSTransientMessageDTO -> newMLSMessage(id, content)
    is EventContentDTO.Conversation.NewMLSTransientTargetedMessageDTO -> newMLSMessage(id, content)
    is EventContentDTO.User.NewConnectionDTO -> Event.User.NewConnection(id, connectionFromDTO(content.connection))
    is EventContentDTO.User.ClientRemoveDTO -> Event.User.ClientRemove(id, ClientId(content.client.clientId))
    is EventContentDTO.User.UserDeleteDTO -> Event.User.UserDelete(id, content.userId.toModel())
    is EventContentDTO.User.NewClientDTO -> Event.User.NewClient(id, clientFromDTO(content.client))
    is EventContentDTO.User.NewLegalHoldRequestDTO -> legalHoldRequest(selfUserId, id, content)
    is EventContentDTO.User.LegalHoldEnabledDTO -> legalHoldEnabled(selfUserId, id, content)
    is EventContentDTO.User.LegalHoldDisabledDTO -> legalHoldDisabled(selfUserId, id, content)
    is EventContentDTO.User.SessionRefreshSuggestedDTO -> Event.User.SessionRefreshSuggested(id)
    is EventContentDTO.FeatureConfig.FeatureConfigUpdatedDTO -> featureConfig(FeatureConfigMapperImpl(), id, content)
    is EventContentDTO.Unknown -> unknown(id, content)
    is EventContentDTO.Conversation.AccessUpdate -> conversationAccessUpdate(id, content)
    is EventContentDTO.Conversation.DeletedConversationDTO -> Event.Conversation.DeletedConversation(
        id = id,
        conversationId = content.qualifiedConversation.toModel(),
        senderUserId = content.qualifiedFrom.toModel(),
        dateTime = Instant.parse(content.time),
    )
    is EventContentDTO.Conversation.SystemDeletedConversationDTO -> systemDeletedConversation(id, content)
    is EventContentDTO.Conversation.AdminlessDeleteReminderDTO -> adminlessDeleteReminder(id, content)
    is EventContentDTO.Conversation.SystemAdminlessDeleteReminderDTO -> adminlessDeleteReminder(id, content)
    is EventContentDTO.Conversation.ConversationRenameDTO -> conversationRenamed(id, content, payloadIndex)
    is EventContentDTO.Team.MemberJoin ->
        Event.Team.MemberJoin(id, content.teamId, content.teamMember.nonQualifiedUserId, content.time)
    is EventContentDTO.Team.MemberLeave ->
        Event.Team.MemberLeave(id, content.teamId, content.teamMember.nonQualifiedUserId, content.time)
    is EventContentDTO.User.UpdateDTO -> userUpdate(selfUserId, id, content)
    is EventContentDTO.UserProperty.PropertiesSetDTO -> updateUserProperties(selfUserId, id, content)
    is EventContentDTO.UserProperty.PropertiesDeleteDTO -> deleteUserProperties(id, content)
    is EventContentDTO.Conversation.ReceiptModeUpdate -> conversationReceiptModeUpdate(id, content, payloadIndex)
    is EventContentDTO.Conversation.MessageTimerUpdate -> conversationMessageTimerUpdate(id, content, payloadIndex)
    is EventContentDTO.Conversation.CodeDeleted -> conversationCodeDeleted(id, content)
    is EventContentDTO.Conversation.CodeUpdated -> conversationCodeUpdated(id, content)
    is EventContentDTO.Federation.FederationConnectionRemovedDTO -> Event.Federation.ConnectionRemoved(id, content.domains)
    is EventContentDTO.Federation.FederationDeleteDTO -> Event.Federation.Delete(id, content.domain)
    is EventContentDTO.Conversation.ConversationTypingDTO -> conversationTyping(id, content)
    is EventContentDTO.Conversation.ProtocolUpdate -> Event.Conversation.ConversationProtocol(
        id = id,
        conversationId = content.qualifiedConversation.toModel(),
        protocol = content.data.protocol.toModel(),
        senderUserId = content.qualifiedFrom.toModel(),
    )
    is EventContentDTO.Conversation.ChannelAddPermissionUpdate -> conversationChannelPermissionUpdate(id, content)
    is EventContentDTO.Conversation.MlsResetConversationDTO -> Event.Conversation.MLSReset(
        id = id,
        conversationId = content.qualifiedConversation.toModel(),
        from = content.qualifiedFrom.toModel(),
        groupID = GroupID(content.data.groupId),
        newGroupID = GroupID(content.data.newGroupId),
    )
    is EventContentDTO.Conversation.NewMeetingConversationDTO -> newMeetingConversation(id, content)
    is EventContentDTO.Meeting.MeetingCreateDTO ->
        Event.Meeting.Create(id, content.qualifiedMeetingId.toModel(), content.time, content.qualifiedFrom?.toModel())
    is EventContentDTO.Conversation.DeletedMeetingConversationDTO -> Event.Conversation.DeletedConversation(
        id = id,
        conversationId = content.qualifiedConversation.toModel(),
        senderUserId = content.qualifiedFrom.toModel(),
        dateTime = Instant.parse(content.time),
    )
    is EventContentDTO.Meeting.MeetingDeleteDTO ->
        Event.Meeting.Delete(id, content.qualifiedMeetingId.toModel(), content.time, content.qualifiedFrom?.toModel())
    is EventContentDTO.Meeting.MeetingUpdateDTO ->
        Event.Meeting.Update(id, content.qualifiedMeetingId.toModel(), content.time, content.qualifiedFrom?.toModel())
    is EventContentDTO.Meeting.MeetingMemberAddDTO ->
        Event.Meeting.MemberAdd(id, content.qualifiedMeetingId.toModel(), content.time, content.qualifiedFrom?.toModel())
}

fun legalHoldRequest(selfUserId: UserId, id: String, eventContentDTO: EventContentDTO.User.NewLegalHoldRequestDTO) =
    Event.User.LegalHoldRequest(
        id = id,
        clientId = ClientId(eventContentDTO.clientId.clientId),
        lastPreKey = LastPreKey(eventContentDTO.lastPreKey.id, eventContentDTO.lastPreKey.key),
        userId = QualifiedIdMapper(selfUserId).fromStringToQualifiedID(eventContentDTO.id)
    )

fun legalHoldEnabled(selfUserId: UserId, id: String, eventContentDTO: EventContentDTO.User.LegalHoldEnabledDTO) =
    Event.User.LegalHoldEnabled(id, QualifiedIdMapper(selfUserId).fromStringToQualifiedID(eventContentDTO.id))

fun legalHoldDisabled(selfUserId: UserId, id: String, eventContentDTO: EventContentDTO.User.LegalHoldDisabledDTO) =
    Event.User.LegalHoldDisabled(id, QualifiedIdMapper(selfUserId).fromStringToQualifiedID(eventContentDTO.id))

fun connectionFromDTO(connection: ConnectionDTO): Connection = Connection(
    conversationId = connection.conversationId,
    from = connection.from,
    lastUpdate = connection.lastUpdate,
    qualifiedConversationId = connection.qualifiedConversationId.toModel(),
    qualifiedToId = connection.qualifiedToId.toModel(),
    status = when (connection.status) {
        ConnectionStateDTO.PENDING -> ConnectionState.PENDING
        ConnectionStateDTO.SENT -> ConnectionState.SENT
        ConnectionStateDTO.BLOCKED -> ConnectionState.BLOCKED
        ConnectionStateDTO.IGNORED -> ConnectionState.IGNORED
        ConnectionStateDTO.CANCELLED -> ConnectionState.CANCELLED
        ConnectionStateDTO.MISSING_LEGALHOLD_CONSENT -> ConnectionState.MISSING_LEGALHOLD_CONSENT
        ConnectionStateDTO.ACCEPTED -> ConnectionState.ACCEPTED
    },
    toId = connection.toId,
)
