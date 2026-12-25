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
package com.wire.kalium.logic.feature.call.usecase

import com.wire.kalium.logic.data.call.InCallReactionMessage
import com.wire.kalium.logic.data.call.InCallReactionsRepository
import com.wire.kalium.logic.data.id.ConversationId
import kotlinx.coroutines.flow.Flow
import dev.zacsweers.metro.Inject

/**
 * Observe incoming in-call reactions
 */
public interface ObserveInCallReactionsUseCase {
    public operator fun invoke(conversationId: ConversationId): Flow<InCallReactionMessage>
}

@Inject
internal class ObserveInCallReactionsUseCaseImpl(
    private val inCallReactionsRepository: InCallReactionsRepository,
) : ObserveInCallReactionsUseCase {

    override fun invoke(conversationId: ConversationId): Flow<InCallReactionMessage> {
        return inCallReactionsRepository.observeInCallReactions(conversationId)
    }
}
