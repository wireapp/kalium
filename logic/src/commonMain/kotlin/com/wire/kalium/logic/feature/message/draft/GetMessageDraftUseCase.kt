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

package com.wire.kalium.logic.feature.message.draft

import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.data.message.draft.MessageDraft
import com.wire.kalium.logic.data.message.draft.MessageDraftRepository
import com.wire.kalium.util.KaliumDispatcher
import com.wire.kalium.util.KaliumDispatcherImpl
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.withContext

/**
 * Get message draft use case
 * @param conversationId the id of the conversation to get message draft
 * @return [MessageDraft] or null if draft doesn't exist
 */
public interface GetMessageDraftUseCase {
    public suspend operator fun invoke(conversationId: ConversationId): MessageDraft?

    /** Captures the current plain draft for consumption after durable message acceptance. */
    public suspend fun plainTextRevision(conversationId: ConversationId, text: String): Long?
}

@Inject
internal class GetMessageDraftUseCaseImpl internal constructor(
    private val messageRepository: MessageRepository,
    private val messageDraftRepository: MessageDraftRepository,
    private val dispatcher: KaliumDispatcher = KaliumDispatcherImpl
) : GetMessageDraftUseCase {
    override suspend operator fun invoke(conversationId: ConversationId): MessageDraft? = withContext(dispatcher.io) {
        messageDraftRepository.getMessageDraft(conversationId)?.let { draft ->
            draft.copy(
                isMultipartEdit = draft.isMultipartEdit()
            )
        }
    }

    override suspend fun plainTextRevision(conversationId: ConversationId, text: String): Long? = withContext(dispatcher.io) {
        messageDraftRepository.plainTextRevision(conversationId, text)
    }

    private suspend fun MessageDraft.isMultipartEdit() =
        editMessageId?.let {
            val message = messageRepository.getMessageById(conversationId, it).getOrNull()
            (message as? Message.Regular)?.content is MessageContent.Multipart
        } ?: false
}
