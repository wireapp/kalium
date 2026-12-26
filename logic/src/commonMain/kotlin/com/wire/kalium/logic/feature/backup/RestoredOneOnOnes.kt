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
package com.wire.kalium.logic.feature.backup

import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.user.OtherUser
import com.wire.kalium.logic.data.user.UserId

/** Older backups lack a peer link. Wait for all pages before trusting a single non-self sender. */
internal class RestoredOneOnOnes(private val selfId: UserId) {
    private val savedChats = mutableMapOf<UserId, ConversationId>()
    private val candidates = mutableMapOf<ConversationId, UserId?>()

    fun recordUser(user: OtherUser) {
        user.activeOneOnOneConversationId?.let { savedChats[user.id] = it }
    }

    fun recordConversation(conversation: Conversation) {
        if (conversation.type == Conversation.Type.OneOnOne) candidates[conversation.id] = null
    }

    fun recordMessage(message: Message.Standalone) {
        recordPeer(message.conversationId, message.senderUserId)
    }

    private fun recordPeer(chat: ConversationId, peer: UserId) {
        if (peer == selfId || chat !in candidates) return
        val previous = candidates[chat]
        if (previous == null || previous == peer) {
            candidates[chat] = peer
        } else {
            // Conflicting senders or metadata make the identity ambiguous.
            candidates.remove(chat)
        }
    }

    fun resolvedPeers(): Map<ConversationId, UserId> {
        savedChats.forEach { (peer, chat) -> recordPeer(chat, peer) }
        return buildMap {
            candidates.forEach { (chat, peer) ->
                if (peer != null && (savedChats[peer] == null || savedChats[peer] == chat)) put(chat, peer)
            }
        }
    }
}
