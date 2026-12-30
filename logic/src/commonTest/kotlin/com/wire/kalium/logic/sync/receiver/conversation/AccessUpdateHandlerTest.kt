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

import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.conversation.Conversation.AccessRole
import com.wire.kalium.logic.data.id.PersistenceQualifiedId
import com.wire.kalium.logic.data.message.SystemMessageInserter
import com.wire.kalium.logic.framework.TestEvent
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.persistence.dao.conversation.ConversationDAO
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.matcher.matches
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class AccessUpdateHandlerTest {

    @Test
    fun givenConversationAccessUpdateEvent_whenHandlingIt_thenShouldCallUpdateDatabase() = runTest {
        // given
        val event = TestEvent.accessUpdate()

        val (arrangement, eventHandler) = Arrangement().arrange()

        // when
        eventHandler.handle(event)

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationDAO.updateAccess(
                matches {
                    it == PersistenceQualifiedId(
                        value = MockConversation.ID.value,
                        domain = MockConversation.ID.domain
                    )
                },
                matches {
                    it.contains(ConversationEntity.Access.PRIVATE)
                },
                matches {
                    it.contains(ConversationEntity.AccessRole.TEAM_MEMBER) &&
                    it.contains(ConversationEntity.AccessRole.SERVICE)
                }
            )
        }
    }

    @Test
    fun givenAppsAccessEnabled_whenHandlingAccessUpdate_thenSystemMessageIsInserted() = runTest {
        // Given
        val event = TestEvent.accessUpdate().copy(
            qualifiedFrom = TestUser.OTHER_USER_ID,
            accessRole = setOf(AccessRole.TEAM_MEMBER, AccessRole.SERVICE)
        )

        val (arrangement, eventHandler) = Arrangement()
            .withExistingConversationAccessRole(
                listOf(ConversationEntity.AccessRole.TEAM_MEMBER)
            )
            .arrange()

        // When
        eventHandler.handle(event)

        // Then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.systemMessageInserter.insertConversationAppsAccessChanged(
                eventId = event.id,
                conversationId = event.conversationId,
                senderUserId = event.qualifiedFrom,
                isAppsAccessEnabled = true
            )
        }
    }

    @Test
    fun givenAppsAccessDisabled_whenHandlingAccessUpdate_thenSystemMessageIsInserted() = runTest {
        // Given
        val event = TestEvent.accessUpdate().copy(
            accessRole = setOf(AccessRole.TEAM_MEMBER)
        )

        val (arrangement, eventHandler) = Arrangement()
            .withExistingConversationAccessRole(
                listOf(ConversationEntity.AccessRole.TEAM_MEMBER, ConversationEntity.AccessRole.SERVICE)
            )
            .arrange()

        // When
        eventHandler.handle(event)

        // Then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.systemMessageInserter.insertConversationAppsAccessChanged(
                eventId = event.id,
                conversationId = event.conversationId,
                senderUserId = event.qualifiedFrom,
                isAppsAccessEnabled = false
            )
        }
    }

    @Test
    fun givenNoChangeInAppsAccess_whenHandlingAccessUpdate_thenNoSystemMessageIsInserted() = runTest {
        // Given
        val event = TestEvent.accessUpdate().copy(
            accessRole = setOf(AccessRole.TEAM_MEMBER, AccessRole.SERVICE)
        )

        val (arrangement, eventHandler) = Arrangement()
            .withExistingConversationAccessRole(
                listOf(ConversationEntity.AccessRole.TEAM_MEMBER, ConversationEntity.AccessRole.SERVICE)
            )
            .arrange()

        // When
        eventHandler.handle(event)

        // Then
        verifySuspend(VerifyMode.not) {
            arrangement.systemMessageInserter.insertConversationAppsAccessChanged(
                eventId = any(),
                conversationId = any(),
                senderUserId = any(),
                isAppsAccessEnabled = any()
            )
        }
    }

    private class Arrangement {

        val conversationDAO = mock<ConversationDAO>(mode = MockMode.autoUnit)
        val systemMessageInserter = mock<SystemMessageInserter>(mode = MockMode.autoUnit)

        init {
            everySuspend { conversationDAO.getConversationById(any()) } returns null
        }

        private val accessUpdateEventHandler: AccessUpdateEventHandler = AccessUpdateEventHandler(
            selfUserId = TestUser.USER_ID,
            conversationDAO = conversationDAO,
            systemMessageInserter = systemMessageInserter
        )

        suspend fun withExistingConversationAccessRole(accessRoles: List<ConversationEntity.AccessRole>?) = apply {
            val conversationEntity = if (accessRoles != null) {
                MockConversation.entity().copy(accessRole = accessRoles)
            } else {
                null
            }
            everySuspend {
                conversationDAO.getConversationById(any())
            } returns conversationEntity
        }

        fun arrange() = this to accessUpdateEventHandler
    }
}
