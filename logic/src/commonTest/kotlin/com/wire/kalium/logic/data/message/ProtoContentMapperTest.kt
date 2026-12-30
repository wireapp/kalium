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

import com.wire.kalium.cryptography.utils.generateRandomAES256Key
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.message.linkpreview.LinkPreviewAsset
import com.wire.kalium.logic.data.message.linkpreview.MessageLinkPreview
import com.wire.kalium.logic.data.message.composite.Button
import com.wire.kalium.logic.data.message.receipt.ReceiptType
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.protobuf.encodeToByteArray
import com.wire.kalium.protobuf.messages.Asset
import com.wire.kalium.protobuf.messages.Composite
import com.wire.kalium.protobuf.messages.Confirmation
import com.wire.kalium.protobuf.decodeFromByteArray
import com.wire.kalium.protobuf.messages.GenericMessage
import com.wire.kalium.protobuf.messages.GenericMessage.UnknownStrategy
import com.wire.kalium.protobuf.messages.MessageEdit
import com.wire.kalium.protobuf.messages.Text
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

class ProtoContentMapperTest {

    private lateinit var protoContentMapper: ProtoContentMapper
    val selfUserId = UserId("user-id", "domain")

    @BeforeTest
    fun setup() {
        protoContentMapper = ProtoContentMapperImpl(selfUserId = selfUserId)
    }

    @Test
    fun givenTextContent_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val messageContent = MessageContent.Text("Hello")
        assertRoundTrips(messageContent, Conversation.LegalHoldStatus.DISABLED)
    }

    @Test
    fun givenDelayedEphemeralText_whenMappingToProtobufAndBack_thenPreservesWritingTime() {
        val message = ProtoContent.Readable(
            TEST_MESSAGE_UUID,
            MessageContent.Text("Hello"),
            false,
            Conversation.LegalHoldStatus.UNKNOWN,
            expiresAfterMillis = 60_000,
            clientCreatedAtMillis = 1_700_000_000_000
        )
        val payload = protoContentMapper.encodeToProtobuf(message)
        assertEquals(message.clientCreatedAtMillis, GenericMessage.decodeFromByteArray(payload.data).clientCreatedAtMillis)
        assertEquals(message, protoContentMapper.decodeFromProtobuf(payload))
    }

    @Test
    fun givenTextContentWithQuoteReference_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val messageContent = MessageContent.Text(
            value = "Hello",
            quotedMessageReference = MessageContent.QuoteReference(
                quotedMessageId = "quotedMessageId", quotedMessageSha256 = null, true
            )
        )
        assertRoundTrips(messageContent, Conversation.LegalHoldStatus.DISABLED)
    }

    @Test
    fun givenTextContentWithLinkPreviewImage_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val messageContent = MessageContent.Text(
            value = "Hello https://example.com",
            linkPreviews = listOf(
                MessageLinkPreview(
                    url = "https://example.com",
                    urlOffset = 6,
                    permanentUrl = "https://example.com/permalink",
                    title = "Title",
                    summary = "Summary",
                    image = LinkPreviewAsset(
                        mimeType = "image/png",
                        assetDataPath = null,
                        assetDataSize = 128,
                        assetHeight = 630,
                        assetWidth = 1200,
                        assetKey = "asset-key",
                        assetToken = "asset-token",
                        assetDomain = "wire.com",
                        otrKey = byteArrayOf(1, 2, 3),
                        sha256Key = byteArrayOf(4, 5, 6),
                        encryptionAlgorithm = MessageEncryptionAlgorithm.AES_GCM
                    )
                )
            )
        )
        val protoContent = ProtoContent.Readable(
            TEST_MESSAGE_UUID,
            messageContent,
            false,
            Conversation.LegalHoldStatus.DISABLED
        )

        val encoded = protoContentMapper.encodeToProtobuf(protoContent)
        val decoded = protoContentMapper.decodeFromProtobuf(encoded)

        assertIs<ProtoContent.Readable>(decoded)
        val content = assertIs<MessageContent.Text>(decoded.messageContent)
        val linkPreview = content.linkPreviews.single()
        val preview = assertNotNull(linkPreview.image)

        assertEquals(TEST_MESSAGE_UUID, decoded.messageUid)
        assertEquals(messageContent.value, content.value)
        assertEquals("https://example.com", linkPreview.url)
        assertEquals(6, linkPreview.urlOffset)
        assertEquals("https://example.com/permalink", linkPreview.permanentUrl)
        assertEquals("Title", linkPreview.title)
        assertEquals("Summary", linkPreview.summary)
        assertEquals("image/png", preview.mimeType)
        assertEquals(128L, preview.assetDataSize)
        assertEquals(630, preview.assetHeight)
        assertEquals(1200, preview.assetWidth)
        assertEquals("asset-key", preview.assetKey)
        assertEquals("asset-token", preview.assetToken)
        assertEquals("wire.com", preview.assetDomain)
        assertEquals(MessageEncryptionAlgorithm.AES_GCM, preview.encryptionAlgorithm)
        assertContentEquals(byteArrayOf(1, 2, 3), preview.otrKey)
        assertContentEquals(byteArrayOf(4, 5, 6), preview.sha256Key)
    }

    @Test
    fun givenProtoAssetContentWithStatusNotUploaded_whenMappingBackFromProtoData_thenTheDecodingGoesCorrectly() {
        val assetName = "Mocked-Asset.bin"
        val mockedAsset = assetName.encodeToByteArray()
        val protobuf = GenericMessage(
            messageId = TEST_MESSAGE_UUID,
            content = GenericMessage.Content.Asset(
                Asset(
                    original = Asset.Original(
                        mimeType = "file/binary",
                        size = mockedAsset.size.toLong(),
                        name = assetName,
                    ),
                    status = Asset.Status.NotUploaded(Asset.NotUploaded.CANCELLED),
                )
            )
        )
        val encoded = PlainMessageBlob(protobuf.encodeToByteArray())
        protoContentMapper.decodeFromProtobuf(encoded)
    }

    @Test
    fun givenProtoAssetContent_whenMappingBack_thenTheContentsShouldMatchTheOriginal() {
        assertRoundTrips(ASSET_CONTENT, Conversation.LegalHoldStatus.DISABLED)
    }

    @Test
    fun givenCallingContent_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val callingContent = MessageContent.Calling("Calling")
        assertRoundTrips(callingContent, Conversation.LegalHoldStatus.UNKNOWN)
    }

    @Test
    fun givenDeleteMessageContent_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val messageContent = MessageContent.DeleteMessage(TEST_MESSAGE_UUID)
        assertRoundTrips(messageContent, Conversation.LegalHoldStatus.UNKNOWN)
    }

    @Test
    fun givenHideMessageContent_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val messageContent = MessageContent.DeleteForMe(
            TEST_MESSAGE_UUID, TEST_CONVERSATION_ID
        )
        assertRoundTrips(messageContent, Conversation.LegalHoldStatus.UNKNOWN)
    }

    @Test
    fun givenEditedTextGenericMessage_whenMappingFromProtoData_thenTheReturnValueShouldHaveTheCorrectEditedMessageIdAndContent() {
        val replacedMessageId = "replacedMessageId"
        val textContent = MessageEdit.Content.Text(Text("textContent"))
        val genericMessage = GenericMessage(
            messageId = TEST_MESSAGE_UUID,
            content = GenericMessage.Content.Edited(
                MessageEdit(replacedMessageId, textContent)
            )
        )
        val protobufBlob = PlainMessageBlob(genericMessage.encodeToByteArray())

        val result = protoContentMapper.decodeFromProtobuf(protobufBlob)

        assertIs<ProtoContent.Readable>(result)
        val content = result.messageContent
        assertIs<MessageContent.TextEdited>(content)
        assertEquals(replacedMessageId, content.editMessageId)
        assertEquals(textContent.value.content, content.newContent)
    }

    @Test
    fun givenEditedCompositeGenericMessage_whenMappingFromProtoData_thenTheReturnValueShouldHaveTheCorrectEditedMessageId() {
        val replacedMessageId = "replacedMessageId"
        val compositeContent = MessageEdit.Content.Composite(
            Composite(
                listOf(
                    Composite.Item(Composite.Item.Content.Text(Text("textContent"))),
                    Composite.Item(
                        Composite.Item.Content.Button(
                            com.wire.kalium.protobuf.messages.Button(
                                text = "button1",
                                id = "button1",
                            )
                        )
                    )
                )
            )
        )
        val genericMessage = GenericMessage(
            messageId = TEST_MESSAGE_UUID,
            content = GenericMessage.Content.Edited(
                MessageEdit(replacedMessageId, compositeContent)
            )
        )
        val protobufBlob = PlainMessageBlob(genericMessage.encodeToByteArray())

        val result = protoContentMapper.decodeFromProtobuf(protobufBlob)

        assertIs<ProtoContent.Readable>(result)
        val content = result.messageContent
        assertIs<MessageContent.CompositeEdited>(content)
        assertEquals(replacedMessageId, content.editMessageId)
    }

    @Test
    fun givenReadReceipt_whenMappingToProtoAndBack_thenShouldMaintainSameValues() {
        val content = MessageContent.Receipt(
            ReceiptType.READ,
            listOf("messageI", "messageII", "messageIII")
        )
        assertRoundTrips(content, Conversation.LegalHoldStatus.UNKNOWN)
    }

    @Test
    fun givenReactionContent_whenMappingToProtoAndBack_thenShouldMaintainSameValues() {
        val content = MessageContent.Reaction(TEST_MESSAGE_UUID, setOf("👍", "👎"))
        assertRoundTrips(content, Conversation.LegalHoldStatus.ENABLED)
    }

    @Test
    fun givenKnockContent_whenMappingToProtoAndBack_thenShouldMaintainSameValues() {
        val content = MessageContent.Knock(true)
        assertRoundTrips(content, Conversation.LegalHoldStatus.DISABLED)
    }

    @Test
    fun givenCompositeContent_whenMappingToProtoAndBack_thenShouldMaintainSameValues() {
        val textContent = MessageContent.Text("Hello")
        val buttons = listOf(
            Button("button1", "button1", false),
            Button("button2", "button2", false)
        )
        val content = MessageContent.Composite(textContent, buttons)
        assertRoundTrips(content, Conversation.LegalHoldStatus.ENABLED)
    }

    @Test
    fun givenPollContent_whenMappingToProtoAndBack_thenShouldMaintainSameValues() {
        val content = MessageContent.Poll(
            question = "Lunch?",
            options = listOf(MessageContent.Poll.Option("a", "Pizza"), MessageContent.Poll.Option("b", "Sushi")),
            allowMultipleAnswers = true
        )
        assertRoundTrips(content, Conversation.LegalHoldStatus.ENABLED, expectsReadConfirmation = true)
    }

    @Test
    fun givenPollContent_whenEncoding_thenOlderClientsAreAskedToWarnTheUser() {
        val content = MessageContent.Poll("Lunch?", listOf(MessageContent.Poll.Option("a", "Pizza")), false)

        val encoded = protoContentMapper.encodeToProtobuf(
            ProtoContent.Readable("uid", content, false, Conversation.LegalHoldStatus.DISABLED)
        )

        assertEquals(UnknownStrategy.DISCARD_AND_WARN, GenericMessage.decodeFromByteArray(encoded.data).unknownStrategy)
    }

    @Test
    fun givenPollWithDuplicatedOptionIds_whenDecoding_thenOnlyTheFirstOptionIsKept() {
        val content = MessageContent.Poll(
            question = "Lunch?",
            options = listOf(MessageContent.Poll.Option("a", "Pizza"), MessageContent.Poll.Option("a", "Sushi")),
            allowMultipleAnswers = false
        )
        val encoded = protoContentMapper.encodeToProtobuf(
            ProtoContent.Readable("uid", content, false, Conversation.LegalHoldStatus.DISABLED)
        )

        val decoded = protoContentMapper.decodeFromProtobuf(encoded) as ProtoContent.Readable

        assertEquals(listOf(MessageContent.Poll.Option("a", "Pizza")), (decoded.messageContent as MessageContent.Poll).options)
    }

    @Test
    fun givenPollVoteContent_whenMappingToProtoAndBack_thenShouldMaintainSameValues() {
        val content = MessageContent.PollVote(referencedMessageId = "pollId", selectedOptionIds = listOf("a", "b"))
        assertRoundTrips(content, Conversation.LegalHoldStatus.UNKNOWN)
    }

    @Test
    fun givenDeliveryReceipt_whenMappingToProtoAndBack_thenShouldMaintainSameValues() {
        val content = MessageContent.Receipt(
            ReceiptType.DELIVERED,
            listOf("messageI", "messageII", "messageIII")
        )
        assertRoundTrips(content, Conversation.LegalHoldStatus.UNKNOWN)
    }

    @Test
    fun givenReceiptOfUnknownType_whenMappingFromProto_thenShouldReturnIgnoredContent() {
        val messageUid = "uid"

        val protobuf = GenericMessage(
            messageId = messageUid,
            content = GenericMessage.Content.Confirmation(Confirmation(Confirmation.Type.fromValue(-1), messageUid))
        )
        val decoded = protoContentMapper.decodeFromProtobuf(PlainMessageBlob(protobuf.encodeToByteArray()))

        assertIs<ProtoContent.Readable>(decoded)
        assertIs<MessageContent.Ignored>(decoded.messageContent)
    }

    @Test
    fun givenNonParseableContentWithDefaultUnknownStrategy_whenMappingFromProto_thenShouldReturnIgnoredContent() {
        val protobuf = GenericMessage(
            messageId = "uid"
        )

        val decoded = protoContentMapper.decodeFromProtobuf(PlainMessageBlob(protobuf.encodeToByteArray()))

        assertIs<ProtoContent.Readable>(decoded)
        assertIs<MessageContent.Ignored>(decoded.messageContent)
    }

    @Test
    fun givenNonParseableContentWithUnknownStrategyIgnore_whenMappingFromProto_thenShouldReturnIgnoredContent() {
        val protobuf = GenericMessage(
            messageId = "uid",
            unknownStrategy = UnknownStrategy.IGNORE
        )

        val decoded = protoContentMapper.decodeFromProtobuf(PlainMessageBlob(protobuf.encodeToByteArray()))

        assertIs<ProtoContent.Readable>(decoded)
        assertIs<MessageContent.Ignored>(decoded.messageContent)
    }

    @Test
    fun givenNonParseableContentWithUnknownStrategyDiscardAndWarn_whenMappingFromProto_thenShouldReturnUnknownContentWithoutByteData() {
        val protobuf = GenericMessage(
            messageId = "uid",
            unknownStrategy = UnknownStrategy.DISCARD_AND_WARN
        )

        val decoded = protoContentMapper.decodeFromProtobuf(PlainMessageBlob(protobuf.encodeToByteArray()))

        assertIs<ProtoContent.Readable>(decoded)
        val content = decoded.messageContent
        assertIs<MessageContent.Unknown>(content)
        assertEquals(content.encodedData, null)
    }

    @Test
    fun givenNonParseableContentWithUnknownStrategyWarnUserAllowEntry_whenMappingFromProto_thenShouldReturnUnknownContentWithByteData() {
        val protobuf = GenericMessage(
            messageId = "uid",
            unknownStrategy = UnknownStrategy.WARN_USER_ALLOW_RETRY
        )
        val protobufByteArray = protobuf.encodeToByteArray()

        val decoded = protoContentMapper.decodeFromProtobuf(PlainMessageBlob(protobufByteArray))

        assertIs<ProtoContent.Readable>(decoded)
        val content = decoded.messageContent
        assertIs<MessageContent.Unknown>(content)
        assertEquals(content.encodedData, protobufByteArray)
    }

    @Test
    fun givenExternalMessageInstructions_whenEncodingToProtoAndBack_thenTheResultContentShouldEqualTheOriginal() {
        val messageUid = TEST_MESSAGE_UUID
        val otrKey = generateRandomAES256Key()
        val sha256 = byteArrayOf(0x20, 0x42, 0x31)
        val encryptionAlgorithm = MessageEncryptionAlgorithm.AES_GCM

        val instructions = ProtoContent.ExternalMessageInstructions(messageUid, otrKey.data, sha256, encryptionAlgorithm)
        val encoded = protoContentMapper.encodeToProtobuf(instructions)
        val result = protoContentMapper.decodeFromProtobuf(encoded)

        assertIs<ProtoContent.ExternalMessageInstructions>(result)
        assertEquals(messageUid, result.messageUid)
        assertContentEquals(otrKey.data, result.otrKey)
        assertContentEquals(sha256, result.sha256)
        assertEquals(encryptionAlgorithm, result.encryptionAlgorithm)
    }

    @Test
    fun givenExpirableTextContent_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val messageContent = MessageContent.Text("Hello")
        assertRoundTrips(messageContent, Conversation.LegalHoldStatus.UNKNOWN, expiresAfterMillis = 1000L)
    }

    @Test
    fun givenExpiringAssetContent_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        assertRoundTrips(ASSET_CONTENT, Conversation.LegalHoldStatus.UNKNOWN, expiresAfterMillis = 1000L)
    }

    @Test
    fun givenProtoLocationContent_whenMappingProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val messageContent = MessageContent.Location(
            latitude = 1.0f,
            longitude = 2.0f,
            zoom = 3,
            name = "name"
        )
        assertRoundTrips(messageContent, Conversation.LegalHoldStatus.DISABLED)
    }

    @Test
    fun givenDataTransferContent_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val messageContent = MessageContent.DataTransfer(
            MessageContent.DataTransfer.TrackingIdentifier(
                "abcd-1234"
            )
        )
        assertRoundTrips(messageContent, Conversation.LegalHoldStatus.UNKNOWN)
    }

    @Test
    fun givenInCallEmojiContent_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val messageContent = MessageContent.InCallEmoji(
            emojis = mapOf("emoji" to 999)
        )
        assertRoundTrips(messageContent, Conversation.LegalHoldStatus.UNKNOWN)
    }

    @Test
    fun handRaiseRoundTripPreservesBothStates() {
        for (raised in listOf(true, false)) {
            assertRoundTrips(MessageContent.InCallHandRaise(raised), Conversation.LegalHoldStatus.UNKNOWN)
        }
    }

    private fun assertRoundTrips(
        messageContent: MessageContent.FromProto,
        legalHoldStatus: Conversation.LegalHoldStatus,
        expectsReadConfirmation: Boolean = false,
        expiresAfterMillis: Long? = null
    ) {
        val protoContent = ProtoContent.Readable(
            messageUid = TEST_MESSAGE_UUID,
            messageContent = messageContent,
            expectsReadConfirmation = expectsReadConfirmation,
            legalHoldStatus = legalHoldStatus,
            expiresAfterMillis = expiresAfterMillis
        )

        val encoded = protoContentMapper.encodeToProtobuf(protoContent)

        assertEquals(protoContent, protoContentMapper.decodeFromProtobuf(encoded))
    }

    private companion object {
        const val TEST_MESSAGE_UUID = "testUuid"
        val TEST_CONVERSATION_ID = MockConversation.ID
        val ASSET_CONTENT = MessageContent.Asset(
            AssetContent(
                sizeInBytes = 16,
                name = "Mocked-Asset.bin",
                mimeType = "file/binary",
                remoteData = AssetContent.RemoteData(
                    otrKey = ByteArray(0),
                    sha256 = ByteArray(0),
                    assetId = "",
                    assetDomain = null,
                    assetToken = null,
                    encryptionAlgorithm = MessageEncryptionAlgorithm.AES_CBC
                )
            )
        )
    }
}
