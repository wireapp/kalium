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
package com.wire.kalium.logic.feature.conversation.createconversation

import com.wire.kalium.logic.data.conversation.CreateConversationParam
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.user.UserId
import dev.zacsweers.metro.Inject

/**
 * Use case to create a regular group conversation.
 * This is a wrapper around [GroupConversationCreator] that sets the group type to [CreateConversationParam.GroupType.REGULAR_GROUP].
 */
public interface CreateRegularGroupUseCase {
    public suspend operator fun invoke(name: String, userIdList: List<UserId>, options: CreateConversationParam): ConversationCreationResult
    public suspend fun retryPendingMLSGroupCreation(conversationId: ConversationId): ConversationCreationResult
    public suspend fun discardPendingMLSGroupCreation(conversationId: ConversationId): Boolean
}

/**
 * Implementation of [CreateRegularGroupUseCase].
 * @param createGroupConversation the use case to create a group conversation
 */
@Inject
internal class CreateRegularGroupUseCaseImpl(
    private val createGroupConversation: GroupConversationCreator
) : CreateRegularGroupUseCase {
    override suspend fun invoke(
        name: String,
        userIdList: List<UserId>,
        options: CreateConversationParam
    ): ConversationCreationResult =
        createGroupConversation(name, userIdList, options.copy(groupType = CreateConversationParam.GroupType.REGULAR_GROUP))

    override suspend fun retryPendingMLSGroupCreation(conversationId: ConversationId): ConversationCreationResult =
        createGroupConversation.retryPendingMLSGroupCreation(conversationId)

    override suspend fun discardPendingMLSGroupCreation(conversationId: ConversationId) =
        createGroupConversation.discardPendingMLSGroupCreation(conversationId)
}
