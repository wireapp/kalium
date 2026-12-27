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

package com.wire.kalium.logic.feature.conversation

import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.MemberDetails
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.test_util.TestKaliumDispatcher
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class MembersToMentionUseCaseTest {

        private val selfUserId = TestUser.SELF.id

        private val observeConversationMembers = mock<ObserveConversationMembersUseCase>(mode = MockMode.autoUnit)

    private lateinit var membersToMention: MembersToMentionUseCase

    @BeforeTest
    fun setup() = runBlocking {
        membersToMention = MembersToMentionUseCase(observeConversationMembers, selfUserId = selfUserId, TestKaliumDispatcher)
        everySuspend {
            observeConversationMembers.invoke(any())
        } returns flowOf(members)
    }

    @Test
    fun givenAListOfMembers_whenRequestingMembersToMentionWithAnEmptySearchQuery_thenReturnAllConversationMembers() =
        runTest(TestKaliumDispatcher.main) {
            val searchQuery = ""

            val result = membersToMention(CONVERSATION_ID, searchQuery)

            assertEquals(members, result)
        }

    @Test
    fun givenAListOfMembers_whenRequestingMembersToMentionWithWhiteSpaceSearchQuery_thenReturnAnEmptyList() =
        runTest(TestKaliumDispatcher.main) {
            val searchQuery = " "

            val result = membersToMention(CONVERSATION_ID, searchQuery)

            assertEquals(true, result.isEmpty())
        }

    @Test
    fun givenAListOfMembers_whenRequestingMembersToMentionWithSearchQueryThatDoesNotExistInTheList_thenReturnAnEmptyList() =
        runTest(TestKaliumDispatcher.main) {
            val searchQuery = "randomName9-0("

            val result = membersToMention(CONVERSATION_ID, searchQuery)

            assertEquals(true, result.isEmpty())
        }

    @Test
    fun givenAListOfMembers_whenRequestingMembersToMentionWithValidSearchQuery_thenReturnSortedMembersToMention() =
        runTest(TestKaliumDispatcher.main) {
            val searchQuery = "KillUa"

            val result = membersToMention(CONVERSATION_ID, searchQuery)

            assertEquals(5, result.size)
            assertEquals(members[3], result.first())
            assertEquals(members.last(), result[1])
            assertEquals(members[4], result[2])
            assertEquals(members[1], result[3])
            assertEquals(members.first(), result[4])

        }

    companion object {
        val CONVERSATION_ID = ConversationId("conversation-id", "some_domain")
        private val OTHER_USER = TestUser.OTHER.copy(name = "Feitan k", handle = "FeitanKillua")

        val members = listOf(
            MemberDetails(OTHER_USER, Conversation.Member.Role.Member),
            MemberDetails(OTHER_USER.copy(name = "AckermanKillua", handle = "ack_"), Conversation.Member.Role.Member),
            MemberDetails(OTHER_USER.copy(name = "Gon Fritz", handle = "g_zoldyk"), Conversation.Member.Role.Member),
            MemberDetails(OTHER_USER.copy(name = "Killua Zoldyk", handle = "k_z"), Conversation.Member.Role.Member),
            MemberDetails(OTHER_USER.copy(name = "Zoldyk", handle = "Killua_z"), Conversation.Member.Role.Member),
            MemberDetails(OTHER_USER.copy(name = "Zoldyk Killua", handle = "z_k"), Conversation.Member.Role.Member),
        )
    }
}
