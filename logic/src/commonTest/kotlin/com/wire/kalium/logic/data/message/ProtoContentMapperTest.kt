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
import com.wire.kalium.logic.data.id.IdMapper
import com.wire.kalium.logic.data.id.IdMapperImpl
import com.wire.kalium.logic.data.message.linkpreview.LinkPreviewAsset
import com.wire.kalium.logic.data.message.linkpreview.MessageLinkPreview
import com.wire.kalium.logic.data.message.mention.MessageMention
import com.wire.kalium.logic.data.message.composite.Button
import com.wire.kalium.logic.data.message.receipt.ReceiptType
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.protobuf.encodeToByteArray
import com.wire.kalium.protobuf.messages.Asset
import com.wire.kalium.protobuf.messages.Composite
import com.wire.kalium.protobuf.messages.Confirmation
import com.wire.kalium.protobuf.decodeFromByteArray
import com.wire.kalium.protobuf.messages.Attachment
import com.wire.kalium.protobuf.messages.Forward
import com.wire.kalium.protobuf.messages.ForwardInfo
import com.wire.kalium.protobuf.messages.GenericMessage
import com.wire.kalium.protobuf.messages.LegalHoldStatus
import com.wire.kalium.protobuf.messages.Location
import com.wire.kalium.protobuf.messages.Mention
import com.wire.kalium.protobuf.messages.Multipart
import com.wire.kalium.protobuf.messages.QualifiedUserId
import com.wire.kalium.protobuf.messages.Quote
import pbandk.ByteArr
import com.wire.kalium.protobuf.messages.GenericMessage.UnknownStrategy
import com.wire.kalium.protobuf.messages.MessageEdit
import com.wire.kalium.protobuf.messages.Text
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ProtoContentMapperTest {

    private lateinit var protoContentMapper: ProtoContentMapper
    val selfUserId = UserId("user-id", "domain")
    val idMapper: IdMapper = IdMapperImpl()

    @BeforeTest
    fun setup() {
        protoContentMapper = ProtoContentMapperImpl(selfUserId = selfUserId)
    }

    @Test
    fun encodesTextForwardAsDedicatedContentWithTargetSettingsAndSilentMentions() {
        val mention = MessageMention(3, 9, userId = null, isSelfMention = true)
        val digest = ByteArray(32) { it.toByte() }
        val origin = MessageContent.QuoteReference("83ee97e6-f4e9-4ad9-bc4b-ef0053a82eb7", digest, false)
        val content = MessageContent.Forward(
            body = MessageContent.Text(
                value = "😀 @everyone",
                linkPreviews = listOf(MessageLinkPreview("https://example.com", 0)),
                mentions = listOf(mention),
                quotedMessageReference = MessageContent.QuoteReference("quoted", null, false),
            ),
            origin = origin,
            displayMentions = listOf(mention, mention.copy(start = 1)),
        )
        val encoded = protoContentMapper.encodeToProtobuf(
            ProtoContent.Readable("copy-id", content, true, Conversation.LegalHoldStatus.ENABLED)
        )

        val wireMessage = GenericMessage.decodeFromByteArray(encoded.data)
        val wireForward = assertIs<GenericMessage.Content.Forward>(wireMessage.content).value
        val wireText = assertIs<Forward.Content.Text>(wireForward.content).value
        val info = assertNotNull(wireForward.forwardInfo)
        assertEquals("copy-id", wireMessage.messageId)
        assertEquals(UnknownStrategy.DISCARD_AND_WARN, wireMessage.unknownStrategy)
        assertNull(wireForward.expireAfterMillis)
        assertEquals(true, wireText.expectsReadConfirmation)
        assertEquals(LegalHoldStatus.ENABLED, wireText.legalHoldStatus)
        assertEquals(emptyList(), wireText.mentions)
        assertEquals(emptyList(), wireText.linkPreview)
        assertNull(wireText.quote)
        assertEquals(listOf(Mention(start = 3, length = 9, everyone = true)), info.mentions)
        assertEquals(origin.quotedMessageId, info.originalMessageId)
        assertContentEquals(digest, info.originalMessageSha256?.array)

        val decoded = assertIs<ProtoContent.Readable>(protoContentMapper.decodeFromProtobuf(encoded))
        val decodedForward = assertIs<MessageContent.Forward>(decoded.messageContent)
        assertEquals(MessageContent.Text("😀 @everyone"), decodedForward.body)
        assertEquals(listOf(mention), decodedForward.displayMentions)
        assertEquals(origin, decodedForward.origin)
    }

    @Test
    fun encodesAssetForwardWithTheNewBlobAndTargetSettings() {
        val body = assertIs<MessageContent.Forward>(
            decodeForward(Forward(content = Forward.Content.Asset(forwardedAsset("copied-blob")))).messageContent
        ).body
        val origin = MessageContent.QuoteReference("83ee97e6-f4e9-4ad9-bc4b-ef0053a82eb7", ByteArray(32) { 3 }, false)
        val content = MessageContent.Forward(body, origin)
        val encoded = protoContentMapper.encodeToProtobuf(
            ProtoContent.Readable("copy-message", content, true, Conversation.LegalHoldStatus.ENABLED)
        )

        val wireMessage = GenericMessage.decodeFromByteArray(encoded.data)
        val wireForward = assertIs<GenericMessage.Content.Forward>(wireMessage.content).value
        val wireAsset = assertIs<Forward.Content.Asset>(wireForward.content).value
        assertEquals("copy-message", wireMessage.messageId)
        assertEquals(UnknownStrategy.DISCARD_AND_WARN, wireMessage.unknownStrategy)
        assertEquals(true, wireAsset.expectsReadConfirmation)
        assertEquals(LegalHoldStatus.ENABLED, wireAsset.legalHoldStatus)
        assertEquals("copied-blob", wireAsset.uploaded?.assetId)
        val decoded = assertIs<ProtoContent.Readable>(protoContentMapper.decodeFromProtobuf(encoded))
        assertEquals(content, decoded.messageContent)
    }

    @Test
    fun decodesForwardedTextWithExpiryOriginAndDisplayOnlyMentions() {
        val everyone = Mention(start = 8, length = 9, everyone = true)
        val sam = Mention(start = 3, length = 4, qualifiedUserId = QualifiedUserId("sam", "example.com"))
        val digest = ByteArray(32) { it.toByte() }
        val originId = "83ee97e6-f4e9-4ad9-bc4b-ef0053a82eb7"
        val decoded = decodeForward(
            Forward(
                content = Forward.Content.Text(
                    Text(
                        content = "😀 @Sam @everyone",
                        mentions = listOf(everyone),
                        quote = Quote("nested-quote"),
                        expectsReadConfirmation = true,
                        legalHoldStatus = LegalHoldStatus.ENABLED,
                    )
                ),
                forwardInfo = ForwardInfo(originId, ByteArr(digest), listOf(sam, everyone, Mention(1, 1, everyone = true))),
                expireAfterMillis = 60_000,
            )
        )
        val forward = assertIs<MessageContent.Forward>(decoded.messageContent)
        val text = assertIs<MessageContent.Text>(forward.body)
        assertEquals("😀 @Sam @everyone", text.value)
        assertEquals(emptyList(), text.mentions)
        assertEquals(null, text.quotedMessageReference)
        assertEquals(listOf(3, 8), forward.displayMentions.map { it.start })
        val origin = assertNotNull(forward.origin)
        assertEquals(originId, origin.quotedMessageId)
        assertContentEquals(digest, origin.quotedMessageSha256)
        assertEquals(60_000L, decoded.expiresAfterMillis)
        assertEquals(true, decoded.expectsReadConfirmation)
        assertEquals(Conversation.LegalHoldStatus.ENABLED, decoded.legalHoldStatus)
    }

    @Test
    fun decodesAssetLocationAndOrderedMultipartForwards() {
        val asset = forwardedAsset("first-file")
        val secondAsset = forwardedAsset("second-file")
        val location = Location(13.4f, 52.5f, "Berlin", 12)
        val assetForward = assertIs<MessageContent.Forward>(decodeForward(Forward(content = Forward.Content.Asset(asset))).messageContent)
        assertEquals("first-file", assertIs<MessageContent.Asset>(assetForward.body).value.remoteData.assetId)
        val locationForward = assertIs<MessageContent.Forward>(
            decodeForward(Forward(content = Forward.Content.Location(location), forwardInfo = ForwardInfo(originalMessageId = "invalid"))).messageContent
        )
        assertEquals("Berlin", assertIs<MessageContent.Location>(locationForward.body).name)
        assertEquals(null, locationForward.origin)
        val multipart = Multipart(
            text = Text(content = "caption", mentions = listOf(Mention(0, 3, everyone = true)), quote = Quote("discard")),
            attachments = listOf(asset, secondAsset).map { Attachment(content = Attachment.Content.Asset(it)) },
        )
        val forward = assertIs<MessageContent.Forward>(
            decodeForward(Forward(content = Forward.Content.Multipart(multipart))).messageContent
        )
        val body = assertIs<MessageContent.Multipart>(forward.body)
        assertEquals(listOf("first-file", "second-file"), body.attachments.filterIsInstance<AssetContent>().map { it.remoteData.assetId })
        assertEquals(emptyList(), body.mentions)
        assertEquals(null, body.quotedMessageReference)
    }

    @Test
    fun ignoresMalformedForwardBodies() {
        val invalid = listOf(
            Forward(),
            Forward(content = Forward.Content.Text(Text("hello")), expireAfterMillis = 0),
            Forward(content = Forward.Content.Text(Text("hello")), expireAfterMillis = Long.MAX_VALUE),
            Forward(content = Forward.Content.Location(Location(0f, Float.NaN))),
            Forward(content = Forward.Content.Asset(Asset(original = Asset.Original("text/plain", 5)))),
            Forward(content = Forward.Content.Multipart(Multipart())),
            Forward(content = Forward.Content.Multipart(Multipart(attachments = listOf(Attachment())))),
        )
        invalid.forEach { assertEquals(MessageContent.Ignored, decodeForward(it).messageContent) }
    }

    private fun decodeForward(forward: Forward): ProtoContent.Readable = assertIs(
        protoContentMapper.decodeFromProtobuf(
            PlainMessageBlob(
                GenericMessage(
                    messageId = TEST_MESSAGE_UUID,
                    content = GenericMessage.Content.Forward(forward),
                    unknownStrategy = UnknownStrategy.DISCARD_AND_WARN,
                ).encodeToByteArray()
            )
        )
    )

    private fun forwardedAsset(id: String): Asset = Asset(
        original = Asset.Original(mimeType = "text/plain", size = 5, name = "test.txt"),
        status = Asset.Status.Uploaded(Asset.RemoteData(otrKey = ByteArr(ByteArray(32)), sha256 = ByteArr(ByteArray(32)), assetId = id)),
    )

    @Test
    fun givenTextContent_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val messageContent = MessageContent.Text("Hello")
        val protoContent = ProtoContent.Readable(
            TEST_MESSAGE_UUID,
            messageContent,
            false,
            Conversation.LegalHoldStatus.DISABLED
        )

        val encoded = protoContentMapper.encodeToProtobuf(protoContent)
        val decoded = protoContentMapper.decodeFromProtobuf(encoded)

        assertEquals(decoded, protoContent)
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
        val protoContent = ProtoContent.Readable(
            TEST_MESSAGE_UUID,
            messageContent,
            false,
            Conversation.LegalHoldStatus.DISABLED
        )

        val encoded = protoContentMapper.encodeToProtobuf(protoContent)
        val decoded = protoContentMapper.decodeFromProtobuf(encoded)

        assertEquals(decoded, protoContent)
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
        val assetName = "Mocked-Asset.bin"
        val mockedAsset = assetName.encodeToByteArray()
        val defaultRemoteData = AssetContent.RemoteData(
            otrKey = ByteArray(0),
            sha256 = ByteArray(0),
            assetId = "",
            assetDomain = null,
            assetToken = null,
            encryptionAlgorithm = MessageEncryptionAlgorithm.AES_CBC
        )
        val messageContent = MessageContent.Asset(
            AssetContent(
                sizeInBytes = mockedAsset.size.toLong(),
                name = assetName,
                mimeType = "file/binary",
                remoteData = defaultRemoteData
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

        assertEquals(decoded, protoContent)
    }

    @Test
    fun givenCallingContent_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val callingContent = MessageContent.Calling("Calling")
        val protoContent = ProtoContent.Readable(
            TEST_CALLING_UUID,
            callingContent,
            false,
            Conversation.LegalHoldStatus.UNKNOWN
        )

        val encoded = protoContentMapper.encodeToProtobuf(protoContent)
        val decoded = protoContentMapper.decodeFromProtobuf(encoded)

        assertEquals(decoded, protoContent)
    }

    @Test
    fun givenDeleteMessageContent_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val messageContent = MessageContent.DeleteMessage(TEST_MESSAGE_UUID)
        val protoContent = ProtoContent.Readable(
            TEST_MESSAGE_UUID,
            messageContent,
            false,
            Conversation.LegalHoldStatus.UNKNOWN
        )

        val encoded = protoContentMapper.encodeToProtobuf(protoContent)
        val decoded = protoContentMapper.decodeFromProtobuf(encoded)

        assertEquals(decoded, protoContent)
    }

    @Test
    fun givenHideMessageContent_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val messageContent = MessageContent.DeleteForMe(
            TEST_MESSAGE_UUID, TEST_CONVERSATION_ID
        )
        val protoContent = ProtoContent.Readable(
            TEST_MESSAGE_UUID,
            messageContent,
            false,
            Conversation.LegalHoldStatus.UNKNOWN
        )

        val encoded = protoContentMapper.encodeToProtobuf(protoContent)
        val decoded = protoContentMapper.decodeFromProtobuf(encoded)

        assertEquals(decoded, protoContent)
    }

    @Test
    fun givenEditedTextGenericMessage_whenMappingFromProtoData_thenTheReturnValueShouldHaveTheCorrectEditedMessageId() {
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
    fun givenEditedTextGenericMessage_whenMappingFromProtoData_thenTheReturnValueShouldHaveTheCorrectUpdatedContent() {
        val replacedMessageId = "replacedMessageId"
        val textContent = MessageEdit.Content.Text(Text("textContent"))
        val genericMessage = GenericMessage(
            messageId = TEST_MESSAGE_UUID,
            content = GenericMessage.Content.Edited(MessageEdit(replacedMessageId, textContent))
        )
        val protobufBlob = PlainMessageBlob(genericMessage.encodeToByteArray())

        val result = protoContentMapper.decodeFromProtobuf(protobufBlob)

        assertIs<ProtoContent.Readable>(result)
        val content = result.messageContent
        assertIs<MessageContent.TextEdited>(content)
        assertEquals(textContent.value.content, content.newContent)
    }

    @Test
    fun givenReadReceipt_whenMappingToProtoAndBack_thenShouldMaintainSameValues() {
        val messageUid = "uid"
        val content = MessageContent.Receipt(
            ReceiptType.READ,
            listOf("messageI", "messageII", "messageIII")
        )

        val originalContent = ProtoContent.Readable(
            messageUid,
            content,
            false,
            Conversation.LegalHoldStatus.UNKNOWN
        )
        val encoded = protoContentMapper.encodeToProtobuf(originalContent)
        val decoded = protoContentMapper.decodeFromProtobuf(encoded)

        assertEquals(originalContent, decoded)
    }

    @Test
    fun givenReactionContent_whenMappingToProtoAndBack_thenShouldMaintainSameValues() {
        val messageUid = "uid"
        val emojis = setOf("👍", "👎")
        val content = MessageContent.Reaction(
            messageUid,
            emojis
        )

        val originalContent = ProtoContent.Readable(
            messageUid,
            content,
            false,
            Conversation.LegalHoldStatus.ENABLED
        )
        val encoded = protoContentMapper.encodeToProtobuf(originalContent)
        val decoded = protoContentMapper.decodeFromProtobuf(encoded)

        assertEquals(originalContent, decoded)
    }

    @Test
    fun givenKnockContent_whenMappingToProtoAndBack_thenShouldMaintainSameValues() {
        val messageUid = "uid"
        val content = MessageContent.Knock(true)

        val originalContent = ProtoContent.Readable(
            messageUid,
            content,
            false,
            Conversation.LegalHoldStatus.DISABLED
        )
        val encoded = protoContentMapper.encodeToProtobuf(originalContent)
        val decoded = protoContentMapper.decodeFromProtobuf(encoded)

        assertEquals(originalContent, decoded)
    }

    @Test
    fun givenCompositeContent_whenMappingToProtoAndBack_thenShouldMaintainSameValues() {
        val messageUid = "uid"
        val textContent = MessageContent.Text("Hello")
        val buttons = listOf(
            Button("button1", "button1", false),
            Button("button2", "button2", false)
        )
        val content = MessageContent.Composite(textContent, buttons)

        val originalContent = ProtoContent.Readable(
            messageUid,
            content,
            false,
            Conversation.LegalHoldStatus.ENABLED
        )
        val encoded = protoContentMapper.encodeToProtobuf(originalContent)
        val decoded = protoContentMapper.decodeFromProtobuf(encoded)

        assertEquals(originalContent, decoded)
    }

    @Test
    fun givenPollContent_whenMappingToProtoAndBack_thenShouldMaintainSameValues() {
        val content = MessageContent.Poll(
            question = "Lunch?",
            options = listOf(MessageContent.Poll.Option("a", "Pizza"), MessageContent.Poll.Option("b", "Sushi")),
            allowMultipleAnswers = true
        )
        val originalContent = ProtoContent.Readable("uid", content, true, Conversation.LegalHoldStatus.ENABLED)

        val decoded = protoContentMapper.decodeFromProtobuf(protoContentMapper.encodeToProtobuf(originalContent))

        assertEquals(originalContent, decoded)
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
        val originalContent = ProtoContent.Readable("uid", content, false, Conversation.LegalHoldStatus.UNKNOWN)

        val decoded = protoContentMapper.decodeFromProtobuf(protoContentMapper.encodeToProtobuf(originalContent))

        assertEquals(originalContent, decoded)
    }

    @Test
    fun givenDeliveryReceipt_whenMappingToProtoAndBack_thenShouldMaintainSameValues() {
        val messageUid = "uid"
        val content = MessageContent.Receipt(
            ReceiptType.DELIVERED,
            listOf("messageI", "messageII", "messageIII")
        )

        val originalContent = ProtoContent.Readable(
            messageUid,
            content,
            false,
            Conversation.LegalHoldStatus.UNKNOWN
        )
        val encoded = protoContentMapper.encodeToProtobuf(originalContent)
        val decoded = protoContentMapper.decodeFromProtobuf(encoded)

        assertEquals(originalContent, decoded)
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
        val expiresAfterMillis = 1000L

        val protoContent = ProtoContent.Readable(
            messageUid = TEST_MESSAGE_UUID,
            messageContent = messageContent,
            expectsReadConfirmation = false,
            expiresAfterMillis = expiresAfterMillis,
            legalHoldStatus = Conversation.LegalHoldStatus.UNKNOWN
        )

        val encoded = protoContentMapper.encodeToProtobuf(protoContent)
        val decoded = protoContentMapper.decodeFromProtobuf(encoded)

        assertIs<ProtoContent.Readable>(decoded)
        assertEquals(decoded.expiresAfterMillis, expiresAfterMillis)
        assertEquals(protoContent, decoded)
    }

    @Test
    fun givenExpiringAssetContent_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val assetName = "Mocked-Asset.bin"
        val mockedAsset = assetName.encodeToByteArray()
        val defaultRemoteData = AssetContent.RemoteData(
            otrKey = ByteArray(0),
            sha256 = ByteArray(0),
            assetId = "",
            assetDomain = null,
            assetToken = null,
            encryptionAlgorithm = MessageEncryptionAlgorithm.AES_CBC
        )
        val messageContent = MessageContent.Asset(
            AssetContent(
                sizeInBytes = mockedAsset.size.toLong(),
                name = assetName,
                mimeType = "file/binary",
                remoteData = defaultRemoteData
            )
        )
        val expiresAfterMillis = 1000L
        val protoContent = ProtoContent.Readable(
            messageUid = TEST_MESSAGE_UUID,
            messageContent = messageContent,
            expectsReadConfirmation = false,
            legalHoldStatus = Conversation.LegalHoldStatus.UNKNOWN,
            expiresAfterMillis = expiresAfterMillis
        )

        val encoded = protoContentMapper.encodeToProtobuf(protoContent)
        val decoded = protoContentMapper.decodeFromProtobuf(encoded)

        assertIs<ProtoContent.Readable>(decoded)
        assertEquals(decoded.expiresAfterMillis, expiresAfterMillis)
        assertEquals(protoContent, decoded)
    }

    @Test
    fun givenProtoLocationContent_whenMappingProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val messageContent = MessageContent.Location(
            latitude = 1.0f,
            longitude = 2.0f,
            zoom = 3,
            name = "name"
        )
        val protoContent = ProtoContent.Readable(
            TEST_MESSAGE_UUID,
            messageContent,
            false,
            Conversation.LegalHoldStatus.DISABLED
        )

        val encoded = protoContentMapper.encodeToProtobuf(protoContent)
        val decoded = protoContentMapper.decodeFromProtobuf(encoded)

        assertEquals(decoded, protoContent)
    }

    @Test
    fun givenDataTransferContent_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val messageContent = MessageContent.DataTransfer(
            MessageContent.DataTransfer.TrackingIdentifier(
                "abcd-1234"
            )
        )
        val protoContent = ProtoContent.Readable(
            TEST_MESSAGE_UUID,
            messageContent,
            false,
            legalHoldStatus = Conversation.LegalHoldStatus.UNKNOWN
        )

        val encoded = protoContentMapper.encodeToProtobuf(protoContent)
        val decoded = protoContentMapper.decodeFromProtobuf(encoded)

        assertEquals(decoded, protoContent)
    }

    @Test
    fun givenInCallEmojiContent_whenMappingToProtoDataAndBack_thenTheContentsShouldMatchTheOriginal() {
        val messageContent = MessageContent.InCallEmoji(
            emojis = mapOf("emoji" to 999)
        )
        val protoContent = ProtoContent.Readable(
            TEST_MESSAGE_UUID,
            messageContent,
            false,
            legalHoldStatus = Conversation.LegalHoldStatus.UNKNOWN
        )

        val encoded = protoContentMapper.encodeToProtobuf(protoContent)
        val decoded = protoContentMapper.decodeFromProtobuf(encoded)

        assertEquals(decoded, protoContent)
    }

    @Test
    fun handRaiseRoundTripPreservesBothStates() {
        for (raised in listOf(true, false)) {
            val content = ProtoContent.Readable(
                TEST_MESSAGE_UUID, MessageContent.InCallHandRaise(raised), false,
                legalHoldStatus = Conversation.LegalHoldStatus.UNKNOWN
            )
            assertEquals(content, protoContentMapper.decodeFromProtobuf(protoContentMapper.encodeToProtobuf(content)))
        }
    }

    private companion object {
        const val TEST_MESSAGE_UUID = "testUuid"
        val TEST_CONVERSATION_ID = MockConversation.ID
        const val TEST_CALLING_UUID = "callingUuid"
    }
}
