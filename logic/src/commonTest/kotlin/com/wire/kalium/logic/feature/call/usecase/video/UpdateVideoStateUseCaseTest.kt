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

package com.wire.kalium.logic.feature.call.usecase.video

import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.call.VideoState
import com.wire.kalium.logic.data.id.ConversationId
import dev.mokkery.MockMode
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify
import dev.mokkery.verify.VerifyMode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class UpdateVideoStateUseCaseTest {

    private val callRepository = mock<CallRepository>(mode = MockMode.autoUnit)
    private val updateVideoStateUseCase = UpdateVideoStateUseCase(callRepository)

    @Test
    fun givenStartedVideoState_whenUseCaseInvoked_thenInvokeUpdateVideoState() = runTest {
        updateVideoStateUseCase(conversationId, VideoState.STARTED)

        verify(VerifyMode.exactly(1)) {
            callRepository.updateIsCameraOnById(conversationId, true)
        }
    }

    @Test
    fun givenPausedVideoState_whenUseCaseInvoked_thenDoNotInvokeUpdateVideoState() = runTest {
        updateVideoStateUseCase(conversationId, VideoState.PAUSED)

        verify(VerifyMode.not) {
            callRepository.updateIsCameraOnById(any(), any())
        }
    }

    private companion object {
        val conversationId = ConversationId("value", "domain")
    }
}
