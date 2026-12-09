/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.persistence.migration

import app.cash.sqldelight.SuspendingTransacterImpl
import app.cash.sqldelight.async.coroutines.awaitMigrate
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.wire.kalium.persistence.UserDatabase
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MessageIdAliasMigrationTest {
    @Test
    fun addsEmptyAliasTableWithTheSameSchemaAsAFreshDatabase() = runTest {
        val tempDir = createTempDirectory("message-id-alias-migration").toFile()
        try {
            val database = File("src/commonMain/db_user/schemas/2.db").copyTo(tempDir.resolve("user.db"))
            JdbcSqliteDriver("jdbc:sqlite:${database.absolutePath}").use { upgraded ->
                object : SuspendingTransacterImpl(upgraded) {}.transaction {
                    UserDatabase.Schema.awaitMigrate(upgraded, 2, 175)
                }
                assertNull(upgraded.aliasSchema())
                UserDatabase.Schema.awaitMigrate(upgraded, 175, 176)
                JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { fresh ->
                    UserDatabase.Schema.create(fresh).await()
                    val upgradedSchema = requireNotNull(upgraded.aliasSchema())
                    assertEquals(fresh.aliasSchema(), upgradedSchema)
                    assertTrue(upgradedSchema.contains("ON DELETE CASCADE ON UPDATE CASCADE"))
                }
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun JdbcSqliteDriver.aliasSchema(): String? = executeQuery(
        null,
        "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'MessageIdAlias'",
        { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getString(0) else null) },
        0,
    ).value
}
