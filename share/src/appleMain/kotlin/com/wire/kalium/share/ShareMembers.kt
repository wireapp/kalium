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

package com.wire.kalium.share

import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.message.mention.MessageMention
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.persistence.dao.conversation.ConversationViewEntity
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The members of a conversation the user can mention, without the user. The extension reads it from the account, and
 * the app writes it for the extension while the app owns the account (ADR 13).
 */
@Serializable
internal data class ShareMembers(
    @SerialName("conversationValue") val conversationValue: String,
    @SerialName("conversationDomain") val conversationDomain: String,
    @SerialName("members") val members: List<Member>,
) {
    @Serializable
    data class Member(
        @SerialName("value") val value: String,
        @SerialName("domain") val domain: String,
        @SerialName("name") val name: String?,
        @SerialName("handle") val handle: String?,
    )

    fun isFor(conversationId: ConversationId) = conversationValue == conversationId.value && conversationDomain == conversationId.domain
}

internal suspend fun UserDatabaseBuilder.shareMembers(selfUserId: UserId, conversationId: ConversationId): ShareMembers {
    val self = selfUserId.toDao()
    val members = memberDAO.selectMembersNameAndHandle(conversationId.toDao())
        .filterKeys { it != self }
        .map { (id, user) -> ShareMembers.Member(id.value, id.domain, user.name, user.handle) }
    return ShareMembers(conversationId.value, conversationId.domain, members)
}

/** Catching up can remove a mentioned member. */
internal suspend fun UserDatabaseBuilder.checkedMentions(item: ShareItem, conversation: ConversationViewEntity): ShareItem = when (item) {
    is ShareItem.Text -> item.copy(mentions = shareMentions(conversation, item.text, item.mentions))
    is ShareItem.Cells -> item.copy(mentions = shareMentions(conversation, item.text, item.mentions))
    is ShareItem.File -> item
}

/**
 * The [mentions] of [text] that still label a member of [conversation], or everyone in a group. The others are sent as
 * plain text, so a share never names someone outside the conversation.
 */
internal suspend fun UserDatabaseBuilder.shareMentions(
    conversation: ConversationViewEntity,
    text: String,
    mentions: List<MessageMention>,
): List<MessageMention> {
    if (mentions.isEmpty()) return mentions
    val members = memberDAO.getConversationMembers(conversation.id).toSet()
    return mentions.filter { mention ->
        val end = mention.start + mention.length
        mention.start >= 0 && mention.length > 0 && end <= text.length && text[mention.start] == '@' &&
            mention.userId?.let { it.toDao() in members } ?: conversation.type.isGroup
    }
}
