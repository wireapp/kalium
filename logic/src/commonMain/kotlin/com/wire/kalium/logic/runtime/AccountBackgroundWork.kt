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

import kotlinx.coroutines.CoroutineScope
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/** Everything that runs for as long as the account is logged in. Sync starts last, when the others already listen. */
@Inject
internal class AccountBackgroundWork(
    private val mls: MLSBackgroundWork,
    private val conversations: ConversationBackgroundWork,
    private val messages: MessageBackgroundWork,
    private val upkeep: AccountUpkeep,
    private val calling: CallingBackgroundWork,
    private val sync: SyncBackgroundWork,
) {
    fun start() {
        mls.start()
        conversations.start()
        messages.start()
        upkeep.start()
        calling.start()
        sync.start()
    }
}

/** Runs each job in its own coroutine, so that a failing job does not stop the others. */
internal fun CoroutineScope.launchEach(vararg jobs: suspend () -> Unit) {
    jobs.forEach { job -> launch { job() } }
}
