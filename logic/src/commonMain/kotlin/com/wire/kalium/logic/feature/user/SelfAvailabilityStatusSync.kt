/*
 * Wire
 * Copyright (C) 2026 Wire Swiss GmbH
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

package com.wire.kalium.logic.feature.user

import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.user.AvailabilitySyncPhase
import com.wire.kalium.logic.data.user.PendingAvailability
import com.wire.kalium.logic.data.user.PendingAvailabilityStatusRepository
import com.wire.kalium.logic.data.user.UserAvailabilityStatus
import com.wire.kalium.messaging.sending.BroadcastMessage
import com.wire.kalium.messaging.sending.BroadcastMessageTarget
import com.wire.kalium.messaging.sending.MessageSender
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

public enum class AvailabilityStatusSyncState {
    IDLE, WAITING_FOR_NETWORK, FAILED
}

/** Saves the local choice and keeps the latest broadcast pending across account restarts. */
@Suppress("LongParameterList")
public class SelfAvailabilityStatusSync internal constructor(
    private val repository: PendingAvailabilityStatusRepository,
    private val messageSender: MessageSender,
    private val provideClientId: CurrentClientIdProvider,
    private val selfUserId: QualifiedID,
    private val scope: CoroutineScope,
    private val hasInternet: Flow<Boolean>,
    isSyncLive: Flow<Boolean>,
    private val scheduleResend: () -> Unit,
) {
    private val statusMutex = Mutex()
    private val broadcastMutex = Mutex()

    public val syncState: Flow<AvailabilityStatusSyncState> =
        combine(repository.pending, hasInternet) { update, online ->
            when {
                update == null -> AvailabilityStatusSyncState.IDLE
                update.phase == AvailabilitySyncPhase.FAILED -> AvailabilityStatusSyncState.FAILED
                !online || update.phase == AvailabilitySyncPhase.WAITING -> AvailabilityStatusSyncState.WAITING_FOR_NETWORK
                else -> AvailabilityStatusSyncState.IDLE
            }
        }.distinctUntilChanged()

    init {
        scope.launch {
            combine(hasInternet, isSyncLive) { online, live -> online && live }
                .distinctUntilChanged()
                .conflate()
                .filter { it }
                .collect { sendPending() }
        }
    }

    internal suspend fun update(status: UserAvailabilityStatus) {
        statusMutex.withLock {
            if (!repository.recordSelection(status)) return
            scope.launch { sendPending() }
        }
    }

    /** Explicitly retries the newest failed status, without rewriting the local selection. */
    public fun retry() {
        scope.launch {
            statusMutex.withLock {
                val update = repository.get() ?: return@launch
                if (update.phase != AvailabilitySyncPhase.FAILED) return@launch
                if (!repository.save(update.copy(phase = AvailabilitySyncPhase.PENDING))) return@launch
            }
            sendPending()
        }
    }

    internal suspend fun sendPending() = broadcastMutex.withLock {
        val update = statusMutex.withLock { repository.get() } ?: return@withLock
        if (update.phase == AvailabilitySyncPhase.FAILED) return@withLock

        val result = if (hasInternet.first()) broadcast(update) else Either.Left(NetworkFailure.NoNetworkConnection(null))

        statusMutex.withLock updatePending@{
            if (repository.get()?.id != update.id) return@updatePending
            when (result) {
                is Either.Right -> repository.clear()
                is Either.Left -> if (result.value is NetworkFailure.NoNetworkConnection) {
                    if (repository.save(update.copy(phase = AvailabilitySyncPhase.WAITING))) scheduleResend()
                } else {
                    repository.save(update.copy(phase = AvailabilitySyncPhase.FAILED))
                }
            }
            Unit
        }
    }

    private suspend fun broadcast(update: PendingAvailability) =
        provideClientId().flatMap { selfClientId ->
            val message = BroadcastMessage(
                id = update.id,
                content = MessageContent.Availability(update.status),
                date = Clock.System.now(),
                senderUserId = selfUserId,
                senderClientId = selfClientId,
                status = Message.Status.Pending,
                isSelfMessage = true
            )
            messageSender.broadcastMessage(message, BroadcastMessageTarget.AllUsers(MAX_RECEIVERS)) {
                statusMutex.withLock { repository.get()?.id == update.id }
            }
        }

    private companion object {
        const val MAX_RECEIVERS = 500
    }
}
