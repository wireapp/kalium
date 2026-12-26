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
package com.wire.kalium.logic.data.conversation

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.GroupID
import com.wire.kalium.logic.data.id.SubconversationId
import com.wire.kalium.logic.data.id.toApi
import com.wire.kalium.logic.data.id.toCrypto
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.error.wrapApiRequest
import com.wire.kalium.common.error.wrapMLSRequest
import com.wire.kalium.cryptography.MlsCoreCryptoContext
import com.wire.kalium.logic.data.message.PendingSubconversationProposal
import com.wire.kalium.logic.data.message.PendingSubconversationProposals
import com.wire.kalium.logic.di.account.SelfUserId
import com.wire.kalium.network.api.base.authenticated.conversation.ConversationApi
import com.wire.kalium.network.api.authenticated.conversation.SubconversationMemberDTO
import dev.zacsweers.metro.Inject

/**
 * Leave a sub-conversation you've previously joined
 */
internal interface LeaveSubconversationUseCase {
    /**
     * Returns the pending proposal marked for retirement after the backend leave, if any. The caller
     * must acknowledge that exact token only after the native transaction containing this operation commits.
     */
    suspend operator fun invoke(
        mlsContext: MlsCoreCryptoContext,
        conversationId: ConversationId,
        subconversationId: SubconversationId
    ): Either<CoreFailure, PendingSubconversationProposal?>
}

@Inject
internal class LeaveSubconversationUseCaseImpl(
    val conversationApi: ConversationApi,
    val subconversationRepository: SubconversationRepository,
    @SelfUserId val selfUserId: UserId,
    val selfClientIdProvider: CurrentClientIdProvider,
    val subgroupProposals: PendingSubconversationProposals,
) : LeaveSubconversationUseCase {
    override suspend fun invoke(
        mlsContext: MlsCoreCryptoContext,
        conversationId: ConversationId,
        subconversationId: SubconversationId
    ): Either<CoreFailure, PendingSubconversationProposal?> =
        retrieveSubconversationGroupId(conversationId, subconversationId).flatMap { groupId ->
            groupId?.let { groupId ->
                val pendingProposal = subgroupProposals.current(groupId)
                wrapApiRequest {
                    conversationApi.leaveSubconversation(conversationId.toApi(), subconversationId.toApi())
                }.flatMap {
                    val retirement = pendingProposal?.let { subgroupProposals.markForRetirement(it) }
                    subconversationRepository.deleteSubconversation(conversationId, subconversationId)
                    wrapMLSRequest {
                        mlsContext.wipeConversation(groupId.toCrypto())
                    }.map { retirement }
                }
            } ?: Either.Right(null)
        }

    suspend fun retrieveSubconversationGroupId(
        conversationId: ConversationId,
        subconversationId: SubconversationId
    ): Either<CoreFailure, GroupID?> =
        selfClientIdProvider().flatMap { selfClientId ->
            subconversationRepository.getSubconversationInfo(conversationId, subconversationId)?.let {
                Either.Right(it)
            } ?: wrapApiRequest {
                conversationApi.fetchSubconversationDetails(conversationId.toApi(), subconversationId.toApi())
            }.flatMap {
                if (it.members.contains(SubconversationMemberDTO(selfClientId.value, selfUserId.value, selfUserId.domain))) {
                    Either.Right(GroupID(it.groupId))
                } else {
                    Either.Right(null)
                }
            }
        }
}
