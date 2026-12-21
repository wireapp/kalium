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

package com.wire.kalium.logic.data.id

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.onSuccess
import co.touchlab.stately.concurrency.AtomicReference

/**
 * Caches the self team ID once it's known.
 * A missing team is read again each time, because a personal account can join a team at any time.
 */
internal class CachedSelfTeamIdProvider(
    private val readTeamId: suspend () -> Either<CoreFailure, TeamId?>,
) : SelfTeamIdProvider {
    private val cachedTeamId = AtomicReference<TeamId?>(null)

    override suspend fun invoke(): Either<CoreFailure, TeamId?> = cachedTeamId.get()?.let { Either.Right(it) }
        ?: readTeamId().onSuccess { if (it != null) cachedTeamId.set(it) }

    fun invalidate() {
        cachedTeamId.set(null)
    }
}
