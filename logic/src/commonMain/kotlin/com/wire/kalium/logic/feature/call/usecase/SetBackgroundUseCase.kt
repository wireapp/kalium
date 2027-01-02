/*
 * Wire
 * Copyright (C) 2025 Wire Swiss GmbH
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
package com.wire.kalium.logic.feature.call.usecase

import com.wire.kalium.logic.feature.call.CallBackgroundManager
import dev.zacsweers.metro.Inject

/**
 * This use case is responsible for informing AVS about the app being in the background.
 */
public interface SetBackgroundUseCase {
    /**
     * @param background true if the app is in the background, false otherwise.
     */
    public suspend operator fun invoke(background: Boolean)
}

@Inject
internal class SetBackgroundUseCaseImpl(
    private val callBackgroundManager: CallBackgroundManager
) : SetBackgroundUseCase {

    override suspend operator fun invoke(background: Boolean) {
        callBackgroundManager.setBackground(background)
    }
}
