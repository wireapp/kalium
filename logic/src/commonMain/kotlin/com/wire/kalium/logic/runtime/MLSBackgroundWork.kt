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

import com.wire.kalium.logic.di.account.AccountCoroutineScope
import kotlinx.coroutines.CoroutineScope
import com.wire.kalium.logic.feature.conversation.JoinPendingMLSConversationsManager
import com.wire.kalium.logic.feature.conversation.MLSConversationsRecoveryManager
import com.wire.kalium.logic.feature.conversation.MLSFaultyKeysConversationsRepairUseCase
import com.wire.kalium.logic.feature.keypackage.KeyPackageManager
import com.wire.kalium.logic.feature.message.PendingProposalScheduler
import dev.zacsweers.metro.Inject

@Inject
internal class MLSBackgroundWork(
    @AccountCoroutineScope private val scope: CoroutineScope,
    private val keyPackageManager: KeyPackageManager,
    private val pendingProposalScheduler: PendingProposalScheduler,
    private val conversationsRecovery: MLSConversationsRecoveryManager,
    private val joinPendingConversations: JoinPendingMLSConversationsManager,
    private val repairFaultyKeys: MLSFaultyKeysConversationsRepairUseCase,
) {
    fun start() {
        keyPackageManager.start()
        pendingProposalScheduler.start()
        scope.launchEach(conversationsRecovery::invoke, joinPendingConversations::invoke, repairFaultyKeys::invoke)
    }
}
