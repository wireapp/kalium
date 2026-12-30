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
package com.wire.kalium.persistence.dao.message

import com.wire.kalium.persistence.adapter.QualifiedIDListAdapter
import com.wire.kalium.persistence.dao.ConnectionEntity
import com.wire.kalium.persistence.dao.ConversationIDEntity
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.UserAvailabilityStatusEntity
import com.wire.kalium.persistence.dao.UserTypeEntity
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MessageMapperTest {

    @Test
    fun givenEphemeralOneOnOneConversation_whenMappingToMessagePreviewEntity_thenMessagePreviewEntityContentIsEphemeral() {
        // given / when
        val messagePreviewEntity = Arrangement().toPreviewEntity(ConversationEntity.Type.GROUP, true)

        // then
        val content = messagePreviewEntity.content
        assertIs<MessagePreviewEntityContent.Ephemeral>(content)
        assertTrue(content.isGroupConversation)
    }

    @Test
    fun givenEphemeralGroupConversation_whenMappingToMessagePreviewEntity_thenMessagePreviewEntityContentIsEphemeral() {
        // given / when
        val messagePreviewEntity = Arrangement().toPreviewEntity(ConversationEntity.Type.ONE_ON_ONE, true)

        // then
        val content = messagePreviewEntity.content
        assertIs<MessagePreviewEntityContent.Ephemeral>(content)
        assertTrue(!content.isGroupConversation)
    }

    @Test
    fun givenMessageDetailsViewWithDeliveredStatusAndText_whenMappingToEntityMessage_thenMessageEntityHasExpectedData() {
        // given / when
        val messageEntity = Arrangement().toEntityFromView(
            text = "Test  text",
            status = MessageEntity.Status.DELIVERED
        )

        // then
        assertEquals(messageEntity.status, MessageEntity.Status.DELIVERED)
    }

    @Test
    fun givenMessageDetailsViewWithReadStatusAndText_whenMappingToEntityMessage_thenMessageEntityHasExpectedData() {
        // given / when
        val messageEntity = Arrangement().toEntityFromView(
            text = "Test  text",
            status = MessageEntity.Status.READ,
            readCount = 10,
            senderUserType = UserTypeEntity.EXTERNAL
        )

        // then
        assertEquals(messageEntity.status, MessageEntity.Status.READ)
        assertEquals(messageEntity.readCount, 10)
        assertEquals(UserTypeEntity.EXTERNAL, messageEntity.sender?.userType)
    }

    @Test
    fun givenMessageDetailsViewWithLegalHoldMemberMessage_whenMappingToEntityMessage_thenMessageEntityHasExpectedData() {
        // given
        val membersList = listOf(QualifiedIDEntity("someValue", "someDomain"))
        val type = MessageEntity.LegalHoldType.ENABLED_FOR_MEMBERS
        // when
        val messageEntity = Arrangement().toEntityFromView(
            contentType = MessageEntity.ContentType.LEGAL_HOLD,
            legalHoldMemberList = membersList,
            legalHoldType = type,
        )
        // then
        val content = messageEntity.content
        assertIs<MessageEntityContent.LegalHold>(content)
        assertContentEquals(content.memberUserIdList, membersList)
        assertEquals(content.type, type)
    }

    private class Arrangement {
        @Suppress("LongParameterList")
        fun toEntityFromView(
            contentType: MessageEntity.ContentType = MessageEntity.ContentType.TEXT,
            status: MessageEntity.Status = MessageEntity.Status.READ,
            readCount: Long = 0,
            senderUserType: UserTypeEntity = UserTypeEntity.STANDARD,
            text: String? = null,
            legalHoldMemberList: List<QualifiedIDEntity>? = null,
            legalHoldType: MessageEntity.LegalHoldType? = null,
        ): MessageEntity {
            return MessageMapper.toEntityMessageFromView(
                id = "",
                conversationId = QualifiedIDEntity("someValue", "someDomain"),
                contentType = contentType,
                date = Instant.DISTANT_FUTURE,
                senderUserId = QualifiedIDEntity("someValue", "someDomain"),
                senderClientId = "someId",
                status = status,
                lastEditTimestamp = null,
                visibility = MessageEntity.Visibility.VISIBLE,
                expectsReadConfirmation = false,
                expireAfterMillis = null,
                selfDeletionEndDate = null,
                readCount = readCount,
                senderName = null,
                senderHandle = null,
                senderEmail = null,
                senderPhone = null,
                senderAccentId = 0,
                senderTeamId = null,
                senderConnectionStatus = ConnectionEntity.State.ACCEPTED,
                senderPreviewAssetId = null,
                senderCompleteAssetId = null,
                senderAvailabilityStatus = UserAvailabilityStatusEntity.AVAILABLE,
                senderUserType = senderUserType,
                senderBotService = null,
                senderIsDeleted = false,
                senderExpiresAt = null,
                senderDefederated = false,
                senderSupportedProtocols = null,
                senderActiveOneOnOneConversationId = null,
                senderIsProteusVerified = 0,
                senderIsUnderLegalHold = 0,
                isSelfMessage = false,
                text = text,
                isQuotingSelfUser = null,
                assetSize = null,
                assetName = null,
                assetMimeType = null,
                assetOtrKey = null,
                assetSha256 = null,
                assetId = null,
                assetToken = null,
                assetDomain = null,
                assetEncryptionAlgorithm = null,
                assetWidth = null,
                assetHeight = null,
                assetDuration = null,
                assetNormalizedLoudness = null,
                assetPreviewMimeType = null,
                assetPreviewSize = null,
                assetPreviewWidth = null,
                assetPreviewHeight = null,
                assetPreviewId = null,
                assetPreviewDomain = null,
                assetPreviewToken = null,
                assetPreviewOtrKey = null,
                assetPreviewSha256 = null,
                assetPreviewEncryptionAlgorithm = null,
                callerId = null,
                memberChangeList = null,
                memberChangeType = null,
                unknownContentTypeName = null,
                unknownContentData = null,
                restrictedAssetMimeType = null,
                restrictedAssetSize = null,
                restrictedAssetName = null,
                failedToDecryptData = null,
                decryptionErrorCode = null,
                isDecryptionResolved = null,
                conversationName = null,
                reactionsJson = "[]",
                mentions = "[]",
                linkPreviews = "[]",
                quotedMessageId = null,
                quotedSenderId = null,
                isQuoteVerified = null,
                quotedSenderName = null,
                quotedSenderAccentId = null,
                quotedMessageDateTime = null,
                quotedMessageEditTimestamp = null,
                quotedMessageVisibility = null,
                quotedMessageContentType = null,
                quotedTextBody = null,
                quotedAssetMimeType = null,
                quotedAssetName = null,
                quotedLocationName = null,
                isConversationAppsEnabled = null,
                newConversationReceiptMode = null,
                conversationReceiptModeChanged = null,
                messageTimerChanged = null,
                recipientsFailedWithNoClientsList = null,
                recipientsFailedDeliveryList = null,
                buttonsJson = "[]",
                pollQuestion = null,
                pollAllowMultipleAnswers = null,
                pollOptionsJson = null,
                pollVotesJson = "[]",
                federationDomainList = null,
                federationType = null,
                conversationProtocolChanged = null,
                latitude = null,
                longitude = null,
                locationName = null,
                locationZoom = null,
                legalHoldMemberList = legalHoldMemberList?.let { QualifiedIDListAdapter.encode(it) },
                legalHoldType = legalHoldType?.name,
            )
        }

        fun toPreviewEntity(conversationType: ConversationEntity.Type, isEphemeral: Boolean): MessagePreviewEntity {
            return MessageMapper.toPreviewEntity(
                id = "someId",
                conversationId = ConversationIDEntity("someValue", "someDomain"),
                contentType = MessageEntity.ContentType.TEXT,
                visibility = MessageEntity.Visibility.VISIBLE,
                senderUserId = QualifiedIDEntity("someValue", "someDomain"),
                isEphemeral = isEphemeral,
                senderName = "someName",
                senderConnectionStatus = null,
                senderIsDeleted = null,
                selfUserId = null,
                isSelfMessage = false,
                memberChangeList = null,
                memberChangeType = null,
                updateConversationName = null,
                conversationName = null,
                isMentioningSelfUser = false,
                isQuotingSelfUser = null,
                text = null,
                assetMimeType = null,
                isUnread = false,
                shouldNotify = 0,
                mutedStatus = null,
                conversationType = conversationType
            )
        }
    }
}
