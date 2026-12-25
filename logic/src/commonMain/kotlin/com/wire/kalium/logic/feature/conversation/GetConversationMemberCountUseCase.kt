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
package com.wire.kalium.logic.feature.conversation

import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.id.ConversationId
import dev.zacsweers.metro.Inject

/**
 * Reads once how many members a conversation has, including self and services. Returns null when the read fails.
 */
public fun interface GetConversationMemberCountUseCase {
    public suspend operator fun invoke(conversationId: ConversationId): Int?
}

@Inject
internal class GetConversationMemberCountUseCaseImpl(
    private val conversationRepository: ConversationRepository,
) : GetConversationMemberCountUseCase {
    override suspend fun invoke(conversationId: ConversationId): Int? =
        conversationRepository.getConversationMemberCounts(conversationId).getOrNull()?.conversationSize
}
