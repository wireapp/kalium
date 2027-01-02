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

package com.wire.kalium.logic.cache

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.di.account.AccountScope
import com.wire.kalium.util.DelicateKaliumApi
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@Inject
@SingleIn(AccountScope::class)
internal class CachedCurrentClientIdProvider(
    // Deferred: the client repository uses the network session, which needs the client ID.
    private val clientRepository: Lazy<ClientRepository>,
) : CurrentClientIdProvider {

    var cachedClientId: ClientId? = null
        private set

    @OptIn(DelicateKaliumApi::class) // Fills the cache, so it needs the uncached client ID.
    override suspend fun invoke(): Either<CoreFailure, ClientId> =
        cachedClientId?.let { Either.Right(it) }
            ?: clientRepository.value.currentClientId().onSuccess { cachedClientId = it }

    fun clear() {
        cachedClientId = null
    }
}
