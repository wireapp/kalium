/*
 * Wire
 * Copyright (C) 2025 Wire Swiss GmbH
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
package com.wire.kalium.logic.feature.backup.provider

import com.wire.backup.ingest.BackupFileUnzipper
import com.wire.backup.ingest.BackupImportResult
import com.wire.backup.ingest.BackupPeekResult
import com.wire.backup.ingest.ImportDataPager
import com.wire.backup.ingest.ImportResultPager
import com.wire.backup.ingest.MPBackupImporter
import okio.FileSystem
import okio.SYSTEM

internal interface BackupImporter {
    suspend fun peekBackupFile(pathToBackupFile: String): BackupPeekResult
    suspend fun importFromFile(multiplatformBackupFilePath: String, passphrase: String?): BackupImportResult
}

internal interface MPBackupImporterProvider {
    fun provideImporter(
        pathToWorkDirectory: String,
        backupFileUnzipper: BackupFileUnzipper,
    ): BackupImporter

    fun providePeekImporter(): BackupImporter
}

internal class MPBackupImporterProviderImpl(
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) : MPBackupImporterProvider {

    override fun provideImporter(
        pathToWorkDirectory: String,
        backupFileUnzipper: BackupFileUnzipper,
    ): BackupImporter = MPBackupImporter(
        pathToWorkDirectory = pathToWorkDirectory,
        backupFileUnzipper = backupFileUnzipper,
    ).asBackupImporter()

    override fun providePeekImporter(): BackupImporter = MPBackupImporter(
        pathToWorkDirectory = "",
        backupFileUnzipper = { error("Not used for backup file verification") },
        fileSystem = fileSystem,
    ).asBackupImporter()
}

private fun MPBackupImporter.asBackupImporter(): BackupImporter {
    val importer = this
    return object : BackupImporter {
        override suspend fun peekBackupFile(pathToBackupFile: String) = importer.peekBackupFile(pathToBackupFile)

        override suspend fun importFromFile(multiplatformBackupFilePath: String, passphrase: String?) =
            importer.importFromFile(multiplatformBackupFilePath, passphrase)
    }
}

/*
 * These wrappers avoid directly mocking interfaces that use @OptionalExpectation annotations from the backup module.
 */

@Suppress("OPTIONAL_DECLARATION_USAGE_IN_NON_COMMON_SOURCE")
internal interface ImportDataPagerForMocking<T> : ImportDataPager<T>

@Suppress("OPTIONAL_DECLARATION_USAGE_IN_NON_COMMON_SOURCE")
internal interface ImportResultPagerForMocking : ImportResultPager
