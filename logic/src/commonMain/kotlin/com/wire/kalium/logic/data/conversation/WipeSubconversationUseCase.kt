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
package com.wire.kalium.logic.data.conversation

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.wrapMLSRequest
import com.wire.kalium.common.error.wrapStorageNullableRequest
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.cryptography.MlsCoreCryptoContext
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.SubconversationId
import com.wire.kalium.logic.data.id.toCrypto
import com.wire.kalium.logic.data.message.PendingSubconversationProposals

/**
 * Removes the local state of a subconversation once self is no longer a member of its parent conversation.
 *
 * Unlike [LeaveSubconversationUseCase] this does not call the backend: it has already removed self from the
 * subconversation and rejects a leave request from a non-member.
 */
internal interface WipeSubconversationUseCase {
    suspend operator fun invoke(
        mlsContext: MlsCoreCryptoContext,
        conversationId: ConversationId,
        subconversationId: SubconversationId
    ): Either<CoreFailure, Unit>
}

internal class WipeSubconversationUseCaseImpl(
    private val subconversationRepository: SubconversationRepository,
    private val subgroupProposals: PendingSubconversationProposals,
) : WipeSubconversationUseCase {
    override suspend fun invoke(
        mlsContext: MlsCoreCryptoContext,
        conversationId: ConversationId,
        subconversationId: SubconversationId
    ): Either<CoreFailure, Unit> =
        wrapStorageNullableRequest {
            subconversationRepository.getSubconversationInfo(conversationId, subconversationId)?.also { groupId ->
                // The proposal scheduler drops a marked proposal once the native transaction has committed the wipe.
                subgroupProposals.current(groupId)?.let { subgroupProposals.markForRetirement(it) }
                subconversationRepository.deleteSubconversation(conversationId, subconversationId)
            }
        }.flatMap { groupId ->
            wrapMLSRequest {
                groupId?.toCrypto()?.let { if (mlsContext.conversationExists(it)) mlsContext.wipeConversation(it) }
                Unit
            }
        }
}
