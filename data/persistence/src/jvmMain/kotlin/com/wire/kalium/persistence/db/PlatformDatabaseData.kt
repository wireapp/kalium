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
import org.sqlite.mc.SQLiteMCSqlCipherConfig
import java.io.File
import java.sql.DriverManager

actual data class PlatformDatabaseData(
    val storageData: StorageData
)

sealed interface StorageData {
    data class FileBacked(val file: File) : StorageData
    data object InMemory : StorageData
}

/** The URL of a database private to its connection, which SQLite deletes when the connection closes. */
const val IN_MEMORY_DATABASE_URL = "jdbc:sqlite:"

/**
 * At most this many connections serve reads on a WAL database, besides the writer. They're opened when first needed.
 * Reads beyond it wait for a free reader; [UserDatabaseBuilder] already caps concurrent reads at 32.
 */
internal const val JVM_MAX_READER_CONNECTIONS = 8

/**
 * Creates a JVM SQLite driver with optional SQLDelight-managed schema initialization.
 *
 * The driver keeps its connections open between statements, see [PooledJdbcSqliteDriver].
 *
 * Behavior:
 * - When [schema] is provided: SQLDelight will create or migrate the database to [schema.version]
 *   and update `PRAGMA user_version`.
 * - When [schema] is null: a raw driver is returned and the caller is responsible for schema
 *   creation and/or migration.
 *
 * Use the raw mode only for special flows that intentionally control migration externally
 * (for example import/backup flows).
 *
 * @param passphrase UTF-8 encoded passphrase or SQLCipher 4 raw key in Kalium's `x'<hex>'` format.
 * Raw keys skip key derivation. Invalid UTF-8 is rejected before opening the database. Null or empty opens
 * a plain database, which can still attach SQLCipher databases with `ATTACH … KEY`.
 */
fun databaseDriver(
    uri: String,
    schema: SqlSchema<QueryResult.Value<Unit>>? = null,
    passphrase: ByteArray? = null,
    config: DriverConfigurationBuilder.() -> Unit = {}
): SqlDriver {
    val driverConfiguration = DriverConfigurationBuilder().apply(config)
    val properties = sqliteConfig(driverConfiguration, passphrase).toProperties()
    val maxReaders = if (driverConfiguration.isWALEnabled && !uri.isPrivateDatabase()) JVM_MAX_READER_CONNECTIONS else 0
    val driver = PooledJdbcSqliteDriver(openConnection = { DriverManager.getConnection(uri, properties) }, maxReaders)
    if (schema != null) {
        try {
            driver.createOrMigrate(schema)
        } catch (@Suppress("TooGenericExceptionCaught") failure: Throwable) {
            driver.close()
            throw failure
        }
    }
    return driver
}

private fun sqliteConfig(driverConfiguration: DriverConfigurationBuilder, passphrase: ByteArray?): SQLiteConfig {
    val cipherConfig = SQLiteMCSqlCipherConfig.getV4Defaults()
    if (passphrase != null && passphrase.isNotEmpty()) {
        cipherConfig.withKey(passphrase.decodeToString(throwOnInvalidSequence = true))
    }
    return cipherConfig.build().apply {
        val journalMode = if (driverConfiguration.isWALEnabled) SQLiteConfig.JournalMode.WAL else SQLiteConfig.JournalMode.DELETE
        setJournalMode(journalMode)
        enforceForeignKeys(driverConfiguration.areForeignKeyConstraintsEnforced)
    }
}

/** Whether every connection to [this] URL opens its own database, so the driver must use a single connection. */
private fun String.isPrivateDatabase(): Boolean {
    val path = substringBefore('?').removePrefix(IN_MEMORY_DATABASE_URL)
    return path.isEmpty() || path == ":memory:" || path == "file::memory:" || contains("mode=memory")
}

/** Creates [schema] in an empty database or migrates it to [SqlSchema.version], as `JdbcSqliteDriver(schema)` does. */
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
