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
package com.wire.kalium.logic.sync.receiver.handler.legalhold

import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.framework.TestMessage
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.common.functional.Either
import com.wire.kalium.util.time.UNIX_FIRST_DATE
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.matcher.matches
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test

class LegalHoldSystemMessagesHandlerTest {
    @Test
    fun durableUserPlanRetainsPeerMergeTargetAcrossRetry() = runTest {
        for (enabled in listOf(false, true)) {
            val oldMembers = listOf(TestUser.OTHER_USER_ID_2)
            val previous = testLegalHoldSystemMessage(forMembers(enabled, oldMembers))
            val (arrangement, handler) = Arrangement()
                .withGetLastMessagesForConversationIdsSuccess(mapOf(MockConversation.CONVERSATION.id to previous))
                .arrange()
            val plan = handler.prepareUserTransition(TestUser.OTHER_USER_ID, enabled, listOf(MockConversation.CONVERSATION.id), "new-id")
            kotlin.test.assertEquals(previous.id, plan.single().messageId)
            kotlin.test.assertTrue(plan.single().update)
            arrangement.withGetLastMessagesForConversationIdsSuccess(mapOf(MockConversation.CONVERSATION.id to TestMessage.TEXT_MESSAGE))
            repeat(2) { handler.handleUserTransition(TestUser.OTHER_USER_ID, enabled, plan, Instant.UNIX_FIRST_DATE, "new-id") }
            verifySuspend(VerifyMode.not) { arrangement.persistMessage.invoke(any()) }
            verifySuspend(VerifyMode.exactly(2)) {
                arrangement.messageRepository.updateLegalHoldMessageMembers(
                    matches { it == previous.id }, any(), matches { it == oldMembers + TestUser.OTHER_USER_ID }
                )
            }
        }
    }


    @BeforeTest
    fun setup() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @Test
    fun givenNoLastLegalHoldEnabledMessageForConversation_whenHandlingEnableForUser_thenCreateNewSystemMessage() = runTest {
        testNewMessageForUser(enabled = true)
    }

    @Test
    fun givenNoLastLegalHoldDisabledMessageForConversation_whenHandlingDisableForUser_thenCreateNewSystemMessage() = runTest {
        testNewMessageForUser(enabled = false)
    }

    @Test
    fun givenLastLegalHoldEnabledMessageForConversation_whenHandlingEnableForUser_thenUpdateExistingSystemMessage() = runTest {
        testUpdatedMessageForUser(enabled = true)
    }

    @Test
    fun givenLastLegalHoldDisabledMessageForConversation_whenHandlingDisableForUser_thenUpdateExistingSystemMessage() = runTest {
        testUpdatedMessageForUser(enabled = false)
    }

    @Test
    fun givenConversationId_whenHandlingEnableForConversation_thenCreateNewSystemMessage() = runTest {
        val (arrangement, handler) = Arrangement().arrange()

        handler.handleEnabledForConversation(MockConversation.CONVERSATION.id, Instant.UNIX_FIRST_DATE)

        arrangement.verifyPersistedOnce(MessageContent.LegalHold.ForConversation.Enabled)
    }

    @Test
    fun givenConversationId_whenHandlingDisableForConversation_thenCreateNewSystemMessage() = runTest {
        val (arrangement, handler) = Arrangement().arrange()

        handler.handleDisabledForConversation(MockConversation.CONVERSATION.id, Instant.UNIX_FIRST_DATE)

        arrangement.verifyPersistedOnce(MessageContent.LegalHold.ForConversation.Disabled)
    }

    private suspend fun testNewMessageForUser(enabled: Boolean) {
        val arrangement = handleForUser(enabled, lastMessage = TestMessage.TEXT_MESSAGE)

        arrangement.verifyPersistedOnce(forMembers(enabled, listOf(TestUser.OTHER_USER_ID)))
        verifySuspend(VerifyMode.not) {
            arrangement.messageRepository.updateLegalHoldMessageMembers(any(), any(), any())
        }
    }

    private suspend fun testUpdatedMessageForUser(enabled: Boolean) {
        val lastMessage = testLegalHoldSystemMessage(forMembers(enabled, listOf(TestUser.OTHER_USER_ID_2)))

        val arrangement = handleForUser(enabled, lastMessage)

        verifySuspend(VerifyMode.not) { arrangement.persistMessage.invoke(any()) }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageRepository.updateLegalHoldMessageMembers(
                any(),
                any(),
                matches { it == listOf(TestUser.OTHER_USER_ID_2, TestUser.OTHER_USER_ID) }
            )
        }
    }

    private suspend fun handleForUser(enabled: Boolean, lastMessage: Message): Arrangement {
        val (arrangement, handler) = Arrangement()
            .withGetConversationsByUserIdSuccess(listOf(MockConversation.CONVERSATION))
            .withGetLastMessagesForConversationIdsSuccess(mapOf(MockConversation.CONVERSATION.id to lastMessage))
            .arrange()
        if (enabled) {
            handler.handleEnabledForUser(TestUser.OTHER_USER_ID, Instant.UNIX_FIRST_DATE)
        } else {
            handler.handleDisabledForUser(TestUser.OTHER_USER_ID, Instant.UNIX_FIRST_DATE)
        }
        return arrangement
    }

    private fun forMembers(enabled: Boolean, members: List<UserId>): MessageContent.LegalHold.ForMembers =
        if (enabled) MessageContent.LegalHold.ForMembers.Enabled(members) else MessageContent.LegalHold.ForMembers.Disabled(members)

    private class Arrangement {

        val persistMessage = mock<PersistMessageUseCase>()
        val conversationRepository = mock<ConversationRepository>()
        val messageRepository = mock<MessageRepository>()

        init {
            runBlocking {
                withGetConversationsByUserIdSuccess(emptyList())
                withGetLastMessagesForConversationIdsSuccess(mapOf())
                withUpdateLegalHoldMessageMembersSuccess()
                withPersistMessageSuccess()
            }
        }

        fun verifyPersistedOnce(content: MessageContent.LegalHold) = verifySuspend(VerifyMode.exactly(1)) {
            persistMessage.invoke(matches { it.content == content && it.date == Instant.UNIX_FIRST_DATE })
        }

        fun arrange() = this to LegalHoldSystemMessagesHandlerImpl(
            selfUserId = TestUser.SELF.id,
            persistMessage = persistMessage,
            conversationRepository = conversationRepository,
            messageRepository = messageRepository,
        )

        suspend fun withGetConversationsByUserIdSuccess(conversations: List<Conversation> = emptyList()) = apply {
            everySuspend {
                conversationRepository.getConversationsByUserId(any())
            } returns Either.Right(conversations)
        }

        suspend fun withGetLastMessagesForConversationIdsSuccess(result: Map<ConversationId, Message>) = apply {
            everySuspend {
                messageRepository.getLastMessagesForConversationIds(any())
            } returns Either.Right(result)
        }

        suspend fun withUpdateLegalHoldMessageMembersSuccess() = apply {
            everySuspend {
                messageRepository.updateLegalHoldMessageMembers(any(), any(), any())
            } returns Either.Right(Unit)
        }

        suspend fun withPersistMessageSuccess() = apply {
            everySuspend {
                persistMessage.invoke(any())
            } returns Either.Right(Unit)
        }
    }

    private fun testLegalHoldSystemMessage(content: MessageContent.LegalHold) = Message.System(
        id = TestMessage.TEST_MESSAGE_ID,
        content = content,
        conversationId = ConversationId("conv", "id"),
        date = TestMessage.TEST_DATE,
        senderUserId = TestMessage.TEST_SENDER_USER_ID,
        status = Message.Status.Pending,
        expirationData = null
    )
}
