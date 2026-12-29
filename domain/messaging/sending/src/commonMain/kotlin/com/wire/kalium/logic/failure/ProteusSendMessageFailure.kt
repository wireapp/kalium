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

package com.wire.kalium.logic.failure

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.user.UserId

data class ProteusSendMessageFailure(
    val missingClientsOfUsers: Map<UserId, List<ClientId>>,
    val redundantClientsOfUsers: Map<UserId, List<ClientId>>,
    val deletedClientsOfUsers: Map<UserId, List<ClientId>>,
    val failedClientsOfUsers: Map<UserId, List<ClientId>>?
) : CoreFailure.FeatureFailure() {
    override fun toString(): String = "ProteusSendMessageFailure(missing=${missingClientsOfUsers.toLogString()}, " +
            "redundant=${redundantClientsOfUsers.toLogString()}, deleted=${deletedClientsOfUsers.toLogString()}, " +
            "failed=${failedClientsOfUsers?.toLogString()})"
}

private fun Map<UserId, List<ClientId>>.toLogString(): String = entries.joinToString(prefix = "{", postfix = "}") { (user, clients) ->
    "${user.toLogString()}=${clients.map { it.toLogString() }}"
}
