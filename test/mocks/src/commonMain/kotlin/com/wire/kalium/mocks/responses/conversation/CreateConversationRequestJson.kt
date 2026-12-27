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

package com.wire.kalium.mocks.responses.conversation

import com.wire.kalium.mocks.responses.ValidJsonProvider
import com.wire.kalium.mocks.responses.samples.QualifiedIDSamples
import com.wire.kalium.network.api.authenticated.conversation.ConvProtocol
import com.wire.kalium.network.api.authenticated.conversation.ConvTeamInfo
import com.wire.kalium.network.api.authenticated.conversation.CreateConversationRequest
import com.wire.kalium.network.api.authenticated.conversation.GroupConversationType
import com.wire.kalium.network.api.authenticated.conversation.ReceiptMode
import com.wire.kalium.network.api.model.ConversationAccessDTO
import com.wire.kalium.network.api.model.ConversationAccessRoleDTO

object CreateConversationRequestJson {

    private val createConversationRequest = CreateConversationRequest(
        qualifiedUsers = listOf(QualifiedIDSamples.one),
        name = "NameOfThisGroupConversation",
        access = listOf(ConversationAccessDTO.PRIVATE),
        accessRole = listOf(ConversationAccessRoleDTO.TEAM_MEMBER),
        convTeamInfo = ConvTeamInfo(false, "teamID"),
        messageTimer = 0,
        receiptMode = ReceiptMode.DISABLED,
        conversationRole = "WIRE_MEMBER",
        protocol = ConvProtocol.PROTEUS,
        creatorClient = null,
        groupConversationType = GroupConversationType.CHANNEL,
        cellEnabled = null,
        skipCreator = null,
    )

    val v0 = ValidJsonProvider(createConversationRequest) {
        requestBody(it, accessRoleKey = "access_role_v2", withAddPermission = true)
    }

    fun v3(accessRole: List<ConversationAccessRoleDTO>? = null) = ValidJsonProvider(
        createConversationRequest.copy(
            accessRole = accessRole ?: createConversationRequest.accessRole
        )
    ) { requestBody(it) }

    fun v8() = ValidJsonProvider(createConversationRequest) { requestBody(it, withAddPermission = true) }

    fun v10() = ValidJsonProvider(
        createConversationRequest.copy(
            skipCreator = false
        )
    ) { requestBody(it, withAddPermission = true, withSkipCreator = true) }

    private fun requestBody(
        request: CreateConversationRequest,
        accessRoleKey: String = "access_role",
        withAddPermission: Boolean = false,
        withSkipCreator: Boolean = false,
    ): String {
        val addPermission = if (withAddPermission) {
            """"add_permission": "${request.channelAddPermissionTypeDTO.name.lowercase()}","""
        } else ""
        val skipCreator = if (withSkipCreator) """"skip_creator": ${request.skipCreator},""" else ""
        return """
        |{
        |   $addPermission
        |   $skipCreator
        |   "qualified_users": [
        |       {
        |           "id": "${request.qualifiedUsers?.get(0)?.value}",
        |           "domain": "${request.qualifiedUsers?.get(0)?.domain}"
        |       }
        |   ],
        |   "name": "${request.name}",
        |   "access": [
        |       "${request.access?.get(0)}"
        |   ],
        |   "$accessRoleKey": [
        |       "${request.accessRole?.get(0)}"
        |   ],
        |   "group_conv_type": "${request.groupConversationType?.name?.lowercase()}",
        |   "team": {
        |       "managed": false,
        |       "teamid": "${request.convTeamInfo?.teamId}"
        |   },
        |   "message_timer": ${request.messageTimer},
        |   "protocol": "${request.protocol}",
        |   "receipt_mode": ${request.receiptMode.value},
        |   "conversation_role": "${request.conversationRole}"
        |}
        """.trimMargin()
    }
}
