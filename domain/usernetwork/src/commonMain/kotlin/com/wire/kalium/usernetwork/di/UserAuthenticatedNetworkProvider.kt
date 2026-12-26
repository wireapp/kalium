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

package com.wire.kalium.usernetwork.di

import co.touchlab.stately.collections.ConcurrentMutableMap
import com.wire.kalium.network.api.model.UserId
import com.wire.kalium.network.networkContainer.AuthenticatedNetworkContainer

public data class UserAuthenticatedNetworkApis(public val container: AuthenticatedNetworkContainer)

/** Keeps one [UserAuthenticatedNetworkApis] per account. */
public abstract class UserAuthenticatedNetworkProvider {
    private val apisCacheByUserId = ConcurrentMutableMap<UserId, UserAuthenticatedNetworkApis>()

    public fun get(userId: UserId): UserAuthenticatedNetworkApis? = apisCacheByUserId[userId]

    public fun getOrCreate(
        userId: UserId,
        creator: () -> UserAuthenticatedNetworkApis
    ): UserAuthenticatedNetworkApis = apisCacheByUserId.computeIfAbsent(userId) {
        creator()
    }

    public fun remove(userId: UserId): UserAuthenticatedNetworkApis? = apisCacheByUserId.remove(userId)
}

public class PlatformUserAuthenticatedNetworkProvider : UserAuthenticatedNetworkProvider()
