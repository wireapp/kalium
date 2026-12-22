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
package com.wire.kalium.logic.feature.team

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.common.functional.right
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logger.KaliumLogger.Companion.ApplicationFlow.SYNC
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.logic.data.team.SelfTeamRefreshRepository
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.sync.SyncStateObserver

/**
 * Requests a refresh of the self team's data when the backend has the self user in a team that isn't stored locally.
 *
 * Team accounts return without a request, because a user can't move to another team.
 * The refresh itself runs in [com.wire.kalium.logic.sync.SelfTeamRefreshManager].
 */
internal interface CheckSelfTeamMembershipUseCase {
    suspend operator fun invoke()
}

internal class CheckSelfTeamMembershipUseCaseImpl(
    private val syncStateObserver: SyncStateObserver,
    private val selfTeamIdProvider: SelfTeamIdProvider,
    private val userRepository: UserRepository,
    private val selfTeamRefreshRepository: SelfTeamRefreshRepository,
    logger: KaliumLogger = kaliumLogger,
) : CheckSelfTeamMembershipUseCase {
    private val logger = logger.withFeatureId(SYNC)

    override suspend operator fun invoke() {
        syncStateObserver.waitUntilLiveOrFailure()
            .flatMap { selfTeamIdProvider() }
            .flatMap { localTeamId -> if (localTeamId == null) requestRefreshIfInRemoteTeam() else Unit.right() }
            .onFailure { logger.w("Could not check self team membership: $it") }
    }

    private suspend fun requestRefreshIfInRemoteTeam(): Either<CoreFailure, Unit> =
        userRepository.getRemoteSelfTeamId().flatMap { remoteTeamId ->
            if (remoteTeamId == null) {
                Unit.right()
            } else {
                logger.i("Self user is in a team that isn't stored locally, requesting a refresh")
                selfTeamRefreshRepository.setNeedsRefresh(true)
            }
        }
}
