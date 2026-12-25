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

import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.feature.call.CallBackgroundManager
import com.wire.kalium.logic.feature.conversation.JoinPendingMLSConversationsManager
import com.wire.kalium.logic.feature.conversation.MLSConversationsRecoveryManager
import com.wire.kalium.logic.feature.conversation.MLSFaultyKeysConversationsRepairUseCase
import com.wire.kalium.logic.feature.keypackage.KeyPackageManager
import com.wire.kalium.logic.feature.message.PendingProposalScheduler
import com.wire.kalium.logic.sync.AvsSyncStateReporter
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.answering.throws
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verify
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class BackgroundWorkTest {

    @Test
    fun whenStartingMLSWork_thenEachJobStartsOnce() = runTest {
        val keyPackages = mock<KeyPackageManager>(MockMode.autoUnit)
        val proposals = mock<PendingProposalScheduler>(MockMode.autoUnit)
        val recovery = mock<MLSConversationsRecoveryManager>(MockMode.autoUnit)
        val joinPending = mock<JoinPendingMLSConversationsManager>(MockMode.autoUnit)
        val repairKeys = mock<MLSFaultyKeysConversationsRepairUseCase>(MockMode.autoUnit)

        MLSBackgroundWork(backgroundScope, keyPackages, proposals, recovery, joinPending, repairKeys).start()
        runCurrent()

        verify(VerifyMode.exactly(1)) { keyPackages.start() }
        verify(VerifyMode.exactly(1)) { proposals.start() }
        verifySuspend(VerifyMode.exactly(1)) { recovery.invoke() }
        verifySuspend(VerifyMode.exactly(1)) { joinPending.invoke() }
        verifySuspend(VerifyMode.exactly(1)) { repairKeys.invoke() }
    }

    @Test
    fun givenANewLogin_whenStartingCallingWork_thenItWaitsForTheClientAndStartsOnce() = runTest {
        val clientId = MutableStateFlow<ClientId?>(null)
        val clients = mock<ClientRepository> { everySuspend { observeCurrentClientId() } returns clientId }
        val avs = mock<AvsSyncStateReporter>(MockMode.autoUnit)
        val background = mock<CallBackgroundManager>(MockMode.autoUnit)

        CallingBackgroundWork(backgroundScope, clients, avs, background).start()
        runCurrent()
        verifySuspend(VerifyMode.not) { avs.execute() }

        clientId.value = ClientId("first")
        runCurrent()
        clientId.value = ClientId("second")
        runCurrent()
        verifySuspend(VerifyMode.exactly(1)) { avs.execute() }
        verifySuspend(VerifyMode.exactly(1)) { background.startProcessing() }
    }

    @Test
    fun givenAFailingMigration_whenRunningStartupMigrations_thenCallsStillLearnThatCleanupFinished() = runTest {
        val messages = mock<MessageRepository>()
        everySuspend { messages.resetAssetTransferStatus() } throws IllegalStateException("database")
        val calls = mock<CallRepository>(MockMode.autoUnit)

        StartupMigrations(lazy { error("no server configuration") }, messages, calls, kaliumLogger).run()

        verify(VerifyMode.exactly(1)) { calls.setStaleOpenCallsCleanupFinished() }
    }
}
