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
@file:Suppress("konsist.useCasesShouldNotAccessDaoLayerDirectly")

package com.wire.kalium.logic.feature.backup.legacy

import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.backup.BackupConstants.createBackupFileName
import com.wire.kalium.logic.feature.backup.CreateBackupResult
import com.wire.kalium.logic.util.SecurityHelper
import com.wire.kalium.persistence.backup.legacy.LegacyDatabaseExporter
import com.wire.kalium.util.DateTimeUtil
import com.wire.kalium.util.KaliumDispatcher
import com.wire.kalium.util.KaliumDispatcherImpl
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath

/**
 * Creates a legacy Android backup (see [LegacyBackupArchive]).
 * New backups should use the cross-platform backup (`UserSessionScope.multiPlatformBackup`) instead.
 */
public interface CreateLegacyBackupUseCase {
    /**
     * Creates a compressed backup file, containing a metadata json file and the current state of the database. This file can be encrypted
     * with the provided password if it is not empty. Otherwise, the file will be unencrypted.
     * @param password The password to encrypt the backup file with. If empty, the file will be unencrypted.
     */
    public suspend operator fun invoke(password: String): CreateBackupResult
}

@Suppress("LongParameterList")
internal class CreateLegacyBackupUseCaseImpl(
    private val userId: UserId,
    private val userRepository: UserRepository,
    private val databaseExporter: LegacyDatabaseExporter,
    private val archiveWriter: LegacyBackupArchiveWriter,
    private val archiveEncryptor: LegacyBackupArchiveEncryptor,
    private val securityHelper: SecurityHelper,
    private val dispatchers: KaliumDispatcher = KaliumDispatcherImpl,
) : CreateLegacyBackupUseCase {

    override suspend operator fun invoke(password: String): CreateBackupResult = withContext(dispatchers.default) {
        val userHandle = userRepository.getSelfUser().getOrNull()?.handle?.replace(".", "-")
        val timeStamp = DateTimeUtil.currentSimpleDateTimeString()

        val plainDBPath = databaseExporter.exportToPlainDB(securityHelper.userDBOrSecretNull(userId))?.toPath()
            ?: return@withContext CreateBackupResult.Failure(StorageFailure.DataNotFound)

        try {
            val archive = archiveWriter.write(plainDBPath, createBackupFileName(userHandle, timeStamp, multiplatform = false))
            if (archive is CreateBackupResult.Success && password.isNotEmpty()) {
                archiveEncryptor.encrypt(archive.backupFilePath, password)
            } else {
                archive
            }
        } finally {
            databaseExporter.deleteBackupDBFile()
        }
    }
}
