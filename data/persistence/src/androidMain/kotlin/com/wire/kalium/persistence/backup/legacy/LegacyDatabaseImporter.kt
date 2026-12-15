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

package com.wire.kalium.persistence.backup.legacy

import com.wire.kalium.persistence.ImportContentQueries
import com.wire.kalium.persistence.UserDatabase
import com.wire.kalium.persistence.db.PlatformDatabaseData
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import com.wire.kalium.persistence.db.checkFKViolations
import com.wire.kalium.persistence.db.migrate
import com.wire.kalium.persistence.db.userDatabaseDriverByPath
import kotlin.coroutines.cancellation.CancellationException

/**
 * Imports the database file of a legacy Android backup (`.zip`) into the user database.
 *
 * The legacy format predates the cross-platform backup (`:domain:backup`) and is only kept so that Android can still
 * restore backups created by older app versions.
 */
interface LegacyDatabaseImporter {
    /**
     * Merges the content of the backup database at [filePath] into the user database, keeping existing rows on conflict.
     * @param fromOtherClient whether the backup was created by another client, in which case call history is skipped.
     */
    suspend fun importFromFile(filePath: String, fromOtherClient: Boolean)
}

internal class LegacyDatabaseImporterImpl internal constructor(
    private val localDatabase: UserDatabaseBuilder,
    private val importContentQueries: ImportContentQueries,
    private val isDataEncrypted: Boolean,
    private val platformDatabaseData: PlatformDatabaseData,
) : LegacyDatabaseImporter {
    private val localDBDriver = localDatabase.sqlDriver

    override suspend fun importFromFile(filePath: String, fromOtherClient: Boolean) {

        userDatabaseDriverByPath(platformDatabaseData, filePath, null, false).also {
            val isMigrated = it.migrate(UserDatabase.Schema)
            if (!isMigrated) throw IllegalStateException("Database is not migrated")
            if (it.checkFKViolations()) throw IllegalStateException("Database has FK violations")
            it.close()
        }

        localDatabase.database.transaction {
            attachBackupDB(filePath)

            with(importContentQueries) {
                importUserTable()
                importConversationTable()
                importMessageTable()
                if (!fromOtherClient) importCallsTable()
                importMessageAssetContentTable()
                importMessageRestrictedAssetContentTable()
                importMessageSystemContentTable()
                importMessageMentionTable()
                importMessageMissedCallContentTable()
                importMessageTextContentTable()
                importMessageUnknownContentTable()
                importReactionTable()
                importReceiptTable()
                importCompositeButtons()
                importPollContentTable()
                importPollVoteContentTable()
                importMessageLocationContentTable()
            }
        }

        optimizeAfterImport()
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun optimizeAfterImport() {
        try {
            localDatabase.databaseOptimizer.optimize()
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            // Best-effort maintenance; a restore should not fail because SQLite skipped optimization.
        }
    }

    private fun attachBackupDB(filePath: String) {
        if (isDataEncrypted) {
            localDBDriver.execute(null, """ATTACH ? AS $BACKUP_DB_ALIAS KEY ''""", 1) {
                bindString(0, filePath)
            }
        } else {
            localDBDriver.execute(null, """ATTACH ? AS $BACKUP_DB_ALIAS""", 1) {
                bindString(0, filePath)
            }
        }
    }

    private companion object {
        // this key must be the same as the one used in ImportContentQueries.kt carefuller when changing it
        const val BACKUP_DB_ALIAS = "backup_db"
    }
}

/** Importer that merges a legacy Android backup database file into this user database. */
val UserDatabaseBuilder.legacyDatabaseImporter: LegacyDatabaseImporter
    get() = LegacyDatabaseImporterImpl(
        localDatabase = this,
        importContentQueries = database.importContentQueries,
        isDataEncrypted = isEncrypted,
        platformDatabaseData = platformDatabaseData,
    )
