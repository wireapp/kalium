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
import com.wire.kalium.logic.feature.notificationToken.PushTokenUpdater
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldHandler
import dev.zacsweers.metro.Inject

/** Keeps what the backend and the database know about the account up to date. */
@Inject
internal class AccountUpkeep(
    @AccountCoroutineScope private val scope: CoroutineScope,
    private val legalHoldHandler: LegalHoldHandler,
    private val pushTokenUpdater: PushTokenUpdater,
    private val startupMigrations: StartupMigrations,
) {
    fun start() {
        legalHoldHandler.start()
        scope.launchEach(startupMigrations::run, pushTokenUpdater::monitorTokenChanges)
    }
}
