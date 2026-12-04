/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.persistence.migration

import app.cash.sqldelight.SuspendingTransacterImpl
import app.cash.sqldelight.async.coroutines.awaitMigrate
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.wire.kalium.persistence.UserDatabase
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class Migration172Test {
    @Test
    fun failedProfilesBecomeRefreshableWithoutChangingResolvedOrDeletedUsers() = runTest {
        val file = File.createTempFile("incomplete-user-migration-", ".db")
        File("src/commonTest/kotlin/com/wire/kalium/persistence/schemas/124.db").copyTo(file, overwrite = true)
        val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
        try {
            object : SuspendingTransacterImpl(driver) {}.transaction { UserDatabase.Schema.awaitMigrate(driver, 124, 172) }
            driver.execute(
                null,
                """
                INSERT INTO User(qualified_id, name, handle, deleted, incomplete_metadata) VALUES
                    ('failed@remote.domain', NULL, NULL, 0, 0),
                    ('pending@remote.domain', NULL, NULL, 0, 1),
                    ('named@remote.domain', 'Name', NULL, 0, 0),
                    ('handled@remote.domain', NULL, 'handle', 0, 0),
                    ('deleted@remote.domain', NULL, NULL, 1, 0)
                """.trimIndent(),
                0
            )

            object : SuspendingTransacterImpl(driver) {}.transaction { UserDatabase.Schema.awaitMigrate(driver, 172, 173) }

            assertEquals(
                listOf("failed@remote.domain", "pending@remote.domain"),
                driver.strings("SELECT qualified_id FROM UserDetails WHERE deleted = 0 AND incomplete_metadata = 1 ORDER BY qualified_id")
            )
            assertEquals(
                listOf("deleted@remote.domain", "handled@remote.domain", "named@remote.domain"),
                driver.strings("SELECT qualified_id FROM User WHERE incomplete_metadata = 0 ORDER BY qualified_id")
            )
            assertEquals(listOf("Name"), driver.strings("SELECT name FROM User WHERE qualified_id = 'named@remote.domain'"))
            assertEquals(listOf("handle"), driver.strings("SELECT handle FROM User WHERE qualified_id = 'handled@remote.domain'"))
            assertEquals(listOf("deleted@remote.domain"), driver.strings("SELECT qualified_id FROM User WHERE deleted = 1"))
        } finally {
            driver.close()
            file.delete()
        }
    }

    private fun JdbcSqliteDriver.strings(sql: String): List<String> {
        val values = mutableListOf<String>()
        executeQuery(null, sql, { cursor ->
            while (cursor.next().value) values += cursor.getString(0)!!
            QueryResult.Unit
        }, 0)
        return values
    }
}
