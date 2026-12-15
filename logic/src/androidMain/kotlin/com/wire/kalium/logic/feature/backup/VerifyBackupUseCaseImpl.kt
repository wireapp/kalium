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

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.fold
import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.backup.legacy.LegacyBackupArchive
import com.wire.kalium.util.KaliumDispatcher
import com.wire.kalium.util.KaliumDispatcherImpl
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import okio.buffer
import java.util.zip.ZipInputStream

/** Tells a cross-platform backup from a legacy Android backup, so that the matching restore use case can be picked. */
internal class VerifyBackupUseCaseImpl(
    userId: UserId,
    private val kaliumFileSystem: KaliumFileSystem,
    fileSystem: FileSystem = FileSystem.SYSTEM,
    private val verifyMpBackupFile: VerifyBackupUseCase = VerifyMPBackupUseCaseImpl(userId, fileSystem),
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
}
