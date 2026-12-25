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
import com.wire.kalium.logic.feature.conversation.ConversationsRecoveryManager
import kotlinx.coroutines.CoroutineScope
import com.wire.kalium.logic.feature.conversation.TypingIndicatorSyncManager
import com.wire.kalium.logic.feature.conversation.mls.PendingOneOnOneResolutionRunner
import com.wire.kalium.logic.feature.e2ei.usecase.ObserveE2EIConversationsVerificationStatusesUseCase
import dev.zacsweers.metro.Inject

@Inject
internal class ConversationBackgroundWork(
    @AccountCoroutineScope private val scope: CoroutineScope,
    private val pendingOneOnOneResolutions: PendingOneOnOneResolutionRunner,
    private val conversationsRecovery: ConversationsRecoveryManager,
    private val observeVerificationStatuses: ObserveE2EIConversationsVerificationStatusesUseCase,
    private val typingIndicators: TypingIndicatorSyncManager,
) {
    fun start() {
        scope.launchEach(
            pendingOneOnOneResolutions::run,
            conversationsRecovery::invoke,
            observeVerificationStatuses::invoke,
            typingIndicators::execute,
        )
    }
}
