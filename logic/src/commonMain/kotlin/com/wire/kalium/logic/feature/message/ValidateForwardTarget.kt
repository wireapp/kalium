/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.logic.feature.message

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.map
import com.wire.kalium.logic.data.conversation.ConversationDetails
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.InteractionAvailability
import com.wire.kalium.logic.data.conversation.interactionAvailability
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.hasValidRemoteData
import com.wire.kalium.logic.feature.message.ForwardMessageResult.Rejection
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveSelfDeletionTimerSettingsForConversationUseCase
import kotlinx.coroutines.flow.first

/** Checks destination policy both before persistence and before encrypting a queued copy. */
internal class ValidateForwardTarget(
    private val conversations: ConversationRepository,
    private val selfTeamId: SelfTeamIdProvider,
    private val selfDeletionTimer: ObserveSelfDeletionTimerSettingsForConversationUseCase,
    private val drivePermissionsEnabled: Boolean,
) {
    @Suppress("ReturnCount")
    suspend operator fun invoke(conversationId: ConversationId): Either<CoreFailure, ForwardTarget> {
        val target = when (val result = conversations.observeConversationDetailsById(conversationId).first()) {
            is Either.Left -> return if (result.value == StorageFailure.DataNotFound) {
                Either.Right(ForwardTarget.Rejected(Rejection.TARGET_UNAVAILABLE))
            } else {
                result
            }

            is Either.Right -> result.value
        }
        if (target.interactionAvailability() != InteractionAvailability.ENABLED) {
            return Either.Right(ForwardTarget.Rejected(Rejection.TARGET_CANNOT_POST))
        }
        if (selfDeletionTimer(conversationId, true).first().duration != null) {
            return Either.Right(ForwardTarget.Rejected(Rejection.TARGET_REQUIRES_SELF_DELETION))
        }
        if (drivePermissionsEnabled && target is ConversationDetails.Group && target.wireCell != null) {
            return selfTeamId().map { teamId ->
                if (target.conversation.teamId == teamId) ForwardTarget.Allowed(target)
                else ForwardTarget.Rejected(Rejection.TARGET_CANNOT_POST)
            }
        }
        return Either.Right(ForwardTarget.Allowed(target))
    }

    suspend fun prepareForDelivery(message: Message.Sendable): Either<CoreFailure, Message.Sendable> {
        val content = message.content as? MessageContent.Forward ?: return Either.Right(message)
        val validBody = when (val body = content.body) {
            is MessageContent.Text -> body.value.isNotEmpty()
            is MessageContent.Asset -> body.value.hasValidRemoteData()
            else -> false
        }
        if (!validBody || message.expirationData != null) {
            return Either.Left(CoreFailure.Unknown(IllegalStateException("Unsupported outgoing forward")))
        }

        return when (val eligibility = invoke(message.conversationId)) {
            is Either.Left -> eligibility
            is Either.Right -> when (val target = eligibility.value) {
                is ForwardTarget.Allowed -> Either.Right(message)
                is ForwardTarget.Rejected -> Either.Left(CoreFailure.Unknown(IllegalStateException(target.reason.name)))
            }
        }
    }
}

internal sealed interface ForwardTarget {
    data class Allowed(val details: ConversationDetails) : ForwardTarget
    data class Rejected(val reason: Rejection) : ForwardTarget
}
