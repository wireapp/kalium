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

package com.wire.kalium.persistence.db

import app.cash.sqldelight.db.AfterVersion
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema

/**
 * Speeds up the user database migrations [FIRST_LARGE_MIGRATION] to [LAST_LARGE_MIGRATION], which drop large indexes and rebuild
 * the message tables. The settings apply to these migrations only, and can't be part of the `.sqm` files, because Android rejects
 * statements that return a row there.
 *
 * - `secure_delete`: SQLCipher overwrites every page it frees. In an encrypted database the freed pages stay encrypted. The old
 *   message tables stay in them until the file is compacted, which has to happen anyway to make the file smaller.
 * - `cache_size` and `soft_heap_limit`: message ids are random, so the copy jumps around in the id indexes. With the default 2 MB
 *   cache most jumps read and decrypt a page again. Android also limits SQLite to 8 MB of memory, so a larger cache needs both.
 */
internal fun SqlSchema<QueryResult.Value<Unit>>.withFastLargeMigrations(): SqlSchema<QueryResult.Value<Unit>> {
    val schema = this
    return object : SqlSchema<QueryResult.Value<Unit>> by schema {
        override fun migrate(
            driver: SqlDriver,
            oldVersion: Long,
            newVersion: Long,
            vararg callbacks: AfterVersion
        ): QueryResult.Value<Unit> {
            val start = maxOf(oldVersion, FIRST_LARGE_MIGRATION)
            val end = minOf(newVersion, LAST_LARGE_MIGRATION + 1)
            if (start >= end) return schema.migrate(driver, oldVersion, newVersion, *callbacks)

            schema.migrate(driver, oldVersion, start, *callbacks)
            driver.withFastWrites { schema.migrate(driver, start, end, *callbacks) }
            return schema.migrate(driver, end, newVersion, *callbacks)
        }
    }
}

private inline fun SqlDriver.withFastWrites(block: () -> Unit) {
    val secureDelete = pragma("secure_delete")
    val cacheSize = pragma("cache_size")
    val heapLimit = pragma("soft_heap_limit")
    setPragma("secure_delete", 0)
    execute(null, "PRAGMA cache_size = -$CACHE_KIB", 0)
    // 0 means no limit. The limit is shared by all databases of the process, so it has to be restored even after a failure.
    val raiseHeapLimit = heapLimit in 1 until HEAP_LIMIT_BYTES
    if (raiseHeapLimit) setPragma("soft_heap_limit", HEAP_LIMIT_BYTES)
    try {
        block()
    } finally {
        if (raiseHeapLimit) setPragma("soft_heap_limit", heapLimit)
        execute(null, "PRAGMA cache_size = $cacheSize", 0)
        setPragma("secure_delete", secureDelete)
    }
}

private fun SqlDriver.pragma(name: String): Long = pragmaQuery("PRAGMA $name")

/** Only for settings that return their new value. Android rejects those as a plain statement, and JVM rejects the others as a query. */
private fun SqlDriver.setPragma(name: String, value: Long) {
    pragmaQuery("PRAGMA $name = $value")
}

private fun SqlDriver.pragmaQuery(sql: String): Long = executeQuery(null, sql, { cursor ->
    check(cursor.next().value)
    QueryResult.Value(checkNotNull(cursor.getLong(0)))
}, 0).value

/** Migration `174.sqm`. */
private const val FIRST_LARGE_MIGRATION = 174L

/** Migration `175.sqm`. */
private const val LAST_LARGE_MIGRATION = 175L
private const val CACHE_KIB = 32_000L
private const val HEAP_LIMIT_BYTES = 64_000_000L
