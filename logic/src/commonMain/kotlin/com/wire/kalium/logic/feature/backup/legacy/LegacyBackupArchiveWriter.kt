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
import com.wire.kalium.common.functional.nullableFold
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.clientPlatform
import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.di.account.SelfUserId
import com.wire.kalium.logic.feature.backup.CreateBackupResult
import com.wire.kalium.logic.util.createCompressedFile
import com.wire.kalium.util.DateTimeUtil
import dev.zacsweers.metro.Inject
import kotlinx.serialization.json.Json
import okio.FileNotFoundException
import okio.Path
import okio.buffer
import okio.use

/**
 * Packs a plain database file into an unencrypted [LegacyBackupArchive].
 */
@Inject
internal class LegacyBackupArchiveWriter(
    @SelfUserId private val userId: UserId,
    private val clientIdProvider: CurrentClientIdProvider,
    private val kaliumFileSystem: KaliumFileSystem,
) {

    /**
     * Writes [plainDBPath] and the backup metadata into [archiveName], in the temp folder, replacing any previous file.
     */
    suspend fun write(plainDBPath: Path, archiveName: String): CreateBackupResult {
        val archivePath = kaliumFileSystem.tempFilePath(archiveName)
        if (kaliumFileSystem.exists(archivePath)) kaliumFileSystem.delete(archivePath)

        val metadataPath = kaliumFileSystem.tempFilePath(LegacyBackupArchive.METADATA_FILE_NAME)
        return try {
            writeMetadata(metadataPath)
            createCompressedFile(
                listOf(
                    kaliumFileSystem.source(metadataPath) to LegacyBackupArchive.METADATA_FILE_NAME,
                    kaliumFileSystem.source(plainDBPath) to LegacyBackupArchive.DB_FILE_NAME,
                ),
                kaliumFileSystem.sink(archivePath)
            ).fold(
                { error -> CreateBackupResult.Failure(error) },
                { CreateBackupResult.Success(archivePath, archivePath.name) }
            )
        } catch (e: FileNotFoundException) {
            kaliumLogger.e("There was an error when fetching the user db data path", e)
            CreateBackupResult.Failure(StorageFailure.DataNotFound)
        } finally {
            if (kaliumFileSystem.exists(metadataPath)) kaliumFileSystem.delete(metadataPath)
        }
    }

    private suspend fun writeMetadata(metadataPath: Path) {
        val metadata = LegacyBackupMetadata(
            platform = clientPlatform,
            version = LegacyBackupArchive.VERSION,
            userId = userId.toString(),
            creationTime = DateTimeUtil.currentIsoDateTimeString(),
            clientId = clientIdProvider().nullableFold({ null }, { it.value }),
        )
        kaliumFileSystem.sink(metadataPath).buffer().use {
            it.write(Json.encodeToString(metadata).encodeToByteArray())
        }
    }
}
