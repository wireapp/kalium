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

package com.wire.kalium.logic.sync

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.wrapStorageRequest
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logger.KaliumLogger.Companion.ApplicationFlow.SYNC
import com.wire.kalium.logic.data.sync.IncrementalSyncRepository
import com.wire.kalium.logic.data.sync.IncrementalSyncStatus
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/**
 * Refreshes self's team data once sync is live, while a refresh is pending.
 *
 * The pending flag survives restarts. A failed refresh keeps it, and runs again the next time sync becomes live.
 */
internal class SelfTeamRefreshManager(
    private val incrementalSyncRepository: IncrementalSyncRepository,
    private val slowSyncRepository: SlowSyncRepository,
    private val refreshSelfTeamMembership: suspend () -> Either<CoreFailure, Unit>,
    logger: KaliumLogger = kaliumLogger,
) {
    private val logger = logger.withFeatureId(SYNC)

    suspend operator fun invoke() {
        combine(
            incrementalSyncRepository.incrementalSyncState.map { it is IncrementalSyncStatus.Live },
            slowSyncRepository.observeNeedsToRefreshSelfTeam(),
        ) { isLive, isRefreshNeeded -> isLive && isRefreshNeeded }
            .distinctUntilChanged()
            .filter { it }
            .collect { refresh() }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun refresh() {
        try {
            refreshSelfTeamMembership()
                .flatMap { wrapStorageRequest { slowSyncRepository.setNeedsToRefreshSelfTeam(false) } }
                .fold(
                    { logger.w("Could not refresh self team membership: $it") },
                    { logger.i("Refreshed self team membership") }
                )
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            logger.w("Could not refresh self team membership", exception)
        }
    }
}
