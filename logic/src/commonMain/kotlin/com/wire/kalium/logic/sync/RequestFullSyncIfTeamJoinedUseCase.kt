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

import com.wire.kalium.common.error.wrapStorageRequest
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.common.functional.right
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logger.KaliumLogger.Companion.ApplicationFlow.SYNC
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.data.user.UserRepository

/**
 * Requests a full sync when a locally personal account already belongs to a team on the backend.
 *
 * Covers accounts whose own team join event was missed, or was handled before the backend returned the new team for self.
 * Failures are only logged, as the check runs again the next time incremental sync starts.
 */
internal class RequestFullSyncIfTeamJoinedUseCase(
    private val userRepository: UserRepository,
    private val selfTeamIdProvider: SelfTeamIdProvider,
    private val slowSyncRepository: SlowSyncRepository,
    logger: KaliumLogger = kaliumLogger,
) {
    private val logger = logger.withFeatureId(SYNC)

    suspend operator fun invoke() {
        selfTeamIdProvider().flatMap { localTeamId ->
            if (localTeamId != null) Unit.right() else checkRemoteTeam()
        }.onFailure { logger.w("Could not check whether self joined a team: $it") }
    }

    private suspend fun checkRemoteTeam() = userRepository.fetchSelfTeamId().flatMap { remoteTeamId ->
        if (remoteTeamId == null) return@flatMap Unit.right()
        logger.i("Self joined a team on another client; requesting full sync")
        wrapStorageRequest { slowSyncRepository.clearLastSlowSyncCompletionInstant() }
    }
}
