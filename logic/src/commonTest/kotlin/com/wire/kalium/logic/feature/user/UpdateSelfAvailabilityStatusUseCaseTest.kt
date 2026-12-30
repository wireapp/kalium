/*
 * Wire
 * Copyright (C) 2026 Wire Swiss GmbH
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.wire.kalium.logic.feature.user

import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.user.AccountRepository
import com.wire.kalium.logic.data.user.PendingAvailabilityStatusRepository
import com.wire.kalium.logic.data.user.UserAvailabilityStatus
import com.wire.kalium.messaging.sending.BroadcastMessage
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.persistence.dao.MetadataDAO
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class UpdateSelfAvailabilityStatusUseCaseTest {
    @Test
    fun givenOfflineSelections_whenNewSessionFlushes_thenOnlyLatestStatusIsSent() = runTest {
        val fixture = Fixture(backgroundScope)
        fixture.online.value = false
        everySuspend { fixture.sender.broadcastMessage(any(), any(), any()) } returns Either.Left(NetworkFailure.NoNetworkConnection(null))
        val (firstSession, firstSync) = fixture.useCase(isSyncLive = MutableStateFlow(false))
        firstSession(UserAvailabilityStatus.BUSY)
        runCurrent()
        firstSession(UserAvailabilityStatus.AWAY)
        runCurrent()

        assertEquals(AvailabilityStatusSyncState.WAITING_FOR_NETWORK, firstSync.syncState.first())
        assertEquals(2, fixture.scheduled)

        fixture.online.value = true
        val sent = mutableListOf<UserAvailabilityStatus>()
        everySuspend { fixture.sender.broadcastMessage(any(), any(), any()) } calls { invocation ->
            sent += (invocation.args[0] as BroadcastMessage).availability
            Either.Right(Unit)
        }
        fixture.useCase()
        fixture.syncLive.value = true
        runCurrent()

        assertEquals(listOf(UserAvailabilityStatus.AWAY), sent)
        assertNull(fixture.pending.value)
    }

    @Test
    fun givenNewSelectionDuringSend_whenOlderBroadcastAttemptsRetry_thenItIsSuperseded() = runTest {
        val fixture = Fixture(backgroundScope)
        val finishBusy = CompletableDeferred<Unit>()
        val sent = mutableListOf<UserAvailabilityStatus>()
        everySuspend { fixture.sender.broadcastMessage(any(), any(), any()) } calls { invocation ->
            val status = (invocation.args[0] as BroadcastMessage).availability
            if (status == UserAvailabilityStatus.BUSY) {
                finishBusy.await()
                @Suppress("UNCHECKED_CAST")
                val shouldRetry = invocation.args[2] as suspend () -> Boolean
                assertFalse(shouldRetry())
                Either.Left(NetworkFailure.NoNetworkConnection(null))
            } else {
                sent += status
                Either.Right(Unit)
            }
        }
        val (update) = fixture.useCase()
        update(UserAvailabilityStatus.BUSY)
        runCurrent()
        update(UserAvailabilityStatus.AWAY)
        runCurrent()
        assertEquals(UserAvailabilityStatus.AWAY, fixture.local)
        assertEquals(emptyList(), sent)
        finishBusy.complete(Unit)
        runCurrent()

        assertEquals(listOf(UserAvailabilityStatus.AWAY), sent)
        assertEquals(0, fixture.scheduled)
        assertNull(fixture.pending.value)
    }

    @Test
    fun givenTerminalFailure_whenReconnects_thenManualRetryIsRequired() = runTest {
        val fixture = Fixture(backgroundScope)
        everySuspend { fixture.sender.broadcastMessage(any(), any(), any()) } returns
            Either.Left(com.wire.kalium.common.error.CoreFailure.MissingClientRegistration)
        val (update, sync) = fixture.useCase()
        update(UserAvailabilityStatus.AWAY)
        runCurrent()
        assertEquals(AvailabilityStatusSyncState.FAILED, sync.syncState.first())

        everySuspend { fixture.sender.broadcastMessage(any(), any(), any()) } returns Either.Right(Unit)
        sync.sendPending()
        assertEquals(AvailabilityStatusSyncState.FAILED, sync.syncState.first())
        sync.retry()
        runCurrent()
        assertNull(fixture.pending.value)
        assertEquals(AvailabilityStatusSyncState.IDLE, sync.syncState.first())
    }

    private class Fixture(private val scope: CoroutineScope) {
        private val account = mock<AccountRepository>()
        val sender = mock<MessageSender>()
        private val metadata = mock<MetadataDAO>()
        val pending = MutableStateFlow<String?>(null)
        val online = MutableStateFlow(true)
        val syncLive = MutableStateFlow(false)
        var scheduled = 0
        var local = UserAvailabilityStatus.NONE

        init {
            every { metadata.valueByKeyFlow(any()) } returns pending
            everySuspend { metadata.valueByKey(any()) } calls { pending.value }
            everySuspend { metadata.deleteValue(any()) } calls { pending.value = null }
            everySuspend { metadata.insertValue(any(), any()) } calls { pending.value = it.args[0] as String }
            everySuspend { account.updateSelfAvailabilityAndQueue(any(), any(), any()) } calls { invocation ->
                local = invocation.args[0] as UserAvailabilityStatus
                pending.value = invocation.args[2] as String
                Either.Right(Unit)
            }
        }

        fun useCase(isSyncLive: MutableStateFlow<Boolean> = syncLive): Pair<UpdateSelfAvailabilityStatusUseCase, SelfAvailabilityStatusSync> {
            val sync = SelfAvailabilityStatusSync(
                PendingAvailabilityStatusRepository(account, metadata),
                sender, CurrentClientIdProvider { Either.Right(ClientId("client")) },
                QualifiedID("user", "wire.com"), scope, online, isSyncLive, scheduleResend = { scheduled++ }
            )
            return UpdateSelfAvailabilityStatusUseCase(sync) to sync
        }
    }

    private val BroadcastMessage.availability get() = (content as MessageContent.Availability).status
}
