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

import app.cash.sqldelight.Query
import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.ConnectionManager.Transaction
import app.cash.sqldelight.driver.jdbc.JdbcDriver
import app.cash.sqldelight.driver.jdbc.JdbcPreparedStatement
import com.wire.kalium.persistence.kaliumLogger
import java.sql.Connection
import java.sql.SQLException
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * A SQLite [JdbcDriver] that keeps its connections open, like the Android and Apple drivers do.
 *
 * SQLDelight's `JdbcSqliteDriver` opens a new connection for every statement that runs outside a transaction, and
 * closes it afterwards. Every query then pays for opening the file and applying the pragmas. This driver instead keeps:
 *
 * - **One writer connection**, guarded by a lock. Every [execute], every transaction and every query that may write
 *   runs on it, so writes from this process never contend on SQLite's file lock. A transaction holds the lock from
 *   `BEGIN` until it commits or rolls back, on the thread that started it, as [JdbcDriver] keeps the current
 *   transaction per thread.
 * - **Up to [maxReaders] reader connections**, opened when first needed and set to `PRAGMA query_only`. Queries that
 *   only read and run outside a transaction use them, which in WAL mode lets them run while a write is in progress.
 *   With `maxReaders = 0` (rollback journal or in-memory databases) everything runs on the writer.
 *
 * Reads move to the writer while a database is attached, because `ATTACH` only affects that connection.
 * [close] rejects new borrows and waits for active operations to finish before closing the connections.
 *
 * @param openConnection opens a connection with the database's configuration. It's called once for the writer and
 * once for each reader.
 */
@Suppress("TooManyFunctions") // Most are the SqlDriver and JdbcDriver members this driver has to override.
internal class PooledJdbcSqliteDriver(
    private val openConnection: () -> Connection,
    maxReaders: Int,
) : JdbcDriver() {

    private val writer: Connection = openConnection()
    private val writerLock = ReentrantLock()
    private val readers: ReaderPool? = if (maxReaders > 0) {
        ReaderPool(maxReaders) {
            openConnection().closeOnFailure { reader ->
                reader.runStatement("PRAGMA query_only = 1")
                reader
            }
        }
    } else {
        null
    }
    private val attachedDatabases = AtomicInteger(0)
    private val listeners = linkedMapOf<String, MutableSet<Query.Listener>>()

    @Volatile
    private var isClosed = false

    // The writer is handed out by getConnection, which JdbcDriver calls for statements outside a transaction and to
    // begin one. It's handed back by closeConnection after such a statement, or by the transaction setter once the
    // outermost transaction ends.

    override fun getConnection(): Connection {
        check(!isClosed) { "The database driver is closed" }
        acquireWriter()
        if (isClosed) {
            writerLock.unlock()
            error("The database driver is closed")
        }
        return writer
    }

    override fun closeConnection(connection: Connection) {
        if (transaction == null) writerLock.unlock()
    }

    override var transaction: Transaction?
        get() = super.transaction
        set(value) {
            val previous = super.transaction
            super.transaction = value
            if (value == null && previous != null) writerLock.unlock()
        }

    override fun newTransaction(): QueryResult<Transacter.Transaction> {
        val enclosing = transaction
        return try {
            super.newTransaction()
        } catch (@Suppress("TooGenericExceptionCaught") failure: Throwable) {
            // BEGIN failed after JdbcDriver recorded the transaction: forget it, which hands the writer back.
            if (enclosing == null && transaction != null) transaction = null
            throw failure
        }
    }

    // BEGIN IMMEDIATE takes SQLite's write lock up front, so a transaction can't fail later when it first writes.
    override fun Connection.beginTransaction() = runStatement("BEGIN IMMEDIATE")

    override fun Connection.endTransaction() {
        try {
            runStatement("COMMIT")
        } catch (@Suppress("TooGenericExceptionCaught") failure: Throwable) {
            // SQLite keeps the transaction open when COMMIT fails. Roll it back so the writer isn't handed to the
            // next caller in the middle of this transaction.
            runCatching { rollbackTransaction() }.onFailure(failure::addSuppressed)
            throw failure
        }
    }

    override fun Connection.rollbackTransaction() {
        try {
            rollbackIfActive()
        } catch (@Suppress("TooGenericExceptionCaught") failure: Throwable) {
            // The writer may still be in the failed transaction. Retire it before releasing its lock.
            // The owner drains the rest of the pool in close(), outside the transaction.
            this@PooledJdbcSqliteDriver.isClosed = true
            runCatching { this.close() }.onFailure(failure::addSuppressed)
            throw failure
        }
    }

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        val result = super.execute(identifier, sql, parameters, binders)
        when (sql.firstKeyword()) {
            "ATTACH" -> attachedDatabases.incrementAndGet()
            "DETACH" -> attachedDatabases.updateAndGet { (it - 1).coerceAtLeast(0) }
        }
        return result
    }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        // JdbcPreparedStatement closes after execution, but binding can fail before execution starts.
        fun query(connection: Connection): QueryResult<R> = connection.prepareStatement(sql).use { statement ->
            val prepared = JdbcPreparedStatement(statement)
            binders?.invoke(prepared)
            prepared.executeQuery(mapper)
        }

        if (readers != null && canUseReader(sql)) {
            check(!isClosed) { "The database driver is closed" }
            return readers.use(::query)
        }
        val (connection, release) = connectionAndClose()
        return try {
            query(connection)
        } finally {
            release()
        }
    }

    override fun addListener(vararg queryKeys: String, listener: Query.Listener) {
        synchronized(listeners) {
            queryKeys.forEach { listeners.getOrPut(it) { linkedSetOf() }.add(listener) }
        }
    }

    override fun removeListener(vararg queryKeys: String, listener: Query.Listener) {
        synchronized(listeners) {
            queryKeys.forEach { listeners[it]?.remove(listener) }
        }
    }

    override fun notifyListeners(vararg queryKeys: String) {
        val listenersToNotify = linkedSetOf<Query.Listener>()
        synchronized(listeners) {
            queryKeys.forEach { listeners[it]?.let(listenersToNotify::addAll) }
        }
        listenersToNotify.forEach(Query.Listener::queryResultsChanged)
    }

    // Concurrent callers wait for the same shutdown and observe the same failure, if any.
    private val shutdown: Result<Unit> by lazy {
        runCatching {
            isClosed = true
            // A reader callback can need the writer. Never hold the writer lock while draining readers.
            val idleReaders = readers?.drain().orEmpty()
            writerLock.withLock { closeAll(idleReaders + writer) }
        }
    }

    override fun close() {
        check(!writerLock.isHeldByCurrentThread && readers?.isHeldByCurrentThread != true) {
            "Cannot close the database driver from inside a database operation"
        }
        shutdown.getOrThrow()
    }

    private fun acquireWriter() {
        var waitedSeconds = 0L
        while (!writerLock.tryLock(WRITER_WAIT_WARNING_SECONDS, TimeUnit.SECONDS)) {
            waitedSeconds += WRITER_WAIT_WARNING_SECONDS
            kaliumLogger.w("Waited ${waitedSeconds}s for the database writer connection")
        }
    }

    /** Reads move to the writer inside a transaction, which sees its own writes, and while a database is attached. */
    private fun canUseReader(sql: String): Boolean =
        !writerLock.isHeldByCurrentThread && attachedDatabases.get() == 0 && sql.isReadOnly()

    /** The readers, opened when first needed. At most `maxReaders` are open, and callers wait for a free one. */
    private inner class ReaderPool(private val maxReaders: Int, private val open: () -> Connection) {
        private val permits = Semaphore(maxReaders, true)
        private val idle = ConcurrentLinkedDeque<Connection>()

        private val current = ThreadLocal<Connection>()
        val isHeldByCurrentThread: Boolean get() = current.get() != null

        fun <T> use(block: (Connection) -> T): T {
            current.get()?.let { return block(it) }
            permits.acquire()
            try {
                check(!isClosed) { "The database driver is closed" }
                val reader = idle.pollFirst() ?: open()
                current.set(reader)
                try {
                    return block(reader)
                } finally {
                    current.remove()
                    idle.addFirst(reader)
                }
            } finally {
                permits.release()
            }
        }

        fun drain(): List<Connection> {
            permits.acquireUninterruptibly(maxReaders)
            return try {
                idle.toList().also { idle.clear() }
            } finally {
                // A caller that passed the initial open check must wake up to observe closure.
                permits.release(maxReaders)
            }
        }
    }

    private companion object {
        const val WRITER_WAIT_WARNING_SECONDS = 30L
    }
}

private const val NO_ACTIVE_TRANSACTION = "no transaction is active"
private val READ_ONLY_KEYWORDS = setOf("SELECT", "WITH", "VALUES", "EXPLAIN")
private val RETURNING = Regex("""\bRETURNING\b""", RegexOption.IGNORE_CASE)

private fun closeAll(connections: List<Connection>) {
    var failure: Throwable? = null
    for (connection in connections) {
        try {
            connection.close()
        } catch (@Suppress("TooGenericExceptionCaught") error: Throwable) {
            if (failure == null) failure = error else failure.addSuppressed(error)
        }
    }
    failure?.let { throw it }
}

private fun Connection.runStatement(sql: String) {
    createStatement().use { it.execute(sql) }
}

private fun Connection.rollbackIfActive() {
    try {
        runStatement("ROLLBACK")
    } catch (failure: SQLException) {
        // SQLite already rolls the transaction back on some errors, such as SQLITE_FULL or an interrupt.
        if (failure.message?.contains(NO_ACTIVE_TRANSACTION) != true) throw failure
    }
}

/**
 * Whether [this] statement only reads, so it can run on a reader. Anything else, including pragmas, which can change
 * the connection they run on, stays on the writer. A wrong guess fails loudly, as readers are `query_only`.
 */
private fun String.isReadOnly(): Boolean = firstKeyword() in READ_ONLY_KEYWORDS && !RETURNING.containsMatchIn(this)

/** The statement's first keyword in upper case, skipping whitespace and comments. */
private fun String.firstKeyword(): String {
    var start = 0
    while (true) {
        val next = skipWhitespaceOrComment(start)
        if (next == start) break
        start = next
    }
    var end = start
    while (end < length && this[end].isLetter()) end++
    return substring(start, end).uppercase()
}

/** The index after the whitespace character or comment at [index], or [index] if there is none. */
private fun String.skipWhitespaceOrComment(index: Int): Int = when {
    index >= length -> index
    this[index].isWhitespace() -> index + 1
    startsWith("--", index) -> indexOf('\n', index).let { if (it < 0) length else it + 1 }
    startsWith("/*", index) -> indexOf("*/", index).let { if (it < 0) length else it + 2 }
    else -> index
}
