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
import com.wire.kalium.common.error.wrapStorageRequest
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.common.functional.isLeft
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.user.AccountRepository
import com.wire.kalium.logic.data.user.UserAvailabilityStatus
import com.wire.kalium.messaging.sending.BroadcastMessage
import com.wire.kalium.messaging.sending.BroadcastMessageTarget
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.persistence.dao.MetadataDAO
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
import kotlin.uuid.Uuid

public enum class AvailabilityStatusSyncState {
    IDLE, WAITING_FOR_NETWORK, FAILED
}

/** Saves the local choice and keeps the latest broadcast pending across account restarts. */
@Suppress("LongParameterList")
public class UpdateSelfAvailabilityStatusUseCase internal constructor(
    private val accountRepository: AccountRepository,
    private val messageSender: MessageSender,
    private val provideClientId: CurrentClientIdProvider,
    private val selfUserId: QualifiedID,
    private val metadata: MetadataDAO,
    private val scope: CoroutineScope,
    private val hasInternet: Flow<Boolean>,
    isSyncLive: Flow<Boolean>,
    private val scheduleResend: () -> Unit,
) {
    private val statusMutex = Mutex()
    private val broadcastMutex = Mutex()

    public val syncState: Flow<AvailabilityStatusSyncState> =
        combine(metadata.valueByKeyFlow(PENDING_KEY), hasInternet) { value, online ->
            val update = PendingAvailability.parse(value)
            when {
                update == null -> AvailabilityStatusSyncState.IDLE
                update.phase == Phase.FAILED -> AvailabilityStatusSyncState.FAILED
                !online || update.phase == Phase.WAITING -> AvailabilityStatusSyncState.WAITING_FOR_NETWORK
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

    public suspend operator fun invoke(status: UserAvailabilityStatus) {
        statusMutex.withLock {
            val update = PendingAvailability(Uuid.random().toString(), status, Phase.PENDING)
            if (accountRepository.updateSelfAvailabilityAndQueue(status, PENDING_KEY, update.encode()).isLeft()) return
            scope.launch { sendPending() }
        }
    }

    /** Explicitly retries the newest failed status, without rewriting the local selection. */
    public fun retry() {
        scope.launch {
            statusMutex.withLock {
                val update = pending() ?: return@launch
                if (update.phase != Phase.FAILED) return@launch
                if (!save(update.copy(phase = Phase.PENDING))) return@launch
            }
            sendPending()
        }
    }

    internal suspend fun sendPending() = broadcastMutex.withLock {
        val update = statusMutex.withLock { pending() } ?: return@withLock
        if (update.phase == Phase.FAILED) return@withLock

        val result = if (hasInternet.first()) broadcast(update) else Either.Left(NetworkFailure.NoNetworkConnection(null))

        statusMutex.withLock updatePending@{
            if (pending()?.id != update.id) return@updatePending
            when (result) {
                is Either.Right -> wrapStorageRequest { metadata.deleteValue(PENDING_KEY) }
                is Either.Left -> if (result.value is NetworkFailure.NoNetworkConnection) {
                    if (save(update.copy(phase = Phase.WAITING))) scheduleResend()
                } else {
                    save(update.copy(phase = Phase.FAILED))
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
                statusMutex.withLock { pending()?.id == update.id }
            }
        }

    private suspend fun pending(): PendingAvailability? =
        PendingAvailability.parse(wrapStorageRequest { metadata.valueByKey(PENDING_KEY).orEmpty() }.getOrNull())

    private suspend fun save(update: PendingAvailability): Boolean =
        !wrapStorageRequest { metadata.insertValue(update.encode(), PENDING_KEY) }.isLeft()

    private enum class Phase { PENDING, WAITING, FAILED }

    private data class PendingAvailability(val id: String, val status: UserAvailabilityStatus, val phase: Phase) {
        fun encode(): String = "$id|${status.name}|${phase.name}"

        companion object {
            fun parse(value: String?): PendingAvailability? {
                val parts = value?.split('|') ?: return null
                if (parts.size != 3) return null
                val status = UserAvailabilityStatus.entries.firstOrNull { it.name == parts[1] } ?: return null
                val phase = Phase.entries.firstOrNull { it.name == parts[2] } ?: return null
                return PendingAvailability(parts[0], status, phase)
            }
        }
    }

    internal companion object {
        const val PENDING_KEY = "pending_self_availability"
        private const val MAX_RECEIVERS = 500
    }
}
