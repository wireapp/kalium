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

package com.wire.kalium.logic.sync.receiver.handler

import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logic.data.message.IsMessageSentInSelfConversationUseCase
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.asset.AssetRepository
import com.wire.kalium.persistence.dao.message.MessageEntityContent
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.persistence.dao.message.MessageDAO
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.common.logger.kaliumLogger

internal interface DeleteForMeHandler {
    suspend fun handle(
        message: Message.Signaling,
        messageContent: MessageContent.DeleteForMe
    )
}

internal class DeleteForMeHandlerImpl internal constructor(
    private val messageDAO: MessageDAO,
    private val isMessageSentInSelfConversation: IsMessageSentInSelfConversationUseCase,
    private val assetRepository: AssetRepository,
) : DeleteForMeHandler {

    override suspend fun handle(
        message: Message.Signaling,
        messageContent: MessageContent.DeleteForMe
    ) {
        val inSelfConversation = isMessageSentInSelfConversation(message)
        if (inSelfConversation) {
            val current = messageDAO.getMessageById(messageContent.messageId, messageContent.conversationId.toDao())
            if (current?.content is MessageEntityContent.Forward) {
                assetRepository.deleteMessageFiles(messageContent.conversationId, messageContent.messageId).onFailure {
                    kaliumLogger.w("Forwarded asset cleanup failed: $it")
                }
            }
        }
        deleteMessageForMe(messageDAO, messageContent, inSelfConversation).onSuccess { deleted ->
            if (!deleted) {
                kaliumLogger.withFeatureId(KaliumLogger.Companion.ApplicationFlow.EVENT_RECEIVER)
                    .i(message = "Delete message sender is not verified: $messageContent")
            }
        }
    }

}
