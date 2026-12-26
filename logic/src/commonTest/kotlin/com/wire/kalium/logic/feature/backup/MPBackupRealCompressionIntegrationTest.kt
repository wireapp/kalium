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

package com.wire.kalium.logic.feature.backup

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.right
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.backup.BackupDataSource
import com.wire.kalium.logic.data.backup.BackupRepository
import com.wire.kalium.logic.data.backup.PagedData
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.mention.MessageMention
import com.wire.kalium.logic.data.message.reaction.MessageReactionWithUsers
import com.wire.kalium.logic.data.message.reaction.MessageReactions
import com.wire.kalium.logic.data.user.OtherUser
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.backup.provider.MPBackupExporterProviderImpl
import com.wire.kalium.logic.feature.backup.provider.MPBackupImporterProviderImpl
import com.wire.kalium.logic.framework.TestMessage
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.test_util.TestKaliumDispatcher
import com.wire.kalium.persistence.TestUserDatabase
import com.wire.kalium.persistence.dao.conversation.ConversationFilterEntity
import com.wire.kalium.persistence.withTestUserDatabase
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.MockMode
import dev.mokkery.mock
import kotlinx.coroutines.CoroutineScope
import com.wire.kalium.logic.feature.conversation.RefreshConversationsWithoutMetadataUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.FileSystem
import okio.Path
import okio.Sink
import okio.Source
import okio.buffer
import okio.use
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MPBackupRealCompressionIntegrationTest {

    private val dispatchers = TestKaliumDispatcher
    private val fileSystem = FileSystem.SYSTEM
    private val testDir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "kalium-mp-backup-${Random.nextInt().toUInt()}"
    private val kaliumFileSystem = RealKaliumFileSystem(testDir)

    @BeforeTest
    fun before() {
        Dispatchers.setMain(dispatchers.default)
        fileSystem.createDirectories(testDir)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        fileSystem.deleteRecursively(testDir, mustExist = false)
    }

    @Test
    fun givenEncryptedMPBackup_whenCreatingAndRestoringWithRealCompression_thenDataIsRestored() = runTest {
        val password = "test_password"
        val exportRepository = BackupRepositoryStub(
            users = listOf(TestUser.OTHER),
            conversations = listOf(MockConversation.CONVERSATION),
            messages = listOf(TestMessage.TEXT_MESSAGE),
            reactions = listOf(testReaction),
        )
        val userRepository = mock<UserRepository>()
        everySuspend { userRepository.getSelfUser() } returns TestUser.SELF.right()
        val createUseCase = CreateMPBackupUseCaseImpl(
            backupRepository = exportRepository,
            userRepository = userRepository,
            kaliumFileSystem = kaliumFileSystem,
            fileSystem = fileSystem,
            exporterProvider = MPBackupExporterProviderImpl(fileSystem),
            dispatchers = dispatchers,
        )

        val createResult = createUseCase(password) {}

        assertIs<CreateBackupResult.Success>(createResult)
        assertTrue(fileSystem.exists(createResult.backupFilePath))
        assertTrue((fileSystem.metadata(createResult.backupFilePath).size ?: 0L) > 0)
        assertEquals(
            VerifyBackupResult.MultiPlatformBackup(isEncrypted = true),
            VerifyMPBackupUseCaseImpl(TestUser.SELF.id, fileSystem, dispatchers = dispatchers)(createResult.backupFilePath),
        )

        val restoreWithWrongPassword = restoreUseCase(BackupRepositoryStub(), backgroundScope).invoke(
            createResult.backupFilePath,
            "wrong_password",
        ) {}
        assertEquals(
            RestoreBackupResult.Failure(RestoreBackupResult.BackupRestoreFailure.InvalidPassword),
            restoreWithWrongPassword,
        )

        val restoreRepository = BackupRepositoryStub()
        val restoreResult = restoreUseCase(restoreRepository, backgroundScope).invoke(createResult.backupFilePath, password) {}

        assertIs<RestoreBackupResult.Success>(restoreResult)
        assertEquals(listOf(TestUser.OTHER.id.value.lowercase()), restoreRepository.insertedUsers.map { it.id.value })
        assertEquals(
            listOf(MockConversation.CONVERSATION.id.value.lowercase()),
            restoreRepository.insertedConversations.map { it.id.value }
        )
        assertEquals(listOf(TestMessage.TEXT_MESSAGE.id.lowercase()), restoreRepository.insertedMessages.map { it.id.lowercase() })
        assertEquals(listOf(testReaction.messageId.lowercase()), restoreRepository.insertedReactions.map { it.messageId.lowercase() })
    }

    @Test
    fun givenDeletedContacts_whenRestoringIntoFreshDatabase_thenBothSavedAndInferredChatsAreVisible() = runTest {
        val self = TestUser.SELF.id
        val outgoing = MockConversation.CONVERSATION.copy(name = "")
        val incoming = outgoing.copy(id = ConversationId("older", self.domain))
        val first = TestUser.OTHER.copy(id = UserId("first", self.domain), deleted = true)
        val second = first.copy(id = UserId("second", self.domain))
        val sent = TestMessage.TEXT_MESSAGE.copy(id = "sent", conversationId = outgoing.id, senderUserId = self)
        val received = sent.copy(id = "received", conversationId = incoming.id, senderUserId = second.id)
        lateinit var path: Path
        withTestUserDatabase(self.toDao()) { source ->
            val repository = source.backupRepository()
            repository.insertUsers(listOf(first, second))
            repository.insertConversations(listOf(outgoing, incoming))
            repository.insertMessages(listOf(sent, received))
            // The second chat has no saved link, as in backups made before this field existed.
            source.builder.userDAO.updateActiveOneOnOneConversation(first.id.toDao(), outgoing.id.toDao())
            val userRepository = mock<UserRepository>()
            everySuspend { userRepository.getSelfUser() } returns TestUser.SELF.right()
            val create = CreateMPBackupUseCaseImpl(
                backupRepository = repository,
                userRepository = userRepository,
                kaliumFileSystem = kaliumFileSystem,
                fileSystem = fileSystem,
                exporterProvider = MPBackupExporterProviderImpl(fileSystem),
                dispatchers = dispatchers,
            )
            path = assertIs<CreateBackupResult.Success>(create("test_password") {}).backupFilePath
        }

        withTestUserDatabase(self.toDao()) { target ->
            val repository = target.backupRepository()
            val restore = restoreUseCase(repository, backgroundScope)
            repeat(2) { assertIs<RestoreBackupResult.Success>(restore(path, "test_password") {}) }

            val chats = target.builder.conversationDAO.getAllConversationDetails(false, ConversationFilterEntity.ONE_ON_ONE).first()
            assertEquals(2, chats.size)
            assertTrue(chats.all { it.userDeleted == true })
            assertEquals(
                mapOf(outgoing.id.toDao() to first.id.toDao(), incoming.id.toDao() to second.id.toDao()),
                chats.associate { it.id to it.otherUserId }
            )
            assertEquals(listOf("received", "sent"), repository.getMessages().first().data.map { it.id }.sorted())
        }
    }

    private fun TestUserDatabase.backupRepository() = BackupDataSource(
        selfUserId = TestUser.SELF.id,
        userDAO = builder.userDAO,
        messageDAO = builder.messageDAO,
        conversationDAO = builder.conversationDAO,
        reactionDAO = builder.reactionDAO,
    )

    @Test
    fun givenMalformedMentions_whenCreatingAndRestoringEncryptedBackup_thenHistoryIsPreserved() = runTest {
        assertMalformedMentionsRoundTrip("test_password", backgroundScope)
    }

    @Test
    fun givenMalformedMentions_whenCreatingAndRestoringUnencryptedBackup_thenHistoryIsPreserved() = runTest {
        assertMalformedMentionsRoundTrip("", backgroundScope)
    }

    @Suppress("LongMethod")
    private suspend fun assertMalformedMentionsRoundTrip(password: String, scope: CoroutineScope) {
        val validMentions = listOf(
            MessageMention(0, 5, TestUser.SELF.id, true),
            MessageMention(10, 5, TestUser.OTHER.id, false),
        )
        val malformedMentions = listOf(
            MessageMention(-1, 3, TestUser.SELF.id, true),
            MessageMention(6, 0, TestUser.SELF.id, true),
            MessageMention(6, -1, TestUser.SELF.id, true),
        )
        val mixed = TestMessage.TEXT_MESSAGE.copy(
            content = MessageContent.Text(
                value = "Alice Bob Carol",
                mentions = listOf(validMentions.first()) + malformedMentions + validMentions.last(),
                quotedMessageReference = MessageContent.QuoteReference("quoted-message", null, true),
            ),
            editStatus = Message.EditStatus.Edited(TestMessage.TEXT_MESSAGE.date),
        )
        val malformed = TestMessage.TEXT_MESSAGE.copy(
            id = "malformed-message",
            content = MessageContent.Text("Alice Bob", mentions = malformedMentions),
        )
        val following = TestMessage.TEXT_MESSAGE.copy(id = "following-message", content = MessageContent.Text("Following"))
        val userRepository = mock<UserRepository>()
        everySuspend { userRepository.getSelfUser() } returns TestUser.SELF.right()
        val createUseCase = CreateMPBackupUseCaseImpl(
            backupRepository = BackupRepositoryStub(messages = listOf(mixed, malformed, following), messagesPerPage = 1),
            userRepository = userRepository,
            kaliumFileSystem = kaliumFileSystem,
            fileSystem = fileSystem,
            exporterProvider = MPBackupExporterProviderImpl(fileSystem),
            dispatchers = dispatchers,
        )
        val progress = mutableListOf<Float>()

        val created = assertIs<CreateBackupResult.Success>(createUseCase(password) { progress += it })
        assertTrue(fileSystem.exists(created.backupFilePath))
        assertTrue((fileSystem.metadata(created.backupFilePath).size ?: 0L) > 0)
        assertEquals(listOf(0f, 1f / 3, 2f / 3), progress)
        val restored = BackupRepositoryStub()
        assertIs<RestoreBackupResult.Success>(restoreUseCase(restored, scope).invoke(created.backupFilePath, password) {})

        assertEquals(listOf(mixed.id.lowercase(), malformed.id, following.id), restored.insertedMessages.map { it.id })
        val restoredMixed = assertIs<Message.Regular>(restored.insertedMessages[0])
        val mixedContent = assertIs<MessageContent.Text>(restoredMixed.content)
        assertEquals("Alice Bob Carol", mixedContent.value)
        assertEquals(
            validMentions.map { Triple(it.start, it.length, it.userId?.let { id -> id.copy(value = id.value.lowercase()) }) },
            mixedContent.mentions.map { Triple(it.start, it.length, it.userId) },
        )
        assertEquals("quoted-message", mixedContent.quotedMessageReference?.quotedMessageId)
        assertEquals(mixed.editStatus, restoredMixed.editStatus)
        assertEquals(mixed.date, restoredMixed.date)
        assertEquals(mixed.conversationId.copy(value = mixed.conversationId.value.lowercase()), restoredMixed.conversationId)
        assertEquals(mixed.senderUserId, restoredMixed.senderUserId)
        val malformedContent = assertIs<MessageContent.Text>(assertIs<Message.Regular>(restored.insertedMessages[1]).content)
        assertEquals("Alice Bob", malformedContent.value)
        assertTrue(malformedContent.mentions.isEmpty())
        assertEquals("Following", assertIs<MessageContent.Text>(assertIs<Message.Regular>(restored.insertedMessages[2]).content).value)
    }

    private fun restoreUseCase(backupRepository: BackupRepository, scope: CoroutineScope) = RestoreMPBackupUseCaseImpl(
        selfUserId = TestUser.SELF.id,
        userSessionScope = scope,
        waitUntilSyncLive = {},
        refreshConversationsWithoutMetadata = mock<RefreshConversationsWithoutMetadataUseCase>(mode = MockMode.autoUnit),
        backupRepository = backupRepository,
        kaliumFileSystem = kaliumFileSystem,
        backupImporterProvider = MPBackupImporterProviderImpl(fileSystem),
        dispatchers = dispatchers,
    )

    private class BackupRepositoryStub(
        private val users: List<OtherUser> = emptyList(),
        private val conversations: List<Conversation> = emptyList(),
        private val messages: List<Message.Standalone> = emptyList(),
        private val reactions: List<MessageReactions> = emptyList(),
        private val messagesPerPage: Int = 1000,
    ) : BackupRepository {
        val insertedUsers = mutableListOf<OtherUser>()
        val insertedConversations = mutableListOf<Conversation>()
        val insertedMessages = mutableListOf<Message.Standalone>()
        val insertedReactions = mutableListOf<MessageReactions>()

        override suspend fun getUsers(): List<OtherUser> = users

        override suspend fun getConversations(): List<Conversation> = conversations

        override suspend fun getMessages(pageSize: Int): Flow<PagedData<Message.Standalone>> = messages.chunked(messagesPerPage)
            .map { PagedData(it, totalPages = (messages.size + messagesPerPage - 1) / messagesPerPage) }.asFlow()

        override suspend fun getReactions(pageSize: Int): Flow<PagedData<MessageReactions>> = listOf(PagedData(reactions, totalPages = 1)).asFlow()

        override suspend fun insertUsers(users: List<OtherUser>): Either<CoreFailure, Unit> {
            insertedUsers += users
            return Unit.right()
        }

        override suspend fun insertConversations(conversations: List<Conversation>): Either<CoreFailure, Unit> {
            insertedConversations += conversations
            return Unit.right()
        }

        override suspend fun insertMessages(
            messages: List<Message.Standalone>,
            conversationsWithReadDate: Set<ConversationId>,
        ): Either<CoreFailure, Unit> {
            insertedMessages += messages
            return Unit.right()
        }

        override suspend fun restoreDeletedOneOnOnes(peers: Map<ConversationId, UserId>): Either<CoreFailure, Unit> = Unit.right()

        override suspend fun insertReactions(reactions: List<MessageReactions>): Either<CoreFailure, Unit> {
            insertedReactions += reactions
            return Unit.right()
        }
    }

    private class RealKaliumFileSystem(private val rootDir: Path) : KaliumFileSystem {
        private val fs = FileSystem.SYSTEM

        override val rootCachePath: Path = rootDir / "cache"
        override val rootDBPath: Path = rootDir / "db"

        override fun sink(outputPath: Path, mustCreate: Boolean): Sink = fs.sink(outputPath, mustCreate)
        override fun source(inputPath: Path): Source = fs.source(inputPath)
        override fun createDirectories(dir: Path) = fs.createDirectories(dir)
        override fun createDirectory(dir: Path, mustCreate: Boolean) = fs.createDirectory(dir, mustCreate)
        override fun delete(path: Path, mustExist: Boolean) = fs.delete(path, mustExist)
        override fun deleteContents(dir: Path, mustExist: Boolean) = fs.deleteRecursively(dir, mustExist)
        override fun exists(path: Path): Boolean = fs.exists(path)
        override fun copy(sourcePath: Path, targetPath: Path) = fs.copy(sourcePath, targetPath)

        override fun tempFilePath(pathString: String?): Path {
            val name = pathString ?: "temp_${Random.nextInt().toUInt()}"
            return rootCachePath / name
        }

        override fun providePersistentAssetPath(assetName: String): Path = rootDir / "assets" / assetName
        override fun selfUserAvatarPath(): Path = providePersistentAssetPath("self_avatar.jpg")
        override suspend fun readByteArray(inputPath: Path): ByteArray = fs.source(inputPath).buffer().use { it.readByteArray() }
        override suspend fun writeData(outputSink: Sink, dataSource: Source): Long =
            outputSink.buffer().use { it.writeAll(dataSource) }

        override suspend fun listDirectories(dir: Path): List<Path> = fs.list(dir)
        override fun size(path: Path): Long? = fs.metadata(path).size
    }

    private companion object {
        private val testReaction = MessageReactions(
            messageId = TestMessage.TEXT_MESSAGE.id,
            conversationId = MockConversation.ID,
            reactions = listOf(
                MessageReactionWithUsers(
                    emoji = ":)",
                    users = listOf(TestUser.OTHER.id)
                )
            )
        )
    }
}
