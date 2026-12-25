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

package com.wire.kalium.logic.feature.user.linkPreviews

import com.wire.kalium.common.functional.fold
import com.wire.kalium.logic.data.properties.UserPropertyRepository
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Use case that allows observing whether link preview generation is enabled for the current user.
 */
public interface ObserveLinkPreviewsEnabledUseCase {
    public suspend operator fun invoke(): Flow<Boolean>
}

@Inject
internal class ObserveLinkPreviewsEnabledUseCaseImpl(
    private val userPropertyRepository: UserPropertyRepository,
) : ObserveLinkPreviewsEnabledUseCase {

    override suspend fun invoke(): Flow<Boolean> =
        userPropertyRepository.observeLinkPreviewsStatus().map { result ->
            result.fold({ false }, { it })
        }
}
