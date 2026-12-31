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
package com.wire.kalium.logic.data.conversation.mls

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.foldToEitherWhileRight
import com.wire.kalium.logic.data.conversation.NewGroupConversationSystemMessagesCreator
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.message.MessageContent.MemberChange.FailedToAdd
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.network.api.authenticated.keypackage.KeyPackageDTO

/**
 * @property hasRetryableFailure true if a user is in [usersWithUnreachableBackend] because of a server error or rate limiting.
 * The user may well have key packages, so a later claim can succeed.
 */
internal data class KeyPackageClaimResult(
    val successfullyFetchedKeyPackages: List<KeyPackageDTO>,
    val usersWithoutKeyPackages: Set<UserId>,
    val usersWithUnreachableBackend: Set<UserId>,
    val hasRetryableFailure: Boolean = false,
)

internal data class MLSAdditionResult(
    val successfullyAddedUsers: Set<UserId>,
    val usersWithoutKeyPackages: Set<UserId>,
    val usersWithUnreachableBackend: Set<UserId>
) {
    companion object {
        val Empty = MLSAdditionResult(emptySet(), emptySet(), emptySet())
    }
}

/** Tells the user which members the group was established without, and why. */
internal suspend fun NewGroupConversationSystemMessagesCreator.conversationFailedToAddMembers(
    conversationId: ConversationId,
    additionResult: MLSAdditionResult
): Either<CoreFailure, Unit> =
    listOf(
        FailedToAdd.Type.MissingKeyPackages to additionResult.usersWithoutKeyPackages,
        FailedToAdd.Type.Federation to additionResult.usersWithUnreachableBackend,
    )
        .filter { (_, users) -> users.isNotEmpty() }
        .foldToEitherWhileRight(Unit) { (type, users), _ ->
            conversationFailedToAddMembers(conversationId, users.toList(), type)
        }
