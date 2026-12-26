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
package com.wire.kalium.persistence.db

import com.wire.kalium.persistence.dao.UserIDEntity
import java.util.concurrent.ConcurrentHashMap

/**
 * Provides an in-memory cache for in-memory databases.
 *
 * Useful to hold a database across logins and logouts without losing the data in between.
 * Sessions with different root paths keep their crypto state apart, so they must not share a database either.
 */
internal object InMemoryDatabaseCache {
    private data class Key(val rootPath: String, val userId: UserIDEntity)

    private val cache = ConcurrentHashMap<Key, UserDatabaseBuilder>()

    /** Returns the cached database, or the result of [create] if there is none or it was closed by a wipe. */
    fun getOrCreate(
        rootPath: String,
        userId: UserIDEntity,
        create: () -> UserDatabaseBuilder
    ): UserDatabaseBuilder = checkNotNull(
        cache.compute(Key(rootPath, userId)) { _, cached -> cached?.takeUnless { it.isClosed } ?: create() }
    )

    /**
     * Clears the entry of [userId] below [rootPath] from the cache.
     *
     * @return `true` if the entry was successfully cleared, `false` if it didn't exist.
     */
    fun clearEntry(rootPath: String, userId: UserIDEntity): Boolean = cache.remove(Key(rootPath, userId)) != null
}
