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

package com.wire.kalium.logic.feature.user

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.error.wrapStorageRequest
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMapRightWithEither
import com.wire.kalium.common.functional.mapRight
import com.wire.kalium.common.functional.mapToRightOr
import com.wire.kalium.common.functional.nullableFold
import com.wire.kalium.logic.data.team.Team
import com.wire.kalium.logic.data.team.TeamRepository
import com.wire.kalium.logic.data.user.OtherUser
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.data.user.type.UserType
import com.wire.kalium.logic.data.user.type.isRegularTeamMember
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull

/**
 * Use case that allows observing the user details of a user locally,
 * or request it from API and save to DB, if there is no local data for such user.
 */
public interface ObserveUserInfoUseCase {
    public suspend operator fun invoke(userId: UserId): Flow<GetUserInfoResult>
}

@Inject
internal class ObserveUserInfoUseCaseImpl(
    private val userRepository: UserRepository,
    private val teamRepository: TeamRepository
) : ObserveUserInfoUseCase {

    override suspend fun invoke(userId: UserId): Flow<GetUserInfoResult> {
        return observeOtherUser(userId)
            .flatMapRightWithEither { otherUser ->
                observeOtherUserTeam(otherUser)
                    .mapRight { team -> GetUserInfoResult.Success(otherUser, team) }
            }
            .mapToRightOr(GetUserInfoResult.Failure)
    }

    private suspend fun observeOtherUser(userId: UserId): Flow<Either<CoreFailure, OtherUser>> =
        userRepository.getKnownUser(userId)
            .wrapStorageRequest()
            .mapNotNull { knownUser ->
                if (knownUser is Either.Left && knownUser.value is StorageFailure.DataNotFound) fetchMissingUser(userId) else knownUser
            }

    /** Null when the user was fetched: it is now stored, so UserRepository.getKnownUser emits it soon. */
    private suspend fun fetchMissingUser(userId: UserId): Either<CoreFailure, OtherUser>? =
        userRepository.fetchUsersByIds(setOf(userId)).nullableFold(
            { Either.Left(it) },
            { usersFound -> if (usersFound) null else Either.Left(StorageFailure.DataNotFound) }
        )

    /**
     * Users are allowed to fetch team details only if they are members of the same team
     * @see [UserType]
     */
    private suspend fun observeOtherUserTeam(otherUser: OtherUser): Flow<Either<CoreFailure, Team?>> {
        val teamId = otherUser.teamId
        return if (teamId != null && otherUser.userType.isRegularTeamMember()) {
            teamRepository.getTeam(teamId).map { localTeam ->
                if (localTeam == null) {
                    teamRepository.fetchTeamById(teamId)
                } else {
                    Either.Right(localTeam)
                }
            }
        } else {
            flowOf(Either.Right(null))
        }
    }
}
