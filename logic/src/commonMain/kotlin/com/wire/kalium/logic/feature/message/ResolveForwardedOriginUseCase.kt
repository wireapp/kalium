/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.logic.feature.message

import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.util.MessageContentEncoder
import com.wire.kalium.util.KaliumDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** Resolves sender-supplied forwarding metadata using the current account's local history. */
public class ResolveForwardedOriginUseCase internal constructor(
    private val messageRepository: MessageRepository,
    private val messageContentEncoder: MessageContentEncoder,
    private val dispatcher: KaliumDispatcher,
) {
    public suspend operator fun invoke(originalMessageId: String, sha256: ByteArray): Result =
        observe(originalMessageId, sha256).first()

    public fun observe(originalMessageId: String, sha256: ByteArray): Flow<Result> {
        if (!ORIGINAL_ID.matches(originalMessageId) || sha256.size != SHA256_SIZE_BYTES) {
            return flowOf(Result.Unavailable)
        }
        val digest = sha256.copyOf()
        return messageRepository.observeForwardOriginCandidates(originalMessageId)
            .map { result -> resolve(originalMessageId, digest, result.getOrNull().orEmpty()) }
            .distinctUntilChanged()
            .flowOn(dispatcher.io)
    }

    private fun resolve(originalId: String, digest: ByteArray, candidates: List<Message>): Result {
        if (candidates.size > MAX_CANDIDATES) return Result.Unavailable

        val regular = candidates.filterIsInstance<Message.Regular>()
        val matches = regular.filter { message ->
            message.id == originalId &&
                messageContentEncoder.encodeMessageContent(message.date, message.content)
                    ?.sha256Digest?.contentEquals(digest) == true
        }
        return when (matches.size) {
            0 -> regular.filter { it.id != originalId }.singleOrNull()
                ?.let { Result.Navigable(it.conversationId, it.id) } ?: Result.Unavailable
            1 -> matches.single().let { Result.Verified(it.conversationId, it.id) }
            else -> Result.Unavailable
        }
    }

    public sealed interface Result {
        public sealed interface Target : Result {
            public val conversationId: ConversationId
            public val messageId: String
        }

        public data class Verified(override val conversationId: ConversationId, override val messageId: String) : Target
        public data class Navigable(override val conversationId: ConversationId, override val messageId: String) : Target
        public data object Unavailable : Result
    }

    private companion object {
        const val SHA256_SIZE_BYTES = 32
        // The DAO reads one extra row to detect overflow.
        const val MAX_CANDIDATES = 64
        val ORIGINAL_ID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    }
}
