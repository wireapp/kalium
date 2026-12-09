/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.logic.feature.message

import app.cash.turbine.test
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.fakes.FakeMessageRepository
import com.wire.kalium.logic.feature.message.ResolveForwardedOriginUseCase.Result
import com.wire.kalium.logic.framework.TestMessage
import com.wire.kalium.logic.test_util.testKaliumDispatcher
import com.wire.kalium.logic.util.MessageContentEncoder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class ResolveForwardedOriginUseCaseTest {
    private val source = TestMessage.TEXT_MESSAGE.copy(
        id = "683689e9-e48f-4ac7-a99b-6e59eab116af",
        status = Message.Status.Sent,
    )
    private val otherConversation = ConversationId("other", source.conversationId.domain)
    private val encoder = MessageContentEncoder()
    private val hash = requireNotNull(encoder.encodeMessageContent(source.date, source.content)).sha256Digest
    private val candidates = MutableStateFlow<Either<StorageFailure, List<Message>>>(Either.Right(emptyList()))

    @Test
    fun matchesTheQuoteHashUsingTheCandidateDate() = runTest {
        val other = source.copy(conversationId = otherConversation, date = source.date + 2.seconds)
        val resolve = resolver()
        candidates.value = Either.Right(listOf(other, source))
        assertEquals(Result.Verified(source.conversationId, source.id), resolve(source.id, hash))
        candidates.value = Either.Right(listOf(other))
        assertEquals(Result.Unavailable, resolve(source.id, hash))
    }

    @Test
    fun usesTheLatestEditWhenItIsTheOnlyAliasTarget() = runTest {
        val edited = source.copy(id = "edited", content = MessageContent.Text("changed"))
        val unrelated = source.copy(conversationId = otherConversation, content = MessageContent.Text("different"))
        val resolve = resolver()
        candidates.value = Either.Right(listOf(unrelated, edited))
        assertEquals(Result.Navigable(source.conversationId, edited.id), resolve(source.id, hash))
        candidates.value = Either.Right(listOf(edited, edited.copy(conversationId = otherConversation)))
        assertEquals(Result.Unavailable, resolve(source.id, hash))
    }

    @Test
    fun rejectsAmbiguousDirectMatchesAndOverflowEvenWhenAnAliasExists() = runTest {
        val resolve = resolver()
        val alias = source.copy(id = "edited")
        candidates.value = Either.Right(listOf(source, source.copy(conversationId = otherConversation), alias))
        assertEquals(Result.Unavailable, resolve(source.id, hash))
        candidates.value = Either.Right(List(65) { source.copy(conversationId = ConversationId("candidate-$it", "wire.com")) })
        assertEquals(Result.Unavailable, resolve(source.id, hash))
    }

    @Test
    fun reflectsLossOfHistoryAndRejectsMalformedOrigin() = runTest {
        val resolve = resolver()
        candidates.value = Either.Right(listOf(source))
        assertEquals(Result.Unavailable, resolve("invalid", hash))
        assertEquals(Result.Unavailable, resolve(source.id, ByteArray(31)))
        resolve.observe(source.id, hash).test {
            assertEquals(Result.Verified(source.conversationId, source.id), awaitItem())
            candidates.value = Either.Right(emptyList())
            assertEquals(Result.Unavailable, awaitItem())
        }
    }

    private fun TestScope.resolver() = ResolveForwardedOriginUseCase(
        messageRepository = object : FakeMessageRepository() {
            override fun observeForwardOriginCandidates(originalId: String): Flow<Either<StorageFailure, List<Message>>> = candidates
        },
        messageContentEncoder = encoder,
        dispatcher = StandardTestDispatcher(testScheduler).testKaliumDispatcher(),
    )
}
