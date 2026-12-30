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
package com.wire.kalium.logic.data.message

import com.wire.kalium.logic.data.id.IdMapper
import com.wire.kalium.logic.data.id.IdMapperImpl
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.message.mention.MessageMention
import com.wire.kalium.logic.data.message.mention.MessageMentionMapper
import com.wire.kalium.logic.data.message.mention.MessageMentionMapperImpl
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.persistence.dao.message.MessageEntity
import com.wire.kalium.protobuf.messages.Mention
import com.wire.kalium.protobuf.messages.QualifiedUserId
import pbandk.decodeFromByteArray
import pbandk.encodeToByteArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MessageMentionMapperTest {

    val selfUserId = UserId("user-id", "domain")
    private val otherUserId = UserId("other-user-id", "domain")
    val idMapper: IdMapper = IdMapperImpl()
    private val messageMentionMapper: MessageMentionMapper = MessageMentionMapperImpl(idMapper, selfUserId)

    @Test
    fun everyoneMentionSurvivesWireAndStorageRoundTripsWithoutAUserTarget() {
        val model = MessageMention(start = 3, length = 4, userId = null, isSelfMention = true)
        val encoded = messageMentionMapper.fromModelToProto(model)
        assertEquals(true, encoded.everyone)
        assertNull(encoded.qualifiedUserId)
        assertNull(encoded.mentionType)
        assertEquals(model, messageMentionMapper.fromProtoToModel(Mention.decodeFromByteArray(encoded.encodeToByteArray())))
        assertEquals(model, messageMentionMapper.fromDaoToModel(messageMentionMapper.fromModelToDao(model)))
    }

    @Test
    fun missingOrConflictingWireTargetsDoNotBecomeEveryoneMentions() {
        assertNull(messageMentionMapper.fromProtoToModel(Mention(start = 0, length = 4)))
        assertNull(messageMentionMapper.fromProtoToModel(Mention(start = 0, length = 4, everyone = false)))
        assertNull(
            messageMentionMapper.fromProtoToModel(
                Mention(start = 0, length = 4, everyone = true, qualifiedUserId = QualifiedUserId("user", "domain"))
            )
        )
        assertNull(
            messageMentionMapper.fromProtoToModel(
                Mention(start = 0, length = 4, everyone = true, mentionType = Mention.MentionType.UserId("user"))
            )
        )
        assertNull(messageMentionMapper.fromProtoToModel(Mention(start = -1, length = 4, everyone = true)))
        assertNull(messageMentionMapper.fromProtoToModel(Mention(start = 0, length = 0, everyone = true)))
    }

    @Test
    fun givenASelfMentionEntity_whenMappingFromDaoToModel_thenMessageMentionIsMappedAsASelfMention() {
        val mention = MessageEntity.Mention(start = 0, length = 1, userId = selfUserId.toDao())

        val result = messageMentionMapper.fromDaoToModel(mention)

        assertEquals(MessageMention(start = 0, length = 1, userId = selfUserId, isSelfMention = true), result)
    }

    @Test
    fun givenAnotherUsersMentionEntity_whenMappingFromDaoToModel_thenMessageMentionIsNotMappedAsASelfMention() {
        val mention = MessageEntity.Mention(start = 0, length = 1, userId = otherUserId.toDao())

        val result = messageMentionMapper.fromDaoToModel(mention)

        assertEquals(MessageMention(start = 0, length = 1, userId = otherUserId, isSelfMention = false), result)
    }

    @Test
    fun givenAModelMention_whenMappingFromModelToDao_thenMentionEntityHasTheSameTarget() {
        listOf(selfUserId, otherUserId).forEach { userId ->
            val mention = MessageMention(start = 0, length = 1, userId = userId, isSelfMention = userId == selfUserId)

            val result = messageMentionMapper.fromModelToDao(mention)

            assertEquals(MessageEntity.Mention(start = 0, length = 1, userId = userId.toDao()), result)
        }
    }

    @Test
    fun givenAProtoSelfMention_whenMappingFromProtoToModel_thenMessageMentionIsMappedAsASelfMention() {
        val mention = Mention(start = 0, length = 1, mentionType = Mention.MentionType.UserId(selfUserId.value))

        val result = messageMentionMapper.fromProtoToModel(mention)

        assertEquals(MessageMention(start = 0, length = 1, userId = selfUserId, isSelfMention = true), result)
    }

    @Test
    fun givenAProtoUserMention_whenMappingFromProtoToModel_thenMessageMentionIsNotMappedAsASelfMention() {
        val mention = Mention(start = 0, length = 1, qualifiedUserId = QualifiedUserId(otherUserId.value, otherUserId.domain))

        val result = messageMentionMapper.fromProtoToModel(mention)

        assertEquals(MessageMention(start = 0, length = 1, userId = otherUserId, isSelfMention = false), result)
    }

    @Test
    fun givenAModelMention_whenMappingFromModelToProto_thenProtoMentionHasTheSameTarget() {
        listOf(selfUserId, otherUserId).forEach { userId ->
            val mention = MessageMention(start = 0, length = 1, userId = userId, isSelfMention = true)

            val result = messageMentionMapper.fromModelToProto(mention)

            assertEquals(mention.start, result.start)
            assertEquals(mention.length, result.length)
            assertEquals(QualifiedUserId(userId.value, userId.domain), result.qualifiedUserId)
            assertEquals(userId.value, result.userId)
        }
    }
}
