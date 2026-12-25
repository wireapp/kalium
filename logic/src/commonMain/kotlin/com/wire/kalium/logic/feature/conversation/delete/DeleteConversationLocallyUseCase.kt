/*
 * Wire
 * Copyright (C) 2025 Wire Swiss GmbH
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
package com.wire.kalium.logic.feature.conversation.delete

import com.wire.kalium.common.functional.fold
import com.wire.kalium.logic.data.conversation.LocalDeletionRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.feature.conversation.ClearConversationContentUseCase
import dev.zacsweers.metro.Inject

public interface DeleteConversationLocallyUseCase {
    /**
     * Delete local conversation which:
     * - Clear all local assets
     * - Clear content
     * - Remove conversation
     * - Send Signal message to other clients to do the same
     *
     * @param conversationId - id of conversation to delete
     *
     * @return [ClearConversationContentUseCase.Result] of the operation, indicating success or failure.
     */
    public suspend operator fun invoke(conversationId: ConversationId): ClearConversationContentUseCase.Result
}

@Inject
internal class DeleteConversationLocallyUseCaseImpl(
    private val clearConversationContent: ClearConversationContentUseCase,
    private val localDeletionRepository: LocalDeletionRepository,
) : DeleteConversationLocallyUseCase {

    override suspend fun invoke(conversationId: ConversationId): ClearConversationContentUseCase.Result {
        return when (val result = clearConversationContent(conversationId, true)) {
            ClearConversationContentUseCase.Result.Success -> {
                localDeletionRepository.acknowledge(conversationId).fold(
                    { ClearConversationContentUseCase.Result.Failure(it) },
                    { result },
                )
            }
            is ClearConversationContentUseCase.Result.Failure -> result
        }
    }
}
