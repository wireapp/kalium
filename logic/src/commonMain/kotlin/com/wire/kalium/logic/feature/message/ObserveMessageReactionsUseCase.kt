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

package com.wire.kalium.logic.feature.message

import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.message.reaction.MessageReaction
import com.wire.kalium.logic.data.message.reaction.ReactionRepository
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow

/**
 * Use case to observe the reactions on a message
 *
 * @param reactionRepository ReactionRepository for observing the selected message reactions.
 *
 * @return Flow<List<MessageReaction>> - Flow of MessageReactions List that should be shown to the user.
 * That Flow emits everytime a reaction on the message is added/removed.
 */
public interface ObserveMessageReactionsUseCase {
    public operator fun invoke(conversationId: ConversationId, messageId: String): Flow<List<MessageReaction>>
}

@Inject
internal class ObserveMessageReactionsUseCaseImpl(
    private val reactionRepository: ReactionRepository
) : ObserveMessageReactionsUseCase {

    override fun invoke(conversationId: ConversationId, messageId: String): Flow<List<MessageReaction>> =
        reactionRepository.observeMessageReactions(
            conversationId = conversationId,
            messageId = messageId
        )
}
