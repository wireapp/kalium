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

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationGroupRepository
import com.wire.kalium.logic.data.conversation.ConversationGuestLink
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.sync.SyncStateObserver
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okio.IOException
import kotlin.test.Test
import kotlin.test.assertIs

class UpdateConversationAccessUseCaseTest {

    @Test
    fun givenConversationAndGuestLink_whenDisablingGuests_thenRevokeGuestLinkAndUpdateAccessInfoAreCalledWithTheCorrectRoles() = runTest {
        val expected = ConversationGuestLink("guestLink", false)

        val (arrangement, updateConversationAccess) = Arrangement()
            .withUpdateAccessInfoRetuning(Either.Right(Unit))
            .withGuestRoomLink(flowOf(Either.Right(expected)))
            .arrange()

        updateConversationAccess(
            conversationId = MockConversation.ID,
            accessRoles = Conversation
                .accessRolesFor(
                    guestAllowed = false,
                    servicesAllowed = true,
                    nonTeamMembersAllowed = true
                ),
            access = Conversation.accessFor(guestsAllowed = false)
        ).also { result ->
            assertIs<UpdateConversationAccessRoleUseCase.Result.Success>(result)
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationGroupRepository.revokeGuestRoomLink(any())
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationRepository.updateAccessInfo(
                conversationID = MockConversation.ID,
                accessRole = setOf(
                    Conversation.AccessRole.TEAM_MEMBER,
                    Conversation.AccessRole.NON_TEAM_MEMBER,
                    Conversation.AccessRole.SERVICE
                ),
                access = Conversation.defaultGroupAccess
            )
        }
    }

    @Test
    fun givenError_whenCallingUpdateAccessInfo_thenFailureIsPropagated() = runTest {
        val expected: ConversationGuestLink? = null
        val (arrangement, updateConversationAccess) = Arrangement()
            .withUpdateAccessInfoRetuning(Either.Left(NetworkFailure.NoNetworkConnection(IOException())))
            .withGuestRoomLink(flowOf(Either.Right(expected)))
            .arrange()

        // allowGuest = false, allowServices = true, allowNonTeamMember = true
        updateConversationAccess(
            conversationId = MockConversation.ID,
            accessRoles = Conversation.accessRolesFor(guestAllowed = false, servicesAllowed = true, nonTeamMembersAllowed = true),
            access = Conversation.accessFor(guestsAllowed = false)
        ).also { result ->
            assertIs<UpdateConversationAccessRoleUseCase.Result.Failure>(result)
            assertIs<NetworkFailure.NoNetworkConnection>(result.cause)
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationRepository.updateAccessInfo(any(), any(), any())
        }
    }

    @Test
    fun givenGuestsAllowed_whenInvokingUpdateAccessInfo_thenAccessIsUpdatedAndGuestLinkIsNotRevoked() = runTest {
        val accessRoles = Conversation.accessRolesFor(guestAllowed = true, servicesAllowed = false, nonTeamMembersAllowed = true)
        val access = Conversation.accessFor(guestsAllowed = true)
        val expected = ConversationGuestLink("guestLink", false)

        val (arrangement, updateConversationAccessRole) = Arrangement()
            .withWaitUntilLiveOrFailure(Either.Right(Unit))
            .withGuestRoomLink(flowOf(Either.Right(expected)))
            .withUpdateAccessInfoRetuning(Either.Right(Unit))
            .arrange()

        val result = updateConversationAccessRole(MockConversation.ID, accessRoles, access)
        assertIs<UpdateConversationAccessRoleUseCase.Result.Success>(result)

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationRepository.updateAccessInfo(MockConversation.ID, access, accessRoles)
        }
        verifySuspend(VerifyMode.not) {
            arrangement.conversationGroupRepository.revokeGuestRoomLink(any())
        }
    }

    @Test
    fun givenAnAccessRoleWithoutGuestAndSyncFailing_whenInvokingUpdateAccessInfo_thenRevokeGuestLinkShouldNotBeInvoked() = runTest {
        val accessRoles = setOf(Conversation.AccessRole.TEAM_MEMBER)

        val expected = ConversationGuestLink("guestLink", false)

        val (arrangement, updateConversationAccessRole) = Arrangement()
            .withWaitUntilLiveOrFailure(Either.Left(CoreFailure.Unknown(RuntimeException("Error"))))
            .withGuestRoomLink(flowOf(Either.Right(expected)))
            .withUpdateAccessInfoRetuning(Either.Right(Unit))
            .arrange()

        val result = updateConversationAccessRole(MockConversation.ID, accessRoles, setOf())
        assertIs<UpdateConversationAccessRoleUseCase.Result.Success>(result)

        verifySuspend(VerifyMode.not) {
            arrangement.conversationGroupRepository.revokeGuestRoomLink(any())
        }
    }

    private class Arrangement {
        val conversationRepository = mock<ConversationRepository>(mode = MockMode.autoUnit)
        val conversationGroupRepository = mock<ConversationGroupRepository>(mode = MockMode.autoUnit)
        val syncManager = mock<SyncStateObserver>(mode = MockMode.autoUnit)

        val updateConversationAccess: UpdateConversationAccessRoleUseCase = UpdateConversationAccessRoleUseCaseImpl(
            conversationRepository,
            conversationGroupRepository,
            syncManager
        )

        init {
            runBlocking {
                everySuspend {
                    syncManager.waitUntilLiveOrFailure()
                } returns Either.Right(Unit)

                everySuspend {
                    conversationGroupRepository.revokeGuestRoomLink(any())
                } returns Either.Right(Unit)
            }
        }

        suspend fun withUpdateAccessInfoRetuning(either: Either<CoreFailure, Unit>) = apply {
            everySuspend {
                conversationRepository.updateAccessInfo(any(), any(), any())
            } returns either
        }

        suspend fun withWaitUntilLiveOrFailure(either: Either<CoreFailure, Unit>) = apply {
            everySuspend {
                syncManager.waitUntilLiveOrFailure()
            } returns either
        }

        suspend fun withGuestRoomLink(result: Flow<Either<CoreFailure, ConversationGuestLink?>>) = apply {
            everySuspend {
                conversationGroupRepository.observeGuestRoomLink(any())
            } returns result
        }

        fun arrange() = this to updateConversationAccess
    }
}
