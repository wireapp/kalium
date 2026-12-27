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

package com.wire.kalium.logic.feature.conversation

import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.MemberDetails
import com.wire.kalium.logic.data.user.OtherUser
import com.wire.kalium.logic.data.user.type.UserType
import com.wire.kalium.logic.data.user.type.UserTypeInfo
import com.wire.kalium.logic.framework.TestUser
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ObserveEligibleMembersForConversationAdminRoleUseCaseTest {

    @Test
    fun givenIneligibleMember_whenObserving_thenFilteredOut() = runTest {
        fun otherMember(user: OtherUser) = MemberDetails(user, Conversation.Member.Role.Member)

        mapOf(
            "self user" to MemberDetails(TestUser.SELF, Conversation.Member.Role.Admin),
            "federated" to otherMember(TestUser.OTHER.copy(userType = UserTypeInfo.Regular(UserType.FEDERATED))),
            "bot" to otherMember(TestUser.OTHER.copy(userType = UserTypeInfo.Bot)),
            "null name" to otherMember(TestUser.OTHER.copy(name = null)),
            "empty name" to otherMember(TestUser.OTHER.copy(name = "")),
            "null handle" to otherMember(TestUser.OTHER.copy(handle = null)),
            "empty handle" to otherMember(TestUser.OTHER.copy(handle = "")),
            "temporary" to otherMember(TestUser.OTHER.copy(expiresAt = Instant.fromEpochMilliseconds(9999999999L))),
        ).forEach { (case, member) ->
            val (_, useCase) = Arrangement()
                .withMembers(listOf(member))
                .arrange()

            val result = useCase(MockConversation.ID).first()

            assertTrue(result.isEmpty(), "Not filtered out: $case")
        }
    }

    @Test
    fun givenEligibleMember_whenObserving_thenIncluded() = runTest {
        val eligibleUser = TestUser.OTHER.copy(
            userType = UserTypeInfo.Regular(UserType.INTERNAL),
            name = "Alice",
            handle = "alice",
            expiresAt = null,
        )
        val member = MemberDetails(eligibleUser, Conversation.Member.Role.Member)
        val (_, useCase) = Arrangement()
            .withMembers(listOf(member))
            .arrange()

        val result = useCase(MockConversation.ID).first()

        assertEquals(1, result.size)
        assertEquals(member, result.first())
    }

    @Test
    fun givenMixedMembers_whenObserving_thenOnlyEligibleIncluded() = runTest {
        val eligibleUser = TestUser.OTHER.copy(
            userType = UserTypeInfo.Regular(UserType.INTERNAL),
            name = "Alice",
            handle = "alice",
            expiresAt = null,
        )
        val federatedUser = TestUser.OTHER.copy(
            id = TestUser.OTHER_USER_ID_2,
            userType = UserTypeInfo.Regular(UserType.FEDERATED),
        )
        val selfMember = MemberDetails(TestUser.SELF, Conversation.Member.Role.Admin)
        val eligibleMember = MemberDetails(eligibleUser, Conversation.Member.Role.Member)
        val ineligibleMember = MemberDetails(federatedUser, Conversation.Member.Role.Member)
        val (_, useCase) = Arrangement()
            .withMembers(listOf(selfMember, eligibleMember, ineligibleMember))
            .arrange()

        val result = useCase(MockConversation.ID).first()

        assertEquals(1, result.size)
        assertEquals(eligibleMember, result.first())
    }

    private class Arrangement {
        val observeConversationMembers = mock<ObserveConversationMembersUseCase>(mode = MockMode.autoUnit)

        fun withMembers(members: List<MemberDetails>) = apply {
            everySuspend { observeConversationMembers(any()) } returns flowOf(members)
        }

        fun arrange() = this to ObserveEligibleMembersForConversationAdminRoleUseCaseImpl(
            observeConversationMembers,
            TestUser.USER_ID,
        )
    }
}
