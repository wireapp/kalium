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
package com.wire.kalium.logic.data.backup

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.wrapStorageRequest
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationMapper
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.IdMapper
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.id.toModel
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageMapper
import com.wire.kalium.logic.data.message.reaction.MessageReactionWithUsers
import com.wire.kalium.logic.data.message.reaction.MessageReactions
import com.wire.kalium.logic.data.user.OtherUser
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserMapper
import com.wire.kalium.logic.di.MapperProvider
import com.wire.kalium.logic.di.MapperProvider.conversationMapper
import com.wire.kalium.logic.di.MapperProvider.messageMapper
import com.wire.kalium.logic.di.MapperProvider.userMapper
import com.wire.kalium.persistence.dao.UserDAO
import com.wire.kalium.persistence.dao.conversation.ConversationDAO
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import com.wire.kalium.persistence.dao.message.MessageDAO
import com.wire.kalium.persistence.dao.message.MessageEntity
import com.wire.kalium.persistence.dao.reaction.MessageReactionUserEntity
import com.wire.kalium.persistence.dao.reaction.MessageReactionsEntity
import com.wire.kalium.persistence.dao.reaction.ReactionDAO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlin.time.Clock

internal interface BackupRepository {
    suspend fun getUsers(): List<OtherUser>
    suspend fun getConversations(): List<Conversation>
    suspend fun getMessages(pageSize: Int = DEFAULT_PAGE_SIZE): Flow<PagedData<Message.Standalone>>
    suspend fun getReactions(pageSize: Int = DEFAULT_PAGE_SIZE): Flow<PagedData<MessageReactions>>
    suspend fun insertUsers(users: List<OtherUser>): Either<CoreFailure, Unit>
    suspend fun insertConversations(conversations: List<Conversation>): Either<CoreFailure, Unit>

    /** The other participant of each 1:1, saved in the backup so restore doesn't have to infer it. */
    suspend fun getOneOnOnePeers(): Map<ConversationId, UserId>

    /**
     * Saves each restored 1:1's participant as its member. It doesn't make the 1:1 their active one:
     * sync does that for live contacts.
     */
    suspend fun insertOneOnOnePeers(peers: Map<ConversationId, UserId>): Either<CoreFailure, Unit>

    /** Marks restored history read up to its newest message, except in [conversationsWithReadDate]. */
    suspend fun insertMessages(
        messages: List<Message.Standalone>,
        conversationsWithReadDate: Set<ConversationId> = emptySet(),
    ): Either<CoreFailure, Unit>

    suspend fun insertReactions(reactions: List<MessageReactions>): Either<CoreFailure, Unit>

    private companion object {
        const val DEFAULT_PAGE_SIZE = 1000
    }
}

@Suppress("LongParameterList")
internal class BackupDataSource(
    private val selfUserId: UserId,
    private val userDAO: UserDAO,
    private val messageDAO: MessageDAO,
    private val conversationDAO: ConversationDAO,
    private val reactionDAO: ReactionDAO,
    private val userMapper: UserMapper = userMapper(),
    private val conversationMapper: ConversationMapper = conversationMapper(selfUserId),
    private val messageMapper: MessageMapper = messageMapper(selfUserId),
    private val idMapper: IdMapper = MapperProvider.idMapper(),
) : BackupRepository {

    override suspend fun getUsers(): List<OtherUser> =
        userDAO.getAllUsersDetails()
            .map { list ->
                list.map { userMapper.fromUserDetailsEntityToOtherUser(it) }
            }.firstOrNull() ?: emptyList()

    // Meetings are left out, with their messages and reactions: they aren't listed as chats.
    override suspend fun getConversations(): List<Conversation> =
        conversationDAO.getAllConversations()
            .map { entities ->
                entities.filter { it.type != ConversationEntity.Type.MEETING }.map(conversationMapper::fromDaoModel)
            }
            .firstOrNull() ?: emptyList()

    override suspend fun getOneOnOnePeers(): Map<ConversationId, UserId> =
        conversationDAO.getOneOnOnePeers(selfUserId.toDao())
            .entries.associate { (conversationId, peerId) -> conversationId.toModel() to peerId.toModel() }

    override suspend fun getMessages(pageSize: Int): Flow<PagedData<Message.Standalone>> {
        val contentTypes = listOf(
            MessageEntity.ContentType.TEXT,
            MessageEntity.ContentType.ASSET,
            MessageEntity.ContentType.LOCATION,
        )

        val totalMessages = messageDAO.countMessagesForBackup(contentTypes).toInt()
        val totalPages = (totalMessages / pageSize).coerceAtLeast(1)

        return messageDAO.getPagedMessagesFlow(
            contentTypes = listOf(
                MessageEntity.ContentType.TEXT,
                MessageEntity.ContentType.ASSET,
                MessageEntity.ContentType.LOCATION,
            ),
            pageSize = pageSize,
        ).map { page ->
            PagedData(
                data = page.map {
                    messageMapper.fromEntityToMessage(it)
                },
                totalPages = totalPages
            )
        }.buffer()
    }

    override suspend fun getReactions(pageSize: Int): Flow<PagedData<MessageReactions>> {

        val totalReactions = reactionDAO.countMessageReactionsBackup().toInt()
        val totalPages = (totalReactions / pageSize).coerceAtLeast(1)

        return reactionDAO.getPagedReactionsFlow(
            pageSize = pageSize
        ).map { page ->
            PagedData(
                data = page.map { item ->
                    MessageReactions(
                        messageId = item.messageId,
                        conversationId = item.conversationId.toModel(),
                        reactions = item.reactions
                            .groupBy { it.emoji }
                            .map { (emoji, users) ->
                                MessageReactionWithUsers(
                                    emoji = emoji,
                                    users = users.map { it.userId.toModel() }
                                )
                            }
                    )
                },
                totalPages = totalPages,
            )
        }.buffer()
    }

    override suspend fun insertUsers(users: List<OtherUser>) = wrapStorageRequest {
        userDAO.insertOrIgnoreUsers(users.map { userMapper.fromOtherToUserEntity(it) })
    }

    override suspend fun insertConversations(conversations: List<Conversation>) = wrapStorageRequest {
        conversationDAO.insertOrUpdateLastModified(conversations.map { conversationMapper.fromMigrationModel(it) })
        // Existing rows keep their read date on insert. Advance it, as a read on another device would.
        conversationDAO.updateReadDatesAndGetHasUnreadEvents(conversations.associate { it.id.toDao() to it.lastReadDate })
        Unit
    }

    override suspend fun insertOneOnOnePeers(peers: Map<ConversationId, UserId>) = wrapStorageRequest {
        if (peers.isEmpty()) return@wrapStorageRequest
        // A peer missing from the users page (a deleted account, for example) still needs a row for the membership.
        userDAO.insertOrIgnoreIncompleteUsers(peers.values.distinct().map { it.toDao() })
        conversationDAO.insertOneOnOnePeers(
            peers.entries.associate { (conversationId, peerId) -> conversationId.toDao() to peerId.toDao() },
            selfUserId.toDao(),
        )
    }

    override suspend fun insertMessages(
        messages: List<Message.Standalone>,
        conversationsWithReadDate: Set<ConversationId>,
    ) = wrapStorageRequest {
        // Backups may reference senders missing from the users page (for example deleted users).
        // Keep existing profiles intact and create incomplete users before enforcing message FKs.
        userDAO.insertOrIgnoreIncompleteUsers(messages.map { idMapper.fromDomainToDao(it.senderUserId) }.distinct())
        val newestDates = messages.groupBy { it.conversationId }
            .mapValues { (_, conversationMessages) -> conversationMessages.maxOf { it.date } }
        // Web backups can also contain messages whose conversation metadata is missing.
        // Reuse incomplete records so history survives without inventing membership or overwriting metadata.
        conversationDAO.insertIncompleteConversationsOrBumpLastModified(newestDates.mapKeys { it.key.toDao() })
        messageDAO.insertOrIgnoreMessages(
            messages = messages.map { messageMapper.fromMessageToEntity(it) },
            withUnreadEvents = false,
            checkAssetUpdate = false,
        )
        // Without a saved read time, restored history counts as read. Synced conversations start with an
        // epoch read date, which would otherwise make the oldest restored message the first unread one.
        conversationDAO.updateReadDatesAndGetHasUnreadEvents(
            newestDates.filterKeys { it !in conversationsWithReadDate }.mapKeys { it.key.toDao() }
        )
        Unit
    }

    override suspend fun insertReactions(reactions: List<MessageReactions>) = wrapStorageRequest {
        reactionDAO.insertOrIgnoreReactions(
            reactions = reactions.map { (messageId, conversationId, reactionUsers) ->
                MessageReactionsEntity(
                    messageId = messageId,
                    conversationId = conversationId.toDao(),
                    reactions = reactionUsers.flatMap { (emoji, users) ->
                        users.map { userId ->
                            MessageReactionUserEntity(
                                emoji = emoji,
                                userId = idMapper.fromDomainToDao(userId),
                            )
                        }
                    }
                )
            },
            instant = Clock.System.now(),
        )
    }
}

internal data class PagedData<T>(
    val data: List<T>,
    val totalPages: Int,
)
