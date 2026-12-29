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

package com.wire.kalium.userstorage.di

import co.touchlab.stately.collections.ConcurrentMutableMap
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.persistence.db.UserDatabaseBuilder

public data class UserStorage(public val database: UserDatabaseBuilder)

/**
 * Provides in-memory caching for [UserStorage] instances keyed by [UserId].
 *
 * Cache scope is controlled by the shared provider policy [PROVIDER_CACHE_SCOPE]:
 * - [ProviderCacheScope.GLOBAL]: all [UserStorageProvider] instances share one cache map.
 * - [ProviderCacheScope.LOCAL]: each [UserStorageProvider] instance owns a private cache map.
 */
public abstract class UserStorageProvider {
    private class Entry(val storage: UserStorage, trackOwners: Boolean) {
        private val owners = if (trackOwners) mutableSetOf<Any>() else null

        val wasClosed: Boolean get() = owners != null && storage.database.isClosed
        val isWiping: Boolean get() = owners != null && storage.database.isWiping

        fun acquire(owner: Any) {
            owners?.add(owner)
        }

        fun canEvictAfterRelease(owner: Any): Boolean {
            if (owners == null || wasClosed) return true
            return owners.remove(owner) && owners.isEmpty()
        }
    }

    private val owner = Any()

    private companion object {
        val sharedUserStorageCache: ConcurrentMutableMap<UserId, Entry> = ConcurrentMutableMap()
    }

    private val providerUserStorageCache: ConcurrentMutableMap<UserId, Entry> =
        when (PROVIDER_CACHE_SCOPE) {
            ProviderCacheScope.GLOBAL -> sharedUserStorageCache
            ProviderCacheScope.LOCAL -> ConcurrentMutableMap()
        }

    public fun get(userId: UserId): UserStorage? =
        providerUserStorageCache[userId]?.takeUnless { it.wasClosed || it.isWiping }?.storage

    public fun getOrCreate(
        userId: UserId,
        platformUserStorageProperties: PlatformUserStorageProperties,
        shouldEncryptData: Boolean = true,
        dbInvalidationControlEnabled: Boolean,
    ): UserStorage = providerUserStorageCache.block { cache ->
        val cached = cache[userId]
        val live = cached?.takeUnless { it.wasClosed }
        // Check after observing closure. Never replace the cache entry while nuke is still deleting the file.
        check(cached?.isWiping != true && live?.wasClosed != true) { "The user database is being wiped" }
        val entry = live ?: Entry(
            create(userId, shouldEncryptData, platformUserStorageProperties, dbInvalidationControlEnabled),
            trackOwners(platformUserStorageProperties)
        ).also { cache[userId] = it }
        entry.acquire(owner)
        entry.storage
    }

    internal open fun trackOwners(properties: PlatformUserStorageProperties): Boolean = false

    protected abstract fun create(
        userId: UserId,
        shouldEncryptData: Boolean,
        platformProperties: PlatformUserStorageProperties,
        dbInvalidationControlEnabled: Boolean
    ): UserStorage

    // A shared database stays open until its last owner releases it.
    public fun remove(userId: UserId): UserStorage? = providerUserStorageCache.block { cache ->
        val entry = cache[userId] ?: return@block null
        if (entry.canEvictAfterRelease(owner) && !entry.isWiping) cache.remove(userId)?.storage else null
    }
}

public expect class PlatformUserStorageProperties
