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
 * A SQLite [JdbcDriver] that keeps its connections open: one writer behind a lock for writes and transactions, and up
 * to [maxReaders] `query_only` readers for reads outside a transaction.
 */
@Suppress("TooManyFunctions")
internal class PooledJdbcSqliteDriver(
    private val openConnection: () -> Connection,
    maxReaders: Int,
    private val openExisting: (() -> Connection)? = null,
) : JdbcDriver() {

    // Access only under writerLock. A retired writer is replaced on the next borrow, never by retrying a transaction.
    private var writer: Connection? = openConnection()
    private val writerLock = ReentrantLock()
    private val readers: ReaderPool? = if (maxReaders > 0) {
        ReaderPool(maxReaders) {
            (openExisting ?: openConnection)().closeOnFailure { reader ->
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

    override fun getConnection(): Connection {
        check(!isClosed) { "The database driver is closed" }
        acquireWriter()
        try {
            check(!isClosed) { "The database driver is closed" }
            return writer ?: checkNotNull(openExisting).invoke().also { writer = it }
        } catch (@Suppress("TooGenericExceptionCaught") failure: Throwable) {
            writerLock.unlock()
            throw failure
        }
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
            if (enclosing == null && transaction != null) transaction = null
            throw failure
        }
    }

    // Take SQLite's write lock up front so a transaction can't fail on its first write.
    override fun Connection.beginTransaction() = runStatement("BEGIN IMMEDIATE")

    override fun Connection.endTransaction() {
        try {
            runStatement("COMMIT")
        } catch (@Suppress("TooGenericExceptionCaught") failure: Throwable) {
            // SQLite keeps the transaction open when COMMIT fails.
            runCatching { rollbackTransaction() }.onFailure(failure::addSuppressed)
            throw failure
        }
    }

    override fun Connection.rollbackTransaction() {
        try {
            rollbackIfActive()
        } catch (@Suppress("TooGenericExceptionCaught") failure: Throwable) {
            // A new connection cannot restore attachments. A failed close may leave the old transaction active.
            val closed = runCatching { this.close() }.onFailure(failure::addSuppressed).isSuccess
            if (closed) writer = null
            if (!closed || openExisting == null || attachedDatabases.get() != 0) {
                this@PooledJdbcSqliteDriver.isClosed = true
            }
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

    private val shutdown: Result<Unit> by lazy {
        runCatching {
            isClosed = true
            // A reader callback can need the writer, so drain readers before taking it.
            val idleReaders = readers?.drain().orEmpty()
            writerLock.withLock { closeAll(idleReaders + listOfNotNull(writer)) }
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

    // A transaction must see its own writes, and ATTACH only applies to the writer.
    private fun canUseReader(sql: String): Boolean =
        !writerLock.isHeldByCurrentThread && attachedDatabases.get() == 0 && sql.isReadOnly()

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

private fun String.isReadOnly(): Boolean = firstKeyword() in READ_ONLY_KEYWORDS && !RETURNING.containsMatchIn(this)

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

private fun String.skipWhitespaceOrComment(index: Int): Int = when {
    index >= length -> index
    this[index].isWhitespace() -> index + 1
    startsWith("--", index) -> indexOf('\n', index).let { if (it < 0) length else it + 1 }
    startsWith("/*", index) -> indexOf("*/", index).let { if (it < 0) length else it + 2 }
    else -> index
}
