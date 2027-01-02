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

import com.wire.kalium.logic.data.client.MLSClientProvider
import com.wire.kalium.logic.data.client.ProteusClientProvider
import com.wire.kalium.logic.feature.call.CallManager
import com.wire.kalium.network.networkContainer.AuthenticatedNetworkContainer
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AccountRuntimeTest {
    private val callManager = mock<CallManager>(MockMode.autoUnit)
    private val proteus = mock<ProteusClientProvider>(MockMode.autoUnit)
    private val mls = mock<MLSClientProvider>(MockMode.autoUnit)
    private val network = mock<AuthenticatedNetworkContainer>(MockMode.autoUnit)

    @Test
    fun givenRunningWork_whenClosing_thenWorkEndsBeforeCallsAndCryptoBeforeTheNetwork() = runTest {
        val scope = accountScope()
        val worker = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                withContext(NonCancellable) { yield() }
            }
        }
        everySuspend { callManager.cancelJobs() } calls { assertTrue(worker.isCompleted) }

        // Closing twice is what Apple does: it stops the work, clears local data, then closes.
        runtime(scope, lazyOf(callManager)).run {
            stopWork()
            close()
        }

        verifySuspend(VerifyMode.order) {
            callManager.cancelJobs()
            proteus.close()
            mls.close()
            network.close()
        }
    }

    @Test
    fun givenNoCallManager_whenStopping_thenNoneIsCreatedAndTheResourcesStayOpen() = runTest {
        val unused = lazy { callManager }

        runtime(accountScope(), unused).stopWork()

        assertFalse(unused.isInitialized())
        verifySuspend(VerifyMode.not) { network.close() }
    }

    private fun TestScope.accountScope() = CoroutineScope(coroutineContext + Job(backgroundScope.coroutineContext.job))

    private fun runtime(scope: CoroutineScope, callManager: Lazy<CallManager>) = AccountRuntime(
        scope = scope,
        backgroundWork = lazy { error("Not started here") },
        syncExecutor = lazy { error("Not started here") },
        cells = lazy { error("Not used here") },
        callManager = callManager,
        resources = AccountResources(
            proteusClientProvider = lazyOf(proteus),
            mlsClientProvider = lazyOf(mls),
            network = lazyOf(network),
            storage = lazy { error("Not opened here") },
            fileSystem = lazy { error("Not opened here") },
        ),
    )
}
