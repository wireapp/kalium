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
package com.wire.kalium.persistence.dao.message

import app.cash.turbine.test
import com.wire.kalium.persistence.dao.unread.UnreadEventTypeEntity
import com.wire.kalium.persistence.utils.stubs.newRegularMessageEntity
import com.wire.kalium.persistence.utils.stubs.newSystemMessageEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class UnreadEventsTest : BaseMessageTest() {

    private val readDate = Instant.fromEpochSeconds(10)
    private val convId = TEST_CONVERSATION_1.id

    @Test
    fun givenUnreadRegularMessagesFromOthers_thenShouldCount() = runTest {
        insertInitialDataWithReadDate()
        insertMessagesFromOther(
            1.seconds to MessageEntityContent.Text("Hi"),
            1.minutes to MessageEntityContent.Text("Yo")
        )

        assertEquals(2, getUnreadEvents()?.get(UnreadEventTypeEntity.MESSAGE))
    }

    @Test
    fun givenUnreadKnockMessagesFromOthers_thenShouldCount() = runTest {
        insertInitialDataWithReadDate()
        insertMessagesFromOther(
            1.seconds to MessageEntityContent.Knock(true),
            1.minutes to MessageEntityContent.Knock(false)
        )

        assertEquals(2, getUnreadEvents()?.get(UnreadEventTypeEntity.KNOCK))
    }

    @Test
    fun givenMissedCallsFromOthers_thenShouldCount() = runTest {
        insertInitialDataWithReadDate()
        insertMessagesFromOther(
            1.seconds to MessageEntityContent.MissedCall,
            1.minutes to MessageEntityContent.MissedCall
        )

        assertEquals(2, getUnreadEvents()?.get(UnreadEventTypeEntity.MISSED_CALL))
    }

    @Test
    fun givenUnreadSelfMentionsFromOthers_thenShouldCount() = runTest {
        val mentions = listOf(MessageEntity.Mention(0, 5, SELF_USER_ID))
        insertInitialDataWithReadDate()
        insertMessagesFromOther(
            1.seconds to MessageEntityContent.Text("@John", mentions = mentions),
            1.minutes to MessageEntityContent.Text("@John are you available?", mentions = mentions)
        )

        assertEquals(2, getUnreadEvents()?.get(UnreadEventTypeEntity.MENTION))
    }

    @Test
    fun givenUnreadSelfRepliesFromOthers_thenShouldCount() = runTest {
        insertInitialDataWithReadDate()
        val messageQuotedId = "1"

        val messageToQuote = newRegularMessageEntity(
            id = messageQuotedId,
            conversationId = convId,
            senderUserId = SELF_USER_ID,
            content = MessageEntityContent.Text("Any ideas?"),
            date = readDate + 1.seconds
        )

        messageDAO.insertOrIgnoreMessage(messageToQuote)

        val unreadMessages = listOf(
            newRegularMessageEntity(
                id = "2",
                conversationId = convId,
                senderUserId = OTHER_USER.id,
                content = MessageEntityContent.Text(
                    "I have some suggestion...",
                    quotedMessageId = messageQuotedId
                ),
                date = readDate + 1.seconds
            ),
            newRegularMessageEntity(
                id = "3",
                conversationId = convId,
                senderUserId = OTHER_USER_2.id,
                content = MessageEntityContent.Text(
                    "Same here...",
                    quotedMessageId = messageQuotedId
                ),
                date = readDate + 1.minutes
            )
        )
        messageDAO.insertOrIgnoreMessages(unreadMessages)

        assertEquals(unreadMessages.size, getUnreadEvents()?.get(UnreadEventTypeEntity.REPLY))
    }

    @Test
    fun givenAllReadEvents_thenShouldEmitEmptyMap() = runTest {
        insertInitialData()
        insertMessagesFromOther(
            -1.seconds to MessageEntityContent.Text("Hi"),
            -1.minutes to MessageEntityContent.Knock(true)
        )

        conversationDAO.updateConversationReadDate(convId, readDate)

        assertNull(getUnreadEvents())
    }

    @Test
    fun givenUnreadNotMissedCallSystemMessages_thenShouldEmitEmptyMap() = runTest {
        insertInitialDataWithReadDate()
        insertMessagesFromOther(
            1.seconds to MessageEntityContent.ConversationRenamed("Hehe"),
            1.minutes to MessageEntityContent.TeamMemberRemoved("Hehe")
        )

        assertNull(getUnreadEvents())
    }

    @Test
    fun givenNewUnreadEventIsInserted_thenShouldEmitUpdate() = runTest {
        insertInitialDataWithReadDate()
        insertMessagesFromOther(1.seconds to MessageEntityContent.Text("Hi"))

        messageDAO.observeConversationsUnreadEvents().test {
            assertEquals(1, awaitItem().first { it.conversationId == convId }.unreadEvents.values.sum())

            messageDAO.insertOrIgnoreMessage(
                newRegularMessageEntity(
                    id = "2",
                    conversationId = convId,
                    senderUserId = OTHER_USER.id,
                    content = MessageEntityContent.Knock(true),
                    date = readDate + 1.minutes
                )
            )

            assertEquals(2, awaitItem().first { it.conversationId == convId }.unreadEvents.values.sum())
        }
    }

    private suspend fun insertInitialDataWithReadDate() {
        insertInitialData()
        conversationDAO.updateConversationReadDate(convId, readDate)
    }

    /** Inserts messages with ids "1", "2", ... sent at the given offset from [readDate]. */
    private suspend fun insertMessagesFromOther(vararg contentByOffset: Pair<Duration, MessageEntityContent>) {
        val messages = contentByOffset.mapIndexed { index, (offset, content) ->
            val id = "${index + 1}"
            val date = readDate + offset
            when (content) {
                is MessageEntityContent.Regular -> newRegularMessageEntity(id, content, convId, OTHER_USER.id, date = date)
                is MessageEntityContent.System -> newSystemMessageEntity(id, content, convId, OTHER_USER.id, date = date)
                is MessageEntityContent.Signaling -> error("Signaling content is not stored as a message")
            }
        }
        messageDAO.insertOrIgnoreMessages(messages)
    }

    private suspend fun getUnreadEvents(): Map<UnreadEventTypeEntity, Int>? =
        messageDAO.observeConversationsUnreadEvents().first().firstOrNull { it.conversationId == convId }?.unreadEvents
}
