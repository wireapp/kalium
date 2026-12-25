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

package com.wire.kalium.logic.di.account

import com.wire.kalium.cells.CellsScope
import com.wire.kalium.cryptography.CoreCryptoCentral
import com.wire.kalium.logic.GlobalKaliumScope
import com.wire.kalium.logic.configuration.ClientConfig
import com.wire.kalium.logic.data.asset.DataStoragePaths
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.di.RootPathsProvider
import com.wire.kalium.logic.feature.UserSessionScopeProvider
import com.wire.kalium.logic.feature.auth.AuthenticationScopeProvider
import com.wire.kalium.logic.feature.auth.LogoutCallback
import com.wire.kalium.logic.feature.call.GlobalCallManager
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.sync.SyncShutdownCoordinator
import com.wire.kalium.logic.sync.UserSessionWorkScheduler
import com.wire.kalium.network.NetworkStateObserver
import com.wire.kalium.persistence.db.GlobalDatabaseBuilder
import com.wire.kalium.persistence.kmmSettings.GlobalPrefProvider
import com.wire.kalium.usernetwork.di.UserAuthenticatedNetworkProvider
import com.wire.kalium.userstorage.di.PlatformUserStorageProperties
import com.wire.kalium.userstorage.di.UserStorageProvider
import com.wire.kalium.util.AccountResourceAccess
import kotlinx.coroutines.CoroutineScope

/** Everything [AccountGraph] needs from outside the account. */
@Suppress("LongParameterList")
internal class AccountInputs(
    @get:SelfUserId val userId: UserId,
    @get:AccountCoroutineScope val coroutineScope: CoroutineScope,
    val userAgent: UserAgent,
    val kaliumConfigs: KaliumConfigs,
    val clientConfig: ClientConfig,
    val globalScope: GlobalKaliumScope,
    val globalCallManager: GlobalCallManager,
    val globalPreferences: GlobalPrefProvider,
    val globalDatabase: GlobalDatabaseBuilder,
    val authenticationScopeProvider: AuthenticationScopeProvider,
    val rootPathsProvider: RootPathsProvider,
    val dataStoragePaths: DataStoragePaths,
    val userStorageProvider: UserStorageProvider,
    val platformUserStorageProperties: PlatformUserStorageProperties,
    val networkProvider: UserAuthenticatedNetworkProvider,
    val networkStateObserver: NetworkStateObserver,
    val syncShutdownCoordinator: SyncShutdownCoordinator,
    val userSessionScopeProvider: UserSessionScopeProvider,
    val logoutCallback: LogoutCallback,
    val resourceAccess: AccountResourceAccess?,
    val coreCryptoCentralFactory: CoreCryptoCentralFactory,
)

internal class UserAgent(val value: String)

internal fun interface CoreCryptoCentralFactory {
    suspend fun open(rootDir: String, passphrase: ByteArray): CoreCryptoCentral
}

/**
 * Parts that `UserSessionScope` still builds itself. Each one leaves this interface when its area moves into the graph.
 * Inject them as [Lazy]: the session may still be under construction, and reading one can call back into the graph.
 */
internal interface UnmigratedAccountParts {
    val workScheduler: UserSessionWorkScheduler
    val cells: CellsScope
}
