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
package com.wire.kalium.logic.feature.backup

import com.wire.backup.data.BackupQualifiedId
import com.wire.backup.dump.BackupExportResult
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.backup.BackupRepository
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.reaction.MessageReactions
import com.wire.kalium.logic.data.user.SelfUser
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.backup.BackupConstants.createBackupFileName
import com.wire.kalium.logic.feature.backup.CreateBackupResult.Failure
import com.wire.kalium.logic.feature.backup.mapper.toBackupConversation
import com.wire.kalium.logic.feature.backup.mapper.toBackupMessage
import com.wire.kalium.logic.feature.backup.mapper.toBackupReaction
import com.wire.kalium.logic.feature.backup.mapper.toBackupUser
import com.wire.kalium.logic.feature.backup.provider.BackupExporter
import com.wire.kalium.logic.feature.backup.provider.MPBackupExporterProvider
import com.wire.kalium.logic.feature.backup.provider.MPBackupExporterProviderImpl
import com.wire.kalium.logic.util.createCompressedFile
import com.wire.kalium.util.DateTimeUtil
import com.wire.kalium.util.KaliumDispatcher
import com.wire.kalium.util.KaliumDispatcherImpl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM
import okio.use

public interface CreateMPBackupUseCase {
    /**
     * Creates a compressed backup file in multiplatform format. This file can be encrypted
     * with the provided password if password is not empty.
     * @param password The password to encrypt the backup file with. If empty, the file will be unencrypted.
     */
    public suspend operator fun invoke(password: String, onProgress: (Float) -> Unit): CreateBackupResult
}

internal class CreateMPBackupUseCaseImpl(
    private val backupRepository: BackupRepository,
    private val userRepository: UserRepository,
    private val kaliumFileSystem: KaliumFileSystem,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val exporterProvider: MPBackupExporterProvider = MPBackupExporterProviderImpl(),
    private val dispatchers: KaliumDispatcher = KaliumDispatcherImpl,
) : CreateMPBackupUseCase {

    override suspend fun invoke(
        password: String,
        onProgress: (Float) -> Unit
    ): CreateBackupResult {
        var backupWorkDir: Path? = null
        var isCreated = false
        try {
            return createBackup(password, onProgress) { backupWorkDir = it }
                .also { isCreated = it is CreateBackupResult.Success }
        } finally {
            // Outside createBackup, because cancellation can still discard its result after the backup file is written.
            if (!isCreated) {
                withContext(NonCancellable + dispatchers.io) { backupWorkDir?.let(::deleteBackupWorkDir) }
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun createBackup(
        password: String,
        onProgress: (Float) -> Unit,
        onWorkDirChosen: (Path) -> Unit,
    ): CreateBackupResult = withContext(dispatchers.io) {
        try {

            deletePreviousBackupWorkDirs()
            val selfUser = userRepository.getSelfUser().getOrNull() ?: error("Self user not found")
            val backupFileName = createBackupFileName(selfUser)
            val backupWorkDir = kaliumFileSystem.tempFilePath("$backupFileName$BACKUP_WORK_DIR_SUFFIX")
            onWorkDirChosen(backupWorkDir)
            val mpBackupExporter = createBackupExporter(selfUser, backupFileName, backupWorkDir.toString())
            var pageIndex = 0

            with(backupRepository) {
                coroutineScope {
                    async {
                        getUsers().forEach { user ->
                            mpBackupExporter.add(user.toBackupUser())
                        }
                    }
                    async {
                        getConversations().forEach { conversation ->
                            mpBackupExporter.add(conversation.toBackupConversation())
                        }
                    }
                    async {
                        getMessages().buffer().collect { (page, totalPages) ->
                            page.mapNotNull(Message::toBackupMessage)
                                .forEach { mpBackupExporter.add(it) }
                            onProgress(pageIndex++.toFloat() / totalPages)
                        }
                    }
                    async {
                        getReactions().buffer().collect { (page, _) ->
                            page.map(MessageReactions::toBackupReaction)
                                .forEach { mpBackupExporter.add(it) }
                        }
                    }
                }
            }

            when (val result = mpBackupExporter.finalize(password)) {
                is BackupExportResult.Success ->
                    CreateBackupResult.Success(
                        backupFilePath = result.pathToOutputFile.toPath(),
                        backupFileName = backupFileName,
                    )

                else -> Failure(CoreFailure.Unknown(null))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            kaliumLogger.e("Failed to create backup", e)
            Failure(CoreFailure.Unknown(e))
        }
    }

    private fun createBackupFileName(selfUser: SelfUser) = createBackupFileName(
        userHandle = selfUser.handle?.replace(".", "-"),
        timestampIso = DateTimeUtil.currentSimpleDateTimeString(),
    )

    private fun createBackupExporter(selfUser: SelfUser, backupFileName: String, backupWorkDir: String): BackupExporter =
        exporterProvider.provideExporter(
            selfUserId = BackupQualifiedId(selfUser.id.value, selfUser.id.domain),
            workDirectory = backupWorkDir,
            outputDirectory = backupWorkDir,
            fileZipper = { entries, workDirectory ->
                val backupFilePath = workDirectory / backupFileName
                fileSystem.sink(backupFilePath).use { output ->
                    createCompressedFile(
                        files = entries.map { file ->
                            val path = file.toPath()
                            fileSystem.source(path) to path.name
                        },
                        outputSink = output
                    )
                }.fold(
                    { error ->
                        error("Failed to create compressed file: $error")
                    },
                    {
                        backupFilePath.toString()
                    }
                )
            },
            logger = { kaliumLogger.d(it) }
        )

    private fun deleteBackupWorkDir(backupWorkDir: Path) {
        try {
            fileSystem.deleteRecursively(backupWorkDir)
        } catch (exception: IOException) {
            kaliumLogger.w("Failed to delete backup work folder: ${exception.message}")
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun deletePreviousBackupWorkDirs() {
        try {
            val cacheRoot = kaliumFileSystem.rootCachePath
            if (!fileSystem.exists(cacheRoot)) return
            fileSystem.list(cacheRoot)
                .filter { it.name.endsWith(BACKUP_WORK_DIR_SUFFIX) }
                .forEach { fileSystem.deleteRecursively(it) }
        } catch (exception: Exception) {
            kaliumLogger.w("Failed to delete earlier backup work folders: ${exception.message}")
        }
    }

    private companion object {
        const val BACKUP_WORK_DIR_SUFFIX = "-create-workdir"
    }
}
