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

package com.wire.kalium.logic.feature.call.usecase

import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.call.CallStatus
import com.wire.kalium.logic.data.call.EndCallOnMLSResetUseCase
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.di.account.AccountScope
import com.wire.kalium.logic.feature.call.CallManager
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Suppress("TooGenericExceptionCaught")
@Inject
@SingleIn(AccountScope::class)
internal class EndCallOnMLSResetUseCaseImpl(
    private val callManager: Lazy<CallManager>,
    private val callRepository: CallRepository,
) : EndCallOnMLSResetUseCase {

    private val mutex = Mutex()

    override suspend fun invoke(conversationId: ConversationId) = mutex.withLock {

        val hasActiveCall = callRepository.activeCallsFlow().first().any { it.conversationId == conversationId }

        if (!hasActiveCall) return@withLock

        callRepository.updateCallStatusById(conversationId, CallStatus.CLOSED)
        callRepository.updateIsCameraOnById(conversationId, false)
        callManager.value.endCall(conversationId)
    }
}
