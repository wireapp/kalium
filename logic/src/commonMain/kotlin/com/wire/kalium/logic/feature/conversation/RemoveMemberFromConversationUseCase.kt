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

package com.wire.kalium.logic.feature.conversation

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.logic.data.conversation.ConversationGroupRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.common.functional.fold
import com.wire.kalium.network.exceptions.AdminlessConversationError
import dev.zacsweers.metro.Inject

public interface RemoveMemberFromConversationUseCase {

    /**
     * This use case will allow to remove a user from a given group conversation while still keeping the mentioned conversation in
     * the DB.
     *
     * @param conversationId of the group conversation to leave.
     * @param userIdToRemove of the user that will be removed from the conversation.
     * @return [Result] indicating operation succeeded or if anything failed while removing the user from the conversation.
     */
    public suspend operator fun invoke(conversationId: ConversationId, userIdToRemove: UserId): Result
    public sealed interface Result {
        public data object Success : Result
        public data class Failure(val cause: CoreFailure) : Result
    }
}

@Inject
internal class RemoveMemberFromConversationUseCaseImpl(
    private val conversationGroupRepository: ConversationGroupRepository
) : RemoveMemberFromConversationUseCase {
    override suspend fun invoke(conversationId: ConversationId, userIdToRemove: UserId): RemoveMemberFromConversationUseCase.Result {
        return conversationGroupRepository.deleteMember(userIdToRemove, conversationId).fold({
            it.adminlessConversationEligibleMembers()?.takeIf { eligibleMembers -> eligibleMembers.isNotEmpty() }?.let { eligibleMembers ->
                RemoveMemberFromConversationUseCase.Result.Failure(AdminlessConversationFailure(eligibleMembers))
            } ?: RemoveMemberFromConversationUseCase.Result.Failure(it)
        }, {
            RemoveMemberFromConversationUseCase.Result.Success
        })
    }
}

public data class AdminlessConversationFailure(val eligibleMembers: List<UserId>) : CoreFailure.FeatureFailure()

private fun CoreFailure.adminlessConversationEligibleMembers(): List<UserId>? {
    val adminlessError = (this as? NetworkFailure.ServerMiscommunication)?.kaliumException as? AdminlessConversationError
    return adminlessError?.errorResponse?.eligibleMembers?.map { UserId(it.value, it.domain) }
}
