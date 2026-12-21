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

import app.cash.sqldelight.TransacterImpl
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import org.sqlite.ProgressHandler
import org.sqlite.SQLiteConfig
import java.io.File
import java.nio.file.Files
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.SQLException
import java.sql.Statement
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PooledJdbcSqliteDriverTest {

    private val directory: File = Files.createTempDirectory("pooled-driver-").toFile()
    private val databaseUrl = "jdbc:sqlite:${directory.resolve("test.db").absolutePath}"
    private val executor = Executors.newFixedThreadPool(THREADS)

    @AfterTest
    fun tearDown() {
        executor.shutdownNow()
        directory.deleteRecursively()
    }

    @Test
    fun givenWalDatabase_whenRunningManySequentialStatements_thenTheWriterAndOneReaderAreReused() {
        val opened = AtomicInteger()
        val properties = SQLiteConfig().apply { setJournalMode(SQLiteConfig.JournalMode.WAL) }.toProperties()
        PooledJdbcSqliteDriver({ opened.incrementAndGet(); DriverManager.getConnection(databaseUrl, properties) }, 4).use {
            it.createTable()
            repeat(100) { index ->
                it.insert("value $index")
                assertEquals(index + 1L, it.count())
            }
        }

        assertEquals(2, opened.get())
    }

    @Test
    fun givenTransaction_whenItCommits_thenAllItsWritesAreVisible() = withWalDriver { driver ->
        driver.transacter().transaction {
            driver.insert("first")
            driver.transacter().transaction { driver.insert("nested") }
        }

        assertEquals(2, driver.count())
    }

    @Test
    fun givenTransaction_whenItRollsBack_thenNoneOfItsWritesAreVisibleAndTheWriterIsFree() = withWalDriver { driver ->
        driver.transacter().transaction {
            driver.insert("first")
            driver.transacter().transaction { driver.insert("nested") }
            rollback()
        }
        assertFailsWith<IllegalStateException> {
            driver.transacter().transaction {
                driver.insert("discarded")
                error("failure inside the transaction")
            }
        }

        assertEquals(0, driver.count())
        executor.submit { driver.insert("from another thread") }.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        assertEquals(1, driver.count())
    }

    @Test
    fun givenCommitFails_whenTheTransactionEnds_thenItIsRolledBackAndTheWriterIsFree() = withWalDriver { driver ->
        driver.execute(null, "CREATE TABLE Parent(id INTEGER PRIMARY KEY)", 0)
        driver.execute(
            null,
            "CREATE TABLE Child(parent_id INTEGER REFERENCES Parent(id) DEFERRABLE INITIALLY DEFERRED)",
            0
        )

        assertFailsWith<SQLException> {
            driver.transacter().transaction { driver.execute(null, "INSERT INTO Child VALUES (42)", 0) }
        }

        executor.submit { driver.execute(null, "INSERT INTO Parent VALUES (1)", 0) }.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        assertEquals(0, driver.count("Child"))
        assertEquals(1, driver.count("Parent"))
    }

    @Test
    fun interruptedRollbackRetiresTheWriterBeforeTheNextWrite() {
        val writer = DriverManager.getConnection(databaseUrl)
        PooledJdbcSqliteDriver({ writer }, 0).use { driver ->
            driver.createTable()
            driver.interruptRollback()
            assertFailsWith<IllegalStateException> { driver.insert("late") }
        }
        databaseDriver(databaseUrl).use { assertEquals(0L, it.count()) }
    }

    @Test
    fun failedRollbackReplacesFileWriterWithoutReplayingTheTransaction() {
        for (wal in listOf(false, true)) {
            val url = "jdbc:sqlite:${directory.resolve("recovery-$wal.db").absolutePath}"
            databaseDriver(url) { isWALEnabled = wal }.use { driver ->
                driver.createTable()
                driver.insert("committed")
                assertEquals(1L, driver.count())
                (driver as PooledJdbcSqliteDriver).interruptRollback()
                executor.submit { driver.transacter().transaction { driver.insert("next") } }
                    .get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                assertEquals(2L, driver.count())
            }
        }
    }

    @Test
    fun explicitCreateModeAllowsWalReadsAndWriterRecovery() {
        val uri = "jdbc:sqlite:file:${directory.resolve("mode.db").absolutePath}?cache=private&mode=rwc"
        databaseDriver(uri) { isWALEnabled = true }.use { driver ->
            driver.createTable()
            driver.insert("kept")
            assertEquals(1L, driver.count())
            (driver as PooledJdbcSqliteDriver).interruptRollback()
            driver.insert("next")
            assertEquals(2L, driver.count())
        }
    }

    @Test
    fun failedReopenDoesNotCreateAMissingFileOrKeepTheWriterLocked() {
        databaseDriver(databaseUrl) { isWALEnabled = false }.use { driver ->
            driver.createTable()
            (driver as PooledJdbcSqliteDriver).interruptRollback()
            val file = directory.resolve("test.db")
            val moved = directory.resolve("moved.db")
            assertTrue(file.renameTo(moved))
            assertFailsWith<SQLException> { driver.insert("must fail") }
            assertTrue(!file.exists())
            assertTrue(moved.renameTo(file))
            executor.submit { driver.insert("restored") }.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            assertEquals("restored", driver.singleValue())
        }
    }

    @Test
    fun failedRollbackCannotReplacePrivateOrAttachedDatabases() {
        for (url in listOf(IN_MEMORY_DATABASE_URL, databaseUrl)) {
            databaseDriver(url).use { driver ->
                driver.createTable()
                if (url == databaseUrl) driver.execute(null, "ATTACH DATABASE ':memory:' AS other", 0)
                (driver as PooledJdbcSqliteDriver).interruptRollback()
                assertFailsWith<IllegalStateException> { driver.insert("late") }
            }
        }
    }

    private fun PooledJdbcSqliteDriver.interruptRollback() {
        val writer = getConnection()
        closeConnection(writer)
        assertFailsWith<SQLException> {
            transacter().transaction {
                insert("discarded")
                ProgressHandler.setHandler(writer, 1, object : ProgressHandler() {
                    override fun progress(): Int = 1
                })
                rollback()
            }
        }
        assertTrue(writer.isClosed)
    }

    @Test
    fun sqliteAutomaticRollbackKeepsTheWriterUsable() = withWalDriver { driver ->
        driver.insert("committed")
        assertFailsWith<SQLException> {
            driver.transacter().transaction {
                driver.insert("discarded")
                driver.execute(null, "INSERT OR ROLLBACK INTO Item VALUES (1, 'duplicate')", 0)
            }
        }
        driver.insert("next")
        assertEquals(2L, driver.count())
    }

    @Test
    fun givenManyThreadsWriting_whenTheyRunConcurrently_thenEveryWriteSucceeds() = withWalDriver { driver ->
        val writes = (0 until THREADS).map { thread ->
            executor.submit {
                repeat(WRITES_PER_THREAD) { index ->
                    if (index % 2 == 0) {
                        driver.insert("$thread-$index")
                    } else {
                        driver.transacter().transaction { driver.insert("$thread-$index") }
                    }
                    driver.count()
                }
            }
        }
        writes.forEach { it.get(TIMEOUT_SECONDS, TimeUnit.SECONDS) }

        assertEquals(THREADS * WRITES_PER_THREAD.toLong(), driver.count())
    }

    @Test
    fun givenWriteTransactionInProgress_whenAnotherThreadReads_thenItReadsCommittedDataWithoutWaiting() = withWalDriver { driver ->
        driver.insert("committed")
        val inserted = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val transaction = executor.submit {
            driver.transacter().transaction {
                driver.insert("uncommitted")
                inserted.countDown()
                finish.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }
        }
        assertTrue(inserted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))

        val countDuringTransaction = executor.submit<Long> { driver.count() }.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        finish.countDown()
        transaction.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)

        assertEquals(1, countDuringTransaction)
        assertEquals(2, driver.count())
    }

    @Test
    fun givenQueryWithReturning_whenExecutedAsQuery_thenItRunsOnTheWriter() = withWalDriver { driver ->
        driver.insert("before")

        val id = driver.executeQuery(
            null,
            "UPDATE Item SET value = 'after' WHERE value = 'before' RETURNING id",
            { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) },
            0
        ).value

        assertEquals(1, id)
        assertEquals("after", driver.singleValue())
    }

    @Test
    fun givenAttachedDatabase_whenReadingFromIt_thenTheReadSeesTheAttachment() = withWalDriver { driver ->
        val other = directory.resolve("other.db")
        databaseDriver("jdbc:sqlite:${other.absolutePath}").use {
            it.createTable()
            it.insert("attached")
        }

        driver.execute(null, "ATTACH DATABASE ? AS other", 1) { bindString(0, other.absolutePath) }
        val attachedCount = driver.count("other.Item")
        driver.execute(null, "DETACH DATABASE other", 0)

        assertEquals(1, attachedCount)
        assertFailsWith<SQLException> { driver.count("other.Item") }
    }

    @Test
    fun givenPrivateDatabaseUrl_whenRunningStatements_thenTheyShareOneDatabase() {
        databaseDriver(IN_MEMORY_DATABASE_URL) { isWALEnabled = true }.use { driver ->
            driver.createTable()
            driver.insert("kept")

            assertEquals(1, driver.count())
        }
    }

    @Test
    fun givenJarResource_whenWalIsEnabled_thenReadsSeeTheWritersCopy() {
        databaseDriver(databaseUrl).use { it.createTable() }
        val jar = directory.resolve("fixture.jar")
        JarOutputStream(jar.outputStream()).use { output ->
            output.putNextEntry(JarEntry("test.db"))
            directory.resolve("test.db").inputStream().use { it.copyTo(output) }
        }

        databaseDriver("jdbc:sqlite::resource:jar:${jar.toURI()}!/test.db") { isWALEnabled = true }.use {
            it.insert("kept")
            assertEquals(1, it.count())
        }
    }

    @Test
    fun failedQueryBindClosesStatementOnReadersAndWriter() {
        for (limit in listOf(1, 0)) {
            lateinit var statement: PreparedStatement
            val open = {
                val connection = DriverManager.getConnection(databaseUrl)
                object : Connection by connection {
                    override fun prepareStatement(sql: String): PreparedStatement =
                        connection.prepareStatement(sql).also { statement = it }
                }
            }
            PooledJdbcSqliteDriver(open, limit).use { driver ->
                assertFailsWith<IllegalStateException> {
                    driver.executeQuery(null, "SELECT ?", { QueryResult.Value(Unit) }, 1) { error("bind failed") }
                }
                assertTrue(statement.isClosed, "maxReaders = $limit")
            }
        }
    }

    @Test
    fun failedReaderSetupClosesConnectionAndReturnsPermit() {
        val failedReader = DriverManager.getConnection(databaseUrl)
        var opened = 0
        val open = {
            if (++opened == 2) {
                object : Connection by failedReader {
                    override fun createStatement(): Statement = throw SQLException("reader setup failed")
                }
            } else {
                DriverManager.getConnection(databaseUrl)
            }
        }
        PooledJdbcSqliteDriver(open, 1).use { driver ->
            driver.createTable()
            val failure = assertFailsWith<SQLException> { driver.count() }
            assertEquals("reader setup failed", failure.message)
            assertTrue(failedReader.isClosed)
            assertEquals(0L, executor.submit<Long> { driver.count() }.get(TIMEOUT_SECONDS, TimeUnit.SECONDS))
        }
    }

    @Test
    fun givenClosedDriver_whenRunningStatements_thenTheyFail() {
        val driver = walDriver()
        driver.createTable()
        driver.close()

        assertFailsWith<IllegalStateException> { driver.insert("late") }
        assertFailsWith<IllegalStateException> { driver.count() }
    }

    @Test
    fun closeWaitsForActiveReaderAndRejectsQueuedReader() {
        val opened = AtomicInteger()
        val driver = PooledJdbcSqliteDriver({
            opened.incrementAndGet()
            DriverManager.getConnection(databaseUrl)
        }, 1)
        driver.use {
            driver.createTable()
            val active = CountDownLatch(1)
            val release = CountDownLatch(1)
            val read = executor.submit {
                driver.executeQuery(null, "SELECT 1", {
                    active.countDown()
                    check(release.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                    QueryResult.Value(Unit)
                }, 0)
            }
            try {
                assertTrue(active.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                val queued = startAndAwaitBlocked { assertFailsWith<IllegalStateException> { driver.count() } }
                val close = startAndAwaitBlocked { driver.close() }
                release.countDown()
                read.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                queued.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                close.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                assertEquals(2, opened.get())
            } finally {
                release.countDown()
            }
        }
    }

    @Test
    fun closeAllowsActiveTransactionToCommitAndRejectsWaitingWriter() {
        val driver = walDriver()
        driver.use {
            driver.createTable()
            val active = CountDownLatch(1)
            val release = CountDownLatch(1)
            val transaction = executor.submit {
                driver.transacter().transaction {
                    driver.insert("first")
                    active.countDown()
                    check(release.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                    driver.insert("second")
                    assertEquals(2L, driver.count())
                }
            }
            try {
                assertTrue(active.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                val queued = startAndAwaitBlocked { assertFailsWith<IllegalStateException> { driver.insert("late") } }
                val close = startAndAwaitBlocked { driver.close() }
                release.countDown()
                transaction.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                queued.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                close.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } finally {
                release.countDown()
            }
        }
        walDriver().use { assertEquals(2L, it.count()) }
    }

    @Test
    fun closeAttemptsAllConnectionsAndRetainsFailures() {
        val connections = mutableListOf<Connection>()
        val driver = PooledJdbcSqliteDriver({
            val connection = DriverManager.getConnection(databaseUrl)
            val index = connections.size
            connections.add(connection)
            object : Connection by connection {
                override fun close() {
                    connection.close()
                    throw SQLException("close $index")
                }
            }
        }, 1)
        driver.createTable()
        driver.count()
        val failure = assertFailsWith<SQLException> { driver.close() }
        assertEquals("close 1", failure.message)
        assertEquals("close 0", failure.suppressed.single().message)
        assertTrue(connections.all { it.isClosed })
        assertSame(failure, assertFailsWith<SQLException> { driver.close() })
    }

    private fun startAndAwaitBlocked(block: () -> Unit): FutureTask<Unit> {
        val task = FutureTask(block)
        val worker = Thread(task).apply { isDaemon = true; start() }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS)
        while (worker.state != Thread.State.WAITING && worker.state != Thread.State.TIMED_WAITING) {
            check(!task.isDone && System.nanoTime() < deadline) { "Operation did not block" }
            Thread.sleep(1)
        }
        return task
    }

    private fun walDriver(): SqlDriver = databaseDriver(databaseUrl) { isWALEnabled = true }

    private fun withWalDriver(block: (SqlDriver) -> Unit) = walDriver().use {
        it.createTable()
        block(it)
    }

    private fun SqlDriver.transacter() = object : TransacterImpl(this) {}

    private fun SqlDriver.createTable() {
        execute(null, "CREATE TABLE Item(id INTEGER PRIMARY KEY, value TEXT NOT NULL)", 0)
    }

    private fun SqlDriver.insert(value: String) {
        execute(null, "INSERT INTO Item(value) VALUES (?)", 1) { bindString(0, value) }
    }

    private fun SqlDriver.count(table: String = "Item"): Long =
        executeQuery(null, "SELECT count(*) FROM $table", { cursor ->
            cursor.next()
            QueryResult.Value(cursor.getLong(0)!!)
        }, 0).value

    private fun SqlDriver.singleValue(): String? =
        executeQuery(null, "SELECT value FROM Item", { cursor ->
            QueryResult.Value(if (cursor.next().value) cursor.getString(0) else null)
        }, 0).value

    private companion object {
        const val THREADS = 8
        const val WRITES_PER_THREAD = 50
        const val TIMEOUT_SECONDS = 30L
    }
}
