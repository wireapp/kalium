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
import org.sqlite.SQLiteConfig
import java.io.File
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.sql.DriverManager
import java.sql.SQLException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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
            // The deferred foreign key is only checked by COMMIT.
            driver.transacter().transaction { driver.execute(null, "INSERT INTO Child VALUES (42)", 0) }
        }

        executor.submit { driver.execute(null, "INSERT INTO Parent VALUES (1)", 0) }.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        assertEquals(0, driver.count("Child"))
        assertEquals(1, driver.count("Parent"))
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
    fun givenClosedDriver_whenRunningStatements_thenTheyFail() {
        val driver = walDriver()
        driver.createTable()
        driver.close()

        assertFailsWith<IllegalStateException> { driver.insert("late") }
        assertFailsWith<IllegalStateException> { driver.count() }
    }

    @Test
    fun givenPassphrase_whenReopeningWithIt_thenTheDataIsReadableAndTheFileIsEncrypted() {
        databaseDriver(databaseUrl, passphrase = RAW_KEY) { isWALEnabled = true }.use {
            it.createTable()
            it.insert("secret")
            // Read on a reader, which needs the key too.
            assertEquals("secret", it.singleValue())
        }

        databaseDriver(databaseUrl, passphrase = RAW_KEY) { isWALEnabled = true }.use {
            assertEquals("secret", it.singleValue())
        }
        assertFalse(directory.resolve("test.db").startsWithSqliteHeader())
    }

    @Test
    fun givenPassphrase_whenReopeningWithAnotherKey_thenOpeningFails() {
        databaseDriver(databaseUrl, passphrase = RAW_KEY) { isWALEnabled = true }.use { it.createTable() }

        val wrongKey = "x'${"fedcba9876543210".repeat(4)}'".encodeToByteArray()
        assertFailsWith<SQLException> {
            databaseDriver(databaseUrl, passphrase = wrongKey) { isWALEnabled = true }.use { it.count() }
        }
    }

    @Test
    fun givenMalformedUtf8Passphrase_whenOpening_thenItIsRejectedBeforeCreatingTheDatabase() {
        val malformed = byteArrayOf(0xFF.toByte())

        assertFailsWith<CharacterCodingException> {
            databaseDriver(databaseUrl, passphrase = malformed).close()
        }
        assertFalse(directory.resolve("test.db").exists())
    }

    @Test
    fun givenNoOrEmptyPassphrase_whenCreatingTheDatabase_thenItIsPlainSqlite() {
        databaseDriver(databaseUrl, passphrase = ByteArray(0)).use { it.createTable() }

        assertTrue(directory.resolve("test.db").startsWithSqliteHeader())
    }

    @Test
    fun givenPlainDatabase_whenAttachingAnEncryptedOneWithItsKey_thenItsDataCanBeCopied() {
        val encrypted = directory.resolve("encrypted.db")
        databaseDriver("jdbc:sqlite:${encrypted.absolutePath}", passphrase = RAW_KEY) { isWALEnabled = true }.use {
            it.createTable()
            it.insert("from encrypted")
        }

        databaseDriver(databaseUrl, passphrase = ByteArray(0)).use { plain ->
            plain.createTable()
            plain.execute(null, "ATTACH DATABASE ? AS encrypted KEY ?", 2) {
                bindString(0, encrypted.absolutePath)
                bindBytes(1, RAW_KEY)
            }
            plain.execute(null, "INSERT INTO Item SELECT * FROM encrypted.Item", 0)
            plain.execute(null, "DETACH DATABASE encrypted", 0)

            assertEquals("from encrypted", plain.singleValue())
        }
        assertTrue(directory.resolve("test.db").startsWithSqliteHeader())
    }

    @Test
    fun givenKey_whenOpening_thenTheKeyBytesAreNotChanged() {
        val key = RAW_KEY.copyOf()

        databaseDriver(databaseUrl, passphrase = key).use { it.createTable() }

        assertContentEquals(RAW_KEY, key)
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

    private fun File.startsWithSqliteHeader(): Boolean =
        inputStream().use { it.readNBytes(SQLITE_HEADER.length) }.decodeToString() == SQLITE_HEADER

    private companion object {
        const val THREADS = 8
        const val WRITES_PER_THREAD = 50
        const val TIMEOUT_SECONDS = 30L
        const val SQLITE_HEADER = "SQLite format 3"
        val RAW_KEY = "x'${"0123456789abcdef".repeat(4)}'".encodeToByteArray()
    }
}
