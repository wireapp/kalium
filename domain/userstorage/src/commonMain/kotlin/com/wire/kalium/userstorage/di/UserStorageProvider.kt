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

/** Keeps one open [UserStorage] per account. */
public abstract class UserStorageProvider {
    private class Entry(val storage: UserStorage, private val reopensAfterWipe: Boolean) {
        val wasClosed: Boolean get() = reopensAfterWipe && storage.database.isClosed
        val isWiping: Boolean get() = reopensAfterWipe && storage.database.isWiping
    }

    private val storages = ConcurrentMutableMap<UserId, Entry>()

    public fun get(userId: UserId): UserStorage? =
        storages[userId]?.takeUnless { it.wasClosed || it.isWiping }?.storage

    public fun getOrCreate(
        userId: UserId,
        platformUserStorageProperties: PlatformUserStorageProperties,
        shouldEncryptData: Boolean = true,
        dbInvalidationControlEnabled: Boolean,
    ): UserStorage = storages.block { cache ->
        val cached = cache[userId]
        val live = cached?.takeUnless { it.wasClosed }
        // Check after observing closure. Never replace the cache entry while nuke is still deleting the file.
        check(cached?.isWiping != true && live?.wasClosed != true) { "The user database is being wiped" }
        val entry = live ?: Entry(
            create(userId, shouldEncryptData, platformUserStorageProperties, dbInvalidationControlEnabled),
            reopensAfterWipe(platformUserStorageProperties)
        ).also { cache[userId] = it }
        entry.storage
    }

    /** Whether storage that a wipe closed is replaced the next time it is opened. */
    internal open fun reopensAfterWipe(properties: PlatformUserStorageProperties): Boolean = false

    protected abstract fun create(
        userId: UserId,
        shouldEncryptData: Boolean,
        platformProperties: PlatformUserStorageProperties,
        dbInvalidationControlEnabled: Boolean
    ): UserStorage

    public fun remove(userId: UserId): UserStorage? = storages.block { cache ->
        if (cache[userId]?.isWiping == true) null else cache.remove(userId)?.storage
    }
}

public expect class PlatformUserStorageProperties
