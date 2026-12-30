package com.wire.kalium.persistence.migration

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.wire.kalium.persistence.dao.UserIDEntity
import com.wire.kalium.persistence.db.PlatformDatabaseData
import com.wire.kalium.persistence.db.StorageData
import com.wire.kalium.persistence.db.compactAfterMigration
import com.wire.kalium.persistence.db.userDatabaseBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UserDatabaseCompactionTest {
    private val directory = createTempDirectory("compaction-").toFile()
    private val file = File(directory, "main.db")

    @AfterTest
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun givenOldDatabase_whenOpeningIt_thenTheFileShrinksAndNoEmptySpaceIsLeft() {
        GZIPInputStream(File("src/jvmTest/resources/golden/174.db.gz").inputStream()).use { file.outputStream().use(it::copyTo) }
        val messages = withDriver { it.execute(null, "PRAGMA user_version = 174", 0); it.long("SELECT COUNT(*) FROM Message") }
        val sizeBefore = file.length()

        runBlocking {
            userDatabaseBuilder(
                PlatformDatabaseData(StorageData.FileBacked(directory)), UserIDEntity("user", "domain"), null, Dispatchers.IO, enableWAL = true
            ).close()
        }

        withDriver {
            assertEquals(0, it.long("PRAGMA freelist_count"))
            assertEquals(0, it.long(PENDING))
            assertEquals(messages, it.long("SELECT COUNT(*) FROM Message"))
        }
        assertTrue(file.length() < sizeBefore, "$sizeBefore -> ${file.length()}")
    }

    @Test
    fun givenCompactionFails_whenOpeningTheDatabaseAgain_thenItIsTriedAgainOnlyUntilItSucceeds() = withDriver(JdbcSqliteDriver.IN_MEMORY) { driver ->
        driver.execute(null, "CREATE TABLE Metadata(key TEXT PRIMARY KEY, stringValue TEXT NOT NULL)", 0)
        driver.execute(null, "INSERT INTO Metadata VALUES ('user_database_compaction_pending', '1')", 0)
        val attempts = mutableListOf<Long>()
        var storageIsFull = true
        val observed = object : SqlDriver by driver {
            override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
                if (sql == "VACUUM") {
                    attempts += driver.long("PRAGMA temp_store")
                    if (storageIsFull) error("database or disk is full")
                }
                return driver.execute(identifier, sql, parameters, binders)
            }
        }

        observed.compactAfterMigration()
        assertEquals(1, driver.long(PENDING))
        assertEquals(0, driver.long("PRAGMA temp_store"))

        storageIsFull = false
        repeat(2) { observed.compactAfterMigration() }
        assertEquals(0, driver.long(PENDING))
        // Both attempts used a temporary file, not memory.
        assertEquals(listOf(1L, 1L), attempts)
    }

    private fun <T> withDriver(url: String = "jdbc:sqlite:${file.absolutePath}", block: (SqlDriver) -> T): T {
        val driver = JdbcSqliteDriver(url)
        return try {
            block(driver)
        } finally {
            driver.close()
        }
    }

    private fun SqlDriver.long(sql: String): Long =
        executeQuery(null, sql, { cursor -> cursor.next(); QueryResult.Value(cursor.getLong(0)!!) }, 0).value

    private companion object {
        const val PENDING = "SELECT COUNT(*) FROM Metadata WHERE key = 'user_database_compaction_pending'"
    }
}
