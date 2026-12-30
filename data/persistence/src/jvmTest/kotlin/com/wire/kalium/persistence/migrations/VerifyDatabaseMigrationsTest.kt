/*
 * Wire
 * Copyright (C) 2025 Wire Swiss GmbH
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
package com.wire.kalium.persistence.migrations

import app.cash.sqldelight.SuspendingTransacterImpl
import app.cash.sqldelight.async.coroutines.awaitCreate
import app.cash.sqldelight.async.coroutines.awaitMigrate
import app.cash.sqldelight.db.SqlSchema
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.wire.kalium.persistence.GlobalDatabase
import com.wire.kalium.persistence.UserDatabase
import com.wire.kalium.persistence.migrations.dump.SchemaDump
import com.wire.kalium.persistence.migrations.dump.SqliteSchemaDumper
import dev.andrewbailey.diff.differenceOf
import kotlinx.coroutines.test.runTest
import org.sqlite.SQLiteConfig
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class VerifyDatabaseMigrationsTest {

    @Test
    fun verifyUserDatabaseMigrations() = runTest {
        verifyMigrations(name = "user", snapshotVersion = 2, UserDatabase.Schema, ::assertValidUserSchemaDump)
    }

    @Test
    fun verifyGlobalDatabaseMigrations() = runTest {
        // Version 5 is the oldest checked-in global schema snapshot.
        verifyMigrations(name = "global", snapshotVersion = 5, GlobalDatabase.Schema, ::assertValidGlobalSchemaDump)
    }

    private suspend fun verifyMigrations(
        name: String,
        snapshotVersion: Long,
        schema: SqlSchema<*>,
        assertValidSchemaDump: (SchemaDump) -> Unit
    ) {
        // given
        val outputDirectory = File("build/$name-schema-dumps")
        outputDirectory.deleteRecursively()
        outputDirectory.mkdirs()

        val freshDbFile = outputDirectory.resolve("fresh-schema.db")
        val freshDbDriver = foreignKeyEnforcingDriver(freshDbFile)
        schema.awaitCreate(freshDbDriver)
        freshDbDriver.close()

        val derivedDbFile = outputDirectory.resolve("derived-schema.db")
        File("src/commonMain/db_$name/schemas/$snapshotVersion.db").copyTo(derivedDbFile)
        val derivedDbDriver = foreignKeyEnforcingDriver(derivedDbFile)
        object : SuspendingTransacterImpl(derivedDbDriver) {}.transaction {
            schema.awaitMigrate(derivedDbDriver, snapshotVersion, schema.version)
        }
        derivedDbDriver.close()

        val freshDBSqlDump = SqliteSchemaDumper(
            dbPath = freshDbFile.path,
            outputPath = outputDirectory.resolve("database-schema-from-definitions.json").path
        ).dumpToJson()
        val derivedDBSqlDump = SqliteSchemaDumper(
            dbPath = derivedDbFile.path,
            outputPath = outputDirectory.resolve("database-schema-from-migrations.json").path
        ).dumpToJson()

        // when
        val result = differenceOf(original = freshDBSqlDump.allComponents, updated = derivedDBSqlDump.allComponents)

        // then
        assertValidSchemaDump(freshDBSqlDump)
        assertValidSchemaDump(derivedDBSqlDump)
        assertEquals(
            expected = true,
            actual = result.operations.isEmpty(),
            message = "Database schema migration is not up to date." +
                    "Differences found:\n${result.operations.joinToString("\n")}"
        )
    }

    /**
     * Asserts that the global schema dump is valid (not empty) for tables.
     * Since as of today 2025, global database only has tables.
     */
    private fun assertValidGlobalSchemaDump(schemaDump: SchemaDump) {
        assertEquals(true, schemaDump.tables.isNotEmpty(), "Invalid schema dump: tables are empty")
    }

    /**
     * Asserts that the user schema dump is valid (not empty) for all components.
     * Since as of today 2025, user database has tables, views, indexes and triggers.
     */
    private fun assertValidUserSchemaDump(schemaDump: SchemaDump) {
        assertEquals(true, schemaDump.tables.isNotEmpty(), "Invalid schema dump: tables are empty")
        assertEquals(true, schemaDump.views.isNotEmpty(), "Invalid schema dump: views are empty")
        assertEquals(true, schemaDump.indexes.isNotEmpty(), "Invalid schema dump: indexes are empty")
        assertEquals(true, schemaDump.triggers.isNotEmpty(), "Invalid schema dump: triggers are empty")
    }

    private fun foreignKeyEnforcingDriver(dbFile: File): JdbcSqliteDriver {
        val config = SQLiteConfig().apply { enforceForeignKeys(true) }
        return JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}", config.toProperties())
    }
}
