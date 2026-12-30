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

package com.wire.kalium.logic.sync.receiver.conversation

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.error.wrapStorageRequest
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.getOrElse
import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.cryptography.CryptoTransactionContext
import com.wire.kalium.logic.data.call.CALL_SUBCONVERSATION_ID
import com.wire.kalium.logic.data.client.wrapInMLSContext
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.conversation.WipeSubconversationUseCase
import com.wire.kalium.logic.data.event.Event
import com.wire.kalium.logic.data.event.MemberLeaveReason
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.meeting.MeetingRepository
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.data.notification.LocalNotification
import com.wire.kalium.logic.data.notification.NotificationEventsManager
import com.wire.kalium.logic.data.notification.toLocalNotificationMessageAuthor
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.call.usecase.UpdateConversationClientsForCurrentCallUseCase
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldHandler
import com.wire.kalium.logic.util.createEventProcessingLogger
import com.wire.kalium.persistence.dao.member.MemberDAO
import kotlinx.coroutines.flow.firstOrNull

internal interface MemberLeaveEventHandler {
    suspend fun handle(
        transactionContext: CryptoTransactionContext,
        event: Event.Conversation.MemberLeave
    ): Either<CoreFailure, Unit>
}

@Suppress("LongParameterList")
internal class MemberLeaveEventHandlerImpl(
    private val memberDAO: MemberDAO,
    private val userRepository: UserRepository,
    private val conversationRepository: ConversationRepository,
    private val persistMessage: PersistMessageUseCase,
    private val updateConversationClientsForCurrentCall: Lazy<UpdateConversationClientsForCurrentCallUseCase>,
    private val legalHoldHandler: LegalHoldHandler,
    private val selfTeamIdProvider: SelfTeamIdProvider,
    private val mlsConversationRepository: MLSConversationRepository,
    private val wipeSubconversation: WipeSubconversationUseCase,
    private val meetingRepository: MeetingRepository,
    private val notificationEventsManager: NotificationEventsManager,
    private val selfUserId: UserId,
) : MemberLeaveEventHandler {

    @Suppress("ReturnCount")
    override suspend fun handle(
        transactionContext: CryptoTransactionContext,
        event: Event.Conversation.MemberLeave
    ): Either<CoreFailure, Unit> {
        val eventLogger = kaliumLogger.createEventProcessingLogger(event)
        if (event.reason == MemberLeaveReason.UserDeleted && selfUserId !in event.removedList) {
            when (val result = conversationRepository.getConversationById(event.conversationId)) {
                is Either.Left -> if (result.value != StorageFailure.DataNotFound) return result
                is Either.Right -> if (result.value.type == Conversation.Type.OneOnOne &&
                    result.value.protocol is Conversation.ProtocolInfo.MLSCapable
                ) {
                    // Keep the known peer mapping for the deleted chat's history.
                    return userRepository.markAsDeleted(event.removedList)
                        .onSuccess { updateConversationClientsForCurrentCall.value(event.conversationId) }
                        .onSuccess { eventLogger.logSuccess() }
                        .onFailure { eventLogger.logFailure(it) }
                }
            }
        }
        if (event.reason == MemberLeaveReason.UserDeleted) {
            userRepository.markAsDeleted(event.removedList)
        }
        return deleteMembers(event.removedList, event.conversationId)
            .onSuccess {
                updateConversationClientsForCurrentCall.value(event.conversationId)
            }
            .onSuccess {
                wipeMLSConversationIfNeeded(transactionContext, event)
            }
            .onSuccess {
                // fetch required unknown users that haven't been persisted during slow sync, e.g. from another team
                // and keep them to properly show this member-leave message
                userRepository.fetchUsersIfUnknownByIds(event.removedList.toSet())
            }.flatMap { numberOfUsersDeleted ->

                if (numberOfUsersDeleted <= 0) {
                    return@flatMap Either.Right(Unit)
                }

                resolveMessageContent(event).let { content ->
                    event.memberRemovedMessage(content).let {
                        persistMessage(it)
                        Either.Right(Unit)
                    }
                }
                legalHoldHandler.handleConversationMembersChanged(event.conversationId)
            }
            .flatMap { deleteMeetingsIfNeeded(event) }
            .onSuccess {
                eventLogger.logSuccess()
            }.onFailure {
                eventLogger.logFailure(it)
            }
    }

    private suspend fun resolveMessageContent(event: Event.Conversation.MemberLeave): MessageContent.System {
        return when (event.reason) {
            MemberLeaveReason.Left,
            MemberLeaveReason.Removed -> memberRemovalContent(event.reason, event.removedList, false)

            MemberLeaveReason.UserDeleted -> handleUserDeleted(event)
        }
    }

    private suspend fun handleUserDeleted(event: Event.Conversation.MemberLeave): MessageContent.System {
        val teamId = selfTeamIdProvider().getOrNull()

        return when {
            teamId == null -> memberRemovalContent(event.reason, event.removedList, false)
            userRepository.isAtLeastOneUserATeamMember(
                event.removedList,
                teamId
            ).getOrElse(false) -> memberRemovalContent(event.reason, event.removedList, true)

            else -> memberRemovalContent(event.reason, event.removedList, false)
        }
    }

    private suspend fun wipeMLSConversationIfNeeded(transactionContext: CryptoTransactionContext, event: Event.Conversation.MemberLeave) {
        val isSelfUserNoLongerMember = selfUserId in event.removedList
        if (!isSelfUserNoLongerMember) return

        conversationRepository.getConversationProtocolInfo(event.conversationId).flatMap { protocolInfo ->
            if (protocolInfo is Conversation.ProtocolInfo.MLSCapable) {
                // A call that did not end properly leaves its own group behind. Its pending proposals can't be committed
                // any more, because the backend has already proposed to remove self from that group too.
                transactionContext.wrapInMLSContext {
                    wipeSubconversation(it, event.conversationId, CALL_SUBCONVERSATION_ID)
                }.onFailure {
                    kaliumLogger.w("Failed to wipe the conference subconversation after leaving its conversation: $it")
                }
                transactionContext.wrapInMLSContext {
                    mlsConversationRepository.leaveGroup(it, protocolInfo.groupId)
                }.map { Unit }
            } else {
                Either.Right(Unit)
            }
        }

    }

    private suspend fun deleteMembers(
        userIDList: List<UserId>,
        conversationID: ConversationId
    ): Either<CoreFailure, Long> =
        wrapStorageRequest {
            memberDAO.deleteMembersByQualifiedID(
                userIDList.map { it.toDao() },
                conversationID.toDao()
            )
        }

    private suspend fun deleteMeetingsIfNeeded(event: Event.Conversation.MemberLeave): Either<CoreFailure, Unit> {
        if (selfUserId !in event.removedList) return Either.Right(Unit)
        // Notification metadata is optional; failure to read it must not prevent required deletion.
        val meetings = meetingRepository.getMeetingsByConversationId(event.conversationId).getOrElse { emptyList() }
        return meetingRepository.deleteMeetingsByConversationId(event.conversationId).onSuccess {
            val author = if (meetings.isEmpty()) null else
                userRepository.observeUser(event.removedBy).firstOrNull()?.toLocalNotificationMessageAuthor()
            meetings.forEach { meeting ->
                notificationEventsManager.scheduleMeetingNotification(
                    LocalNotification.Meeting.Cancel(
                        eventId = event.id,
                        meetingId = meeting.meetingId,
                        conversationId = meeting.conversationId,
                        meetingTitle = meeting.title,
                        author = author,
                        time = event.dateTime,
                    )
                )
            }
        }
    }
}
