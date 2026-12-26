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
import com.wire.kalium.common.error.wrapStorageRequest
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.fold
import com.wire.kalium.logic.data.team.Team
import com.wire.kalium.logic.data.team.TeamRepository
import com.wire.kalium.logic.data.user.OtherUser
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.data.user.type.UserType
import com.wire.kalium.logic.data.user.type.isRegularTeamMember
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.firstOrNull

/**
 * Use case that allows getting the user details of a user, either locally or externally
 */
public interface GetUserInfoUseCase {
    /**
     * Use case [GetUserInfoUseCase] operation
     *
     * @param userId the target user identifier
     * @return a [GetUserInfoResult] indicating the operation result
     */
    public suspend operator fun invoke(userId: UserId): GetUserInfoResult
}

@Inject
internal class GetUserInfoUseCaseImpl(
    private val userRepository: UserRepository,
    private val teamRepository: TeamRepository
) : GetUserInfoUseCase {

    override suspend fun invoke(userId: UserId): GetUserInfoResult {
        return getOtherUser(userId).fold(
            { GetUserInfoResult.Failure },
            { otherUser ->
                getOtherUserTeam(otherUser).fold(
                    { GetUserInfoResult.Failure },
                    { team -> GetUserInfoResult.Success(otherUser, team) }
                )
            }
        )
    }

    private suspend fun getOtherUser(userId: UserId): Either<CoreFailure, OtherUser> {
        return wrapStorageRequest {
            val localOtherUser = userRepository.getKnownUser(userId).firstOrNull()

            return if (localOtherUser != null) {
                Either.Right(localOtherUser)
            } else {
                userRepository.userById(userId)
            }
        }
    }

    /**
     * Users are allowed to fetch team details only if they are members of the same team
     * @see [UserType]
     */
    private suspend fun getOtherUserTeam(otherUser: OtherUser): Either<CoreFailure, Team?> {
        val teamId = otherUser.teamId
        return if (teamId != null && otherUser.userType.isRegularTeamMember()) {
            val localTeam = teamRepository.getTeam(teamId).firstOrNull()

            if (localTeam == null) {
                teamRepository.fetchTeamById(teamId)
            } else {
                Either.Right(localTeam)
            }
        } else {
            Either.Right(null)
        }
    }

}

public sealed class GetUserInfoResult {
    public class Success(public val otherUser: OtherUser, public val team: Team?) : GetUserInfoResult()
    public data object Failure : GetUserInfoResult()
}
