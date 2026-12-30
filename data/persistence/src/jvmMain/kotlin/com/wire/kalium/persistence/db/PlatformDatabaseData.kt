/*
 * Wire
 * Copyright (C) 2024 Wire Swiss GmbH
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
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import org.sqlite.SQLiteConfig
import org.sqlite.SQLiteOpenMode
import java.io.File
import java.sql.DriverManager

actual data class PlatformDatabaseData(
    val storageData: StorageData
)

sealed interface StorageData {
    data class FileBacked(val file: File) : StorageData
    data object InMemory : StorageData
}

const val IN_MEMORY_DATABASE_URL = "jdbc:sqlite:"

internal const val JVM_MAX_READER_CONNECTIONS = 8

/**
 * Creates a JVM SQLite driver with optional SQLDelight-managed schema initialization.
 *
 * Behavior:
 * - When [schema] is provided: SQLDelight will create or migrate the database to [schema.version]
 *   and update `PRAGMA user_version`.
 * - When [schema] is null: a raw driver is returned and the caller is responsible for schema
 *   creation and/or migration.
 *
 * Use the raw mode only for special flows that intentionally control migration externally
 * (for example import/backup flows).
 */
fun databaseDriver(
    uri: String,
    schema: SqlSchema<QueryResult.Value<Unit>>? = null,
    config: DriverConfigurationBuilder.() -> Unit = {}
): SqlDriver {
    val driverConfiguration = DriverConfigurationBuilder().apply(config)
    val properties = sqliteConfig(driverConfiguration).toProperties()
    val privateDatabase = uri.isPrivateDatabase()
    val maxReaders = if (driverConfiguration.isWALEnabled && !privateDatabase) JVM_MAX_READER_CONNECTIONS else 0

    // Only the initial connection can create a database. Later connections must find the file on disk.
    val existing = sqliteConfig(driverConfiguration).apply { resetOpenMode(SQLiteOpenMode.CREATE) }.toProperties()
    val existingUri = uri.existingDatabaseUri()
    val openExisting = { DriverManager.getConnection(existingUri, existing) }
    val driver = PooledJdbcSqliteDriver(
        openConnection = { DriverManager.getConnection(uri, properties) },
        maxReaders = maxReaders,
        openExisting = if (privateDatabase) null else openExisting
    )
    return driver.closeOnFailure {
        if (schema != null) it.createOrMigrate(schema)
        driverConfiguration.onOpen(it)
        it
    }
}

internal inline fun <T : AutoCloseable, R> T.closeOnFailure(initialize: (T) -> R): R = try {
    initialize(this)
} catch (@Suppress("TooGenericExceptionCaught") failure: Throwable) {
    use { throw failure }
}

private fun sqliteConfig(driverConfiguration: DriverConfigurationBuilder): SQLiteConfig = SQLiteConfig().apply {
    val journalMode = if (driverConfiguration.isWALEnabled) SQLiteConfig.JournalMode.WAL else SQLiteConfig.JournalMode.DELETE
    setJournalMode(journalMode)
    enforceForeignKeys(driverConfiguration.areForeignKeyConstraintsEnforced)
}

// SQLite rejects mode=rwc when the CREATE flag is cleared.
private fun String.existingDatabaseUri(): String {
    if (!startsWith("${IN_MEMORY_DATABASE_URL}file:") || '?' !in this) return this
    val options = substringAfter('?').split('&').joinToString("&") { if (it == "mode=rwc") "mode=rw" else it }
    return "${substringBefore('?')}?$options"
}

private fun String.isPrivateDatabase(): Boolean {
    val path = substringBefore('?').removePrefix(IN_MEMORY_DATABASE_URL)
    // Xerial extracts a separate copy of a JAR resource for each new connection.
    return path.isEmpty() || path == ":memory:" || path == "file::memory:" ||
        path.startsWith(":resource:") || contains("mode=memory")
}

private fun SqlDriver.createOrMigrate(schema: SqlSchema<QueryResult.Value<Unit>>) {
    object : TransacterImpl(this) {}.transaction {
        val version = executeQuery(null, "PRAGMA user_version", { cursor: SqlCursor ->
            QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null)
        }, 0).value ?: 0L
        if (version == 0L) {
            schema.create(this@createOrMigrate).value
        } else if (version < schema.version) {
            schema.migrate(this@createOrMigrate, version, schema.version).value
        }
        if (version < schema.version) execute(null, "PRAGMA user_version = ${schema.version}", 0).value
    }
}
