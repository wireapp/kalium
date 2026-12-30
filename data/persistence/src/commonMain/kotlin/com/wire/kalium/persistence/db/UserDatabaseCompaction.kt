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

import app.cash.sqldelight.db.SqlDriver
import com.wire.kalium.persistence.kaliumLogger

/**
 * Gives the space of the old message tables back to the device and removes the old copies of messages in it, once after
 * migration `175.sqm`.
 *
 * SQLite can't do this inside the migration, so the migration leaves a marker. The marker goes away only when this succeeds: after a
 * crash or without enough free storage the database still works, and the next start tries again.
 *
 * SQLCipher builds the compacted copy in memory by default, which can be too much for a large database. This uses a temporary file
 * instead, which SQLCipher encrypts with the key of the database.
 *
 * @param tempDirectory where to put the temporary file, or null on platforms where SQLite finds a directory itself.
 */
@Suppress("TooGenericExceptionCaught")
internal fun SqlDriver.compactAfterMigration(tempDirectory: String? = null) {
    try {
        if (!isCompactionPending()) return
        kaliumLogger.i("Compacting the user database")
        tempDirectory?.let { execute(null, "PRAGMA temp_store_directory = '${it.replace("'", "''")}'", 0) }
        execute(null, "PRAGMA temp_store = 1", 0)
        try {
            execute(null, "VACUUM", 0)
        } finally {
            execute(null, "PRAGMA temp_store = 0", 0)
            tempDirectory?.let { execute(null, "PRAGMA temp_store_directory = ''", 0) }
        }
        execute(null, "DELETE FROM Metadata WHERE key = '$COMPACTION_PENDING_KEY'", 0)
        // With WAL, the file only shrinks once the log is written back.
        executeQuery(null, "PRAGMA wal_checkpoint(TRUNCATE)", { cursor -> cursor.next() }, 0)
        kaliumLogger.i("Compacted the user database")
    } catch (failure: Exception) {
        kaliumLogger.w("Could not compact the user database, trying again on the next start", failure)
    }
}

private fun SqlDriver.isCompactionPending(): Boolean =
    executeQuery(null, "SELECT 1 FROM Metadata WHERE key = '$COMPACTION_PENDING_KEY'", { cursor -> cursor.next() }, 0).value

/** Written by `175.sqm`. */
private const val COMPACTION_PENDING_KEY = "user_database_compaction_pending"
