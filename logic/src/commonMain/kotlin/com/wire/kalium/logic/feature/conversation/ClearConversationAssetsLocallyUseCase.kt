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
import com.wire.kalium.logic.data.asset.AssetRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.di.account.AccountScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

internal interface ClearConversationAssetsLocallyUseCase {
    /**
     * Clear all conversation assets from local storage
     *
     * @param conversationId - id of conversation in which assets should be cleared
     */
    suspend operator fun invoke(conversationId: ConversationId): Either<CoreFailure, Unit>
}

@Inject
@SingleIn(AccountScope::class)
internal class ClearConversationAssetsLocallyUseCaseImpl(
    private val messageRepository: MessageRepository,
    private val assetRepository: AssetRepository
) : ClearConversationAssetsLocallyUseCase {
    override suspend fun invoke(conversationId: ConversationId): Either<CoreFailure, Unit> =
        messageRepository.getAllAssetIdsFromConversationId(conversationId).flatMap { ids ->
            var result: Either<CoreFailure, Unit> = Either.Right(Unit)
            for (id in ids) {
                val cleanup = assetRepository.deleteAssetLocally(id)
                if (result is Either.Right) result = cleanup
            }
            result
        }
}
