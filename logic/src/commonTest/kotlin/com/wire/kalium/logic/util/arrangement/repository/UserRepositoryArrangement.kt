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
package com.wire.kalium.logic.util.arrangement.repository

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.user.OtherUser
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import dev.mokkery.matcher.any
import dev.mokkery.everySuspend
import dev.mokkery.matcher.matches
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.mock
import kotlinx.coroutines.flow.Flow

@Suppress("INAPPLICABLE_JVM_NAME")
internal interface UserRepositoryArrangement {
    val userRepository: UserRepository
    suspend fun withDefederateUser(result: Either<CoreFailure, Unit>, userId: (UserId) -> Boolean = { true })
    suspend fun withMarkUserAsDeletedAndRemoveFromGroupConversationsSuccess(
        result: List<ConversationId>,
        userIdMatcher: (UserId) -> Boolean = { true }
    )

    suspend fun withGetKnownUserReturning(result: Flow<OtherUser?>)

    suspend fun withFetchUsersIfUnknownByIdsReturning(
        result: Either<CoreFailure, Unit>,
        userIdList: (Set<UserId>) -> Boolean = { true }
    )

    suspend fun withUpdateActiveOneOnOneConversationIfNotSet(
        result: Either<CoreFailure, Unit>,
        userId: (UserId) -> Boolean = { true },
        conversationId: (ConversationId) -> Boolean = { true }
    )
}

@Suppress("INAPPLICABLE_JVM_NAME")
internal open class UserRepositoryArrangementImpl : UserRepositoryArrangement {

    override val userRepository: UserRepository = mock<UserRepository>(mode = MockMode.autoUnit)

    override suspend fun withDefederateUser(
        result: Either<CoreFailure, Unit>,
        userId: (UserId) -> Boolean
    ) {
        everySuspend {
            userRepository.defederateUser(matches { userId(it) })
        }.returns(result)
    }

    override suspend fun withMarkUserAsDeletedAndRemoveFromGroupConversationsSuccess(
        result: List<ConversationId>,
        userIdMatcher: (UserId) -> Boolean
    ) {
        everySuspend {
            userRepository.markUserAsDeletedAndRemoveFromGroupConversations(matches { userIdMatcher(it) })
        }
            .returns(Either.Right(result))
    }

    override suspend fun withGetKnownUserReturning(result: Flow<OtherUser?>) {
        everySuspend {
            userRepository.getKnownUser(any())
        }.returns(result)
    }

    override suspend fun withFetchUsersIfUnknownByIdsReturning(result: Either<CoreFailure, Unit>, userIdList: (Set<UserId>) -> Boolean) {
        everySuspend {
            userRepository.fetchUsersIfUnknownByIds(matches { userIdList(it) })
        }.returns(result)
    }

    override suspend fun withUpdateActiveOneOnOneConversationIfNotSet(
        result: Either<CoreFailure, Unit>,
        userId: (UserId) -> Boolean,
        conversationId: (ConversationId) -> Boolean
    ) {
        everySuspend {
            userRepository.updateActiveOneOnOneConversationIfNotSet(
                matches { userId(it) },
                matches { conversationId(it) })
        }
            .returns(result)
    }
}
