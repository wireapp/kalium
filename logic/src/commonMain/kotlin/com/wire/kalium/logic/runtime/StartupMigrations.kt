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

import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.network.ApiMigrationManager
import dev.zacsweers.metro.Inject
import kotlin.coroutines.cancellation.CancellationException

/** Brings what the previous run left behind up to date. */
@Inject
internal class StartupMigrations(
    // Reads the account's server configuration when created, so a failure belongs to [run].
    private val apiMigrationManager: Lazy<ApiMigrationManager>,
    private val messageRepository: MessageRepository,
    private val callRepository: CallRepository,
    private val logger: KaliumLogger,
) {
    @Suppress("TooGenericExceptionCaught")
    suspend fun run() {
        try {
            apiMigrationManager.value.performMigrations()
            messageRepository.resetAssetTransferStatus()
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            logger.e("Unable to run startup migrations and reset tasks", exception)
        } finally {
            callRepository.setStaleOpenCallsCleanupFinished()
        }
    }
}
