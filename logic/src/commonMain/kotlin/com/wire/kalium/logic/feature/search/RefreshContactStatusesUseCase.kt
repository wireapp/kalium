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
package com.wire.kalium.logic.feature.search

import com.wire.kalium.logic.data.publicuser.SearchUserRepository
import com.wire.kalium.logic.data.user.ContactStatus
import com.wire.kalium.logic.data.user.UserId
import dev.zacsweers.metro.Inject

/** Fetches transient contact status; unavailable users are omitted and no values are persisted. */
public interface RefreshContactStatusesUseCase {
    public suspend operator fun invoke(userIds: Set<UserId>): Map<UserId, ContactStatus?>
}

@Inject
internal class RefreshContactStatusesUseCaseImpl(
    private val repository: SearchUserRepository,
) : RefreshContactStatusesUseCase {
    override suspend fun invoke(userIds: Set<UserId>): Map<UserId, ContactStatus?> =
        repository.fetchContactStatuses(userIds)
}
