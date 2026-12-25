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
package com.wire.kalium.logic.feature.debug

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.data.client.CryptoTransactionProvider
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.conversation.Recipient
import com.wire.kalium.logic.data.message.SessionEstablisher
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.util.DebugKaliumApi
import com.wire.kalium.util.InternalKaliumApi
import dev.zacsweers.metro.Inject

@InternalKaliumApi
public interface EstablishSessionUseCase {

    /**
     * Establish a proteus session with another client
     *
     * @param userId the id of the user to whom the session established
     * @param clientId the id of the client of the user to whom the session should be established
     * @return an [EstablishSessionResult] containing a [CoreFailure] in case anything goes wrong
     * and [EstablishSessionResult.Success] in case everything succeeds
     */
    public suspend operator fun invoke(userId: UserId, clientId: ClientId): EstablishSessionResult
}

@DebugKaliumApi("Debug-only result for establishing Proteus sessions.")
public sealed class EstablishSessionResult {
    @DebugKaliumApi("Debug-only success result for establishing Proteus sessions.")
    public data object Success : EstablishSessionResult()

    @DebugKaliumApi("Debug-only failure result for establishing Proteus sessions.")
    public data class Failure(val coreFailure: CoreFailure) : EstablishSessionResult()
}

@OptIn(InternalKaliumApi::class)
@Inject
internal class EstablishSessionUseCaseImpl(
    private val sessionEstablisher: SessionEstablisher,
    private val transactionProvider: CryptoTransactionProvider
) : EstablishSessionUseCase {
    override suspend fun invoke(userId: UserId, clientId: ClientId): EstablishSessionResult {
        return transactionProvider.proteusTransaction("EstablishSession") { proteusContext ->
            sessionEstablisher.prepareRecipientsForNewOutgoingMessage(
                proteusContext,
                listOf(Recipient(id = userId, clients = listOf(clientId)))
            )
        }.fold({
            kaliumLogger.e("Failed to get establish session $it")
            EstablishSessionResult.Failure(it)
        }, {
            kaliumLogger.d("Established session with ${userId.toLogString()} with ${clientId.toLogString()}")
            EstablishSessionResult.Success
        })
    }
}
