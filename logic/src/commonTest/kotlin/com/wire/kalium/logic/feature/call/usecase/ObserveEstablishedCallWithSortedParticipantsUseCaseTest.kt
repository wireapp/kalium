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

package com.wire.kalium.logic.feature.call.usecase

import app.cash.turbine.test
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.call.CallingParticipantsOrder
import com.wire.kalium.logic.framework.TestCall
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ObserveEstablishedCallWithSortedParticipantsUseCaseTest {

        private val callRepository = mock<CallRepository>(mode = MockMode.autoUnit)

        private val callingParticipantsOrder = mock<CallingParticipantsOrder>(mode = MockMode.autoUnit)

    private lateinit var observeEstablishedCallWithSortedParticipantsUseCase: ObserveEstablishedCallWithSortedParticipantsUseCase

    @BeforeTest
    fun setUp() {
        observeEstablishedCallWithSortedParticipantsUseCase = ObserveEstablishedCallWithSortedParticipantsUseCaseImpl(
            callRepository,
            callingParticipantsOrder
        )
    }

    @Test
    fun givenCallFlowEmitsANewValue_whenUseCaseIsRunning_thenAssertThatTheUseCaseIsEmittingTheRightCalls() = runTest {
        val calls = listOf(establishedCall)

        everySuspend {
            callingParticipantsOrder.reorderItems(calls.first().participants)
        } returns (calls.first().participants)

        everySuspend {
            callRepository.establishedCallsFlow()
        } returns (flowOf(calls))

        val result = observeEstablishedCallWithSortedParticipantsUseCase()

        result.test {
            assertEquals(establishedCall, awaitItem())
            awaitComplete()
        }
    }

    companion object {
        private val establishedCall = TestCall.oneOnOneEstablishedCall()
    }
}
