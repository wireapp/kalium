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
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.util.ConversationPersistenceApi
import com.wire.kalium.util.DelicateKaliumApi
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.matcher.matches
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.mock

internal interface ConversationRepositoryArrangement {
    val conversationRepository: ConversationRepository
    suspend fun withGetGroupConversationsWithMembersWithBothDomains(
        result: Either<CoreFailure, Map<ConversationId, List<UserId>>>,
        firstDomain: (String) -> Boolean = { true },
        secondDomain: (String) -> Boolean = { true }
    )

    suspend fun withGetOneOnOneConversationsWithFederatedMember(
        result: Either<CoreFailure, Map<ConversationId, UserId>>,
        domain: (String) -> Boolean = { true }
    )

    suspend fun withSetConversationDeletedLocallySucceeding(conversationId: (ConversationId) -> Boolean = { true })
    suspend fun withIsCellEnabledReturning(result: Either<StorageFailure, Boolean> = Either.Right(false))
    suspend fun withConversationsForUserIdReturning(result: Either<CoreFailure, List<Conversation>>)
    suspend fun withConversationDetailsByIdReturning(result: Either<StorageFailure, Conversation>)
    suspend fun withPersistMembers(result: Either<StorageFailure, Unit>)
    suspend fun withGetConversationMembers(result: List<UserId>)
}

@OptIn(ConversationPersistenceApi::class, DelicateKaliumApi::class)
internal open class ConversationRepositoryArrangementImpl : ConversationRepositoryArrangement {

    override val conversationRepository: ConversationRepository = mock<ConversationRepository>(mode = MockMode.autoUnit)

    override suspend fun withGetGroupConversationsWithMembersWithBothDomains(
        result: Either<CoreFailure, Map<ConversationId, List<UserId>>>,
        firstDomain: (String) -> Boolean,
        secondDomain: (String) -> Boolean,
    ) {
        everySuspend {
            conversationRepository.getGroupConversationsWithMembersWithBothDomains(
                matches { firstDomain(it) },
                matches { secondDomain(it) }
            )
        }.returns(result)
    }

    override suspend fun withGetOneOnOneConversationsWithFederatedMember(
        result: Either<CoreFailure, Map<ConversationId, UserId>>,
        domain: (String) -> Boolean
    ) {
        everySuspend {
            conversationRepository.getOneOnOneConversationsWithFederatedMembers(
                matches { domain(it) }
            )
        }.returns(result)
    }

    override suspend fun withSetConversationDeletedLocallySucceeding(conversationId: (ConversationId) -> Boolean) {
        everySuspend {
            conversationRepository.setConversationDeletedLocally(matches { conversationId(it) }, any())
        }.returns(Either.Right(Unit))
    }

    override suspend fun withConversationsForUserIdReturning(result: Either<CoreFailure, List<Conversation>>) {
        everySuspend {
            conversationRepository.getConversationsByUserId(any())
        }.returns(result)
    }

    override suspend fun withIsCellEnabledReturning(result: Either<StorageFailure, Boolean>) {
        everySuspend {
            conversationRepository.isCellEnabled(any())
        }.returns(result)
    }

    override suspend fun withConversationDetailsByIdReturning(result: Either<StorageFailure, Conversation>) {
        everySuspend {
            conversationRepository.getConversationById(any())
        }.returns(result)
    }

    override suspend fun withPersistMembers(result: Either<StorageFailure, Unit>) {
        everySuspend { conversationRepository.persistMembers(any(), any()) }.returns(result)
    }

    override suspend fun withGetConversationMembers(result: List<UserId>) {
        everySuspend { conversationRepository.getConversationMembers(any()) }.returns(Either.Right(result))
    }
}
