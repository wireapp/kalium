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

package com.wire.kalium.logic.feature.team

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.logic.feature.featureConfig.SyncFeatureConfigsUseCase
import com.wire.kalium.logic.feature.user.SyncContactsUseCase
import com.wire.kalium.logic.feature.user.SyncSelfUserUseCase
import com.wire.kalium.logic.feature.user.UpdateSelfUserSupportedProtocolsUseCase
import com.wire.kalium.logic.feature.user.toEither

/**
 * Fetches what changes when self joins a team: the self user with its team and role, team settings, the team and contacts.
 * Runs the same steps as slow sync, in the same order, but skips the ones joining a team doesn't affect.
 */
@Suppress("LongParameterList")
internal class RefreshSelfTeamMembershipUseCase(
    private val syncSelfUser: SyncSelfUserUseCase,
    private val invalidateTeamId: () -> Unit,
    private val syncFeatureConfigs: SyncFeatureConfigsUseCase,
    private val updateSupportedProtocols: UpdateSelfUserSupportedProtocolsUseCase,
    private val syncSelfTeam: SyncSelfTeamUseCase,
    private val syncContacts: SyncContactsUseCase,
) {
    suspend operator fun invoke(): Either<CoreFailure, Unit> =
        syncSelfUser()
            .onSuccess { invalidateTeamId() }
            .flatMap { syncFeatureConfigs() }
            .flatMap { updateSupportedProtocols().toEither().map { } }
            .flatMap { syncSelfTeam() }
            .flatMap { syncContacts() }
}
