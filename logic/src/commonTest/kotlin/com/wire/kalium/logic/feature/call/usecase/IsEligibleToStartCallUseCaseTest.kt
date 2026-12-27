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

import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.test_util.TestKaliumDispatcher
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

internal class IsEligibleToStartCallUseCaseTest {

    val userConfigRepository = mock<UserConfigRepository>(mode = MockMode.autoUnit)

    val callRepository = mock<CallRepository>(mode = MockMode.autoUnit)

    private lateinit var isEligibleToStartCall: IsEligibleToStartCallUseCase

    @BeforeTest
    fun setUp() {
        isEligibleToStartCall = IsEligibleToStartCallUseCaseImpl(
            userConfigRepository = userConfigRepository,
            callRepository = callRepository,
            dispatcher = TestKaliumDispatcher
        )
    }

    @Test
    fun givenAnStorageErrorOccurred_whenVerifyingIfUserIsEligibleToStartGroupCallWithNoEstablishedCall_thenReturnUnavailable() =
        runTest(TestKaliumDispatcher.main) {
            val result = checkEligibility(establishedCall = null, STORAGE_ERROR, Conversation.Type.Group.Regular)

            assertEquals(ConferenceCallingResult.Disabled.Unavailable, result)
        }

    @Test
    fun givenAnStorageErrorOccurred_whenVerifyingIfUserIsEligibleToStartOneOnOneCallWithNoEstablishedCall_thenReturnEnabled() =
        runTest(TestKaliumDispatcher.main) {
            val result = checkEligibility(establishedCall = null, STORAGE_ERROR, Conversation.Type.OneOnOne)

            assertEquals(ConferenceCallingResult.Enabled, result)
        }

    @Test
    fun givenAnStorageErrorOccurred_whenVerifyingIfUserIsEligibleToStartGroupCallWithOtherEstablishedCall_thenReturnUnavailable() =
        runTest(TestKaliumDispatcher.main) {
            val result = checkEligibility(establishedCallConversationId, STORAGE_ERROR, Conversation.Type.Group.Regular)

            assertEquals(ConferenceCallingResult.Disabled.Unavailable, result)
        }

    @Test
    fun givenUserIsEligibleToStartCall_whenVerifyingIfUserIsEligibleToStartGroupCallWithOtherEstablishedCall_thenReturnOngoingCall() =
        runTest(TestKaliumDispatcher.main) {
            val result = checkEligibility(establishedCallConversationId, Either.Right(true), Conversation.Type.Group.Regular)

            assertEquals(ConferenceCallingResult.Disabled.OngoingCall, result)
        }

    @Test
    fun givenUserIsEligibleToStartCall_whenVerifyingIfUserIsEligibleToStartGroupCallWithSameEstablishedCall_thenReturnEstablished() =
        runTest(TestKaliumDispatcher.main) {
            val result = checkEligibility(conversationId, Either.Right(true), Conversation.Type.Group.Regular)

            assertEquals(ConferenceCallingResult.Disabled.Established, result)
        }

    private suspend fun checkEligibility(
        establishedCall: ConversationId?,
        isConferenceCallingEnabled: Either<StorageFailure, Boolean>,
        conversationType: Conversation.Type
    ): ConferenceCallingResult {
        everySuspend { callRepository.establishedCallConversationId() } returns establishedCall
        everySuspend { userConfigRepository.isConferenceCallingEnabled() } returns isConferenceCallingEnabled

        return isEligibleToStartCall(conversationId, conversationType)
    }

    private companion object {
        val STORAGE_ERROR = Either.Left(StorageFailure.Generic(Throwable("error")))
        val conversationId = ConversationId(
            value = "convValue",
            domain = "convDomain"
        )
        val establishedCallConversationId = ConversationId(
            value = "establishedValue",
            domain = "establishedDomain"
        )
    }
}
