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
package com.wire.kalium.logic.sync.receiver.asset

import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.configuration.FileSharingStatus
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.message.AssetContent
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.MessageEncryptionAlgorithm
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.asset.ValidateAssetFileTypeUseCase
import com.wire.kalium.util.time.UNIX_FIRST_DATE
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.matcher.matches
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verify
import dev.mokkery.verifySuspend
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import org.junit.Test

class AssetMessageHandlerTest {

    @Test
    fun givenPendingAsset_whenHandlingInvalidKeyOrHashSizes_thenKeepsItHiddenAndPreservesPendingData() = runTest {
        val pending = PREVIEW_ASSET_MESSAGE.copy(visibility = Message.Visibility.HIDDEN)
        val remote = COMPLETE_ASSET_CONTENT.value.remoteData
        val invalidData = listOf(0, 1, 16, 24, 31, 33, 64).flatMap { size ->
            listOf(remote.copy(otrKey = ByteArray(size)), remote.copy(sha256 = ByteArray(size)))
        }
        for (data in invalidData) {
            val incoming = COMPLETE_ASSET_MESSAGE.copy(
                content = COMPLETE_ASSET_CONTENT.copy(value = COMPLETE_ASSET_CONTENT.value.copy(remoteData = data))
            )
            val (arrangement, handler) = Arrangement()
                .withSuccessfulFileSharingFlag(FileSharingStatus.Value.EnabledAll)
                .withSuccessfulStoredMessage(pending)
                .withSuccessfulPersistMessageUseCase(incoming)
                .arrange()

            handler.handle(incoming)

            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.persistMessage(matches {
                    it.visibility == Message.Visibility.HIDDEN && it.content == pending.content
                })
            }
        }
    }

    @Test
    fun givenAValidPreviewNewImageAssetMessage_whenHandlingIt_isCorrectlyProcessedAndItIsVisible() = runTest {
        val assetMessage = COMPLETE_ASSET_MESSAGE.copy(
            content = PREVIEW_ASSET_CONTENT.copy(
                value = PREVIEW_ASSET_CONTENT.value.copy(
                    name = "some-image.jpg",
                    mimeType = "image/jpg",
                    metadata = AssetContent.AssetMetadata.Image(100, 100)
                )
            )
        )
        val (arrangement, assetMessageHandler) = Arrangement()
            .withSuccessfulFileSharingFlag(FileSharingStatus.Value.EnabledAll)
            .withSuccessfulStoredMessage(null)
            .withSuccessfulPersistMessageUseCase(assetMessage)
            .arrange()

        assetMessageHandler.handle(assetMessage)

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.persistMessage(matches {
                it.id == assetMessage.id
                        && it.conversationId == assetMessage.conversationId
                        && it.visibility == Message.Visibility.VISIBLE
            })
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageRepository.getMessageById(assetMessage.conversationId, assetMessage.id)
        }
    }

    @Test
    fun givenFileSharingRestricted_whenHandlingAnAsset_thenIdConversationAndVisibilityAreKept() = runTest {
        val assetMessage = COMPLETE_ASSET_MESSAGE
        val (arrangement, assetMessageHandler) = Arrangement()
            .withSuccessfulFileSharingFlag(FileSharingStatus.Value.Disabled)
            .withSuccessfulPersistMessageUseCase(assetMessage)
            .arrange()

        assetMessageHandler.handle(assetMessage)

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.persistMessage(matches {
                it.id == assetMessage.id
                        && it.conversationId == assetMessage.conversationId
                        && it.visibility == assetMessage.visibility
            })
        }
        verify(VerifyMode.not) {
            arrangement.validateAssetFileTypeUseCase(any<String>(), any<String>(), any<List<String>>())
        }
    }

    private class Arrangement {

        val messageRepository = mock<MessageRepository>()
        val persistMessage = mock<PersistMessageUseCase>()
        val userConfigRepository = mock<UserConfigRepository>()
        val validateAssetFileTypeUseCase = mock<ValidateAssetFileTypeUseCase>()

        private val assetMessageHandlerImpl =
            AssetMessageHandlerImpl(messageRepository, persistMessage, userConfigRepository, validateAssetFileTypeUseCase)

        suspend fun withSuccessfulFileSharingFlag(value: FileSharingStatus.Value) = apply {
            everySuspend {
                userConfigRepository.isFileSharingEnabled()
            }.returns(Either.Right(FileSharingStatus(state = value, isStatusChanged = false)))
        }

        suspend fun withSuccessfulPersistMessageUseCase(message: Message) = apply {
            everySuspend {
                persistMessage(matches {
                    it.id == message.id && it.conversationId == message.conversationId
                })
            }.returns(Either.Right(Unit))
        }

        suspend fun withSuccessfulStoredMessage(persistedMessage: Message?) = apply {
            persistedMessage?.let { message ->
                everySuspend {
                    messageRepository.getMessageById(any(), any())
                }.returns(Either.Right(message))
            } ?: everySuspend {
                messageRepository.getMessageById(any(), any())
            }.returns(Either.Left(StorageFailure.DataNotFound))
        }

        fun arrange() = this to assetMessageHandlerImpl
    }

    private companion object {
        val COMPLETE_ASSET_CONTENT = MessageContent.Asset(
            AssetContent(
                sizeInBytes = 100,
                name = "some-asset.zip",
                mimeType = "application/zip",
                metadata = null,
                remoteData = AssetContent.RemoteData(
                    otrKey = ByteArray(32) { 1 },
                    sha256 = ByteArray(32) { 2 },
                    assetId = "some-asset-id",
                    assetDomain = "some-asset-domain",
                    assetToken = "some-asset-token",
                    encryptionAlgorithm = MessageEncryptionAlgorithm.AES_GCM
                )
            )
        )
        val PREVIEW_ASSET_CONTENT = COMPLETE_ASSET_CONTENT.copy(
            value = COMPLETE_ASSET_CONTENT.value.copy(
                remoteData = COMPLETE_ASSET_CONTENT.value.remoteData.copy(
                    otrKey = byteArrayOf(),
                    sha256 = byteArrayOf(),
                    assetId = "",
                    assetDomain = "",
                    assetToken = ""
                )
            )
        )
        val COMPLETE_ASSET_MESSAGE = Message.Regular(
            id = "uid-complete",
            content = COMPLETE_ASSET_CONTENT,
            conversationId = ConversationId("some-value", "some-domain.com"),
            date = Instant.UNIX_FIRST_DATE,
            senderUserId = UserId("some-sender-value", "some-sender-domain.com"),
            senderClientId = ClientId("some-client-value"),
            status = Message.Status.Sent,
            editStatus = Message.EditStatus.NotEdited,
            isSelfMessage = false
        )
        val PREVIEW_ASSET_MESSAGE = COMPLETE_ASSET_MESSAGE.copy(content = PREVIEW_ASSET_CONTENT)
    }
}
