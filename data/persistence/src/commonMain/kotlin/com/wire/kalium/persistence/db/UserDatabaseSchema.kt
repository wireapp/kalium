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
 * Speeds up migration [INDEX_CLEANUP_VERSION] of the user database on SQLCipher.
 *
 * SQLCipher overwrites every page it frees (`secure_delete`). For a migration that drops large indexes that is most of
 * the writing, so it is off for that migration only. In an encrypted database the freed pages stay encrypted, and they
 * never held message text. This can't be part of the `.sqm` file, because Android rejects statements that return a row there.
 */
internal fun SqlSchema<QueryResult.Value<Unit>>.withFastIndexCleanup(): SqlSchema<QueryResult.Value<Unit>> {
    val schema = this
    return object : SqlSchema<QueryResult.Value<Unit>> by schema {
        override fun migrate(
            driver: SqlDriver,
            oldVersion: Long,
            newVersion: Long,
            vararg callbacks: AfterVersion
        ): QueryResult.Value<Unit> {
            if (oldVersion > INDEX_CLEANUP_VERSION || newVersion <= INDEX_CLEANUP_VERSION) {
                return schema.migrate(driver, oldVersion, newVersion, *callbacks)
            }
            schema.migrate(driver, oldVersion, INDEX_CLEANUP_VERSION, *callbacks)
            val secureDelete = driver.secureDelete()
            driver.secureDelete(0)
            schema.migrate(driver, INDEX_CLEANUP_VERSION, INDEX_CLEANUP_VERSION + 1, *callbacks)
            driver.secureDelete(secureDelete)
            return schema.migrate(driver, INDEX_CLEANUP_VERSION + 1, newVersion, *callbacks)
        }
    }
}

private fun SqlDriver.secureDelete(newValue: Long? = null): Long =
    executeQuery(null, "PRAGMA secure_delete" + newValue?.let { " = $it" }.orEmpty(), { cursor ->
        check(cursor.next().value)
        QueryResult.Value(checkNotNull(cursor.getLong(0)))
    }, 0).value

/** Migration `174.sqm`. */
private const val INDEX_CLEANUP_VERSION = 174L
