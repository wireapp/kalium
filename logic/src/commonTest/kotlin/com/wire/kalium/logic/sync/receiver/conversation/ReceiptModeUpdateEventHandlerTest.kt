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

import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.di.MapperProvider
import com.wire.kalium.logic.framework.TestEvent
import com.wire.kalium.common.functional.Either
import com.wire.kalium.persistence.dao.conversation.ConversationDAO
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import com.wire.kalium.persistence.dao.message.MessageDAO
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

class ReceiptModeUpdateEventHandlerTest {

    @Test
    fun givenReceiptModeIsEnabled_whenHandlingIt_thenShouldUpdateTheConversationAndPersistSystemMessage() =
        testReceiptModeUpdate(Conversation.ReceiptMode.ENABLED, ConversationEntity.ReceiptMode.ENABLED, isEnabled = true)

    @Test
    fun givenReceiptModeIsDisabled_whenHandlingIt_thenShouldUpdateTheConversationAndPersistSystemMessage() =
        testReceiptModeUpdate(Conversation.ReceiptMode.DISABLED, ConversationEntity.ReceiptMode.DISABLED, isEnabled = false)

    private fun testReceiptModeUpdate(
        receiptMode: Conversation.ReceiptMode,
        storedReceiptMode: ConversationEntity.ReceiptMode,
        isEnabled: Boolean
    ) = runTest {
        // given
        val event = TestEvent.receiptModeUpdate().copy(receiptMode = receiptMode)
        val (arrangement, eventHandler) = Arrangement()
            .withPersistingSystemMessage()
            .arrange()

        // when
        eventHandler.handle(event)

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationDAO.updateConversationReceiptMode(event.conversationId.toDao(), storedReceiptMode)
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.persistMessage.invoke(
                matches {
                    val content = it.content as MessageContent.ConversationReceiptModeChanged
                    content.receiptMode == isEnabled && it.date == event.dateTime
                }
            )
        }
    }

    private class Arrangement {
        val conversationDAO = mock<ConversationDAO>(mode = MockMode.autoUnit)
        val messageDAO = mock<MessageDAO>(mode = MockMode.autofill)
        val persistMessage = mock<PersistMessageUseCase>()

        private val receiptModeUpdateEventHandler: ReceiptModeUpdateEventHandler = ReceiptModeUpdateEventHandlerImpl(
            conversationDAO = conversationDAO,
            receiptModeMapper = MapperProvider.receiptModeMapper(),
            messageDAO = messageDAO,
            persistMessage = persistMessage
        )

        suspend fun withPersistingSystemMessage() = apply {
            everySuspend {
                persistMessage.invoke(any())
            } returns Either.Right(Unit)
        }

        fun arrange() = this to receiptModeUpdateEventHandler
    }
}
