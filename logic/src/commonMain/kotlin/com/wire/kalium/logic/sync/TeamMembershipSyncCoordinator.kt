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

package com.wire.kalium.logic.sync

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.wrapStorageRequest
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.getOrElse
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logger.KaliumLogger.Companion.ApplicationFlow.SYNC
import com.wire.kalium.logic.data.id.TeamId
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.sync.SlowSyncRepositoryImpl
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Bridges membership changes to the normal full sync, without resetting receiving or crypto state. */
internal class TeamMembershipSyncCoordinator(
    private val database: UserDatabaseBuilder,
    private val userRepository: UserRepository,
    private val selfUserId: UserId,
    logger: KaliumLogger = kaliumLogger,
) {
    private val logger = logger.withFeatureId(SYNC)

    suspend fun requestRefresh(teamId: TeamId): Either<CoreFailure, Unit> = wrapStorageRequest {
        database.writeMessageEffects {
            // Replayed events for the membership already synced must not start another full sync.
            if (users.getTeamIdByQualifiedID(selfUserId.toDao()) != teamId.value) {
                metadata.insertValue(teamId.value, PENDING_MEMBERSHIP_KEY)
            }
        }
    }

    /** Called at incremental startup and after committed event batches, outside their crypto transaction. */
    suspend fun refreshIfNeeded(checkPersonalAccount: Boolean): Boolean {
        val (pendingTeam, localTeam) = wrapStorageRequest {
            database.metadataDAO.valueByKey(PENDING_MEMBERSHIP_KEY) to
                if (checkPersonalAccount) database.userDAO.getTeamIdByQualifiedID(selfUserId.toDao()) else null
        }.getOrElse { throw KaliumSyncException("Reading pending team membership refresh failed", it) }

        if (pendingTeam == null && (!checkPersonalAccount || localTeam != null)) return false

        // Deliberately do not fetchSelfUser here: the full-sync request must be durable before the
        // local user changes, so an interrupted sync cannot leave contacts and settings stale forever.
        val remoteTeam = userRepository.fetchSelfTeamId()
            .getOrElse { throw KaliumSyncException("Checking remote team membership failed", it) }?.value
        if (pendingTeam != null && pendingTeam != remoteTeam) {
            throw KaliumSyncException(
                "Waiting for self to reflect the team join event",
                CoreFailure.Unknown(IllegalStateException("Team membership has not propagated yet")),
            )
        }
        if (remoteTeam == null) return false

        // Committing the completion-marker change can cancel this worker immediately through the
        // sync executor. Finish the atomic handoff and its trigger log before observing cancellation.
        return withContext(NonCancellable) {
            val requested = wrapStorageRequest {
                database.writeMessageEffects {
                    val currentPending = metadata.valueByKey(PENDING_MEMBERSHIP_KEY)
                    // A concurrent event must remain pending until its own membership is confirmed.
                    check(currentPending == null || currentPending == remoteTeam)
                    val changed = users.getTeamIdByQualifiedID(selfUserId.toDao()) != remoteTeam
                    if (changed) metadata.deleteValue(SlowSyncRepositoryImpl.LAST_SLOW_SYNC_INSTANT_KEY)
                    // One transaction: cancellation cannot leave a request that restarts the full sync again.
                    metadata.deleteValue(PENDING_MEMBERSHIP_KEY)
                    changed
                }
            }.getOrElse { throw KaliumSyncException("Requesting team membership full sync failed", it) }
            if (requested) {
                val source = if (pendingTeam == null) "self" else "join event"
                logger.i("Team membership changed; requesting full sync (source=$source)")
            }
            requested
        }
    }

    internal companion object {
        const val PENDING_MEMBERSHIP_KEY = "pendingTeamMembershipRefresh"
    }
}
