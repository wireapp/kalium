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

package com.wire.kalium.logic.sync.receiver.conversation

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.right
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.NewGroupConversationSystemMessagesCreator
import com.wire.kalium.logic.data.conversation.PersistConversationUseCase
import com.wire.kalium.logic.data.conversation.mls.PendingActionsRepository
import com.wire.kalium.logic.data.conversation.toConversationType
import com.wire.kalium.logic.data.event.Event
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.logic.data.id.TeamId
import com.wire.kalium.logic.data.id.toApi
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.id.toModel
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.framework.TestTeam
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.test_util.wasInTheLastSecond
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementMokkeryImpl
import com.wire.kalium.network.api.authenticated.conversation.ConversationResponse
import com.wire.kalium.network.api.authenticated.conversation.ReceiptMode
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import com.wire.kalium.util.time.UNIX_FIRST_DATE
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.matcher.matches
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class NewConversationEventHandlerTest {

    @Test
    fun givenNewConversationOriginatedFromEvent_whenHandlingIt_thenPersistConversationShouldBeCalled() = runTest {
        val event = testNewConversationEvent()
        val members = event.conversation.members.otherMembers.map { it.id.toModel() }.toSet()
        val teamIdValue = "teamId"
        val teamId = TeamId(teamIdValue)
        val creatorQualifiedId = QualifiedID(
            value = "creator",
            domain = ""
        )

        val (arrangement, eventHandler) = Arrangement()
            .withUpdateConversationModifiedDateReturning(Either.Right(Unit))
            .withPersistingConversations(Either.Right(true))
            .withFetchUsersIfUnknownIds(members)
            .withSelfUserTeamId(Either.Right(teamId))
            .withConversationStartedSystemMessage()
            .withConversationResolvedMembersSystemMessage()
            .withReadReceiptsSystemMessage()
            .withQualifiedId(creatorQualifiedId)
            .withConversationAppsAccessIfEnabled()
            .arrange()

        eventHandler.handle(arrangement.transactionContext, event)

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.persistConversation(any(), event.conversation, any())
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userRepository.fetchUsersIfUnknownByIds(members)
        }
    }

    @Test
    fun givenNewConversationEvent_whenHandlingIt_thenConversationLastModifiedShouldBeUpdated() = runTest {
        val event = testNewConversationEvent()
        val members = event.conversation.members.otherMembers.map { it.id.toModel() }.toSet()
        val teamId = TestTeam.TEAM_ID
        val creatorQualifiedId = QualifiedID(
            value = "creator",
            domain = ""
        )

        val (arrangement, eventHandler) = Arrangement()
            .withUpdateConversationModifiedDateReturning(Either.Right(Unit))
            .withPersistingConversations(Either.Right(true))
            .withFetchUsersIfUnknownIds(members)
            .withSelfUserTeamId(Either.Right(teamId))
            .withConversationStartedSystemMessage()
            .withConversationResolvedMembersSystemMessage()
            .withReadReceiptsSystemMessage()
            .withQualifiedId(creatorQualifiedId)
            .withConversationAppsAccessIfEnabled()
            .arrange()

        eventHandler.handle(arrangement.transactionContext, event)

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationRepository.updateConversationModifiedDate(event.conversationId, matches { it.wasInTheLastSecond })
        }
    }

    @Test
    fun givenNewGroupConversationEvent_whenHandlingIt_thenPersistTheSystemMessagesForNewConversation() = runTest {
        // given
        val event = testNewConversationEvent(
            conversation = MockConversation.CONVERSATION_RESPONSE.copy(
                id = MockConversation.ID.toApi(),
                creator = "creatorId@creatorDomain",
                receiptMode = ReceiptMode.ENABLED
            ),
        )
        val members = event.conversation.members.otherMembers.map { it.id.toModel() }.toSet()
        val teamId = TestTeam.TEAM_ID
        val creatorQualifiedId = QualifiedID(
            value = "creatorId",
            domain = "creatorDomain"
        )

        val (arrangement, eventHandler) = Arrangement()
            .withUpdateConversationModifiedDateReturning(Either.Right(Unit))
            .withPersistingConversations(Either.Right(true))
            .withFetchUsersIfUnknownIds(members)
            .withSelfUserTeamId(Either.Right(teamId))
            .withConversationStartedSystemMessage()
            .withConversationResolvedMembersSystemMessage()
            .withReadReceiptsSystemMessage()
            .withQualifiedId(creatorQualifiedId)
            .withConversationAppsAccessIfEnabled()
            .arrange()

        // when
        eventHandler.handle(arrangement.transactionContext, event)

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.newGroupConversationSystemMessagesCreator.conversationStarted(any<UserId>(), event.conversation, any())
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.newGroupConversationSystemMessagesCreator.conversationResolvedMembersAdded(
                event.conversationId.toDao(),
                event.conversation.members.otherMembers.map { it.id.toModel() },
                event.dateTime
            )
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.newGroupConversationSystemMessagesCreator.conversationReadReceiptStatus(
                event.conversation,
                event.dateTime
            )
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.newGroupConversationSystemMessagesCreator.conversationAppsAccessIfEnabled(
                event.id,
                event.conversation.id.toModel(),
                event.conversation.hasAppsAccessEnabled(),
                event.senderUserId,
                event.conversation.toConversationType(teamId)
            )
        }
    }

    @Test
    fun givenNewGroupConversationEventWithCellsReady_whenHandlingIt_thenPersistTheCellAccessStatusSystemMessage() = runTest {
        // given
        val conversationTeamId = "conversationTeamId"
        val event = testNewConversationEvent(
            conversation = MockConversation.CONVERSATION_RESPONSE.copy(
                teamId = conversationTeamId,
                cellsState = "ready"
            ),
        )
        val members = event.conversation.members.otherMembers.map { it.id.toModel() }.toSet()

        val (arrangement, eventHandler) = Arrangement()
            .withUpdateConversationModifiedDateReturning(Either.Right(Unit))
            .withPersistingConversations(Either.Right(true))
            .withFetchUsersIfUnknownIds(members)
            .withSelfUserTeamId(Either.Right(TestTeam.TEAM_ID))
            .withConversationStartedSystemMessage()
            .withConversationResolvedMembersSystemMessage()
            .withReadReceiptsSystemMessage()
            .withQualifiedId(QualifiedID("creatorId", "creatorDomain"))
            .withConversationAppsAccessIfEnabled()
            .withConversationCellAccessStatus()
            .arrange()

        // when
        eventHandler.handle(arrangement.transactionContext, event)

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.newGroupConversationSystemMessagesCreator.conversationCellAccessStatus(
                event.conversationId,
                conversationTeamId,
                true,
                event.dateTime,
                any()
            )
        }
    }

    @Test
    fun givenNewGroupConversationEventWithCellsDisabled_whenHandlingIt_thenCellAccessStatusIsCalledAsDisabled() = runTest {
        // given
        val event = testNewConversationEvent(
            conversation = MockConversation.CONVERSATION_RESPONSE.copy(cellsState = null),
        )
        val members = event.conversation.members.otherMembers.map { it.id.toModel() }.toSet()

        val (arrangement, eventHandler) = Arrangement()
            .withUpdateConversationModifiedDateReturning(Either.Right(Unit))
            .withPersistingConversations(Either.Right(true))
            .withFetchUsersIfUnknownIds(members)
            .withSelfUserTeamId(Either.Right(TestTeam.TEAM_ID))
            .withConversationStartedSystemMessage()
            .withConversationResolvedMembersSystemMessage()
            .withReadReceiptsSystemMessage()
            .withQualifiedId(QualifiedID("creatorId", "creatorDomain"))
            .withConversationAppsAccessIfEnabled()
            .withConversationCellAccessStatus()
            .arrange()

        // when
        eventHandler.handle(arrangement.transactionContext, event)

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.newGroupConversationSystemMessagesCreator.conversationCellAccessStatus(
                event.conversationId,
                event.conversation.teamId,
                false,
                event.dateTime,
                any()
            )
        }
    }

    @Test
    fun givenConversationAlreadyPresent_whenHandlingIt_thenShouldSkipPersistingTheCellAccessStatusSystemMessage() = runTest {
        // given
        val event = testNewConversationEvent(
            conversation = MockConversation.CONVERSATION_RESPONSE.copy(cellsState = "ready"),
        )
        val members = event.conversation.members.otherMembers.map { it.id.toModel() }.toSet()

        val (arrangement, eventHandler) = Arrangement()
            .withUpdateConversationModifiedDateReturning(Either.Right(Unit))
            .withPersistingConversations(Either.Right(false))
            .withFetchUsersIfUnknownIds(members)
            .withSelfUserTeamId(Either.Right(TestTeam.TEAM_ID))
            .withConversationStartedSystemMessage()
            .withConversationResolvedMembersSystemMessage()
            .withReadReceiptsSystemMessage()
            .withQualifiedId(QualifiedID("creatorId", "creatorDomain"))
            .withConversationAppsAccessIfEnabled()
            .withConversationCellAccessStatus()
            .arrange()

        // when
        eventHandler.handle(arrangement.transactionContext, event)

        // then
        verifySuspend(VerifyMode.not) {
            arrangement.newGroupConversationSystemMessagesCreator.conversationCellAccessStatus(
                any<ConversationId>(),
                any<String?>(),
                any<Boolean>(),
                any<Instant>(),
                any<String>()
            )
        }
    }

    @Test
    fun givenNewGroupConversationEvent_whenHandlingItAndAlreadyPresent_thenShouldSkipPersistingTheSystemMessagesForNewConversation() =
        runTest {
            // given
            val event = testNewConversationEvent(
                conversation = MockConversation.CONVERSATION_RESPONSE.copy(
                    creator = "creatorId@creatorDomain",
                    receiptMode = ReceiptMode.ENABLED
                ),
            )
            val members = event.conversation.members.otherMembers.map { it.id.toModel() }.toSet()
            val teamId = TestTeam.TEAM_ID
            val creatorQualifiedId = QualifiedID(
                value = "creatorId",
                domain = "creatorDomain"
            )

            val (arrangement, eventHandler) = Arrangement()
                .withUpdateConversationModifiedDateReturning(Either.Right(Unit))
                .withPersistingConversations(Either.Right(false))
                .withFetchUsersIfUnknownIds(members)
                .withSelfUserTeamId(Either.Right(teamId))
                .withConversationStartedSystemMessage()
                .withConversationResolvedMembersSystemMessage()
                .withReadReceiptsSystemMessage()
                .withQualifiedId(creatorQualifiedId)
                .arrange()

            // when
            eventHandler.handle(arrangement.transactionContext, event)

            // then
            verifySuspend(VerifyMode.not) {
                arrangement.newGroupConversationSystemMessagesCreator.conversationStarted(any(), event.conversation, any())
            }

            verifySuspend(VerifyMode.not) {
                arrangement.newGroupConversationSystemMessagesCreator.conversationResolvedMembersAdded(
                    event.conversationId.toDao(),
                    event.conversation.members.otherMembers.map { it.id.toModel() },
                    event.dateTime
                )
            }

            verifySuspend(VerifyMode.not) {
                arrangement.newGroupConversationSystemMessagesCreator.conversationReadReceiptStatus(
                    event.conversation,
                    event.dateTime
                )
            }
        }

    @Test
    fun givenNewGroupConversationEvent_whenHandlingIt_thenShouldNotQueueOneOnOneResolution() =
        runTest {
            // given
            val event = testNewConversationEvent(
                conversation = MockConversation.CONVERSATION_RESPONSE.copy(type = ConversationResponse.Type.GROUP),
            )
            val members = event.conversation.members.otherMembers.map { it.id.toModel() }.toSet()
            val teamId = TestTeam.TEAM_ID
            val creatorQualifiedId = QualifiedID("creatorId", "creatorDomain")
            val (arrangement, eventHandler) = Arrangement()
                .withUpdateConversationModifiedDateReturning(Either.Right(Unit))
                .withPersistingConversations(Either.Right(false))
                .withFetchUsersIfUnknownIds(members)
                .withSelfUserTeamId(Either.Right(teamId))
                .withConversationStartedSystemMessage()
                .withConversationResolvedMembersSystemMessage()
                .withReadReceiptsSystemMessage()
                .withQualifiedId(creatorQualifiedId)
                .arrange()

            // when
            eventHandler.handle(arrangement.transactionContext, event)

            // then
            verifySuspend(VerifyMode.not) {
                arrangement.pendingActionsRepository.enqueuePendingOneOnOneResolution(any())
            }
            assertEquals(0, arrangement.resolutionTriggers)
        }

    @Test
    fun givenNewOneOnOneConversationEvent_whenHandlingIt_thenShouldQueueResolutionInsteadOfResolvingInline() = runTest {
        val event = testNewConversationEvent(
            conversation = MockConversation.CONVERSATION_RESPONSE.copy(type = ConversationResponse.Type.ONE_TO_ONE),
        )
        val members = event.conversation.members.otherMembers.map { it.id.toModel() }.toSet()
        val (arrangement, eventHandler) = Arrangement()
            .withUpdateConversationModifiedDateReturning(Either.Right(Unit))
            .withPersistingConversations(Either.Right(false))
            .withFetchUsersIfUnknownIds(members)
            .withSelfUserTeamId(Either.Right(TestTeam.TEAM_ID))
            .withEnqueueOneOnOneResolutionSucceeding()
            .arrange()

        eventHandler.handle(arrangement.transactionContext, event)

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.pendingActionsRepository.enqueuePendingOneOnOneResolution(members.first())
        }
        assertEquals(1, arrangement.resolutionTriggers)
    }

    @Test
    fun givenNewOneOnOneConversationEventWithoutOtherMembers_whenHandlingIt_thenPersistsWithoutQueueing() = runTest {
        val response = MockConversation.CONVERSATION_RESPONSE
        val event = testNewConversationEvent(
            conversation = response.copy(
                type = ConversationResponse.Type.ONE_TO_ONE,
                members = response.members.copy(otherMembers = emptyList()),
            ),
        )
        val (arrangement, eventHandler) = Arrangement()
            .withUpdateConversationModifiedDateReturning(Either.Right(Unit))
            .withPersistingConversations(Either.Right(false))
            .withFetchUsersIfUnknownIds(emptySet())
            .withSelfUserTeamId(Either.Right(TestTeam.TEAM_ID))
            .arrange()

        eventHandler.handle(arrangement.transactionContext, event)

        verifySuspend(VerifyMode.exactly(1)) { arrangement.conversationRepository.updateConversationModifiedDate(any(), any()) }
        verifySuspend(VerifyMode.not) { arrangement.pendingActionsRepository.enqueuePendingOneOnOneResolution(any()) }
        assertEquals(0, arrangement.resolutionTriggers)
    }

    private class Arrangement : CryptoTransactionProviderArrangement by CryptoTransactionProviderArrangementMokkeryImpl() {
        val conversationRepository = mock<ConversationRepository>()
        val userRepository = mock<UserRepository>()
        val selfTeamIdProvider = mock<SelfTeamIdProvider>()
        val newGroupConversationSystemMessagesCreator = mock<NewGroupConversationSystemMessagesCreator>()
        private val qualifiedIdMapper = mock<QualifiedIdMapper>()
        val pendingActionsRepository = mock<PendingActionsRepository>()
        var resolutionTriggers = 0
        val persistConversation = mock<PersistConversationUseCase>()

        init {
            everySuspend {
                newGroupConversationSystemMessagesCreator.conversationAppsAccessIfEnabled(
                    any<String>(),
                    any<ConversationId>(),
                    any<Boolean>(),
                    any<UserId>(),
                    any<ConversationEntity.Type>()
                )
            } returns Unit.right()

            everySuspend {
                newGroupConversationSystemMessagesCreator.conversationCellAccessStatus(
                    any<ConversationId>(),
                    any<String?>(),
                    any<Boolean>(),
                    any<Instant>(),
                    any<String>()
                )
            } returns Unit.right()
        }

        private val newConversationEventHandler: NewConversationEventHandler = NewConversationEventHandlerImpl(
            conversationRepository,
            userRepository,
            selfTeamIdProvider,
            newGroupConversationSystemMessagesCreator,
            pendingActionsRepository,
            { resolutionTriggers++ },
            persistConversation
        )

        suspend fun withUpdateConversationModifiedDateReturning(result: Either<StorageFailure, Unit>) = apply {
            everySuspend {
                conversationRepository.updateConversationModifiedDate(any(), any())
            } returns result
        }

        suspend fun withPersistingConversations(result: Either<StorageFailure, Boolean>) = apply {
            everySuspend {
                persistConversation(any(), any(), any())
            } returns result
        }

        suspend fun withConversationStartedSystemMessage() = apply {
            everySuspend {
                newGroupConversationSystemMessagesCreator.conversationStarted(any(), any(), any())
            } returns Either.Right(Unit)
        }

        suspend fun withConversationResolvedMembersSystemMessage() = apply {
            everySuspend {
                newGroupConversationSystemMessagesCreator.conversationResolvedMembersAdded(any(), any(), any())
            } returns Either.Right(Unit)
        }

        suspend fun withFetchUsersIfUnknownIds(members: Set<QualifiedID>) = apply {
            everySuspend {
                userRepository.fetchUsersIfUnknownByIds(members)
            } returns Either.Right(Unit)
        }

        suspend fun withSelfUserTeamId(either: Either<CoreFailure, TeamId?>) = apply {
            everySuspend {
                selfTeamIdProvider.invoke()
            } returns either
        }

        suspend fun withReadReceiptsSystemMessage() = apply {
            everySuspend {
                newGroupConversationSystemMessagesCreator.conversationReadReceiptStatus(any<ConversationResponse>(), any<Instant>())
            } returns Either.Right(Unit)
        }

        fun withQualifiedId(qualifiedId: QualifiedID) = apply {
            every {
                qualifiedIdMapper.fromStringToQualifiedID(any())
            } returns qualifiedId
        }

        suspend fun withEnqueueOneOnOneResolutionSucceeding() = apply {
            everySuspend { pendingActionsRepository.enqueuePendingOneOnOneResolution(any()) } returns Unit
        }

        suspend fun withConversationAppsAccessIfEnabled() = apply {
            everySuspend {
                newGroupConversationSystemMessagesCreator.conversationAppsAccessIfEnabled(
                    any<String>(),
                    any<ConversationId>(),
                    any<Boolean>(),
                    any<UserId>(),
                    any<ConversationEntity.Type>()
                )
            } returns Unit.right()
        }

        suspend fun withConversationCellAccessStatus() = apply {
            everySuspend {
                newGroupConversationSystemMessagesCreator.conversationCellAccessStatus(
                    any<ConversationId>(),
                    any<String?>(),
                    any<Boolean>(),
                    any<Instant>(),
                    any<String>()
                )
            } returns Unit.right()
        }

        fun arrange() = this to newConversationEventHandler
    }

    companion object {
        private fun testNewConversationEvent(
            conversation: ConversationResponse = MockConversation.CONVERSATION_RESPONSE,
        ) = Event.Conversation.NewConversation(
            id = "eventId",
            conversationId = MockConversation.ID,
            dateTime = Instant.UNIX_FIRST_DATE,
            conversation = conversation,
            senderUserId = TestUser.SELF.id
        )
    }

}
