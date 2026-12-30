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

package com.wire.kalium.logic.data.connection

import com.wire.kalium.logic.data.user.Connection
import com.wire.kalium.logic.data.user.ConnectionState
import com.wire.kalium.network.api.authenticated.connection.ConnectionDTO
import com.wire.kalium.network.api.authenticated.connection.ConnectionStateDTO
import com.wire.kalium.network.api.model.ConversationId
import com.wire.kalium.network.api.model.UserId
import com.wire.kalium.persistence.dao.ConnectionEntity
import com.wire.kalium.persistence.dao.ConversationIDEntity
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.util.time.UNIX_FIRST_DATE
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import com.wire.kalium.logic.data.id.ConversationId as ModelConversationId

class ConnectionMapperTest {

    private val mapper = ConnectionMapperImpl()

    @Test
    fun givenAConnectionResponse_whenMappingFromConnectionResponse_thenAllFieldsShouldBeCorrect() {
        assertEquals(CONNECTION, mapper.fromApiToModel(CONNECTION_RESPONSE))
    }

    @Test
    fun givenAConnectionModel_whenMappingToDao_thenAllFieldsShouldBeCorrect() {
        assertEquals(CONNECTION_ENTITY, mapper.modelToDao(CONNECTION))
    }

    @Test
    fun givenAConnectionEntity_whenMappingToModel_thenAllFieldsShouldBeCorrect() {
        assertEquals(CONNECTION, mapper.fromDaoToModel(CONNECTION_ENTITY))
    }

    private companion object {
        val CONNECTION_RESPONSE = ConnectionDTO(
            conversationId = "conversationId",
            from = "from",
            lastUpdate = Instant.UNIX_FIRST_DATE,
            qualifiedConversationId = ConversationId("conversationId", "conversationDomain"),
            qualifiedToId = UserId("toId", "userDomain"),
            status = ConnectionStateDTO.ACCEPTED,
            toId = "toId"
        )

        val CONNECTION = Connection(
            conversationId = "conversationId",
            from = "from",
            lastUpdate = Instant.UNIX_FIRST_DATE,
            qualifiedConversationId = ModelConversationId("conversationId", "conversationDomain"),
            qualifiedToId = ModelConversationId("toId", "userDomain"),
            status = ConnectionState.ACCEPTED,
            toId = "toId"
        )

        val CONNECTION_ENTITY = ConnectionEntity(
            conversationId = "conversationId",
            from = "from",
            lastUpdateDate = Instant.UNIX_FIRST_DATE,
            qualifiedConversationId = ConversationIDEntity("conversationId", "conversationDomain"),
            qualifiedToId = QualifiedIDEntity("toId", "userDomain"),
            status = ConnectionEntity.State.ACCEPTED,
            toId = "toId"
        )
    }
}
