/*
 * Wire
 * Copyright (C) 2024 Wire Swiss GmbH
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
package com.wire.kalium.logic.feature.legalhold

import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.client.DeviceType
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.common.functional.fold
import com.wire.kalium.logic.di.account.AccountScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Use case that allows to observe the legal hold state for a given user.
 */
public interface ObserveLegalHoldStateForUserUseCase {
    public operator fun invoke(userId: UserId): Flow<LegalHoldState>
}

@Inject
@SingleIn(AccountScope::class)
internal class ObserveLegalHoldStateForUserUseCaseImpl internal constructor(
    private val clientRepository: ClientRepository
) : ObserveLegalHoldStateForUserUseCase {
    override fun invoke(userId: UserId): Flow<LegalHoldState> =
        clientRepository.observeClientsByUserId(userId).map {
            it.fold(
                {
                    LegalHoldState.Disabled
                },
                { clients ->
                    val isLegalHoldEnabled = clients.any { otherUserClient ->
                        otherUserClient.deviceType == DeviceType.LegalHold
                    }
                    if (isLegalHoldEnabled) {
                        LegalHoldState.Enabled
                    } else {
                        LegalHoldState.Disabled
                    }
                }
            )
        }
}

public sealed class LegalHoldState {
    public data object Enabled : LegalHoldState()
    public data object Disabled : LegalHoldState()
}
