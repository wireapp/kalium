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

// will suppress since this class is for debugging only
@file:Suppress("konsist.useCasesShouldNotAccessDaoLayerDirectly")

package com.wire.kalium.logic.feature.backup

import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.backup.legacy.LegacyBackupArchiveWriter
import com.wire.kalium.persistence.backup.ObfuscatedCopyExporter
import com.wire.kalium.util.DateTimeUtil
import com.wire.kalium.util.DelicateKaliumApi
import com.wire.kalium.util.KaliumDispatcher
import com.wire.kalium.util.KaliumDispatcherImpl
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath

/**
 * Creates a copy of the user's database with message content, link previews, drafts and asset keys replaced by random
 * data, packed like an unencrypted legacy Android backup (see `LegacyBackupArchive`).
 * TO BE USED FOR DEBUGGING PURPOSES ONLY.
 */
// todo(interface). extract interface for use case
@DelicateKaliumApi("This class is used for debugging purposes only")
public class CreateObfuscatedCopyUseCase internal constructor(
    private val userRepository: UserRepository,
    private val obfuscatedCopyExporter: ObfuscatedCopyExporter,
    private val archiveWriter: LegacyBackupArchiveWriter,
    private val dispatchers: KaliumDispatcher = KaliumDispatcherImpl,
) {

    @DelicateKaliumApi("This function is used for debugging purposes only")
    public suspend operator fun invoke(): CreateBackupResult = withContext(dispatchers.default) {
        val userHandle = userRepository.getSelfUser().getOrNull()?.handle?.replace(".", "-")
        val timeStamp = DateTimeUtil.currentSimpleDateTimeString()

        val plainDBPath = obfuscatedCopyExporter.exportToPlainDB()?.toPath()
            ?: return@withContext CreateBackupResult.Failure(StorageFailure.DataNotFound)

        try {
            archiveWriter.write(plainDBPath, createFinalZipName(userHandle, timeStamp))
        } finally {
            obfuscatedCopyExporter.deleteCopyFile()
        }
    }

    private fun createFinalZipName(userHandle: String?, timestampIso: String) = // file names cannot have special characters
        "$COPY_FILE_NAME_PREFIX-$userHandle-${timestampIso.replace(":", "-")}.zip"

    private companion object {
        const val COPY_FILE_NAME_PREFIX = "OBFUSCATED_COPY_WBX"
    }
}
