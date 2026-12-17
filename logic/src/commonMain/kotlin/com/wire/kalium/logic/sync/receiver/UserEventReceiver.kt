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

package com.wire.kalium.logic.sync.receiver

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.error.wrapStorageRequest
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.flatMapLeft
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.common.functional.right
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.cryptography.CryptoTransactionContext
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.connection.ConnectionRepository
import com.wire.kalium.logic.data.conversation.mls.PendingActionsRepository
import com.wire.kalium.logic.data.event.Event
import com.wire.kalium.logic.data.event.EventDeliveryInfo
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.logic.data.logout.LogoutReason
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.data.user.ConnectionState
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.data.user.isUserNotFoundFailure
import com.wire.kalium.logic.feature.auth.LogoutUseCase
import com.wire.kalium.logic.sync.incremental.EventSource
import com.wire.kalium.logic.sync.receiver.handler.SessionRefreshSuggestedEventHandler
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldHandler
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldRequestHandler
import com.wire.kalium.logic.util.EventLoggingStatus
import com.wire.kalium.logic.util.createEventProcessingLogger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.ZERO
import kotlin.time.Duration.Companion.seconds

internal interface UserEventReceiver : EventReceiver<Event.User>

@Suppress("LongParameterList")
internal class UserEventReceiverImpl internal constructor(
    private val clientRepository: ClientRepository,
    private val connectionRepository: ConnectionRepository,
    private val userRepository: UserRepository,
    private val logout: LogoutUseCase,
    private val pendingActionsRepository: PendingActionsRepository,
    /** Starts resolving queued 1:1s after the given delay, once sync is live, outside this batch's transaction. */
    private val resolvePendingOneOnOnes: (after: Duration) -> Unit,
    private val selfUserId: UserId,
    private val currentClientIdProvider: CurrentClientIdProvider,
    private val legalHoldRequestHandler: LegalHoldRequestHandler,
    private val legalHoldHandler: LegalHoldHandler,
    private val sessionRefreshSuggestedEventHandler: SessionRefreshSuggestedEventHandler,
    private val selfTeamIdProvider: SelfTeamIdProvider,
    private val slowSyncRepository: SlowSyncRepository,
) : UserEventReceiver {

    override suspend fun onEvent(
        transactionContext: CryptoTransactionContext,
        event: Event.User,
        deliveryInfo: EventDeliveryInfo
    ): Either<CoreFailure, Unit> {
        return when (event) {
            is Event.User.NewConnection -> handleNewConnection(transactionContext, event, deliveryInfo)
            is Event.User.ClientRemove -> handleClientRemove(event)
            is Event.User.UserDelete -> handleUserDelete(event)
            is Event.User.Update -> handleUserUpdate(event)
            is Event.User.NewClient -> handleNewClient(event)
            is Event.User.LegalHoldRequest -> legalHoldRequestHandler.handle(event)
            is Event.User.LegalHoldEnabled -> legalHoldHandler.handleEnable(event)
            is Event.User.LegalHoldDisabled -> legalHoldHandler.handleDisable(event)
            is Event.User.SessionRefreshSuggested -> handleSessionRefreshSuggested(event, deliveryInfo)
        }
    }

    private suspend fun handleUserUpdate(event: Event.User.Update): Either<CoreFailure, Unit> {
        val logger = kaliumLogger.createEventProcessingLogger(event)
        return userRepository.updateUserFromEvent(event)
            .onSuccess { logger.logSuccess() }
            .onFailure {
                logger.logComplete(
                    if (it is StorageFailure.DataNotFound) EventLoggingStatus.SKIPPED else EventLoggingStatus.FAILURE,
                    arrayOf("errorInfo" to it)
                )
            }
            .flatMapLeft {
                if (it is StorageFailure.DataNotFound) {
                    // not found in the local db, so this user is not in our team, not our contact nor a member of any of our groups,
                    // so we can safely ignore this event failure
                    Either.Right(Unit)
                } else {
                    Either.Left(it)
                }
            }
            .flatMap { requestFullSyncIfSelfJoinedTeam(event) }
    }

    /**
     * Joining a team affects contacts, conversations and settings, so request a full sync to fetch all of them.
     * The team is not stored here: the full sync does it, so an interrupted sync can't leave a team account with personal data.
     */
    private suspend fun requestFullSyncIfSelfJoinedTeam(event: Event.User.Update): Either<CoreFailure, Unit> {
        if (event.userId != selfUserId || event.teamId == null) return Unit.right()
        return selfTeamIdProvider().flatMap { localTeamId ->
            if (localTeamId?.value == event.teamId) {
                Unit.right()
            } else {
                wrapStorageRequest { slowSyncRepository.clearLastSlowSyncCompletionInstant() }
            }
        }
    }

    private suspend fun handleNewConnection(
        transactionContext: CryptoTransactionContext,
        event: Event.User.NewConnection,
        deliveryInfo: EventDeliveryInfo
    ): Either<CoreFailure, Unit> {
        val logger = kaliumLogger.createEventProcessingLogger(event)
        return userRepository.fetchUserInfo(event.connection.qualifiedToId)
            .flatMapLeft { failure ->
                if (failure.isUserNotFoundFailure()) {
                    kaliumLogger.w("Ignoring missing user details while processing a connection event")
                    Either.Right(Unit)
                } else {
                    Either.Left(failure)
                }
            }
            .flatMap {
                connectionRepository.insertConnectionFromEvent(transactionContext, event)
                    .onSuccess {
                        if (event.connection.status == ConnectionState.ACCEPTED) {
                            // Queue it: by the time sync is live, this batch's crypto transaction is closed. A live accept
                            // waits a few seconds so the accepting client can create the MLS group and send the welcome first.
                            pendingActionsRepository.enqueuePendingOneOnOneResolution(event.connection.qualifiedToId)
                            resolvePendingOneOnOnes(if (deliveryInfo.source == EventSource.LIVE) 3.seconds else ZERO)
                        }
                    }
                    .flatMap { legalHoldHandler.handleNewConnection(event) }
            }
            .onSuccess { logger.logSuccess() }
            .onFailure { logger.logFailure(it) }
    }

    private suspend fun handleClientRemove(event: Event.User.ClientRemove): Either<CoreFailure, Unit> {
        val logger = kaliumLogger.createEventProcessingLogger(event)
        return currentClientIdProvider().map { currentClientId ->
            if (currentClientId == event.clientId) {
                logger.logSuccess("info" to "CURRENT_CLIENT")
                // Logout must drain this event worker before removing storage.
                logout(LogoutReason.REMOVED_CLIENT, waitUntilCompletes = false)
            } else {
                logger.logSuccess("info" to "OTHER_CLIENT")
            }
        }
    }

    private suspend fun handleNewClient(event: Event.User.NewClient): Either<CoreFailure, Unit> {
        val logger = kaliumLogger.createEventProcessingLogger(event)

        if (shouldSkipCurrentClientId(event)) {
            logger.logSuccess()
            return Unit.right()
        }

        return clientRepository.saveNewClientEvent(event)
            .onSuccess { logger.logSuccess() }
            .onFailure { logger.logFailure(it) }
    }

    /**
     * For some reasons we receive the current client id as a NewClient event.
     * Then skip it, because is not needed to be processed.
     */
    private suspend fun shouldSkipCurrentClientId(event: Event.User.NewClient): Boolean {
        return currentClientIdProvider().fold(
            fnL = { false },
            fnR = { currentClientId ->
                currentClientId == event.client.id
            }
        )
    }

    private suspend fun handleUserDelete(event: Event.User.UserDelete): Either<CoreFailure, Unit> {
        val logger = kaliumLogger.createEventProcessingLogger(event)
        return if (selfUserId == event.userId) {
            // This worker must return before logout can drain the session.
            logout(LogoutReason.DELETED_ACCOUNT, waitUntilCompletes = false)
            Either.Right(Unit)
        } else {
            userRepository.markUserAsDeletedAndRemoveFromGroupConversations(event.userId)
                .map { Unit }
                .onSuccess { logger.logSuccess() }
                .onFailure { logger.logFailure(it) }
        }
    }

    private suspend fun handleSessionRefreshSuggested(
        event: Event.User.SessionRefreshSuggested,
        deliveryInfo: EventDeliveryInfo
    ): Either<CoreFailure, Unit> {
        val logger = kaliumLogger.createEventProcessingLogger(event)
        return sessionRefreshSuggestedEventHandler.handle(event)
            .onSuccess { logger.logSuccess() }
            .onFailure {
                logger.logComplete(
                    if (deliveryInfo.source == EventSource.PENDING) EventLoggingStatus.SKIPPED else EventLoggingStatus.FAILURE,
                    arrayOf("errorInfo" to it)
                )
            }
            .flatMapLeft {
                if (deliveryInfo.source == EventSource.PENDING) Either.Right(Unit) else Either.Left(it)
            }
    }
}
