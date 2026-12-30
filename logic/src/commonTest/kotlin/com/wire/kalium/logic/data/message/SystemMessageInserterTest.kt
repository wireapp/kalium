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
package com.wire.kalium.logic.data.message

import com.wire.kalium.common.functional.right
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.framework.TestUser
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import com.wire.kalium.logic.data.id.GroupID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest

class SystemMessageInserterTest {

    @Test
    fun givenAppsAccessChanged_whenInsertingSystemMessage_thenMessageIsPersistedWithAllFields() = runTest {
        listOf(true, false).forEach { isAppsAccessEnabled ->
            val (arrangement, systemMessageInserter) = Arrangement().arrange()
            val messages = mutableListOf<Message.Standalone>()
            everySuspend { arrangement.persistMessage(any()) } calls {
                messages += it.args[0] as Message.Standalone
                Unit.right()
            }

            systemMessageInserter.insertConversationAppsAccessChanged(
                eventId = "custom-event-id-456",
                conversationId = MockConversation.ID,
                senderUserId = TestUser.OTHER_USER_ID,
                isAppsAccessEnabled = isAppsAccessEnabled
            )

            val message = assertIs<Message.System>(messages.single())
            assertEquals(MessageContent.ConversationAppsEnabledChanged(isAppsAccessEnabled), message.content)
            assertEquals("custom-event-id-456", message.id)
            assertEquals(MockConversation.ID, message.conversationId)
            assertEquals(TestUser.OTHER_USER_ID, message.senderUserId)
            assertEquals(Message.Visibility.VISIBLE, message.visibility)
            assertEquals(Message.Status.Sent, message.status)
            assertNull(message.expirationData)
        }
    }

    @Test
    fun givenTheSameRejoin_whenInsertingLostCommitMessageTwice_thenBothUseTheSameId() = runTest {
        val (arrangement, systemMessageInserter) = Arrangement().arrange()
        val ids = mutableListOf<String>()
        everySuspend { arrangement.persistMessage(any()) } calls {
            ids += (it.args[0] as Message.Standalone).id
            Unit.right()
        }

        repeat(2) { systemMessageInserter.insertLostCommitSystemMessage(MockConversation.ID, GroupID("group"), 5UL, Instant.DISTANT_PAST) }
        systemMessageInserter.insertLostCommitSystemMessage(MockConversation.ID, GroupID("group"), 6UL, Instant.DISTANT_PAST)

        assertEquals(ids[0], ids[1])
        assertNotEquals(ids[0], ids[2])
    }

    private class Arrangement {
        val persistMessage = mock<PersistMessageUseCase>(mode = MockMode.autoUnit)

        init {
            runBlocking {
                everySuspend {
                    persistMessage(any())
                }.returns(Unit.right())
            }
        }

        private val systemMessageInserter = SystemMessageInserterImpl(
            persistMessage = persistMessage,
            selfUserId = TestUser.SELF.id
        )

        fun arrange() = this to systemMessageInserter
    }
}
