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
package com.wire.kalium.logic.sync.receiver.handler

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.featureConfig.MeetingsConfigModel
import com.wire.kalium.logic.data.featureConfig.Status
import com.wire.kalium.logic.data.sync.SlowSyncRepository

class MeetingsConfigHandler(
    private val userConfigRepository: UserConfigRepository,
    private val slowSyncRepository: SlowSyncRepository,
) {
    suspend fun handle(model: MeetingsConfigModel?): Either<CoreFailure, Unit> {
        val newState = model?.status == Status.ENABLED
        val previousState = userConfigRepository.isMeetingsEnabled()
        return userConfigRepository.setMeetingsEnabled(newState)
            .onSuccess {
                if (newState && previousState != newState) { // Meetings feature has been enabled
                    slowSyncRepository.clearLastSlowSyncCompletionInstant() // restart slow sync to fetch meetings
                }
            }
    }

    suspend fun handlePremium(model: MeetingsConfigModel?): Either<CoreFailure, Unit> =
        userConfigRepository.setMeetingsPremiumEnabled(model?.status == Status.ENABLED)
}
