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

import com.wire.kalium.cryptography.backup.legacy.BackupCoder
import com.wire.kalium.cryptography.backup.legacy.ChaCha20Encryptor.encryptBackupFile
import com.wire.kalium.cryptography.backup.legacy.Passphrase
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.logic.clientPlatform
import com.wire.kalium.logic.data.asset.FakeKaliumFileSystem
import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.user.SelfUser
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.di.MapperProvider
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.feature.backup.RestoreBackupResult
import com.wire.kalium.logic.feature.backup.legacy.LegacyBackupArchive.DB_FILE_NAME
import com.wire.kalium.logic.feature.backup.legacy.LegacyBackupArchive.ENCRYPTED_FILE_NAME
import com.wire.kalium.logic.feature.backup.legacy.LegacyBackupArchive.METADATA_FILE_NAME
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.right
import com.wire.kalium.logic.util.ExtractFilesParam
import com.wire.kalium.logic.util.createCompressedFile
import com.wire.kalium.logic.util.extractCompressedFile
import com.wire.kalium.persistence.backup.legacy.LegacyDatabaseImporter
import com.wire.kalium.persistence.db.UserDBSecret
import com.wire.kalium.util.DateTimeUtil
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.answering.throws
import dev.mokkery.verify.VerifyMode
import dev.mokkery.matcher.any
import dev.mokkery.everySuspend
import dev.mokkery.verifySuspend
import dev.mokkery.mock
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okio.Path
import okio.Source
import okio.buffer
import okio.use
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RestoreLegacyBackupUseCaseTest {

    private val fakeFileSystem = FakeKaliumFileSystem()

    @Test
    fun givenACorrectNonEncryptedBackupFile_whenRestoring_thenTheBackupIsRestoredSuccessfully() = runTest {
        // given
        val selfUser = TestUser.SELF.copy(handle = "self.handle")
        val backupPath = fakeFileSystem.tempFilePath("backup.zip")
        val (arrangement, useCase) = Arrangement()
            .withCurrentClientId(currentTestClientId)
            .withUnencryptedBackup(backupPath, currentTestUserId)
            .withCorrectDbImportAction()
            .withSelfUser(selfUser)
            .arrange()

        // when
        val result = useCase(backupPath, "")

        // then
        assertIs<RestoreBackupResult.Success>(result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.databaseImporter.importFromFile(any(), any())
        }
    }

    @Test
    fun givenACorrectNonEncryptedBackupFileWithWrongAuthor_whenRestoring_thenTheCorrectErrorIsThrown() = runTest {
        // given
        val backupPath = fakeFileSystem.tempFilePath("backup.zip")
        val selfUser = TestUser.SELF.copy(handle = "self.handle")
        val (arrangement, useCase) = Arrangement()
            .withCurrentClientId(currentTestClientId)
            .withUnencryptedBackup(backupPath, UserId("wrongUserId", "wrongDomain"))
            .withCorrectDbImportAction()
            .withSelfUser(selfUser)
            .arrange()

        // when
        val result = useCase(backupPath, "")

        // then
        assertIs<RestoreBackupResult.Failure>(result)
        assertIs<RestoreBackupResult.BackupRestoreFailure.InvalidUserId>(result.failure)

        verifySuspend(VerifyMode.not) {
            arrangement.databaseImporter.importFromFile(any(), any())
        }
    }

    @Test
    fun givenACorrectNonEncryptedBackupFileWithWrongMetadataFileName_whenRestoring_thenTheCorrectErrorIsThrown() = runTest {
        // given
        val backupPath = fakeFileSystem.tempFilePath("backup.zip")
        val (arrangement, useCase) = Arrangement()
            .withCurrentClientId(currentTestClientId)
            .withUnencryptedBackup(backupPath, currentTestUserId, true)
            .withCorrectDbImportAction()
            .arrange()

        // when
        val result = useCase(backupPath, "")

        // then
        assertIs<RestoreBackupResult.Failure>(result)
        assertIs<RestoreBackupResult.BackupRestoreFailure.IncompatibleBackup>(result.failure)

        verifySuspend(VerifyMode.not) {
            arrangement.databaseImporter.importFromFile(any(), any())
        }
    }

    @Test
    fun givenAValidEncryptedBackupFile_whenRestoring_thenTheBackupIsRestoredCorrectly() = runTest {
        // given
        val backupPath = fakeFileSystem.tempFilePath("backup.cc20.zip")
        val password = "KittenWars"
        val selfUser = TestUser.SELF.copy(handle = "self.handle")
        val (arrangement, useCase) = Arrangement()
            .withCurrentClientId(currentTestClientId)
            .withEncryptedBackup(backupPath, currentTestUserId, password)
            .withSelfUser(selfUser)
            .withCorrectDbImportAction()
            .arrange()

        // when
        val result = useCase(backupPath, password)

        // then
        assertIs<RestoreBackupResult.Success>(result)

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.databaseImporter.importFromFile(any(), any())
        }
    }

    @Ignore
    @Test
    fun givenAnEncryptedBackupFileFromDifferentUserID_whenRestoring_thenTheRightErrorIsThrown() = runTest {
        // given
        val backupPath = fakeFileSystem.tempFilePath("backup.cc20.zip")
        val password = "KittenWars"
        val selfUser = TestUser.SELF.copy(handle = "self.handle")
        val (arrangement, useCase) = Arrangement()
            .withCurrentClientId(currentTestClientId)
            .withEncryptedBackup(backupPath, UserId("Darth-Vader", "death-star"), password)
            .withCorrectDbImportAction()
            .withSelfUser(selfUser)
            .arrange()

        // when
        val result = useCase(backupPath, password)

        // then
        assertTrue(result is RestoreBackupResult.Failure)
        assertTrue(result.failure is RestoreBackupResult.BackupRestoreFailure.InvalidUserId)
        verifySuspend(VerifyMode.not) {
            arrangement.databaseImporter.importFromFile(any(), any())
        }
    }

    @Ignore
    @Test
    fun givenACorrectlyEncryptedBackup_whenRestoringWithWrongPassword_thenTheRightErrorIsThrown() = runTest {
        // given
        val backupPath = fakeFileSystem.tempFilePath("backup.cc20.zip")
        val password = "KittenWars"
        val selfUser = TestUser.SELF.copy(handle = "self.handle")
        val (arrangement, useCase) = Arrangement()
            .withCurrentClientId(currentTestClientId)
            .withEncryptedBackup(backupPath, currentTestUserId, password)
            .withCorrectDbImportAction()
            .withSelfUser(selfUser)
            .arrange()

        // when
        val result = useCase(backupPath, "OhIForgotMyPassword")

        // then
        assertTrue(result is RestoreBackupResult.Failure)
        assertTrue(result.failure is RestoreBackupResult.BackupRestoreFailure.InvalidPassword)
        verifySuspend(VerifyMode.not) {
            arrangement.databaseImporter.importFromFile(any(), any())
        }
    }

    @Test
    fun givenACorrectlyEncryptedBackup_whenRestoringWithADBImportError_thenTheRightErrorIsThrown() = runTest {
        // given
        val backupPath = fakeFileSystem.tempFilePath("backup.cc20.zip")
        val password = "KittenWars"
        val selfUser = TestUser.SELF.copy(handle = "self.handle")
        val (arrangement, useCase) = Arrangement()
            .withCurrentClientId(currentTestClientId)
            .withEncryptedBackup(backupPath, currentTestUserId, password)
            .withIncorrectDbImportAction()
            .withSelfUser(selfUser)
            .arrange()

        // when
        val result = useCase(backupPath, password)

        // then
        assertIs<RestoreBackupResult.Failure>(result)
        assertIs<RestoreBackupResult.BackupRestoreFailure.BackupIOFailure>(result.failure)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.databaseImporter.importFromFile(any(), any())
        }
    }

    private inner class Arrangement {
        val databaseImporter = mock<LegacyDatabaseImporter>(mode = MockMode.autoUnit)
        val currentClientIdProvider = mock<CurrentClientIdProvider>(mode = MockMode.autoUnit)
        val userRepository = mock<UserRepository>(mode = MockMode.autoUnit)

        val fakeDBFileName = DB_FILE_NAME
        private val selfUserId = currentTestUserId
        private val fakeDBData = fakeDBFileName.encodeToByteArray()
        private val idMapper = MapperProvider.idMapper()

        private fun createMetadataFile(metadataFilePath: Path, userId: UserId, userDBSecret: UserDBSecret? = null): Path {
            val clientId = "dummy-client-id"
            val creationTime = DateTimeUtil.currentIsoDateTimeString()
            val metadataJson = Json.encodeToString(
                LegacyBackupMetadata(
                    clientPlatform,
                    BackupCoder.version,
                    userId.toString(),
                    creationTime,
                    clientId
                )
            )
            fakeFileSystem.sink(metadataFilePath).buffer().use {
                it.write(metadataJson.encodeToByteArray())
            }
            return metadataFilePath
        }

        private fun createCompressedBackup(
            path: Path,
            userId: UserId,
            withWrongMetadataFile: Boolean = false,
            userDBSecret: UserDBSecret? = null,
        ) {
            with(fakeFileSystem) {
                val metadataFileName = if (withWrongMetadataFile) "wrong-metadata.json" else METADATA_FILE_NAME
                val metadataPath = tempFilePath(metadataFileName)
                createMetadataFile(metadataPath, userId, userDBSecret)
                val dbPath = tempFilePath(fakeDBFileName)
                sink(dbPath).buffer().use { it.write(fakeDBData) }
                val outputSink = sink(path)
                createCompressedFile(listOf(source(metadataPath) to metadataPath.name, source(dbPath) to dbPath.name), outputSink)
            }
        }

        private suspend fun createEncryptedBackup(
            encryptedBackupPath: Path,
            userId: UserId,
            password: String,
            withWrongMetadataFile: Boolean = false,
            userDBSecret: UserDBSecret? = null,
        ): Path = with(fakeFileSystem) {
            val compressedBackupFilePath = fakeFileSystem.tempFilePath("backup.zip")
            createCompressedBackup(compressedBackupFilePath, userId, withWrongMetadataFile, userDBSecret)

            val cryptoUserId = idMapper.toCryptoModel(userId)
            val coder = BackupCoder(cryptoUserId, Passphrase(password))
            val inputSource = source(compressedBackupFilePath)
            val outputSink = sink(encryptedBackupPath)

            encryptBackupFile(inputSource, outputSink, cryptoUserId, coder.passphrase)
            return encryptedBackupPath
        }

        fun withUnencryptedBackup(
            path: Path,
            userId: UserId,
            withWrongMetadataFile: Boolean = false,
            userDBSecret: UserDBSecret? = null,
        ) = apply {
            createCompressedBackup(path, userId, withWrongMetadataFile, userDBSecret)
        }

        suspend fun withEncryptedBackup(path: Path, userId: UserId, password: String) = apply {
            with(fakeFileSystem) {
                val encryptedBackupPath = fakeFileSystem.tempFilePath(ENCRYPTED_FILE_NAME)
                createEncryptedBackup(encryptedBackupPath, userId, password)
                val outputSink = sink(path)
                createCompressedFile(listOf(source(encryptedBackupPath) to encryptedBackupPath.name), outputSink)
            }
        }

        suspend fun withCorrectDbImportAction(userDBSecret: UserDBSecret? = null) = apply {
            everySuspend {
                databaseImporter.importFromFile(any(), any())
            } returns (Unit)
        }

        suspend fun withIncorrectDbImportAction(userDBSecret: UserDBSecret? = null) = apply {
            everySuspend {
                databaseImporter.importFromFile(any(), any())
            } throws RuntimeException("DB import failed")
        }

        suspend fun withCurrentClientId(clientId: ClientId = currentTestClientId) = apply {
            everySuspend {
                currentClientIdProvider.invoke()
            } returns (Either.Right(clientId))
        }

        suspend fun withSelfUser(selfUser: SelfUser) = apply {
            everySuspend {
                userRepository.getSelfUser()
            } returns (selfUser.right())
        }

        lateinit var extractZipFile: (
        inputSource: Source,
        outputRootPath: Path,
        param: ExtractFilesParam,
        fileSystem: KaliumFileSystem
        ) -> Either<CoreFailure, Long>

        fun withSuccessfulExtractZipFile() = apply {
            extractZipFile = { _, _, _, _ -> Either.Right(10L) }
        }

        fun withDefaultExtractZipFile() = apply {
            extractZipFile = ::extractCompressedFile
        }


        fun arrange() = this to RestoreLegacyBackupUseCaseImpl(
            databaseImporter = databaseImporter,
            kaliumFileSystem = fakeFileSystem,
            userId = selfUserId,
            userRepository = userRepository,
            currentClientIdProvider = currentClientIdProvider,
            idMapper = idMapper,
        )
    }

    companion object {
        val currentTestUserId = UserId("some-user-id", "some-domain")
        val currentTestClientId = ClientId("some-client-id")
    }
}
