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

package com.wire.kalium.logic.feature.message

import com.wire.kalium.cells.domain.usecase.DeleteMessageAttachmentsUseCase
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.cache.SelfConversationIdProvider
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.asset.AssetRepository
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.message.AssetContent
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.MessageEncryptionAlgorithm
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.data.sync.SlowSyncStatus
import com.wire.kalium.logic.data.user.AssetId
import com.wire.kalium.logic.data.user.SelfUser
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.framework.TestMessage
import com.wire.kalium.logic.framework.TestTeam
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.test_util.TestKaliumDispatcher
import com.wire.kalium.logic.test_util.testKaliumDispatcher
import com.wire.kalium.logic.util.shouldFail
import com.wire.kalium.logic.util.shouldSucceed
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.util.KaliumDispatcher
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.sequentiallyReturns
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.matcher.matches
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds

class DeleteMessageUseCaseTest {
    @Test
    fun givenSyncPending_whenDeletingSentText_thenWaitBeforeSendingDeletionSignal() = runTest {
        val (arrangement, useCase) = Arrangement(testKaliumDispatcher)
            .withTextMessage(Message.Status.Sent)
            .withCurrentClientId(SELF_CLIENT_ID)
            .withSelfConversationIds(listOf(SELF_CONVERSATION_ID))
            .withSendMessageSucceed()
            .withMessageRepositoryMarkMessageAsDeletedSucceed()
            .arrange()
        val sync = MutableStateFlow<SlowSyncStatus>(SlowSyncStatus.Pending)
        every { arrangement.slowSyncRepository.slowSyncStatus } returns sync.asStateFlow()
        val deleting = launch { useCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, false).toEither().shouldSucceed() }
        runCurrent()
        assertFalse(deleting.isCompleted)
        verifySuspend(VerifyMode.exactly(0)) { arrangement.messageSender.sendMessage(any(), any()) }
        sync.value = SlowSyncStatus.Complete
        deleting.join()
        verifySuspend(VerifyMode.exactly(1)) { arrangement.messageSender.sendMessage(any(), any()) }
    }

    @Test
    fun givenSyncPending_whenDeletingOwnPendingText_thenCancelBeforeSyncCompletes() = runTest {
        val (arrangement, useCase) = Arrangement(testKaliumDispatcher).withOwnPendingMessage().arrange()
        val sync = MutableStateFlow<SlowSyncStatus>(SlowSyncStatus.Pending)
        every { arrangement.slowSyncRepository.slowSyncStatus } returns sync.asStateFlow()
        val deleting = launch { useCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, false).toEither().shouldSucceed() }
        runCurrent()
        assertTrue(deleting.isCompleted)
        verifySuspend(VerifyMode.exactly(1)) { arrangement.messageSender.cancelPendingMessage(any(), any()) }
        verifySuspend(VerifyMode.exactly(0)) { arrangement.messageSender.sendMessage(any(), any()) }
    }

    @Test
    fun givenOfflineEditOfSentMessage_whenDeletingForMe_thenRequireDeletionSignal() = runTest {
        val (arrangement, useCase) = Arrangement(testKaliumDispatcher)
            .withCompletedSlowSync()
            .withOwnPendingMessage()
            .withCurrentClientId(SELF_CLIENT_ID)
            .withSelfConversationIds(listOf(SELF_CONVERSATION_ID))
            .arrange()
        everySuspend { arrangement.messageRepository.getMessageById(any(), any()) } returns Either.Right(
            TestMessage.TEXT_MESSAGE.copy(
                isSelfMessage = true,
                status = Message.Status.Pending,
                editStatus = Message.EditStatus.Edited(kotlin.time.Instant.fromEpochMilliseconds(0))
            )
        )
        everySuspend { arrangement.messageSender.sendMessage(any(), any()) } returns
            Either.Left(NetworkFailure.NoNetworkConnection(null))

        useCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, false).toEither().shouldFail()
        verifySuspend(VerifyMode.exactly(1)) { arrangement.messageSender.sendMessage(any(), any()) }
        verifySuspend(VerifyMode.exactly(0)) {
            arrangement.messageSender.cancelPendingMessage(any(), any())
            arrangement.messageRepository.deleteMessage(any(), any())
            arrangement.messageRepository.markMessageAsDeleted(any(), any())
        }
    }

    @Test
    fun givenSentMessage_whenNetworkDeleteFails_thenDoNotReportSuccessOrDeleteLocally() = runTest {
        val (arrangement, useCase) = Arrangement(testKaliumDispatcher)
            .withCompletedSlowSync()
            .withTextMessage(Message.Status.Sent)
            .withCurrentClientId(SELF_CLIENT_ID)
            .withSelfConversationIds(listOf(SELF_CONVERSATION_ID))
            .arrange()
        everySuspend { arrangement.messageSender.sendMessage(any(), any()) } returns
            Either.Left(NetworkFailure.NoNetworkConnection(null))

        useCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, false).toEither().shouldFail()
        verifySuspend(VerifyMode.exactly(0)) {
            arrangement.messageRepository.deleteMessage(any(), any())
            arrangement.messageRepository.markMessageAsDeleted(any(), any())
        }
    }

    @Test
    fun givenPendingMessage_whenLocalDeleteFails_thenPropagateStorageFailure() = runTest {
        val (arrangement, useCase) = Arrangement(testKaliumDispatcher)
            .withCompletedSlowSync()
            .withOwnPendingMessage()
            .arrange()
        everySuspend { arrangement.messageSender.cancelPendingMessage(any(), any()) } returns Either.Left(StorageFailure.DataNotFound)

        useCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, false).toEither().shouldFail()
        verifySuspend(VerifyMode.exactly(0)) { arrangement.messageSender.sendMessage(any(), any()) }
    }

    @Test
    fun givenOwnPendingMessage_whenDeletingForMe_thenRemoveFromQueueWithoutNetwork() = runTest {
        val (arrangement, useCase) = Arrangement(testKaliumDispatcher)
            .withCompletedSlowSync()
            .withOwnPendingMessage()
            .withMessageRepositoryDeleteMessageSucceed()
            .arrange()

        useCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, false).toEither().shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageSender.cancelPendingMessage(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID)
        }
        verifySuspend(VerifyMode.exactly(0)) {
            arrangement.messageSender.sendMessage(any(), any())
            arrangement.messageRepository.markMessageAsDeleted(any(), any())
        }
    }

    @Test
    fun givenSendingWonRace_whenCancellingPending_thenUseNormalSentMessageDeletion() = runTest {
        val (arrangement, useCase) = Arrangement(testKaliumDispatcher)
            .withCompletedSlowSync()
            .withOwnPendingMessage()
            .withCurrentClientId(SELF_CLIENT_ID)
            .withSelfConversationIds(listOf(SELF_CONVERSATION_ID))
            .withSendMessageSucceed()
            .withMessageRepositoryMarkMessageAsDeletedSucceed()
            .arrange()
        everySuspend { arrangement.messageSender.cancelPendingMessage(any(), any()) } returns Either.Right(false)
        everySuspend { arrangement.messageRepository.getMessageById(any(), any()) } sequentiallyReturns listOf(
            Either.Right(TestMessage.TEXT_MESSAGE.copy(status = Message.Status.Pending, isSelfMessage = true)),
            Either.Right(TestMessage.TEXT_MESSAGE.copy(status = Message.Status.Sent, isSelfMessage = true))
        )

        useCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, false).toEither().shouldSucceed()
        verifySuspend(VerifyMode.exactly(1)) { arrangement.messageSender.sendMessage(any(), any()) }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageRepository.markMessageAsDeleted(TEST_MESSAGE_UUID, TEST_CONVERSATION_ID)
        }
        verifySuspend(VerifyMode.exactly(0)) { arrangement.messageRepository.deleteMessage(any(), any()) }
    }

    @Test
    fun givenOwnPendingMessage_whenDeletingForEveryone_thenRemoveFromQueueWithoutNetwork() = runTest {
        val (arrangement, useCase) = Arrangement(testKaliumDispatcher)
            .withCompletedSlowSync()
            .withOwnPendingMessage()
            .arrange()
        everySuspend { arrangement.messageSender.sendMessage(any(), any()) } returns
            Either.Left(NetworkFailure.NoNetworkConnection(null))

        useCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, true).toEither().shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageSender.cancelPendingMessage(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID)
        }
        verifySuspend(VerifyMode.exactly(0)) {
            arrangement.messageSender.sendMessage(any(), any())
            arrangement.messageRepository.markMessageAsDeleted(any(), any())
        }
    }

    @Test
    fun givenSendingWonRace_whenCancellingPendingForEveryone_thenSendDeleteForEveryoneSignal() = runTest {
        val (arrangement, useCase) = Arrangement(testKaliumDispatcher)
            .withCompletedSlowSync()
            .withOwnPendingMessage()
            .withCurrentClientId(SELF_CLIENT_ID)
            .withSelfConversationIds(listOf(SELF_CONVERSATION_ID))
            .withSendMessageSucceed()
            .withMessageRepositoryMarkMessageAsDeletedSucceed()
            .arrange()
        everySuspend { arrangement.messageSender.cancelPendingMessage(any(), any()) } returns Either.Right(false)
        everySuspend { arrangement.messageRepository.getMessageById(any(), any()) } sequentiallyReturns listOf(
            Either.Right(TestMessage.TEXT_MESSAGE.copy(status = Message.Status.Pending, isSelfMessage = true)),
            Either.Right(TestMessage.TEXT_MESSAGE.copy(status = Message.Status.Sent, isSelfMessage = true))
        )

        useCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, true).toEither().shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageSender.sendMessage(
                matches { message ->
                    message.conversationId == TEST_CONVERSATION_ID && message.content == deletedMessageContent
                },
                any()
            )
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageRepository.markMessageAsDeleted(TEST_MESSAGE_UUID, TEST_CONVERSATION_ID)
        }
    }

    @Test
    fun givenSendingFailedDuringCancellation_whenCancellingPending_thenDeleteFailedMessageLocally() = runTest {
        val (arrangement, useCase) = Arrangement(testKaliumDispatcher)
            .withCompletedSlowSync()
            .withOwnPendingMessage()
            .withMessageRepositoryDeleteMessageSucceed()
            .arrange()
        everySuspend { arrangement.messageSender.cancelPendingMessage(any(), any()) } returns Either.Right(false)
        everySuspend { arrangement.messageRepository.getMessageById(any(), any()) } sequentiallyReturns listOf(
            Either.Right(TestMessage.TEXT_MESSAGE.copy(status = Message.Status.Pending, isSelfMessage = true)),
            Either.Right(TestMessage.TEXT_MESSAGE.copy(status = Message.Status.Failed, isSelfMessage = true))
        )

        useCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, true).toEither().shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageRepository.deleteMessage(TEST_MESSAGE_UUID, TEST_CONVERSATION_ID)
        }
        verifySuspend(VerifyMode.exactly(0)) {
            arrangement.messageSender.sendMessage(any(), any())
            arrangement.messageRepository.markMessageAsDeleted(any(), any())
        }
    }

    @Test
    fun givenASentMessage_WhenDeleteForEveryIsTrue_TheGeneratedMessageShouldBeCorrect() = runTest {
        val deleteForEveryone = true

        val (arrangement, deleteMessageUseCase) = Arrangement(testKaliumDispatcher)
            .withSendMessageSucceed()
            .withSelfUser(TestUser.SELF)
            .withCurrentClientId(SELF_CLIENT_ID)
            .withSelfConversationIds(listOf(SELF_CONVERSATION_ID))
            .withCompletedSlowSync()
            .withMessageRepositoryMarkMessageAsDeletedSucceed()
            .withTextMessage(Message.Status.Sent)
            .arrange()

        deleteMessageUseCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, deleteForEveryone).toEither().shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageSender.sendMessage(
                matches { message ->
                    message.conversationId == TEST_CONVERSATION_ID && message.content == deletedMessageContent
                },
                any()
            )
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageRepository.markMessageAsDeleted(TEST_MESSAGE_UUID, TEST_CONVERSATION_ID)
        }
    }

    @Test
    fun givenANoteInTheMlsSelfConversation_WhenDeleteForEveryoneIsTrue_TheDeleteMessageIsSentOnlyOnce() = runTest {
        val sentMessages = mutableListOf<Message>()
        val (arrangement, deleteMessageUseCase) = Arrangement(testKaliumDispatcher)
            .withSelfUser(TestUser.SELF)
            .withCurrentClientId(SELF_CLIENT_ID)
            .withSelfConversationIds(listOf(SELF_CONVERSATION_ID, MLS_SELF_CONVERSATION_ID))
            .withCompletedSlowSync()
            .withMessageRepositoryMarkMessageAsDeletedSucceed()
            .withTextMessage(Message.Status.Sent)
            .arrange()
        everySuspend { arrangement.messageSender.sendMessage(any(), any()) } calls {
            sentMessages += it.args[0] as Message
            Either.Right(Unit)
        }

        deleteMessageUseCase(MLS_SELF_CONVERSATION_ID, TEST_MESSAGE_UUID, deleteForEveryone = true).toEither().shouldSucceed()

        val sent = sentMessages.single()
        assertEquals(MLS_SELF_CONVERSATION_ID, sent.conversationId)
        assertEquals(deletedMessageContent, sent.content)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageRepository.markMessageAsDeleted(TEST_MESSAGE_UUID, MLS_SELF_CONVERSATION_ID)
        }
    }

    @Test
    fun givenARegularMessage_WhenDeleteForEveryoneIsTrueWithTwoSelfConversations_TheDeleteMessageIsStillSentForEachOfThem() = runTest {
        val (arrangement, deleteMessageUseCase) = Arrangement(testKaliumDispatcher)
            .withSendMessageSucceed()
            .withSelfUser(TestUser.SELF)
            .withCurrentClientId(SELF_CLIENT_ID)
            .withSelfConversationIds(listOf(SELF_CONVERSATION_ID, MLS_SELF_CONVERSATION_ID))
            .withCompletedSlowSync()
            .withMessageRepositoryMarkMessageAsDeletedSucceed()
            .withTextMessage(Message.Status.Sent)
            .arrange()

        deleteMessageUseCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, deleteForEveryone = true).toEither().shouldSucceed()

        verifySuspend(VerifyMode.exactly(2)) {
            arrangement.messageSender.sendMessage(
                matches { message -> message.conversationId == TEST_CONVERSATION_ID && message.content == deletedMessageContent },
                any()
            )
        }
    }

    @Test
    fun givenAFailedMessage_WhenItGetsDeletedForEveryone_TheMessageShouldBeDeleted() = runTest {
        val deleteForEveryone = true
        val (arrangement, deleteMessageUseCase) = Arrangement(testKaliumDispatcher)
            .withSendMessageSucceed()
            .withSelfUser(TestUser.SELF)
            .withCurrentClientId(SELF_CLIENT_ID)
            .withSelfConversationIds(listOf(SELF_CONVERSATION_ID))
            .withCompletedSlowSync()
            .withMessageRepositoryMarkMessageAsDeletedSucceed()
            .withMessageRepositoryDeleteMessageSucceed()
            .withTextMessage(Message.Status.Failed)
            .arrange()

        deleteMessageUseCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, deleteForEveryone).toEither().shouldSucceed()

        verifySuspend(VerifyMode.not) {
            arrangement.messageSender.sendMessage(any(), any())
        }
        verifySuspend(VerifyMode.not) {
            arrangement.messageRepository.markMessageAsDeleted(any(), any())
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageRepository.deleteMessage(TEST_MESSAGE_UUID, TEST_CONVERSATION_ID)
        }
    }

    @Test
    fun givenASentMessage_WhenDeleteForEveryoneIsFalse_TheGeneratedMessageShouldBeDeletedOnlyLocally() = runTest {
        val deleteForEveryone = false
        val (arrangement, deleteMessageUseCase) = Arrangement(testKaliumDispatcher)
            .withSendMessageSucceed()
            .withSelfUser(TestUser.SELF)
            .withCurrentClientId(SELF_CLIENT_ID)
            .withSelfConversationIds(listOf(SELF_CONVERSATION_ID))
            .withCompletedSlowSync()
            .withMessageRepositoryMarkMessageAsDeletedSucceed()
            .withTextMessage(Message.Status.Sent)
            .arrange()

        deleteMessageUseCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, deleteForEveryone).toEither().shouldSucceed()

        val deletedForMeContent = MessageContent.DeleteForMe(
            TEST_MESSAGE_UUID,
            TEST_CONVERSATION_ID
        )

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageSender.sendMessage(
                matches { message ->
                    message.conversationId == SELF_CONVERSATION_ID && message.content == deletedForMeContent
                },
                any()
            )
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageRepository.markMessageAsDeleted(TEST_MESSAGE_UUID, TEST_CONVERSATION_ID)
        }

    }

    @Test
    fun deletingAnOwnedForwardForEveryoneRemovesItsCopyWhileDeleteForMeKeepsTheRemoteFile() = runTest {
        val asset = MESSAGE_ASSET_CONTENT.value.copy(
            remoteData = DUMMY_ASSET_REMOTE_DATA.copy(assetId = "copied-blob", otrKey = ByteArray(32), sha256 = ByteArray(32)),
            preview = null,
        )
        val origin = MessageContent.QuoteReference("source-message", ByteArray(32), false)
        val message = TestMessage.TEXT_MESSAGE.copy(
            content = MessageContent.Forward(MessageContent.Asset(asset), origin),
            senderUserId = TestUser.SELF.id,
            isSelfMessage = true,
            status = Message.Status.Sent,
        )
        for (everyone in listOf(false, true)) {
            val (arrangement, delete) = Arrangement(testKaliumDispatcher)
                .withSendMessageSucceed()
                .withCurrentClientId(SELF_CLIENT_ID)
                .withSelfConversationIds(listOf(SELF_CONVERSATION_ID))
                .withCompletedSlowSync()
                .withMessageRepositoryMarkMessageAsDeletedSucceed()
                .withAssetRepositoryDeleteAssetSucceed()
                .arrange()
            everySuspend { arrangement.messageRepository.getMessageById(any(), any()) } returns Either.Right(message)
            everySuspend { arrangement.assetRepository.deleteMessageFiles(any(), any()) } returns Either.Right(Unit)

            delete(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, everyone).toEither().shouldSucceed()

            verifySuspend {
                arrangement.assetRepository.deleteMessageFiles(message.conversationId, message.id)
            }
            verifySuspend(VerifyMode.exactly(if (everyone) 1 else 0)) {
                arrangement.assetRepository.deleteAsset("copied-blob", asset.remoteData.assetDomain, asset.remoteData.assetToken)
            }
            verifySuspend(VerifyMode.not) { arrangement.assetRepository.deleteAsset(ASSET_ID.value, any(), any()) }
        }
    }

    @Test
    fun givenOriginalAndPreviewShareKeyWithDifferentDomains_whenDeleting_thenDeleteBothRemoteAssets() = runTest {
        val (arrangement, deleteMessageUseCase) = Arrangement(testKaliumDispatcher)
            .withSendMessageSucceed()
            .withSelfUser(TestUser.SELF)
            .withCurrentClientId(SELF_CLIENT_ID)
            .withSelfConversationIds(listOf(SELF_CONVERSATION_ID))
            .withCompletedSlowSync()
            .withMessageRepositoryMarkMessageAsDeletedSucceed()
            .withMessageRepositoryDeleteMessageSucceed()
            .withAssetMessage()
            .withAssetRepositoryDeleteAssetSucceed()
            .arrange()

        deleteMessageUseCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, false).toEither().shouldSucceed()
        val deletedForMeContent = MessageContent.DeleteForMe(
            TEST_MESSAGE_UUID,
            TEST_CONVERSATION_ID
        )

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageSender.sendMessage(
                matches { message ->
                    message.conversationId == SELF_CONVERSATION_ID && message.content == deletedForMeContent
                },
                any()
            )
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.assetRepository.deleteAsset(ASSET_ID.value, ASSET_ID.domain, ASSET_TOKEN)
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.assetRepository.deleteAsset(ASSET_ID.value, "preview.domain", ASSET_TOKEN)
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageRepository.markMessageAsDeleted(TEST_MESSAGE_UUID, TEST_CONVERSATION_ID)
        }
    }

    @Test
    fun givenOriginalAndPreviewShareRemoteIdentity_whenDeleting_thenDeleteRemoteAssetOnce() = runTest {
        verifyRemoteDeletionDeduplicates(ASSET_ID.domain, ASSET_ID.domain)
    }

    @Test
    fun givenOriginalAndPreviewHaveMissingAndEmptyDomains_whenDeleting_thenDeleteRemoteAssetOnce() = runTest {
        verifyRemoteDeletionDeduplicates(null, "")
    }

    private suspend fun kotlinx.coroutines.CoroutineScope.verifyRemoteDeletionDeduplicates(originalDomain: String?, previewDomain: String?) {
        val content = MESSAGE_ASSET_CONTENT.value.copy(
            remoteData = DUMMY_ASSET_REMOTE_DATA.copy(assetDomain = originalDomain),
            preview = MESSAGE_ASSET_CONTENT.value.preview!!.copy(
                remoteData = DUMMY_ASSET_REMOTE_DATA.copy(assetDomain = previewDomain, assetToken = "preview-token"),
            ),
        )
        val (arrangement, deleteMessageUseCase) = Arrangement(testKaliumDispatcher)
            .withSendMessageSucceed()
            .withSelfUser(TestUser.SELF)
            .withCurrentClientId(SELF_CLIENT_ID)
            .withSelfConversationIds(listOf(SELF_CONVERSATION_ID))
            .withCompletedSlowSync()
            .withMessageRepositoryMarkMessageAsDeletedSucceed()
            .withAssetMessage(MessageContent.Asset(content))
            .withAssetRepositoryDeleteAssetSucceed()
            .arrange()

        deleteMessageUseCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, false).toEither().shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.assetRepository.deleteAsset(ASSET_ID.value, originalDomain, ASSET_TOKEN)
        }
        verifySuspend(VerifyMode.exactly(0)) { arrangement.assetRepository.deleteAsset(any(), any(), any()) }
    }

    @Test
    fun givenAEphemeralSentMessage_WhenDeleteForEveryIsTrue_TheGeneratedMessageShouldBeCorrect() = runTest {
        val deleteForEveryone = true

        val (arrangement, deleteMessageUseCase) = Arrangement(testKaliumDispatcher)
            .withSendMessageSucceed()
            .withSelfUser(TestUser.SELF)
            .withCurrentClientId(SELF_CLIENT_ID)
            .withSelfConversationIds(listOf(SELF_CONVERSATION_ID))
            .withCompletedSlowSync()
            .withMessageRepositoryDeletionSucceed()
            .withTextMessage(
                Message.Status.Sent,
                expirationData = Message.ExpirationData(
                    expireAfter = 10.seconds,
                    selfDeletionStatus = Message.ExpirationData.SelfDeletionStatus.NotStarted
                )
            )
            .arrange()

        deleteMessageUseCase(TEST_CONVERSATION_ID, TEST_MESSAGE_UUID, deleteForEveryone).toEither().shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageSender.sendMessage(
                matches { message ->
                    message.conversationId == TEST_CONVERSATION_ID && message.content == deletedMessageContent
                },
                any()
            )
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.messageRepository.deleteMessage(TEST_MESSAGE_UUID, TEST_CONVERSATION_ID)
        }
    }

    private class Arrangement(var dispatcher: KaliumDispatcher = TestKaliumDispatcher) {

        val currentClientIdProvider: CurrentClientIdProvider = mock<CurrentClientIdProvider>(mode = MockMode.autoUnit)
        val messageRepository: MessageRepository = mock<MessageRepository>(mode = MockMode.autoUnit)
        val userRepository: UserRepository = mock<UserRepository>(mode = MockMode.autoUnit)
        val slowSyncRepository = mock<SlowSyncRepository>(mode = MockMode.autoUnit)
        val messageSender: MessageSender = mock<MessageSender>(mode = MockMode.autoUnit)
        val assetRepository: AssetRepository = mock<AssetRepository>(mode = MockMode.autoUnit)
        val selfConversationIdProvider: SelfConversationIdProvider = mock<SelfConversationIdProvider>(mode = MockMode.autoUnit)
        val deleteCellAssets: DeleteMessageAttachmentsUseCase = mock<DeleteMessageAttachmentsUseCase>(mode = MockMode.autoUnit)

        val completeStateFlow = MutableStateFlow<SlowSyncStatus>(SlowSyncStatus.Complete).asStateFlow()

        fun arrange() = this to DeleteMessageUseCase(
            messageRepository,
            assetRepository,
            slowSyncRepository,
            messageSender,
            TestUser.SELF.id,
            currentClientIdProvider,
            selfConversationIdProvider,
            deleteCellAssets,
            dispatcher
        )

        suspend fun withSendMessageSucceed() = apply {
            everySuspend {
                messageSender.sendMessage(any(), any())
            } returns Either.Right(Unit)
        }

        suspend fun withSelfUser(selfUser: SelfUser) = apply {
            everySuspend {
                userRepository.observeSelfUser()
            } returns flowOf(selfUser)
        }

        suspend fun withCurrentClientId(clientId: ClientId) = apply {
            everySuspend {
                currentClientIdProvider.invoke()
            } returns Either.Right(clientId)
        }

        fun withCompletedSlowSync() = apply {
            every {
                slowSyncRepository.slowSyncStatus
            } returns completeStateFlow
        }

        suspend fun withMessageRepositoryMarkMessageAsDeletedSucceed() = apply {
            everySuspend {
                messageRepository.markMessageAsDeleted(any(), any())
            } returns Either.Right(Unit)
        }

        suspend fun withMessageRepositoryDeletionSucceed() = apply {
            everySuspend {
                messageRepository.deleteMessage(any(), any())
            } returns Either.Right(Unit)
        }

        suspend fun withMessageRepositoryDeleteMessageSucceed() = apply {
            everySuspend {
                messageRepository.deleteMessage(any(), any())
            } returns Either.Right(Unit)
        }

        suspend fun withOwnPendingMessage() = apply {
            everySuspend { messageSender.cancelPendingMessage(any(), any()) } returns Either.Right(true)
            everySuspend {
                messageRepository.getMessageById(any(), any())
            } returns Either.Right(TestMessage.TEXT_MESSAGE.copy(status = Message.Status.Pending, isSelfMessage = true))
        }

        suspend fun withTextMessage(status: Message.Status, expirationData: Message.ExpirationData? = null) = apply {
            everySuspend {
                messageRepository.getMessageById(any(), any())
            } returns Either.Right(TestMessage.TEXT_MESSAGE.copy(status = status, expirationData = expirationData))
        }

        suspend fun withAssetMessage(content: MessageContent.Asset = MESSAGE_ASSET_CONTENT) = apply {
            everySuspend {
                messageRepository.getMessageById(any(), any())
            } returns Either.Right(TestMessage.TEXT_MESSAGE.copy(content = content))
        }

        suspend fun withAssetRepositoryDeleteAssetSucceed() = apply {
            everySuspend {
                assetRepository.deleteAsset(any(), any(), any())
            } returns Either.Right(Unit)
        }

        suspend fun withSelfConversationIds(conversationIds: List<ConversationId>) = apply {
            everySuspend {
                selfConversationIdProvider.invoke()
            } returns Either.Right(conversationIds)
        }

    }

    companion object {
        val TEST_CONVERSATION_ID = MockConversation.ID
        val SELF_CONVERSATION_ID = MockConversation.self(teamId = TestTeam.TEAM_ID).id
        val MLS_SELF_CONVERSATION_ID = ConversationId("mls-self-conversation", "domain")
        const val TEST_MESSAGE_UUID = "messageUuid"
        val SELF_CLIENT_ID: ClientId = ClientId("client_self")
        val deletedMessageContent = MessageContent.DeleteMessage(TEST_MESSAGE_UUID)
        val ASSET_ID = AssetId("asset-id", "some-asset-domain.com")
        const val ASSET_TOKEN = "==some-asset-token"
        private val DUMMY_ASSET_REMOTE_DATA = AssetContent.RemoteData(
            otrKey = ByteArray(0),
            sha256 = ByteArray(16),
            assetId = ASSET_ID.value,
            assetToken = ASSET_TOKEN,
            assetDomain = ASSET_ID.domain,
            encryptionAlgorithm = MessageEncryptionAlgorithm.AES_GCM
        )
        val MESSAGE_ASSET_CONTENT = MessageContent.Asset(
            AssetContent(
                remoteData = DUMMY_ASSET_REMOTE_DATA,
                preview = AssetContent.Preview(
                    "image/jpeg", 123, 64, 48, DUMMY_ASSET_REMOTE_DATA.copy(assetDomain = "preview.domain")
                ),
                sizeInBytes = 0,
                mimeType = "image/jpeg"
            ),
        )
    }
}
