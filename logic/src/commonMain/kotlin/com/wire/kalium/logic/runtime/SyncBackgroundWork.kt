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

import com.wire.kalium.logic.data.client.IsClientAsyncNotificationsCapableProvider
import com.wire.kalium.logic.sync.SyncExecutorImpl
import com.wire.kalium.logic.sync.SyncStateObserverImpl
import com.wire.kalium.logic.sync.UserSessionWorkScheduler
import com.wire.kalium.logic.sync.local.LocalEventManager
import com.wire.kalium.util.InternalKaliumApi
import com.wire.kalium.work.LongWorkScope
import dev.zacsweers.metro.Inject

@Inject
internal class SyncBackgroundWork(
    private val syncStateObserver: SyncStateObserverImpl,
    private val longWork: LongWorkScope,
    private val asyncNotificationsCapability: IsClientAsyncNotificationsCapableProvider,
    private val syncExecutor: SyncExecutorImpl,
    private val localEventManager: LocalEventManager,
    private val workScheduler: UserSessionWorkScheduler,
) {
    @OptIn(InternalKaliumApi::class)
    fun start() {
        syncStateObserver.start()
        longWork.startMonitoring()
        asyncNotificationsCapability.start()
        syncExecutor.startAndStopSyncAsNeeded()
        localEventManager.startProcessing()
        workScheduler.schedulePeriodicUserConfigSync()
        workScheduler.schedulePeriodicMeetingOccurrencesSync()
    }
}
