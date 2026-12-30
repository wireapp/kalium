/*
 * Wire
 * Copyright (C) 2026 Wire Swiss GmbH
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

import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.id.QualifiedID
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.time.Instant

class MessageLogStringTest {

    @Test
    fun givenRegularMessage_whenConvertingToLogString_thenSenderClientIdIsHinted() {
        val message = Message.Regular(
            id = "message-id",
            content = MessageContent.Text("content"),
            conversationId = QualifiedID("conversation", "example.com"),
            date = Instant.DISTANT_PAST,
            senderUserId = QualifiedID("sender", "example.com"),
            status = Message.Status.Sent,
            isSelfMessage = false,
            senderClientId = ClientId("5f2b9e7c4d1a"),
            editStatus = Message.EditStatus.NotEdited,
        )

        val log = message.toLogString()

        assertContains(log, "\"senderClientId\":\"5f2b9e7***\"")
        assertFalse("5f2b9e7c4d1a" in log, log)
    }
}
