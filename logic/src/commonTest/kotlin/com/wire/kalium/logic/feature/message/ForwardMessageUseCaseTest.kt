/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.logic.feature.message

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.user.ConnectionState
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationDetails
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.message.AssetContent
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.data.message.SelfDeletionTimer
import com.wire.kalium.logic.data.message.linkpreview.MessageLinkPreview
import com.wire.kalium.logic.data.message.mention.MessageMention
import com.wire.kalium.logic.data.properties.UserPropertyRepository
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.data.sync.SlowSyncStatus
import com.wire.kalium.logic.feature.message.ForwardMessageResult.Rejection
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveSelfDeletionTimerSettingsForConversationUseCase
import com.wire.kalium.logic.framework.TestClient
import com.wire.kalium.logic.framework.TestConversationDetails
import com.wire.kalium.logic.framework.TestMessage
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.test_util.testKaliumDispatcher
import com.wire.kalium.logic.util.MessageContentEncoder
import com.wire.kalium.messaging.sending.MessageSendFailureHandler
import com.wire.kalium.messaging.sending.MessageSender
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class ForwardMessageUseCaseTest {
    @Test
    fun copiesLatestEditedTextAndKeepsOnlyValidDisplayMentions() = runTest {
        val arrangement = Arrangement(this)
        val everyone = MessageMention(3, 9, userId = null, isSelfMention = true)
        val text = MessageContent.Text(
            value = "😀 @everyone",
            linkPreviews = listOf(MessageLinkPreview("https://example.com", 0)),
            mentions = listOf(everyone, everyone.copy(start = 1, length = 1), everyone.copy(length = Int.MAX_VALUE)),
            quotedMessageReference = MessageContent.QuoteReference("quoted", null, false),
        )
        val source = SOURCE.copy(content = text, editStatus = Message.EditStatus.Edited(SOURCE.date))
        arrangement.source(Either.Right(source))

        val result = assertIs<ForwardMessageResult.Sent>(arrangement.forward())

        val stored = assertNotNull(arrangement.stored)
        val forward = assertIs<MessageContent.Forward>(stored.content)
        assertEquals(stored.id, result.messageId)
        assertNotEquals(source.id, stored.id)
        assertEquals(TARGET.conversation.id, stored.conversationId)
        assertTrue(stored.expectsReadConfirmation)
        assertNull(stored.expirationData)
        assertEquals(MessageContent.Text(text.value), forward.body)
        assertEquals(listOf(everyone), forward.displayMentions)
        assertEquals(source.id, forward.origin?.quotedMessageId)
        assertContentEquals(
            MessageContentEncoder().encodeMessageContent(source.date, source.content)?.sha256Digest,
            forward.origin?.quotedMessageSha256,
        )
        verifySuspend { arrangement.sender.sendMessageWithOutcome(stored, any()) }
    }

    @Test
    fun forwardingAnExistingForwardRetainsItsFirstOriginOrItsAbsence() = runTest {
        val arrangement = Arrangement(this)
        val origin = MessageContent.QuoteReference("683689e9-e48f-4ac7-a99b-6e59eab116af", ByteArray(32), false)
        val displayMention = MessageMention(0, 9, userId = null, isSelfMention = true)
        for (firstOrigin in listOf(origin, null)) {
            val forward = MessageContent.Forward(MessageContent.Text("@everyone"), firstOrigin, listOf(displayMention))
            arrangement.source(Either.Right(SOURCE.copy(content = forward)))

            assertIs<ForwardMessageResult.Sent>(arrangement.forward())
            assertEquals(forward, arrangement.stored?.content)
        }
    }

    @Test
    fun rejectsMissingAndIneligibleSourcesBeforePersisting() = runTest {
        val arrangement = Arrangement(this)
        arrangement.source(Either.Left(StorageFailure.DataNotFound))
        assertEquals(ForwardMessageResult.Rejected(Rejection.SOURCE_UNAVAILABLE), arrangement.forward())
        for (source in listOf(
            SOURCE.copy(status = Message.Status.Pending),
            SOURCE.copy(status = Message.Status.Failed),
            SOURCE.copy(visibility = Message.Visibility.DELETED),
            SOURCE.copy(visibility = Message.Visibility.HIDDEN),
            SOURCE.copy(expirationData = Message.ExpirationData(30.seconds)),
            SOURCE.copy(content = MessageContent.Text("")),
            TestMessage.assetMessage().copy(status = Message.Status.Sent),
        )) {
            arrangement.source(Either.Right(source))
            assertEquals(ForwardMessageResult.Rejected(Rejection.SOURCE_NOT_FORWARDABLE), arrangement.forward())
        }
        verifySuspend(VerifyMode.not) { arrangement.persist(any()) }
    }

    @Test
    fun rejectsIneligibleTargetsBeforePersistingAndRechecksPendingCopies() = runTest {
        val arrangement = Arrangement(this)
        assertEquals(
            ForwardMessageResult.Rejected(Rejection.SAME_CONVERSATION),
            arrangement.useCase(SOURCE.conversationId, SOURCE.id, SOURCE.conversationId),
        )
        arrangement.missingTarget()
        assertEquals(ForwardMessageResult.Rejected(Rejection.TARGET_UNAVAILABLE), arrangement.forward())
        val oneOnOne = TestConversationDetails.CONVERSATION_ONE_ONE
        arrangement.target(oneOnOne.copy(otherUser = oneOnOne.otherUser.copy(connectionStatus = ConnectionState.BLOCKED)))
        assertEquals(ForwardMessageResult.Rejected(Rejection.TARGET_CANNOT_POST), arrangement.forward())
        arrangement.target(
            oneOnOne.copy(conversation = oneOnOne.conversation.copy(legalHoldStatus = Conversation.LegalHoldStatus.DEGRADED))
        )
        assertEquals(ForwardMessageResult.Rejected(Rejection.TARGET_CANNOT_POST), arrangement.forward())
        arrangement.target(TARGET.copy(isSelfUserMember = false))
        assertEquals(ForwardMessageResult.Rejected(Rejection.TARGET_CANNOT_POST), arrangement.forward())
        arrangement.target(TARGET.copy(wireCell = "other-team-drive"))
        assertEquals(ForwardMessageResult.Rejected(Rejection.TARGET_CANNOT_POST), arrangement.forward())
        arrangement.target(TARGET)
        arrangement.timer.value = SelfDeletionTimer.Enforced.ByGroup(30.seconds)
        assertEquals(ForwardMessageResult.Rejected(Rejection.TARGET_REQUIRES_SELF_DELETION), arrangement.forward())
        assertIs<Either.Left<CoreFailure>>(
            arrangement.targetValidator.prepareForDelivery(
                SOURCE.copy(
                    conversationId = TARGET.conversation.id,
                    status = Message.Status.Pending,
                    content = MessageContent.Forward(TestMessage.TEXT_CONTENT, null),
                )
            )
        )
        verifySuspend(VerifyMode.not) { arrangement.persist(any()) }
    }

    @Test
    fun forwardsStandaloneAssetsAndKeepsTheFirstOriginWhenForwardingAgain() = runTest {
        val arrangement = Arrangement(this)
        val asset = TestMessage.ASSET_CONTENT.value.let { incomplete ->
            MessageContent.Asset(
                incomplete.copy(
                    name = "report.pdf",
                    mimeType = "application/pdf",
                    remoteData = incomplete.remoteData.copy(assetId = "source-blob", otrKey = ByteArray(32), sha256 = ByteArray(32)),
                )
            )
        }
        val originalOrigin = MessageContent.QuoteReference(
            SOURCE.id, MessageContentEncoder().encodeMessageContent(SOURCE.date, asset)?.sha256Digest, false,
        )
        val sources = listOf(asset, MessageContent.Forward(asset, originalOrigin))
        sources.forEach { content ->
            val source = SOURCE.copy(content = content)
            arrangement.source(Either.Right(source))
            arrangement.sendAsset = { actualSource, actualAsset, actualOrigin, target, receipts ->
                assertEquals(source, actualSource)
                assertEquals(asset.value, actualAsset)
                assertEquals(originalOrigin, actualOrigin)
                assertEquals(TARGET.conversation.id, target)
                assertEquals(true, receipts)
                ForwardMessageResult.Sent("copy")
            }

            assertEquals(ForwardMessageResult.Sent("copy"), arrangement.forward())
        }
        verifySuspend(VerifyMode.not) { arrangement.persist(any()) }
    }

    @Test
    fun persistenceFailureReturnsWithoutSending() = runTest {
        val arrangement = Arrangement(this)
        everySuspend { arrangement.persist(any()) } returns Either.Left(StorageFailure.DataNotFound)

        assertEquals(ForwardMessageResult.Failed(StorageFailure.DataNotFound), arrangement.forward())
        verifySuspend(VerifyMode.not) { arrangement.sender.sendMessageWithOutcome(any(), any()) }
    }

    @Test
    fun deliveryFailuresRetainPersistedIdentityAndOnlyOfflineIsQueued() = runTest {
        val arrangement = Arrangement(this)
        val offline = NetworkFailure.NoNetworkConnection(null)
        everySuspend { arrangement.sender.sendMessageWithOutcome(any(), any()) } returns Either.Left(offline)
        val queued = assertIs<ForwardMessageResult.Queued>(arrangement.forward())
        assertEquals(arrangement.stored?.id, queued.messageId)
        verifySuspend {
            arrangement.failureHandler.handleFailureAndUpdateMessageStatus(
                offline, TARGET.conversation.id, queued.messageId, "Forward", true,
            )
        }

        everySuspend { arrangement.sender.sendMessageWithOutcome(any(), any()) } returns Either.Left(StorageFailure.DataNotFound)
        val failed = assertIs<ForwardMessageResult.Failed>(arrangement.forward())
        assertEquals(ForwardMessageResult.Failed(StorageFailure.DataNotFound, arrangement.stored?.id), failed)
    }

    private class Arrangement(scope: TestScope) {
        private val messages = mock<MessageRepository>()
        private val conversations = mock<ConversationRepository>()
        private val slowSync = mock<SlowSyncRepository>()
        val persist = mock<PersistMessageUseCase>()
        val sender = mock<MessageSender>()
        val failureHandler = mock<MessageSendFailureHandler>(MockMode.autoUnit)
        var stored: Message.Regular? = null
            private set
        val timer = MutableStateFlow<SelfDeletionTimer>(SelfDeletionTimer.Disabled)
        val targetValidator = ValidateForwardTarget(
            conversations,
            selfTeamId = { Either.Right(null) },
            selfDeletionTimer = object : ObserveSelfDeletionTimerSettingsForConversationUseCase {
                override suspend fun invoke(
                    conversationId: ConversationId,
                    considerSelfUserSettings: Boolean,
                ) = timer
            },
            drivePermissionsEnabled = true,
        )
        var sendAsset: suspend (Message.Regular, AssetContent, MessageContent.QuoteReference?, ConversationId, Boolean) -> ForwardMessageResult =
            { _, _, _, _, _ -> error("Unexpected asset forward") }
        val useCase = ForwardMessageUseCase(
            messages,
            targetValidator,
            MessageContentEncoder(),
            persist,
            TestUser.SELF.id,
            CurrentClientIdProvider { Either.Right(TestClient.CLIENT_ID) },
            slowSync,
            mock<UserPropertyRepository>(),
            sender,
            failureHandler,
            StandardTestDispatcher(scope.testScheduler).testKaliumDispatcher(),
            scope.backgroundScope,
            { source, asset, origin, target, receipts -> sendAsset(source, asset, origin, target, receipts) },
        )

        init {
            every { slowSync.slowSyncStatus } returns MutableStateFlow(SlowSyncStatus.Complete)
            everySuspend { persist(any()) } calls {
                stored = it.args[0] as Message.Regular
                Either.Right(Unit)
            }
            everySuspend { sender.sendMessageWithOutcome(any(), any()) } returns Either.Right(true)
            source(Either.Right(SOURCE))
            target(TARGET)
        }

        fun source(result: Either<StorageFailure, Message>) {
            everySuspend { messages.getMessageById(SOURCE.conversationId, SOURCE.id) } returns result
        }

        fun missingTarget() {
            everySuspend { conversations.observeConversationDetailsById(TARGET.conversation.id) } returns
                flowOf(Either.Left(StorageFailure.DataNotFound))
        }

        fun target(details: ConversationDetails) {
            everySuspend { conversations.observeConversationDetailsById(TARGET.conversation.id) } returns flowOf(Either.Right(details))
        }

        suspend fun forward() = useCase(SOURCE.conversationId, SOURCE.id, TARGET.conversation.id)
    }

    private companion object {
        val SOURCE = TestMessage.TEXT_MESSAGE.copy(id = "e38bbeda-6e54-46c7-bbe2-b8cf215123bd", status = Message.Status.Sent)
        val TARGET = ConversationDetails.Group.Regular(
            conversation = MockConversation.group(id = MockConversation.id(2)).copy(receiptMode = Conversation.ReceiptMode.ENABLED),
            isSelfUserMember = true,
            selfRole = Conversation.Member.Role.Member,
        )
    }
}
