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

package com.wire.kalium.logic.feature.debug

import com.wire.kalium.common.functional.fold
import com.wire.kalium.logic.data.client.CryptoTransactionProvider
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationsUseCase
import com.wire.kalium.logic.feature.conversation.RecoverMLSConversationsForUserResult
import com.wire.kalium.logic.feature.conversation.RecoverMLSConversationsForUserUseCase
import com.wire.kalium.logic.feature.conversation.RecoverMLSConversationsForUserUseCaseImpl
import com.wire.kalium.logic.feature.conversation.RecoverMLSConversationsUseCase
import com.wire.kalium.logic.sync.SyncStateObserver
import dev.zacsweers.metro.Inject

/** Unlike the recovery apps use, it waits for sync and also joins groups whose welcome is still pending. */
@Inject
internal class RecoverMLSConversationsWithPendingWelcomes(
    private val syncStateObserver: SyncStateObserver,
    recoverEstablishedMLSConversations: RecoverMLSConversationsUseCase,
    joinPendingMLSConversations: JoinExistingMLSConversationsUseCase,
    transactionProvider: CryptoTransactionProvider,
) : RecoverMLSConversationsForUserUseCase {
    private val recoverMLSConversations = RecoverMLSConversationsForUserUseCaseImpl(
        recoverEstablishedMLSConversations,
        joinPendingMLSConversations,
        transactionProvider,
        includePendingWelcome = true,
    )

    override suspend fun invoke(): RecoverMLSConversationsForUserResult = syncStateObserver.waitUntilLiveOrFailure().fold(
        { RecoverMLSConversationsForUserResult.Failure(it) },
        { recoverMLSConversations() },
    )
}
