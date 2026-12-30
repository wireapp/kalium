/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.persistence.migration

import app.cash.sqldelight.TransacterImpl
import app.cash.sqldelight.async.coroutines.synchronous
import app.cash.sqldelight.db.AfterVersion
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.wire.kalium.persistence.UserDatabase
import com.wire.kalium.persistence.db.withFastLargeMigrations
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class Migration174Test {

    @Test
    fun givenMessages_whenRemovingIndexes_thenKeepsTheMessagesAndUsesTheRemainingIndexes() {
        val file = File.createTempFile("message-indexes-migration-", ".db")
        File("src/commonTest/kotlin/com/wire/kalium/persistence/schemas/124.db").copyTo(file, overwrite = true)
        val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
        val schema = UserDatabase.Schema.synchronous().withFastLargeMigrations()
        val secureDelete = mutableListOf<String>()
        try {
            object : TransacterImpl(driver) {}.transaction { schema.migrate(driver, 124, 173) }
            seed.forEach { driver.execute(null, it, 0) }

            object : TransacterImpl(driver) {}.transaction {
                driver.strings("PRAGMA secure_delete = 1")
                val readDuringMigration = AfterVersion(174) { secureDelete += driver.strings("PRAGMA secure_delete") }
                schema.migrate(driver, 173, 175, readDuringMigration)
                secureDelete += driver.strings("PRAGMA secure_delete")
            }

            assertEquals(listOf("0", "1"), secureDelete)
            assertEquals(listOf("hello"), driver.strings("SELECT text FROM MessageDetailsView WHERE id = 'm1'"))
            assertEquals(listOf("ok"), driver.strings("PRAGMA integrity_check"))
            // With statistics for a single message, SQLite rightly prefers a table scan.
            driver.execute(null, "DELETE FROM sqlite_stat1", 0)
            driver.assertPlan("COVERING INDEX idx_msg_conv_date_id_desc", "conversation_id = 'c@d' AND visibility IN ('VISIBLE')")
            driver.assertPlan("INDEX idx_msg_pending", "sender_user_id = 'u@d' AND status = 'PENDING'", columns = "*")
            driver.assertPlan("INDEX message_self_deletion_end_date", "self_deletion_end_date > 5", columns = "*")
        } finally {
            driver.close()
            file.delete()
        }
    }

    private fun JdbcSqliteDriver.assertPlan(expected: String, condition: String, columns: String = "count(*)") =
        assertContains(strings("EXPLAIN QUERY PLAN SELECT $columns FROM Message WHERE $condition", column = 3).joinToString(), expected)

    private fun JdbcSqliteDriver.strings(sql: String, column: Int = 0): List<String> {
        val values = mutableListOf<String>()
        executeQuery(null, sql, { cursor ->
            while (cursor.next().value) values += cursor.getString(column)!!
            QueryResult.Unit
        }, 0)
        return values
    }

    private companion object {
        val seed = listOf(
            "INSERT INTO User(qualified_id) VALUES('u@d')",
            "INSERT INTO SelfUser(id) VALUES('u@d')",
            """
            INSERT INTO Conversation(qualified_id, type, mls_group_state, mls_epoch, mls_last_keying_material_update_date, mls_cipher_suite,
                protocol, creator_id, last_modified_date, last_read_date, access_list, access_role_list)
            VALUES('c@d', 'GROUP', 'ESTABLISHED', 0, 0, 'UNKNOWN', 'PROTEUS', 'u', 0, 0, '', '')
            """.trimIndent(),
            """
            INSERT INTO Message(id, content_type, conversation_id, creation_date, sender_user_id, status)
            VALUES('m1', 'TEXT', 'c@d', 1, 'u@d', 'SENT')
            """.trimIndent(),
            "INSERT INTO MessageTextContent(message_id, conversation_id, text_body, is_quoting_self) VALUES('m1', 'c@d', 'hello', 0)",
        )
    }
}
