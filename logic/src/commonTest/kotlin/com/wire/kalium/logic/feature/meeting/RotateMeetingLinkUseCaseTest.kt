/*
 * Wire
 * Copyright (C) 2026 Wire Swiss GmbH
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.wire.kalium.logic.feature.meeting

import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.meeting.MeetingRepository
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class RotateMeetingLinkUseCaseTest {
    @Test
    fun givenRotationSucceeds_whenInvoked_thenReturnsMeetingAndForwardsOptionalPassword() = runTest {
        val repository = mock<MeetingRepository>()
        val useCase = RotateMeetingLinkUseCaseImpl(repository)
        for (password in listOf(null, "Secret123!")) {
            everySuspend { repository.rotateMeetingLink(MEETING.meetingId, password) } returns Either.Right(MEETING)

            assertEquals(RotateMeetingLinkUseCase.Result.Success(MEETING), useCase(MEETING.meetingId, password))
            verifySuspend(VerifyMode.exactly(1)) { repository.rotateMeetingLink(MEETING.meetingId, password) }
        }
    }

    @Test
    fun givenRotationFails_whenInvoked_thenReturnsOriginalFailure() = runTest {
        val repository = mock<MeetingRepository>()
        everySuspend { repository.rotateMeetingLink(MEETING.meetingId, null) } returns Either.Left(StorageFailure.DataNotFound)

        assertEquals(
            RotateMeetingLinkUseCase.Result.Failure(StorageFailure.DataNotFound),
            RotateMeetingLinkUseCaseImpl(repository)(MEETING.meetingId),
        )
    }

    private companion object {
        val MEETING = TestMeeting.MEETING.copy(link = "https://wire.test/new-link", hasPassword = true)
    }
}
