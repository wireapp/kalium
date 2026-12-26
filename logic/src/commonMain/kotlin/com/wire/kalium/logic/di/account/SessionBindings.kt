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

import com.wire.kalium.logic.GlobalKaliumScope
import com.wire.kalium.logic.feature.auth.ClearUserDataUseCase
import com.wire.kalium.logic.feature.auth.ClearUserDataUseCaseImpl
import com.wire.kalium.logic.feature.auth.LogoutUseCase
import com.wire.kalium.logic.feature.auth.LogoutUseCaseImpl
import com.wire.kalium.logic.feature.server.UpdateApiVersionsUseCase
import com.wire.kalium.logic.feature.session.GetProxyCredentialsUseCase
import com.wire.kalium.logic.feature.session.GetProxyCredentialsUseCaseImpl
import com.wire.kalium.logic.feature.session.UpgradeCurrentSessionUseCase
import com.wire.kalium.logic.feature.session.UpgradeCurrentSessionUseCaseImpl
import com.wire.kalium.logic.feature.user.webSocketStatus.GetPersistentWebSocketStatus
import com.wire.kalium.logic.feature.user.webSocketStatus.GetPersistentWebSocketStatusImpl
import com.wire.kalium.logic.feature.user.webSocketStatus.PersistPersistentWebSocketConnectionStatusUseCase
import com.wire.kalium.logic.feature.user.webSocketStatus.PersistPersistentWebSocketConnectionStatusUseCaseImpl
import com.wire.kalium.logic.network.ApiMigrationManager
import com.wire.kalium.logic.network.ApiMigrationV3
import com.wire.kalium.logic.sync.ForegroundActionsUseCase
import com.wire.kalium.logic.sync.ForegroundActionsUseCaseImpl
import com.wire.kalium.network.session.SessionManager
import com.wire.kalium.persistence.dao.MetadataDAO
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides
import kotlinx.coroutines.CoroutineScope

private const val API_V3 = 3

/** The account's session: upgrading, migrating and ending it. */
@BindingContainer
internal interface SessionBindings {
    @Binds @GlobalCoroutineScope val GlobalKaliumScope.bind: CoroutineScope
    @Binds val ForegroundActionsUseCaseImpl.bind: ForegroundActionsUseCase
    @Binds val UpgradeCurrentSessionUseCaseImpl.bind: UpgradeCurrentSessionUseCase
    @Binds val ClearUserDataUseCaseImpl.bind: ClearUserDataUseCase
    @Binds val GetProxyCredentialsUseCaseImpl.bind: GetProxyCredentialsUseCase
    @Binds val LogoutUseCaseImpl.bind: LogoutUseCase
    @Binds val PersistPersistentWebSocketConnectionStatusUseCaseImpl.bind: PersistPersistentWebSocketConnectionStatusUseCase
    @Binds val GetPersistentWebSocketStatusImpl.bind: GetPersistentWebSocketStatus

    companion object {
        @Provides fun updateApiVersions(globalScope: GlobalKaliumScope): UpdateApiVersionsUseCase = globalScope.updateApiVersions

        @Provides
        fun apiMigrationManager(
            sessionManager: SessionManager,
            metadataDAO: MetadataDAO,
            migrationV3: ApiMigrationV3,
        ): ApiMigrationManager = ApiMigrationManager(
            apiVersion = sessionManager.serverConfig().metaData.commonApiVersion.version,
            metadataDAO = metadataDAO,
            migrations = listOf(API_V3 to migrationV3),
        )
    }
}
