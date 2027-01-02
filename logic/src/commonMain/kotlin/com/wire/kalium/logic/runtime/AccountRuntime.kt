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
package com.wire.kalium.logic.runtime

import com.wire.kalium.cells.CellsScope
import com.wire.kalium.logic.di.account.AccountCoroutineScope
import com.wire.kalium.logic.di.account.AccountScope
import com.wire.kalium.logic.feature.auth.LogoutUseCaseImpl
import com.wire.kalium.logic.feature.call.CallManager
import kotlinx.coroutines.CoroutineScope
import com.wire.kalium.logic.sync.SyncExecutorImpl
import com.wire.kalium.logic.sync.SyncSuspension
import com.wire.kalium.util.InternalKaliumApi
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/** Starts, pauses, stops and closes one account. Creating it starts nothing, and closing creates nothing. */
@Inject
@SingleIn(AccountScope::class)
internal class AccountRuntime(
    @AccountCoroutineScope private val scope: CoroutineScope,
    val backgroundWork: Lazy<AccountBackgroundWork>,
    private val syncExecutor: Lazy<SyncExecutorImpl>,
    private val cells: Lazy<CellsScope>,
    private val callManager: Lazy<CallManager>,
    private val resources: AccountResources,
) {
    /**
     * Starts the work that runs for as long as the user is logged in. Call it once.
     * An account without usable folders, database or credentials fails here, before any work exists.
     * The caller does not wait for the work to be created.
     */
    fun start() {
        resources.open()
        scope.launch { backgroundWork.value.start() }
    }

    /** The host must first cancel/join public account operations and account/global observers. */
    @OptIn(InternalKaliumApi::class)
    suspend fun stopWork() {
        val accountJob = scope.coroutineContext.job
        // Stop request-local previews even if later resource draining reaches its deadline.
        accountJob.cancel()
        withTimeout(LogoutUseCaseImpl.SCOPE_DRAIN_TIMEOUT_MS) {
            cells.ifCreated { it.stop() }
            accountJob.cancelAndJoin()
            cells.ifCreated { it.coroutineContext.job.cancelAndJoin() }
            callManager.ifCreated { it.cancelJobs() }
        }
    }

    /** Stops the work and closes everything the account holds, so that another process can use the account. */
    suspend fun close() {
        stopWork()
        resources.close()
    }

    /**
     * CoreCrypto keeps the scope that observes its epochs reachable until it is closed, so a scope that is only
     * cancelled is never freed. Call after [stopWork].
     */
    suspend fun closeCryptoClients() {
        resources.closeCryptoClients()
    }

    /**
     * Stop sync and close its WebSocket client before another process may receive this account's events.
     * Legacy push skips clients the backend serves over an open WebSocket, and consumable
     * notifications need a single consumer. The native socket and the backend see the close
     * asynchronously. Sync stays stopped, even for new requests, until [resumeSync] or until
     * the returned suspension is cancelled. Failure leaves sync running.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun suspendSync(): SyncSuspension {
        val suspension = syncExecutor.value.suspendExecution()
        try {
            resources.closeWebSockets()
        } catch (failure: Throwable) {
            suspension.cancel()
            throw failure
        }
        return suspension
    }

    /** Resume after ownership returns. */
    fun resumeSync() {
        syncExecutor.value.resumeExecution()
    }

    /** Fail this account's HTTP requests, in flight and new, as having no network until [block] returns. */
    suspend fun <T> failNetworkRequests(block: suspend () -> T): T = resources.failNetworkRequests(block)
}
