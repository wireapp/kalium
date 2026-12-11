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

package com.wire.kalium.logic.feature.backup.legacy

import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.cryptography.backup.legacy.BackupCoder
import com.wire.kalium.logic.data.asset.FakeKaliumFileSystem
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.user.SelfUser
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.feature.backup.CreateBackupResult
import com.wire.kalium.logic.feature.backup.legacy.LegacyBackupArchive.ENCRYPTED_FILE_NAME
import com.wire.kalium.logic.feature.backup.legacy.LegacyBackupArchive.METADATA_FILE_NAME
import com.wire.kalium.logic.framework.TestUser.SELF
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.right
import com.wire.kalium.logic.test_util.TestKaliumDispatcher
import com.wire.kalium.logic.util.ExtractFilesParam
import com.wire.kalium.logic.util.SecurityHelper
import com.wire.kalium.logic.util.extractCompressedFile
import com.wire.kalium.persistence.backup.legacy.LegacyDatabaseExporter
import com.wire.kalium.persistence.db.UserDBSecret
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.verify.VerifyMode
import dev.mokkery.matcher.any
import dev.mokkery.everySuspend
import dev.mokkery.verifySuspend
import dev.mokkery.every
import dev.mokkery.mock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CreateLegacyBackupUseCaseTest {

    private val fakeFileSystem = FakeKaliumFileSystem()
    private val dispatcher = TestKaliumDispatcher

    @BeforeTest
    fun before() {
        Dispatchers.setMain(dispatcher.default)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun givenSomeValidData_whenCreatingNonEncryptedBackup_thenTheFinalBackupFileIsCreatedCorrectly() = runTest(dispatcher.default) {
        // Given
        val plainDB = "some-dummy-plain.db"
        val password = ""
        val selfUser = SELF.copy(handle = "self.handle")
        val currentDBData: ByteArray = Base64.decode("c29tZS1kdW1teS5kYg==")
        val (arrangement, createBackupUseCase) = Arrangement()
            .withObservedClientId(ClientId("client-id"))
            .withExportedDB(plainDB, currentDBData)
            .withDeleteBackupDB(true)
            .withUserDBPassphrase(null)
            .withUserHandle(selfUser)
            .arrange()

        // When
        val result = createBackupUseCase(password)
        advanceUntilIdle()

        // Then
        assertTrue(result is CreateBackupResult.Success)
        assertTrue(result.backupFilePath.name.contains(".zip"))
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.clientIdProvider.invoke()
        }

        // Check that there is a metadata file and a db file whose content is the same as the one we provided
        with(fakeFileSystem) {
            val extractedFilesPath = tempFilePath()
            createDirectory(extractedFilesPath)
            extractCompressedFile(source(result.backupFilePath), extractedFilesPath, ExtractFilesParam.All, fakeFileSystem)

            assertTrue(listDirectories(extractedFilesPath).firstOrNull { it.name == METADATA_FILE_NAME } != null)
            val extractedDB = listDirectories(extractedFilesPath).firstOrNull {
                it.name.contains(".db")
            }?.let {
                source(it).buffer().use { bufferedSource ->
                    bufferedSource.readByteArray()
                }
            }
            assertTrue(extractedDB.contentEquals(currentDBData))
        }
    }

    @Test
    fun givenSomeInvalidDBData_whenCreatingNonEncryptedBackup_thenTheRightErrorIsThrown() = runTest(dispatcher.default) {
        // Given
        val password = ""
        val selfUser = SELF.copy(handle = "self.handle")
        val (arrangement, createBackupUseCase) = Arrangement()
            .withUserDBPassphrase(null)
            .withExportedDBError()
            .withUserHandle(selfUser)
            .arrange()

        // When
        val result = createBackupUseCase(password)
        advanceUntilIdle()

        // Then
        assertTrue(result is CreateBackupResult.Failure)
        assertTrue(result.coreFailure is StorageFailure.DataNotFound)
        verifySuspend(VerifyMode.not) {
            arrangement.clientIdProvider.invoke()
        }
    }

    @Test
    fun givenSomeValidData_whenCreatingAnEncryptedBackup_thenTheFinalBackupFileIsCreatedCorrectly() = runTest(dispatcher.default) {
        // Given

        val plainDBFileLocation = "backup-encrypted.db"
        val password = "S0m3T0pS3CR3tP4\$\$w0rd"
        val dummyDBData: ByteArray = Base64.decode("c29tZS1kdW1teS5kYg==")
        val selfUser = SELF.copy(handle = "self.handle")
        val (arrangement, createBackupUseCase) = Arrangement()
            .withObservedClientId(ClientId("client-id"))
            .withExportedDB(plainDBFileLocation, dummyDBData)
            .withDeleteBackupDB(true)
            .withUserDBPassphrase(null)
            .withUserHandle(selfUser)
            .arrange()

        // When
        val result = createBackupUseCase(password)
        advanceUntilIdle()

        // Then
        assertIs<CreateBackupResult.Success>(result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.clientIdProvider.invoke()
        }

        // Check there is only one .cc20 file in the backup file
        with(fakeFileSystem) {
            val extractedFilesPath = tempFilePath()
            createDirectory(extractedFilesPath)
            extractCompressedFile(source(result.backupFilePath), extractedFilesPath, ExtractFilesParam.All, fakeFileSystem)
            val extractedDBPath = listDirectories(extractedFilesPath).firstOrNull { it.name.contains(".cc20") }
            assertEquals(ENCRYPTED_FILE_NAME, extractedDBPath?.name)
        }
    }

    @Test
    fun givenTheLegacyEncryption_thenTheMetadataVersionMatchesTheEncryptionVersion() {
        assertEquals(BackupCoder.version, LegacyBackupArchive.VERSION)
    }

    @Suppress("NestedBlockDepth")
    private inner class Arrangement {
        private var userId = UserId("some-user-id", "some-user-domain")

        val clientIdProvider = mock<CurrentClientIdProvider>(mode = MockMode.autoUnit)
        val userRepository = mock<UserRepository>(mode = MockMode.autoUnit)
        val databaseExporter = mock<LegacyDatabaseExporter>(mode = MockMode.autoUnit)
        val securityHelper = mock<SecurityHelper>(mode = MockMode.autoUnit)

        fun withUserDBPassphrase(passphrase: UserDBSecret?) = apply {
            every {
                securityHelper.userDBOrSecretNull(any())
            } returns (passphrase)
        }

        suspend fun withObservedClientId(clientId: ClientId?) = apply {
            everySuspend {
                clientIdProvider.invoke()
            } returns (clientId?.let { Either.Right(it) } ?: Either.Left(StorageFailure.DataNotFound))
        }

        suspend fun withExportedDB(dbName: String?, dbData: ByteArray) = apply {
            with(fakeFileSystem) {
                val exportedDBPath = dbName?.let { rootDBPath / it } ?: "null".toPath()
                sink(exportedDBPath).buffer().use { it.write(dbData) }
                everySuspend {
                    databaseExporter.exportToPlainDB(any())
                } returns (exportedDBPath.toString())
            }
        }

        suspend fun withExportedDBError() = apply {
            everySuspend {
                databaseExporter.exportToPlainDB(any())
            } returns (null)
        }

        fun withDeleteBackupDB(result: Boolean) = apply {
            every {
                databaseExporter.deleteBackupDBFile()
            } returns (result)
        }

        suspend fun withUserHandle(selfUser: SelfUser) = apply {
            everySuspend {
                userRepository.getSelfUser()
            } returns (selfUser.right())
        }

        fun arrange(): Pair<Arrangement, CreateLegacyBackupUseCase> =
            this to CreateLegacyBackupUseCaseImpl(
                userId = userId,
                userRepository = userRepository,
                databaseExporter = databaseExporter,
                archiveWriter = LegacyBackupArchiveWriter(userId, clientIdProvider, fakeFileSystem),
                archiveEncryptor = LegacyBackupArchiveEncryptor(userId, fakeFileSystem),
                securityHelper = securityHelper,
                dispatchers = dispatcher,
            )
    }
}
