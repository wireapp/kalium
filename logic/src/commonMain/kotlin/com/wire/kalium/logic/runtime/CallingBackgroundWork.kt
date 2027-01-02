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

import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.di.account.AccountCoroutineScope
import com.wire.kalium.logic.feature.call.CallBackgroundManager
import com.wire.kalium.logic.sync.AvsSyncStateReporter
import kotlinx.coroutines.CoroutineScope
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

@Inject
internal class CallingBackgroundWork(
    @AccountCoroutineScope private val scope: CoroutineScope,
    private val clientRepository: ClientRepository,
    private val avsSyncStateReporter: AvsSyncStateReporter,
    private val callBackgroundManager: CallBackgroundManager,
) {
    fun start() {
        scope.launchEach(
            { onceRegistered(avsSyncStateReporter::execute) },
            { onceRegistered(callBackgroundManager::startProcessing) },
        )
    }

    /** AVS needs the client ID, which a new login does not have yet. */
    private suspend fun onceRegistered(work: suspend () -> Unit) {
        clientRepository.observeCurrentClientId().filterNotNull().first()
        work()
    }
}
