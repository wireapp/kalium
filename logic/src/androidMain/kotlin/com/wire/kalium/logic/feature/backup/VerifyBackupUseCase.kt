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

package com.wire.kalium.logic.feature.backup

import com.wire.backup.ingest.BackupPeekResult
import com.wire.backup.ingest.isCreatedBySameUser
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.backup.mapper.toBackupQualifiedId
import com.wire.kalium.logic.feature.backup.provider.MPBackupImporterProvider
import com.wire.kalium.logic.feature.backup.provider.MPBackupImporterProviderImpl
import com.wire.kalium.logic.feature.backup.legacy.LegacyBackupArchive
import com.wire.kalium.util.KaliumDispatcher
import com.wire.kalium.util.KaliumDispatcherImpl
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import okio.buffer
import java.util.zip.ZipInputStream

/**
 * Tells a cross-platform backup from a legacy Android backup, so that the matching restore use case can be picked.
 */
public interface VerifyBackupUseCase {
    /**
     * Checks whether the given backup file is encrypted and requires a password.
     * @param compressedBackupFilePath The absolute file system path to the compressed file.
     * @return A [VerifyBackupResult] indicating whether the given backup file contains encrypted file or not or failure.
     */
    public suspend operator fun invoke(compressedBackupFilePath: Path): VerifyBackupResult
}

internal class VerifyBackupUseCaseImpl(
    private val userId: UserId,
    private val kaliumFileSystem: KaliumFileSystem,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val backupImporterProvider: MPBackupImporterProvider = MPBackupImporterProviderImpl(fileSystem),
    private val dispatchers: KaliumDispatcher = KaliumDispatcherImpl
) : VerifyBackupUseCase {

    override suspend operator fun invoke(compressedBackupFilePath: Path): VerifyBackupResult = withContext(dispatchers.io) {
        when (val result = verifyMpBackupFile(compressedBackupFilePath)) {
            VerifyBackupResult.Failure.InvalidBackupFile -> verifyLegacyBackupFile(compressedBackupFilePath)
            else -> result
        }
    }

    private fun verifyLegacyBackupFile(compressedBackupFilePath: Path) = entryExtensions(compressedBackupFilePath).fold(
        { VerifyBackupResult.Failure.Generic(it) },
        { extensions ->
            when {
                LegacyBackupArchive.ENCRYPTED_EXTENSION in extensions -> VerifyBackupResult.AndroidBackup(true)

                LegacyBackupArchive.DB_EXTENSION in extensions && LegacyBackupArchive.METADATA_EXTENSION in extensions ->
                    VerifyBackupResult.AndroidBackup(false)

                else -> VerifyBackupResult.Failure.InvalidBackupFile
            }
        }
    )

    /** Extensions of the entries of the zip file at [compressedFilePath]. */
    @Suppress("TooGenericExceptionCaught")
    private fun entryExtensions(compressedFilePath: Path): Either<CoreFailure, Set<String>> = try {
        val extensions = mutableSetOf<String>()
        ZipInputStream(kaliumFileSystem.source(compressedFilePath).buffer().inputStream()).use { zipInputStream ->
            generateSequence { zipInputStream.nextEntry }.forEach { entry ->
                extensions += entry.name.substringAfterLast('.', "")
            }
        }
        Either.Right(extensions)
    } catch (e: Exception) {
        Either.Left(StorageFailure.Generic(RuntimeException("There was an error trying to validate the provided compressed file", e)))
    }

    private suspend fun verifyMpBackupFile(
        backupFilePath: Path,
    ): VerifyBackupResult {

        val mpBackupImporter = backupImporterProvider.providePeekImporter()
        val peek = mpBackupImporter.peekBackupFile(backupFilePath.toString())

        kaliumLogger.i("Peek result: $peek")

        return when (peek) {
            BackupPeekResult.Failure.UnknownFormat -> VerifyBackupResult.Failure.InvalidBackupFile
            is BackupPeekResult.Failure.UnsupportedVersion -> VerifyBackupResult.Failure.UnsupportedVersion(peek.backupVersion)
            is BackupPeekResult.Success ->
                if (peek.isCreatedBySameUser(userId.toBackupQualifiedId())) {
                    VerifyBackupResult.MultiPlatformBackup(peek.isEncrypted)
                } else {
                    VerifyBackupResult.Failure.InvalidUserId
                }
        }
    }
}

public enum class BackupFileFormat {
    /** Legacy Android backup, restored with `LegacyBackupScope.restore`. */
    ANDROID,

    /** Cross-platform backup, restored with `MultiPlatformBackupScope.restore`. */
    MULTIPLATFORM
}

public sealed class VerifyBackupResult {

    @Suppress("FunctionName")
    public companion object {
        public fun AndroidBackup(isEncrypted: Boolean): Success = Success(BackupFileFormat.ANDROID, isEncrypted)
        public fun MultiPlatformBackup(isEncrypted: Boolean): Success = Success(BackupFileFormat.MULTIPLATFORM, isEncrypted)
    }

    public data class Success(val format: BackupFileFormat, val isEncrypted: Boolean) : VerifyBackupResult()

    public sealed class Failure : VerifyBackupResult() {
        public data object InvalidBackupFile : Failure()
        public data class UnsupportedVersion(val version: String) : Failure()
        public data class Generic(val error: CoreFailure) : Failure()
        public data object InvalidUserId : Failure()
    }
}
