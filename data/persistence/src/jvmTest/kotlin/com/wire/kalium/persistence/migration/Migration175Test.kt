package com.wire.kalium.persistence.migration

import app.cash.sqldelight.TransacterImpl
import app.cash.sqldelight.async.coroutines.synchronous
import app.cash.sqldelight.db.AfterVersion
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.wire.kalium.persistence.UserDatabase
import com.wire.kalium.persistence.db.withFastLargeMigrations
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The content of the migrated tables is checked by `MessageQueriesGoldenTest`. */
class Migration175Test {
    @Test
    fun givenOldDatabase_whenReplacingTextIds_thenSchemaMatchesANewDatabaseAndAllRowsAreKept() {
        val file = File.createTempFile("numeric-ids-migration-", ".db")
        GZIPInputStream(File("src/jvmTest/resources/golden/174.db.gz").inputStream()).use { file.outputStream().use(it::copyTo) }
        // The app also migrates with foreign keys on, so dropping a table deletes the rows that depend on it.
        val migrated = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}?foreign_keys=on")
        val new = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val schema = UserDatabase.Schema.synchronous().withFastLargeMigrations()
        try {
            schema.create(new)
            val rowsBefore = migrated.rowCounts()

            object : TransacterImpl(migrated) {}.transaction { schema.migrate(migrated, 174, 176) }

            assertEquals(new.schema(), migrated.schema())
            migrated.execute(null, "DELETE FROM Metadata WHERE key = 'user_database_compaction_pending'", 0)
            assertEquals(rowsBefore, migrated.rowCounts())
            assertEquals(emptyList(), migrated.strings("PRAGMA foreign_key_check"))
            assertEquals(listOf("ok"), migrated.strings("PRAGMA integrity_check"))
        } finally {
            new.close()
            migrated.close()
            file.delete()
        }
    }

    @Test
    fun givenAndroidMemoryLimit_whenMigrating_thenRaisesItOnlyForTheMigrationEvenWhenItFails() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val defaults = listOf("1", "-2000", "8388608")
        val during = mutableListOf<List<String>>()
        try {
            driver.strings("PRAGMA secure_delete = 1")
            driver.strings("PRAGMA soft_heap_limit = 8388608")
            // An empty schema: only the settings matter here.
            val schema = object : SqlSchema<QueryResult.Value<Unit>> {
                override val version = 176L
                override fun create(driver: SqlDriver) = QueryResult.Unit
                override fun migrate(driver: SqlDriver, oldVersion: Long, newVersion: Long, vararg callbacks: AfterVersion) =
                    QueryResult.Unit.also { callbacks.filter { it.afterVersion in oldVersion until newVersion }.forEach { it.block(driver) } }
            }.withFastLargeMigrations()

            schema.migrate(driver, 173, 176, AfterVersion(173) { during += driver.settings() }, AfterVersion(175) { during += driver.settings() })
            assertEquals(listOf(defaults, listOf("0", "-32000", "64000000"), defaults), during + listOf(driver.settings()))

            assertFailsWith<IllegalStateException> { schema.migrate(driver, 175, 176, AfterVersion(175) { error("failed") }) }
            assertEquals(defaults, driver.settings())
        } finally {
            // The limit is shared by the whole process.
            driver.strings("PRAGMA soft_heap_limit = 0")
            driver.close()
        }
    }

    private fun JdbcSqliteDriver.settings() =
        listOf("secure_delete", "cache_size", "soft_heap_limit").map { strings("PRAGMA $it").single() }

    private fun JdbcSqliteDriver.schema() =
        strings("SELECT name || ': ' || sql FROM sqlite_master WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite_%' ORDER BY type, name")
            .map { it.replace(Regex("--[^\n]*"), "").replace("\"", "").replace(Regex("\\s+"), " ") }

    private fun JdbcSqliteDriver.rowCounts() =
        strings("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name")
            .associateWith { strings("SELECT COUNT(*) FROM $it").single() }

    private fun JdbcSqliteDriver.strings(sql: String): List<String> {
        val values = mutableListOf<String>()
        executeQuery(null, sql, { cursor ->
            while (cursor.next().value) values += cursor.getString(0)!!
            QueryResult.Unit
        }, 0)
        return values
    }
}
