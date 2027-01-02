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

import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.client.MLSClientProvider
import com.wire.kalium.logic.data.client.ProteusClientProvider
import com.wire.kalium.network.networkContainer.AuthenticatedNetworkContainer
import com.wire.kalium.userstorage.di.UserStorage
import dev.zacsweers.metro.Inject

/** What an account holds open: its crypto clients, network clients and database. */
@Inject
internal class AccountResources(
    private val proteusClientProvider: Lazy<ProteusClientProvider>,
    private val mlsClientProvider: Lazy<MLSClientProvider>,
    private val network: Lazy<AuthenticatedNetworkContainer>,
    private val storage: Lazy<UserStorage>,
    private val fileSystem: Lazy<KaliumFileSystem>,
) {
    /** The account's folders come first, then the database: if either fails, there is nothing to close. */
    fun open() {
        fileSystem.value
        storage.value
        network.value
    }

    suspend fun close() {
        closeCryptoClients()
        network.ifCreated { it.close() }
        storage.ifCreated { it.database.close() }
    }

    suspend fun closeCryptoClients() {
        proteusClientProvider.ifCreated { it.close() }
        mlsClientProvider.ifCreated { it.close() }
    }

    suspend fun closeWebSockets() {
        network.value.closeWebSockets()
    }

    suspend fun <T> failNetworkRequests(block: suspend () -> T): T = network.value.failRequests(block)
}

/** Sees an object that anyone else created, as long as Metro does not break a cycle at it. `AccountGraphTest` checks that. */
internal inline fun <T> Lazy<T>.ifCreated(block: (T) -> Unit) {
    if (isInitialized()) block(value)
}
