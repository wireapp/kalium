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

package com.wire.kalium.persistence.dao.message.draft

import app.cash.turbine.test
import com.wire.kalium.persistence.BaseDatabaseTest
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.UserDAO
import com.wire.kalium.persistence.dao.UserIDEntity
import com.wire.kalium.persistence.dao.conversation.ConversationDAO
import com.wire.kalium.persistence.dao.message.MessageDAO
import com.wire.kalium.persistence.dao.message.MessageEntity
import com.wire.kalium.persistence.utils.stubs.TestStubs.conversationEntity1
import com.wire.kalium.persistence.utils.stubs.newRegularMessageEntity
import com.wire.kalium.persistence.utils.stubs.newUserEntity
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class MessageDraftDAOTest : BaseDatabaseTest() {

    private lateinit var messageDraftDAO: MessageDraftDAO
    private lateinit var messageDAO: MessageDAO
    private lateinit var conversationDAO: ConversationDAO
    private lateinit var userDAO: UserDAO

    private val userEntity1 = newUserEntity()
    private val selfUserId = UserIDEntity("selfValue", "selfDomain")

    @BeforeTest
    fun setUp() {
        deleteDatabase(selfUserId)
        val db = createDatabase(selfUserId, encryptedDBSecret, true)
        messageDraftDAO = db.messageDraftDAO
        conversationDAO = db.conversationDAO
        messageDAO = db.messageDAO
        userDAO = db.userDAO
    }

    @Test
    fun givenConversationId_whenSavingMessageDraft_thenItShouldBeProperlySavedInDb() = runTest {
        // Given
        insertInitialData()

        // When
        messageDraftDAO.upsertMessageDraft(MESSAGE_DRAFT)

        // Then
        val result = messageDraftDAO.getMessageDraft(MESSAGE_DRAFT.conversationId)
        assertEquals(MESSAGE_DRAFT, result)
    }

    @Test
    fun everyoneMentionSurvivesDraftPersistence() = runTest {
        insertInitialData()
        val draft = MESSAGE_DRAFT.copy(text = "@all hello", selectedMentionList = listOf(MessageEntity.Mention(0, 4, null)))
        messageDraftDAO.upsertMessageDraft(draft)
        assertEquals(draft, messageDraftDAO.getMessageDraft(draft.conversationId))
    }

    @Test
    fun givenAlreadyExistingMessageDraft_whenUpsertingAChange_thenItShouldBeProperlyUpdatedInDb() = runTest {
        insertInitialData()
        listOf(
            MESSAGE_DRAFT.copy(text = "@John I need") to MESSAGE_DRAFT,
            MESSAGE_DRAFT to MESSAGE_DRAFT.copy(quotedMessageId = "newQuotedMessageId"),
            MESSAGE_DRAFT to MESSAGE_DRAFT.copy(quotedMessageId = null),
            MESSAGE_DRAFT.copy(quotedMessageId = null) to MESSAGE_DRAFT,
            MESSAGE_DRAFT to MESSAGE_DRAFT.copy(editMessageId = "newEditMessageId"),
            MESSAGE_DRAFT to MESSAGE_DRAFT.copy(editMessageId = null),
            MESSAGE_DRAFT to MESSAGE_DRAFT.copy(selectedMentionList = emptyList()),
        ).forEach { (before, after) ->
            messageDraftDAO.removeMessageDraft(conversationEntity1.id)
            messageDraftDAO.upsertMessageDraft(before)

            messageDraftDAO.upsertMessageDraft(after)

            assertEquals(after, messageDraftDAO.getMessageDraft(conversationEntity1.id), "Updating $before")
        }
    }

    @Test
    fun givenAlreadyExistingMessageDraft_whenDeletingIt_thenItShouldBeProperlyRemovedInDb() = runTest {
        // Given
        insertInitialData()
        messageDraftDAO.upsertMessageDraft(MESSAGE_DRAFT)
        val result = messageDraftDAO.getMessageDraft(conversationEntity1.id)
        assertEquals(MESSAGE_DRAFT, result)

        // When
        messageDraftDAO.removeMessageDraft(conversationEntity1.id)

        // Then
        val removedResult = messageDraftDAO.getMessageDraft(conversationEntity1.id)
        assertEquals(null, removedResult)
    }

    @Test
    fun givenAlreadyExistingMessageDraft_whenConversationIsRemoved_thenItShouldBeProperlyRemovedInDb() = runTest {
        // Given
        insertInitialData()
        messageDraftDAO.upsertMessageDraft(MESSAGE_DRAFT)
        val result = messageDraftDAO.getMessageDraft(conversationEntity1.id)
        assertEquals(MESSAGE_DRAFT, result)

        // When
        conversationDAO.deleteConversationByQualifiedID(conversationEntity1.id)

        // Then
        val removedResult = messageDraftDAO.getMessageDraft(conversationEntity1.id)
        assertEquals(null, removedResult)
    }

    @Test
    fun givenMessageIsRemoved_whenUpsertingDraft_thenItShouldIgnore() = runTest {
        // Given
        insertInitialData()
        messageDAO.deleteMessage("editMessageId", conversationEntity1.id)

        // When
        messageDraftDAO.upsertMessageDraft(MESSAGE_DRAFT)

        // Then
        val result = messageDraftDAO.getMessageDraft(MESSAGE_DRAFT.conversationId)
        assertEquals(null, result)
    }

    @Test
    fun givenConversationIsRemoved_whenUpsertingDraft_thenItShouldIgnore() = runTest {
        // Given
        insertInitialData()
        conversationDAO.deleteConversationByQualifiedID(conversationEntity1.id)

        // When
        messageDraftDAO.upsertMessageDraft(MESSAGE_DRAFT)

        // Then
        val result = messageDraftDAO.getMessageDraft(MESSAGE_DRAFT.conversationId)
        assertEquals(null, result)
    }

    @Test
    fun givenQuotedMessageIsRemoved_whenUpsertingDraft_thenItShouldIgnore() = runTest {
        // Given
        insertInitialData()
        messageDAO.deleteMessage("quotedMessageId", conversationEntity1.id)

        // When
        messageDraftDAO.upsertMessageDraft(MESSAGE_DRAFT)

        // Then
        val result = messageDraftDAO.getMessageDraft(MESSAGE_DRAFT.conversationId)
        assertEquals(null, result)
    }

    @Test
    fun givenSavedDraft_whenUpsertingTheSameExactDraft_thenItShouldIgnoreAndNotNotifyOtherQueries() = runTest {
        // Given
        insertInitialData()
        val draft = MESSAGE_DRAFT
        messageDraftDAO.upsertMessageDraft(draft)

        messageDraftDAO.observeMessageDrafts().test {
            val initialValue = awaitItem()
            assertEquals(listOf(draft), initialValue)

            // When
            messageDraftDAO.upsertMessageDraft(draft) // the same exact draft is being saved again

            // Then
            expectNoEvents() // other query should not be notified
        }
    }

    @Test
    fun givenSavedDraft_whenUpsertingUpdatedDraft_thenItShouldBeSavedAndOtherQueriesShouldBeUpdated() = runTest {
        // Given
        insertInitialData()
        val draft = MESSAGE_DRAFT
        val updatedDraft = MESSAGE_DRAFT.copy(text = MESSAGE_DRAFT.text + " :)")
        messageDraftDAO.upsertMessageDraft(draft)

        messageDraftDAO.observeMessageDrafts().test {
            val initialValue = awaitItem()
            assertEquals(listOf(draft), initialValue)

            // When
            messageDraftDAO.upsertMessageDraft(updatedDraft) // updated draft is being saved that should replace the old one

            // Then
            val updatedValue = awaitItem() // other query should be notified
            assertEquals(listOf(updatedDraft), updatedValue)
        }

    }

    private suspend fun insertInitialData() {
        userDAO.upsertUsers(listOf(userEntity1))
        conversationDAO.insertConversation(conversationEntity1)
        messageDAO.insertOrIgnoreMessage(
            newRegularMessageEntity(
                id = "editMessageId",
                conversationId = conversationEntity1.id,
                senderUserId = userEntity1.id
            )
        )
        messageDAO.insertOrIgnoreMessage(
            newRegularMessageEntity(
                id = "newEditMessageId",
                conversationId = conversationEntity1.id,
                senderUserId = userEntity1.id
            )
        )
        messageDAO.insertOrIgnoreMessage(
            newRegularMessageEntity(
                id = "quotedMessageId",
                conversationId = conversationEntity1.id,
                senderUserId = userEntity1.id
            )
        )
        messageDAO.insertOrIgnoreMessage(
            newRegularMessageEntity(
                id = "newQuotedMessageId",
                conversationId = conversationEntity1.id,
                senderUserId = userEntity1.id
            )
        )
    }

    companion object {
        val MESSAGE_DRAFT = MessageDraftEntity(
            conversationId = conversationEntity1.id,
            text = "@John I need help",
            editMessageId = "editMessageId",
            quotedMessageId = "quotedMessageId",
            selectedMentionList = listOf(
                MessageEntity.Mention(
                    0,
                    4,
                    QualifiedIDEntity("userId", "domain")
                )
            )
        )
    }
}
