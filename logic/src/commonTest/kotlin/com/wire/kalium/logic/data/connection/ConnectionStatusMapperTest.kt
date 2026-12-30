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

import com.wire.kalium.logic.data.user.ConnectionState
import com.wire.kalium.network.api.authenticated.connection.ConnectionStateDTO
import com.wire.kalium.persistence.dao.ConnectionEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ConnectionStatusMapperTest {

    private val mapper = ConnectionStatusMapperImpl()

    @Test
    fun givenAnyModelConnectionState_whenMappingToAndFromDao_thenTheStateIsKept() {
        ConnectionState.entries.forEach { state ->
            val daoState = ConnectionEntity.State.valueOf(state.name)

            assertEquals(daoState, mapper.toDaoModel(state), "To DAO: $state")
            assertEquals(state, mapper.fromDaoModel(daoState), "From DAO: $state")
        }
    }

    @Test
    fun givenAnyApiConnectionState_whenMappingToAndFromModel_thenTheStateIsKept() {
        ConnectionStateDTO.entries.forEach { apiState ->
            val state = ConnectionState.valueOf(apiState.name)

            assertEquals(state, mapper.fromApiModel(apiState), "From API: $apiState")
            assertEquals(apiState, mapper.toApiModel(state), "To API: $state")
        }
    }

    @Test
    fun givenAModelConnectionState_whenMappingToAnInvalidApiModel_thenTheReturnFieldShouldBeNull() {
        assertNull(mapper.toApiModel(ConnectionState.NOT_CONNECTED))
    }
}
