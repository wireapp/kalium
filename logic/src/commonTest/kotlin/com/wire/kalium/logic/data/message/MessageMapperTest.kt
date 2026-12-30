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

import com.wire.kalium.logic.data.notification.LocalNotificationMessage
import com.wire.kalium.logic.data.notification.LocalNotificationCommentType
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import com.wire.kalium.persistence.dao.message.NotificationMessageEntity
import kotlin.test.assertNull
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.message.mention.toModel
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.message.MessageEntity
import com.wire.kalium.persistence.dao.message.MessageEntityContent
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

internal class MessageMapperTest {

    val arrangement = Arrangement()

    @Test
    fun notificationClassificationPreservesContentAndSelfDeletePrivacy() {
        val row = NotificationMessageEntity(
            id = "message", contentType = MessageEntity.ContentType.TEXT, isSelfDelete = false,
            senderUserId = TestUser.ENTITY_ID, senderImage = null, date = Instant.DISTANT_PAST,
            senderName = "Sender", text = "secret", assetMimeType = "image/png", isQuotingSelf = true,
            conversationId = QualifiedIDEntity("conversation", "example.com"), conversationName = "Team",
            mutedStatus = ConversationEntity.MutedStatus.ALL_ALLOWED, conversationType = ConversationEntity.Type.GROUP,
            degradedConversationNotified = true, legalHoldStatus = ConversationEntity.LegalHoldStatus.DISABLED,
            legalHoldStatusChangeNotified = true,
        )
        val mapper = arrangement.messageMapper
        val text = assertIs<LocalNotificationMessage.Text>(mapper.fromMessageToLocalNotificationMessage(row))
        assertEquals("secret", text.text)
        assertEquals("Sender", text.author.name)
        assertEquals(true, text.isQuotingSelfUser)
        val caption = assertIs<LocalNotificationMessage.Text>(
            mapper.fromMessageToLocalNotificationMessage(row.copy(contentType = MessageEntity.ContentType.MULTIPART))
        )
        assertEquals("secret", caption.text)
        for (type in listOf(MessageEntity.ContentType.TEXT, MessageEntity.ContentType.ASSET, MessageEntity.ContentType.MULTIPART)) {
            val hidden = assertIs<LocalNotificationMessage.SelfDeleteMessage>(
                mapper.fromMessageToLocalNotificationMessage(row.copy(contentType = type, isSelfDelete = true))
            )
            assertNull(hidden.author)
        }
        val knock = assertIs<LocalNotificationMessage.SelfDeleteKnock>(
            mapper.fromMessageToLocalNotificationMessage(row.copy(contentType = MessageEntity.ContentType.KNOCK, isSelfDelete = true))
        )
        assertNull(knock.author)
        for ((mime, expected) in listOf(
            "image/png" to LocalNotificationCommentType.PICTURE,
            "video/mp4" to LocalNotificationCommentType.FILE,
            "audio/ogg" to LocalNotificationCommentType.FILE,
            "application/pdf" to LocalNotificationCommentType.FILE,
        )) {
            val comment = assertIs<LocalNotificationMessage.Comment>(mapper.fromMessageToLocalNotificationMessage(
                row.copy(contentType = MessageEntity.ContentType.ASSET, assetMimeType = mime)
            ))
            assertEquals(expected, comment.type)
            assertEquals("Sender", comment.author.name)
        }
    }

    @Test
    fun givenRegularMessageEntityWithDeliveredStatus_whenMapping_thenTheMessageHasExpectedData() {
        // given / when
        val result = arrangement.withRegularMessageEntity(
            status = MessageEntity.Status.DELIVERED
        )

        // then
        assertEquals(result.status, Message.Status.Delivered)
    }

    @Test
    fun givenRegularMessageEntityWithReadStatus_whenMapping_thenTheMessageHasExpectedData() {
        // given / when
        val result = arrangement.withRegularMessageEntity(
            status = MessageEntity.Status.READ,
            readCount = 10
        )

        // then
        assertEquals(result.status, Message.Status.Read(10))
    }

    @Test
    fun givenRegularMessageWithReadStatus_whenMapping_thenTheMessageHasExpectedData() {
        // given / when
        val result = arrangement.withRegularMessage(
            status = Message.Status.Read(10)
        )

        // then
        assertEquals(result.status, MessageEntity.Status.READ)
        assertEquals(result.readCount, 10)
    }

    @Test
    fun givenRegularMessageWithDeliveredStatus_whenMapping_thenTheMessageHasExpectedData() {
        // given / when
        val result = arrangement.withRegularMessage(
            status = Message.Status.Delivered
        )

        // then
        assertEquals(result.status, MessageEntity.Status.DELIVERED)
    }

    @Test
    fun givenMessageVisibility_whenMappingToMessageEntityVisibility_thenMessageEntityVisibilityShouldMatch() {
        // Given & When & Then
        assertEquals(
            MessageEntity.Visibility.VISIBLE,
            Message.Visibility.VISIBLE.toEntityVisibility(),
            "Visibility should match VISIBLE"
        )
        assertEquals(
            MessageEntity.Visibility.HIDDEN,
            Message.Visibility.HIDDEN.toEntityVisibility(),
            "Visibility should match HIDDEN"
        )
        assertEquals(
            MessageEntity.Visibility.DELETED,
            Message.Visibility.DELETED.toEntityVisibility(),
            "Visibility should match DELETED"
        )
    }

    @Test
    fun givenTextEntityContent_whenMappingToMessageContent_thenMessageContentShouldMatchText() {
        // Given
        val messageBody = "Heyo @John"
        val mentionList = listOf(MessageEntity.Mention(5, 5, TestUser.SELF.id.toDao()))
        val textEntityContent = MessageEntityContent.Text(
            messageBody = messageBody,
            mentions = mentionList
        )

        // When
        val messageContent = textEntityContent.toMessageContent(false, TestUser.SELF.id)

        // Then
        assertIs<MessageContent.Text>(messageContent, "Content should be of type Text")
        assertEquals(messageBody, messageContent.value, "Message body should match")
        assertEquals(mentionList.map { it.toModel(TestUser.SELF.id) }, messageContent.mentions, "Mentions should match")
    }

    @Test
    fun givenMultipartEntityContentWithLinkPreview_whenMappingToMessageContent_thenLinkPreviewIsKept() {
        // Given
        val url = "https://wire.com"
        val multipartEntityContent = MessageEntityContent.Multipart(
            messageBody = "see $url",
            linkPreview = listOf(MessageEntity.LinkPreview(url, 4, url, "Wire", "Summary"))
        )

        // When
        val messageContent = multipartEntityContent.toMessageContent(false, TestUser.SELF.id)

        // Then
        assertIs<MessageContent.Multipart>(messageContent, "Content should be of type Multipart")
        val linkPreview = messageContent.linkPreviews.single()
        assertEquals(url, linkPreview.url, "Link preview URL should match")
        assertEquals(4, linkPreview.urlOffset, "Link preview offset should match")
        assertEquals("Wire", linkPreview.title, "Link preview title should match")
        assertEquals("Summary", linkPreview.summary, "Link preview summary should match")
    }

    @Test
    fun givenMemberChangeFederationRemoved_whenMappingToMessageEntityContent_thenMessageEntityContentShouldMatchFederationRemoved() {
        // Given
        val memberUserIdList = listOf(
            UserId("value1", "domain1"),
            UserId("value2", "domain2")
        )
        val messageContent = MessageContent.MemberChange.FederationRemoved(memberUserIdList)

        // When
        val messageEntityContent = messageContent.toMessageEntityContent()

        // Then
        assertIs<MessageEntityContent.MemberChange>(messageEntityContent, "Content should be of type MemberChange")
        assertEquals(
            MessageEntity.MemberChangeType.FEDERATION_REMOVED,
            messageEntityContent.memberChangeType,
            "Type should match FEDERATION_REMOVED"
        )
        assertEquals(
            memberUserIdList.map { it.toDao() },
            messageEntityContent.memberUserIdList,
            "Member user ID list should match"
        )
    }

    @Test
    fun givenLegalHoldContent_whenMappingToAndFromEntityContent_thenTypeAndMembersMatch() {
        val members = listOf(UserId("value1", "domain1"), UserId("value2", "domain2"))
        val memberEntities = listOf(QualifiedIDEntity("value1", "domain1"), QualifiedIDEntity("value2", "domain2"))

        listOf(
            MessageContent.LegalHold.ForMembers.Enabled(members) to
                MessageEntityContent.LegalHold(memberEntities, MessageEntity.LegalHoldType.ENABLED_FOR_MEMBERS),
            MessageContent.LegalHold.ForMembers.Disabled(members) to
                MessageEntityContent.LegalHold(memberEntities, MessageEntity.LegalHoldType.DISABLED_FOR_MEMBERS),
            MessageContent.LegalHold.ForConversation.Enabled to
                MessageEntityContent.LegalHold(emptyList(), MessageEntity.LegalHoldType.ENABLED_FOR_CONVERSATION),
            MessageContent.LegalHold.ForConversation.Disabled to
                MessageEntityContent.LegalHold(emptyList(), MessageEntity.LegalHoldType.DISABLED_FOR_CONVERSATION),
        ).forEach { (messageContent, entityContent) ->
            assertEquals(entityContent, messageContent.toMessageEntityContent(), "to entity: ${entityContent.type}")
            assertEquals(messageContent, entityContent.toMessageContent(), "from entity: ${entityContent.type}")
        }
    }

    class Arrangement {

        val messageMapper = MessageMapperImpl(UserId(value = "someValue", "someDomain"))

        fun withRegularMessageEntity(status: MessageEntity.Status, readCount: Long = 0): Message.Standalone =
            messageMapper.fromEntityToMessage(
                MessageEntity.Regular(
                    id = "someId",
                    conversationId = QualifiedIDEntity("someId", "someDomain"),
                    date = Instant.DISTANT_PAST,
                    senderUserId = QualifiedIDEntity("someId", "someDomain"),
                    status = status,
                    content = MessageEntityContent.Text("someText"),
                    readCount = readCount,
                    senderName = null,
                    senderClientId = "someId",
                    editStatus = MessageEntity.EditStatus.NotEdited
                )
            )

        fun withRegularMessage(status: Message.Status): MessageEntity =
            messageMapper.fromMessageToEntity(
                Message.Regular(
                    id = "someId",
                    content = MessageContent.Text("someText"),
                    conversationId = ConversationId("someValue", "someDomain"),
                    date = Instant.DISTANT_PAST,
                    senderUserId = UserId(value = "someValue", "someDomain"),
                    status = status,
                    isSelfMessage = false,
                    senderClientId = ClientId("someValue"),
                    editStatus = Message.EditStatus.NotEdited
                )
            )
    }
}
