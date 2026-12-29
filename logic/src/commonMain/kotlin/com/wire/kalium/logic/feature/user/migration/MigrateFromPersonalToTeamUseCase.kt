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
package com.wire.kalium.logic.feature.user.migration

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.logic.data.id.TeamId
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.user.SyncContactsUseCase
import com.wire.kalium.common.functional.fold
import com.wire.kalium.network.exceptions.KaliumException

/**
 * Use case to migrate user personal account to team account.
 * This needs at least API V7 to work.
 */
public interface MigrateFromPersonalToTeamUseCase {
    public suspend operator fun invoke(teamName: String): MigrateFromPersonalToTeamResult
}

public sealed class MigrateFromPersonalToTeamResult {
    public data object Success : MigrateFromPersonalToTeamResult()
    public data class Error(val failure: MigrateFromPersonalToTeamFailure) :
        MigrateFromPersonalToTeamResult()
}

public sealed class MigrateFromPersonalToTeamFailure {

    public data class UnknownError(val coreFailure: CoreFailure) : MigrateFromPersonalToTeamFailure()
    public class UserAlreadyInTeam : MigrateFromPersonalToTeamFailure() {
        public companion object {
            public const val ERROR_LABEL: String = "user-already-in-a-team"
        }
    }

    public data object NoNetwork : MigrateFromPersonalToTeamFailure()
}

internal class MigrateFromPersonalToTeamUseCaseImpl internal constructor(
    private val selfUserId: UserId,
    private val userRepository: UserRepository,
    private val syncContacts: SyncContactsUseCase,
    private val invalidateTeamId: () -> Unit
) : MigrateFromPersonalToTeamUseCase {
    override suspend operator fun invoke(
        teamName: String,
    ): MigrateFromPersonalToTeamResult {
        return userRepository.migrateUserToTeam(teamName).fold({ error ->
            val failure = when {
                error is NetworkFailure.NoNetworkConnection -> MigrateFromPersonalToTeamFailure.NoNetwork
                error.isUserAlreadyInTeam() -> MigrateFromPersonalToTeamFailure.UserAlreadyInTeam()
                else -> MigrateFromPersonalToTeamFailure.UnknownError(error)
            }
            MigrateFromPersonalToTeamResult.Error(failure)
        }, { user ->
            userRepository.updateTeamId(selfUserId, TeamId(user.teamId))
            invalidateTeamId()
            syncContacts()
            MigrateFromPersonalToTeamResult.Success
        })
    }

    private fun CoreFailure.isUserAlreadyInTeam(): Boolean {
        val requestError = (this as? NetworkFailure.ServerMiscommunication)?.kaliumException as? KaliumException.InvalidRequestError
        return requestError?.errorResponse?.label == MigrateFromPersonalToTeamFailure.UserAlreadyInTeam.ERROR_LABEL
    }
}
