package com.wire.kalium.logic.data.backup

import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.framework.TestTeam
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.reaction.MessageReactionWithUsers
import com.wire.kalium.logic.data.message.reaction.MessageReactions
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.framework.TestMessage
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.persistence.TestUserDatabase
import com.wire.kalium.persistence.dao.UserIDEntity
import com.wire.kalium.persistence.dao.member.MemberEntity
import com.wire.kalium.util.time.UNIX_FIRST_DATE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue


class BackupDataSourceTest {

    private val testDispatcher = StandardTestDispatcher()
    private val userId = UserId("userId", "domain")
    private val testDatabase = TestUserDatabase(UserIDEntity(userId.value, userId.domain), testDispatcher)
    private val subject =
        BackupDataSource(
            selfUserId = userId,
            userDAO = testDatabase.builder.userDAO,
            messageDAO = testDatabase.builder.messageDAO,
            conversationDAO = testDatabase.builder.conversationDAO,
            reactionDAO = testDatabase.builder.reactionDAO,
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    @BeforeTest
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun givenUsersInDatabase_whenGettingUsers_thenShouldExportThemProperly() = runTest {
        // Given
        val testUsers = listOf(createTestUser("1"), createTestUser("2"))
        subject.insertUsers(testUsers)

        // When
        val result = subject.getUsers()

        // Then
        assertEquals(testUsers, result)
    }

    @Test
    fun givenConversationsInDatabase_whenGettingConversations_thenShouldExportThemProperly() = runTest {
        // Given
        val testConversations = listOf(createTestConversation("1"), createTestConversation("2")).sortedBy { it.id.value }
        subject.insertConversations(testConversations)

        // When
        val result = subject.getConversations().sortedBy { it.id.value }

        // Then
        assertContentEquals(testConversations, result)
    }

    @Test
    fun givenMessagesInDatabase_whenGettingMessages_thenShouldExportThemProperly() = runTest {
        // Given
        val testConversations = listOf(createTestConversation("1"), createTestConversation("2"))
        val testMessages = listOf(
            createTestMessage(testConversations.first().id, "1", userId),
            createTestMessage(testConversations.first().id, "2", userId),
        )
        subject.insertUsers(listOf(createTestUser(userId.value)))
        subject.insertConversations(testConversations)
        subject.insertMessages(testMessages)

        // When
        val result = subject.getMessages().first()

        // Then
        assertEquals(testMessages.size, result.data.size)
        assertTrue(result.totalPages > 0)
    }

    @Test
    fun givenMissingSender_whenImportingMessages_thenPreserveMessagesAndExistingProfiles() = runTest {
        val knownUser = createTestUser("known")
        val missingUser = UserId("missing", userId.domain)
        val conversation = createTestConversation("restore")
        subject.insertUsers(listOf(knownUser))
        subject.insertConversations(listOf(conversation))
        val messages = listOf(
            createTestMessage(conversation.id, "known-message", knownUser.id),
            createTestMessage(conversation.id, "missing-message", missingUser),
        )

        repeat(2) { subject.insertMessages(messages) }

        assertEquals(messages.map { it.id }.toSet(), subject.getMessages().first().data.map { it.id }.toSet())
        assertEquals(knownUser, subject.getUsers().single { it.id == knownUser.id })
        assertTrue(subject.getUsers().any { it.id == missingUser })
    }

    @Test
    fun givenMissingConversationAndSender_whenRestoringTwice_thenPreserveHistoryAndKnownMetadata() = runTest {
        val knownConversation = createTestConversation("known")
        subject.insertConversations(listOf(knownConversation))
        val dao = testDatabase.builder.conversationDAO
        val knownId = QualifiedIDEntity(knownConversation.id.value, userId.domain)
        val knownBefore = assertNotNull(dao.getConversationById(knownId))
        val missingId = QualifiedID("missing", userId.domain)
        val messages = listOf(
            createTestMessage(knownConversation.id, "known-message", userId),
            createTestMessage(missingId, "orphan-message", userId),
            createTestMessage(missingId, "older-message", userId).copy(date = Instant.UNIX_FIRST_DATE),
        )

        repeat(2) { assertTrue(subject.insertMessages(messages) is Either.Right) }

        val restored = subject.getMessages().toList().flatMap { it.data }
        assertEquals(messages.map { it.id }.toSet(), restored.map { it.id }.toSet())
        assertEquals(messages.size, restored.size)
        val placeholder = assertNotNull(dao.getConversationById(QualifiedIDEntity(missingId.value, missingId.domain)))
        assertTrue(placeholder.hasIncompleteMetadata)
        assertTrue(testDatabase.builder.memberDAO.getConversationMembers(placeholder.id).isEmpty())
        assertEquals(messages[1].date, placeholder.lastModifiedDate)
        val knownAfter = assertNotNull(dao.getConversationById(knownId))
        assertEquals(
            knownBefore.copy(lastModifiedDate = knownAfter.lastModifiedDate, lastReadDate = messages[0].date),
            knownAfter
        )

        // The regular sync write must be able to replace the incomplete metadata later.
        val hydrated = knownBefore.copy(id = placeholder.id)
        dao.insertConversation(hydrated)
        assertEquals(
            hydrated.copy(lastModifiedDate = placeholder.lastModifiedDate, lastReadDate = placeholder.lastReadDate),
            dao.getConversationById(placeholder.id)
        )
    }

    @Test
    fun givenSyncedConversationWithEpochReadDate_whenRestoringHistory_thenRestoredMessagesAreRead() = runTest {
        // Conversations fetched during sync start with an epoch read date.
        val synced = createTestConversation("synced").copy(lastReadDate = Instant.UNIX_FIRST_DATE)
        val readLater = createTestConversation("read-later").copy(lastReadDate = TestMessage.TEST_DATE + 1.seconds)
        subject.insertConversations(listOf(synced, readLater))
        val newest = createTestMessage(synced.id, "newest", userId)
        val messages = listOf(
            createTestMessage(synced.id, "oldest", userId).copy(date = TestMessage.TEST_DATE - 10.seconds),
            newest,
            createTestMessage(readLater.id, "already-read", userId),
        )

        assertIs<Either.Right<Unit>>(subject.insertMessages(messages))

        val dao = testDatabase.builder.conversationDAO
        assertEquals(newest.date, dao.getConversationLastReadDate(QualifiedIDEntity(synced.id.value, synced.id.domain)))
        // The read date only moves forward.
        assertEquals(readLater.lastReadDate, dao.getConversationLastReadDate(QualifiedIDEntity(readLater.id.value, readLater.id.domain)))
    }

    @Test
    fun givenBackupReadDate_whenRestoring_thenKeepItAndLeaveLaterRestoredMessagesUnread() = runTest {
        val dao = testDatabase.builder.conversationDAO
        val conversation = createTestConversation("synced")
        val id = QualifiedIDEntity(conversation.id.value, conversation.id.domain)
        // Synced first with an epoch read date, then restored with the read date saved in the backup.
        subject.insertConversations(listOf(conversation.copy(lastReadDate = Instant.UNIX_FIRST_DATE)))
        val backupReadDate = TestMessage.TEST_DATE - 5.seconds
        subject.insertConversations(listOf(conversation.copy(lastReadDate = backupReadDate)))
        assertEquals(backupReadDate, dao.getConversationLastReadDate(id))

        val messages = listOf(
            createTestMessage(conversation.id, "read", userId).copy(date = TestMessage.TEST_DATE - 10.seconds),
            createTestMessage(conversation.id, "unread", userId),
        )
        assertIs<Either.Right<Unit>>(subject.insertMessages(messages, conversationsWithReadDate = setOf(conversation.id)))
        assertEquals(backupReadDate, dao.getConversationLastReadDate(id))

        // An older backup read date never moves the saved one back.
        subject.insertConversations(listOf(conversation.copy(lastReadDate = Instant.UNIX_FIRST_DATE + 1.seconds)))
        assertEquals(backupReadDate, dao.getConversationLastReadDate(id))
    }

    @Test
    fun givenSelfDeletingMessages_whenGettingMessages_thenShouldNotExportThem() = runTest {
        // Given
        val conversation = createTestConversation("1")
        val regularMessage = createTestMessage(conversation.id, "regular", userId)
        val selfDeletingMessageNotStarted = createTestMessage(conversation.id, "self-deleting-not-started", userId).copy(
            expirationData = Message.ExpirationData(expireAfter = 10.seconds)
        )
        val selfDeletingMessageStarted = createTestMessage(conversation.id, "self-deleting-started", userId).copy(
            expirationData = Message.ExpirationData(
                expireAfter = 10.seconds,
                selfDeletionStatus = Message.ExpirationData.SelfDeletionStatus.Started(Instant.fromEpochMilliseconds(10_000))
            )
        )
        subject.insertUsers(listOf(createTestUser(userId.value)))
        subject.insertConversations(listOf(conversation))
        subject.insertMessages(listOf(regularMessage, selfDeletingMessageNotStarted, selfDeletingMessageStarted))

        // When
        val result = subject.getMessages().first()

        // Then
        assertEquals(listOf(regularMessage.id), result.data.map { it.id })
    }

    @Test
    fun givenMessagesInMultiplePages_whenGettingMessages_thenAllMessagesAreExported() = runTest {
        // Given
        val numberOfMessages = 1000
        val pageSize = 100
        val testConversations = listOf(createTestConversation("1"), createTestConversation("2"))
        val messageMap = (1..numberOfMessages).associate { index ->
            val message = createTestMessage(testConversations.first().id, index.toString(), userId)
            message.id to (message as Message.Standalone)
        }.toMutableMap()
        subject.insertUsers(listOf(createTestUser(userId.value)))
        subject.insertConversations(testConversations)
        subject.insertMessages(messageMap.values.toList())

        // When
        val allPages = subject.getMessages(pageSize).toList()

        // Then
        assertTrue(allPages.isNotEmpty())
        assertTrue(allPages.first().totalPages > 0)
        allPages.forEach { page ->
            page.data.forEach { message ->
                val originalMessage = messageMap.remove(message.id)
                assertNotNull(originalMessage, "Message was not found in the original map.")
            }
        }
        assertTrue(messageMap.isEmpty(), "Not all messages were found in the export")
    }

    @Test
    fun givenPartiallyRestoredReactionPage_whenRetrying_thenExistingRowsAreIgnoredAndMissingRowsAreInserted() = runTest {
        val conversation = createTestConversation("1")
        val message = createTestMessage(conversation.id, "message", userId)
        subject.insertUsers(listOf(createTestUser(userId.value)))
        subject.insertConversations(listOf(conversation))
        subject.insertMessages(listOf(message))

        subject.insertReactions(
            listOf(
                MessageReactions(
                    messageId = message.id,
                    conversationId = conversation.id,
                    reactions = listOf(MessageReactionWithUsers("existing", listOf(userId))),
                )
            )
        )
        subject.insertReactions(
            listOf(
                MessageReactions(
                    messageId = message.id,
                    conversationId = conversation.id,
                    reactions = listOf(
                        MessageReactionWithUsers("existing", listOf(userId)),
                        MessageReactionWithUsers("new", listOf(userId)),
                    ),
                )
            )
        )

        val result = subject.getReactions().first().data.single().reactions.map { it.emoji }

        assertContentEquals(listOf("existing", "new"), result.sorted())
    }

    @Test
    fun givenDeletedReactedMessage_whenRestoringExportedPage_thenKeepValidReactions() = runTest {
        val conversation = createTestConversation("backup")
        val conversationId = QualifiedIDEntity(conversation.id.value, conversation.id.domain)
        val visible = createTestMessage(conversation.id, "visible", userId)
        val deleted = createTestMessage(conversation.id, "deleted", userId)
        subject.insertUsers(listOf(createTestUser(userId.value)))
        subject.insertConversations(listOf(conversation))
        subject.insertMessages(listOf(visible, deleted))
        subject.insertReactions(listOf(visible, deleted).map { message ->
            MessageReactions(message.id, conversation.id, listOf(MessageReactionWithUsers("reaction", listOf(userId))))
        })
        testDatabase.builder.messageDAO.markMessageAsDeleted(deleted.id, conversationId)

        val messages = subject.getMessages().toList().flatMap { it.data }
        val reactions = subject.getReactions().toList().flatMap { it.data }
        assertEquals(listOf(visible.id), messages.map { it.id })
        assertEquals(setOf(visible.id, deleted.id), reactions.map { it.messageId }.toSet())

        // Restore the exported history into an empty message table, as on a fresh client.
        testDatabase.builder.messageDAO.deleteMessage(visible.id, conversationId)
        testDatabase.builder.messageDAO.deleteMessage(deleted.id, conversationId)
        assertIs<Either.Right<Unit>>(subject.insertMessages(messages))
        repeat(2) { assertIs<Either.Right<Unit>>(subject.insertReactions(reactions)) }

        val restored = subject.getReactions().toList().flatMap { it.data }
        assertEquals(listOf(reactions.single { it.messageId == visible.id }), restored)
    }

    @Test
    fun givenMeeting_whenExporting_thenItsConversationMessagesAndReactionsAreLeftOut() = runTest {
        val group = createTestConversation("group")
        val channel = createTestConversation("channel").copy(type = Conversation.Type.Group.Channel)
        val meeting = createTestConversation("meeting").copy(type = Conversation.Type.Group.Meeting)
        subject.insertUsers(listOf(createTestUser(userId.value)))
        subject.insertConversations(listOf(group, channel, meeting))
        val messages = listOf(group, channel, meeting).map { createTestMessage(it.id, "in-${it.id.value}", userId) }
        subject.insertMessages(messages)
        subject.insertReactions(messages.map {
            MessageReactions(it.id, it.conversationId, listOf(MessageReactionWithUsers("reaction", listOf(userId))))
        })

        assertEquals(
            mapOf(group.id to Conversation.Type.Group.Regular, channel.id to Conversation.Type.Group.Channel),
            subject.getConversations().associate { it.id to it.type },
        )
        val exportedMessages = subject.getMessages().toList().flatMap { it.data }
        assertEquals(setOf("in-group", "in-channel"), exportedMessages.map { it.id }.toSet())
        assertEquals(setOf("in-group", "in-channel"), subject.getReactions().toList().flatMap { it.data }.map { it.messageId }.toSet())
        assertEquals(2, subject.getMessages(pageSize = 1).first().totalPages)
    }

    @Test
    fun givenOneOnOnes_whenGettingOneOnOnePeers_thenReturnTheirMemberOrTheUserWhoseActiveOneOnOneItIs() = runTest {
        val withMember = createTestOneOnOne("with-member")
        val withActiveLink = createTestOneOnOne("with-active-link")
        val selfOnly = createTestOneOnOne("self-only")
        val group = createTestConversation("group")
        val member = createTestUser("member")
        val linked = createTestUser("linked")
        subject.insertUsers(listOf(createTestUser(userId.value), member, linked))
        subject.insertConversations(listOf(withMember, withActiveLink, selfOnly, group))
        addMember(userId, withMember.id)
        addMember(member.id, withMember.id)
        addMember(userId, selfOnly.id)
        addMember(member.id, group.id)
        testDatabase.builder.userDAO.updateActiveOneOnOneConversation(linked.id.toEntity(), withActiveLink.id.toEntity())

        assertEquals(mapOf(withMember.id to member.id, withActiveLink.id to linked.id), subject.getOneOnOnePeers())
    }

    @Test
    fun givenRestoredConversations_whenInsertingOneOnOnePeers_thenOnlyOneOnOnesWithoutAnotherParticipantTakeThem() = runTest {
        val empty = createTestOneOnOne("empty")
        val synced = createTestOneOnOne("synced")
        val group = createTestConversation("group")
        val deletedPeer = UserId("deleted", userId.domain)
        val otherPeer = createTestUser("other")
        subject.insertUsers(listOf(otherPeer))
        subject.insertConversations(listOf(empty, synced, group))
        addMember(otherPeer.id, synced.id)

        val peers = mapOf(empty.id to deletedPeer, synced.id to deletedPeer, group.id to deletedPeer)
        repeat(2) { assertIs<Either.Right<Unit>>(subject.insertOneOnOnePeers(peers)) }

        val memberDAO = testDatabase.builder.memberDAO
        assertEquals(listOf(deletedPeer.toEntity()), memberDAO.getConversationMembers(empty.id.toEntity()))
        assertEquals(listOf(otherPeer.id.toEntity()), memberDAO.getConversationMembers(synced.id.toEntity()))
        assertEquals(emptyList(), memberDAO.getConversationMembers(group.id.toEntity()))
        assertTrue(subject.getUsers().any { it.id == deletedPeer })
    }

    private fun QualifiedID.toEntity() = QualifiedIDEntity(value, domain)

    private suspend fun addMember(user: UserId, conversation: QualifiedID) =
        testDatabase.builder.memberDAO.insertMember(MemberEntity(user.toEntity(), MemberEntity.Role.Member), conversation.toEntity())

    private fun createTestOneOnOne(id: String) = createTestConversation(id).copy(name = null, type = Conversation.Type.OneOnOne)

    private fun createTestUser(id: String) = TestUser.OTHER.copy(id = UserId(id, userId.domain))

    private fun createTestConversation(id: String) =
        MockConversation.group(teamId = TestTeam.TEAM_ID).copy(
            id = QualifiedID(id, userId.domain),
            creatorId = userId.value,
            lastModifiedDate = Instant.UNIX_FIRST_DATE,
        )

    private fun createTestMessage(
        conversationId: QualifiedID,
        id: String,
        senderId: UserId,
    ) = TestMessage.TEXT_MESSAGE.copy(
        conversationId = conversationId,
        id = id,
        senderUserId = senderId
    )

}
