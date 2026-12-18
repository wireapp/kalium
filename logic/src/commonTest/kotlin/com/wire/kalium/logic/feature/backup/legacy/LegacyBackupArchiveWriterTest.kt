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

import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.asset.FakeKaliumFileSystem
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.backup.CreateBackupResult
import com.wire.kalium.logic.util.ExtractFilesParam
import com.wire.kalium.logic.util.extractCompressedFile
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okio.Path
import okio.buffer
import okio.use
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

class LegacyBackupArchiveWriterTest {

    private val fileSystem = FakeKaliumFileSystem()
    private val userId = UserId("user-id", "user-domain")
    private val clientIdProvider = CurrentClientIdProvider { Either.Right(ClientId("client-id")) }
    private val writer = LegacyBackupArchiveWriter(userId, clientIdProvider, fileSystem)

    @Test
    fun givenAPlainDatabase_whenWriting_thenArchiveContainsMetadataAndDatabase() = runTest {
        val dbContent = "plain-db".encodeToByteArray()

        val result = writer.write(writePlainDB(dbContent), "archive.zip")

        assertIs<CreateBackupResult.Success>(result)
        assertEquals("archive.zip", result.backupFileName)
        val extracted = extract(result.backupFilePath)
        assertEquals(
            setOf(LegacyBackupArchive.METADATA_FILE_NAME, LegacyBackupArchive.DB_FILE_NAME),
            fileSystem.listDirectories(extracted).map { it.name }.toSet()
        )
        assertContentEquals(dbContent, read(extracted / LegacyBackupArchive.DB_FILE_NAME))
        val metadata = Json.decodeFromString<LegacyBackupMetadata>(
            read(extracted / LegacyBackupArchive.METADATA_FILE_NAME).decodeToString()
        )
        assertEquals(userId.toString(), metadata.userId)
        assertEquals("client-id", metadata.clientId)
        assertEquals(LegacyBackupArchive.VERSION, metadata.version)
    }

    @Test
    fun givenAPlainDatabase_whenWriting_thenTemporaryMetadataFileIsDeleted() = runTest {
        writer.write(writePlainDB("plain-db".encodeToByteArray()), "archive.zip")

        assertFalse(fileSystem.exists(fileSystem.tempFilePath(LegacyBackupArchive.METADATA_FILE_NAME)))
    }

    private fun writePlainDB(content: ByteArray): Path {
        val path = fileSystem.rootDBPath / "plain.db"
        fileSystem.sink(path).buffer().use { it.write(content) }
        return path
    }

    private fun extract(archive: Path): Path {
        val output = fileSystem.tempFilePath("extracted")
        fileSystem.createDirectory(output)
        extractCompressedFile(fileSystem.source(archive), output, ExtractFilesParam.All, fileSystem)
        return output
    }

    private fun read(path: Path): ByteArray = fileSystem.source(path).buffer().use { it.readByteArray() }
}
