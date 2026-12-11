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

package com.wire.kalium.logic.feature.backup.legacy

import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.fold
import com.wire.kalium.cryptography.backup.legacy.ChaCha20Encryptor.encryptBackupFile
import com.wire.kalium.cryptography.backup.legacy.Passphrase
import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.id.IdMapper
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.di.MapperProvider
import com.wire.kalium.logic.feature.backup.CreateBackupResult
import com.wire.kalium.logic.util.createCompressedFile
import okio.Path

/**
 * Encrypts a [LegacyBackupArchive] with a password: the archive is encrypted into
 * [LegacyBackupArchive.ENCRYPTED_FILE_NAME], which is zipped again into `encrypted-<archive name>`.
 */
internal class LegacyBackupArchiveEncryptor(
    private val userId: UserId,
    private val kaliumFileSystem: KaliumFileSystem,
    private val idMapper: IdMapper = MapperProvider.idMapper(),
) {

    /** Replaces the archive at [archivePath] by its encrypted version. */
    suspend fun encrypt(archivePath: Path, password: String): CreateBackupResult {
        val encryptedPath = kaliumFileSystem.tempFilePath(LegacyBackupArchive.ENCRYPTED_FILE_NAME)
        val encryptedSize = encryptBackupFile(
            kaliumFileSystem.source(archivePath),
            kaliumFileSystem.sink(encryptedPath),
            idMapper.toCryptoModel(userId),
            Passphrase(password)
        )
        if (encryptedSize == 0L) return encryptionFailure()

        val encryptedArchivePath = kaliumFileSystem.tempFilePath("encrypted-${archivePath.name}")
        return createCompressedFile(
            listOf(kaliumFileSystem.source(encryptedPath) to encryptedPath.name),
            kaliumFileSystem.sink(encryptedArchivePath)
        ).fold({
            CreateBackupResult.Failure(StorageFailure.Generic(RuntimeException("Failed to compress encrypted backup file")))
        }, { compressedSize ->
            kaliumFileSystem.delete(archivePath)
            kaliumFileSystem.delete(encryptedPath)
            if (compressedSize > 0) {
                CreateBackupResult.Success(encryptedArchivePath, encryptedArchivePath.name)
            } else {
                encryptionFailure()
            }
        })
    }

    private fun encryptionFailure() =
        CreateBackupResult.Failure(StorageFailure.Generic(RuntimeException("Failed to encrypt backup file")))
}
