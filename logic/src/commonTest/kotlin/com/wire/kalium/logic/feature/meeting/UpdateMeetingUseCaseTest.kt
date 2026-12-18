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
package com.wire.kalium.logic.feature.meeting

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.MLSFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.analytics.MetricEvent.MlsResetCause
import com.wire.kalium.logic.data.conversation.resetMLSConversation.ResetMLSConversationResult
import com.wire.kalium.logic.data.conversation.resetMLSConversation.ResetMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.mls.MLSAdditionResult
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.MeetingId
import com.wire.kalium.logic.data.meeting.UpdateMeeting
import com.wire.kalium.logic.data.meeting.Meeting
import com.wire.kalium.logic.data.meeting.MeetingDataSource
import com.wire.kalium.logic.data.meeting.MeetingRepository
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.publicuser.RefreshUsersWithoutMetadataUseCase
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementImpl
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertEquals

class UpdateMeetingUseCaseTest {

    @Test
    fun givenUpdateMeetingSucceeds_whenInvoking_thenReturnsSuccessAndRefreshesUsersWithoutMetadata() = runTest {
        val (arrangement, useCase) = Arrangement()
            .withInsertIncompleteUsersSuccess(UPSERT_MEETING)
            .withUpdateMeetingReturning(MEETING_ID, UPSERT_MEETING, Either.Right(MLSAdditionResult.Empty))
            .arrange()

        val result = useCase(MEETING_ID, UPSERT_MEETING)

        assertEquals(UpdateMeetingUseCase.Result.Success.Complete, result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userRepository.insertOrIgnoreIncompleteUsers(UPSERT_MEETING.otherParticipants)
            arrangement.meetingRepository.updateMeeting(
                meetingId = MEETING_ID,
                meeting = UPSERT_MEETING,
                generateOccurrencesFrom = any(),
                generateOccurrencesUntil = any(),
                transactionContext = arrangement.transactionContext
            )
            arrangement.refreshUsersWithoutMetadata()
        }
        verifySuspend(VerifyMode.not) {
            arrangement.resetMLSConversation(any(), any(), any())
        }
    }

    @Test
    fun givenUpdateMeetingFailsWithResetConversationResolution_whenInvoking_thenResetsConversationAndReturnsSuccess() = runTest {
        val establishMlsFailure = MeetingDataSource.EstablishMLSFailure(
            conversationId = CONVERSATION_ID,
            reason = MLSFailure.MessageRejected(NetworkFailure.MlsMessageRejectedFailure.InvalidLeafNodeIndex),
            meetingId = MEETING_ID,
        )
        val (arrangement, useCase) = Arrangement()
            .withInsertIncompleteUsersSuccess(UPSERT_MEETING)
            .withUpdateMeetingReturning(MEETING_ID, UPSERT_MEETING, Either.Left(establishMlsFailure))
            .withResetConversationReturning(CONVERSATION_ID, ResetMLSConversationResult.Success)
            .arrange()

        val result = useCase(MEETING_ID, UPSERT_MEETING)

        assertEquals(UpdateMeetingUseCase.Result.Success.Partial(MeetingSaveWarning.ConversationSetupFailed), result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.resetMLSConversation(
                CONVERSATION_ID,
                arrangement.transactionContext,
                MlsResetCause.INVALID_LEAF_NODE_INDEX,
            )
            arrangement.refreshUsersWithoutMetadata()
        }
    }

    @Test
    fun givenUpdateMeetingFailsWithUpdateConversationNameFailure_whenInvoking_thenReturnsUpdateConversationNameFailure() = runTest {
        val updateConversationNameFailure = MeetingDataSource.UpdateConversationNameFailure(
            conversationId = CONVERSATION_ID,
            reason = CoreFailure.MissingClientRegistration,
        )
        val (arrangement, useCase) = Arrangement()
            .withInsertIncompleteUsersSuccess(UPSERT_MEETING)
            .withUpdateMeetingReturning(MEETING_ID, UPSERT_MEETING, Either.Left(updateConversationNameFailure))
            .arrange()

        val result = useCase(MEETING_ID, UPSERT_MEETING)

        assertEquals(UpdateMeetingUseCase.Result.Failure.UpdateConversationNameFailure(CONVERSATION_ID), result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingRepository.updateMeeting(
                meetingId = MEETING_ID,
                meeting = UPSERT_MEETING,
                generateOccurrencesFrom = any(),
                generateOccurrencesUntil = any(),
                transactionContext = arrangement.transactionContext
            )
        }
        verifySuspend(VerifyMode.not) {
            arrangement.resetMLSConversation(any(), any(), any())
            arrangement.refreshUsersWithoutMetadata()
        }
    }

    @Test
    fun givenPartialAdd_whenUpdating_thenReturnsParticipantWarning() = runTest {
        val userId = UPSERT_MEETING.otherParticipants.single()
        val (_, useCase) = Arrangement()
            .withInsertIncompleteUsersSuccess(UPSERT_MEETING)
            .withUpdateMeetingReturning(MEETING_ID, UPSERT_MEETING, Either.Right(MLSAdditionResult(emptySet(), emptySet(), setOf(userId))))
            .arrange()

        assertEquals(
            UpdateMeetingUseCase.Result.Success.Partial(
                MeetingSaveWarning.AddParticipantsFailed(
                    mapOf(userId to NetworkFailure.FederatedBackendFailure.FailedDomains(listOf(userId.domain)))
                )
            ),
            useCase(MEETING_ID, UPSERT_MEETING)
        )
    }

    @Test
    fun givenSavedMeetingRemovalFails_whenUpdating_thenReturnsRemovalWarning() = runTest {
        val failure = MeetingDataSource.SavedMeetingFailure(
            MEETING_ID, CONVERSATION_ID, CoreFailure.Unknown(null), MeetingDataSource.SavedMeetingFailure.Stage.REMOVE_PARTICIPANTS
        )
        val (_, useCase) = Arrangement()
            .withInsertIncompleteUsersSuccess(UPSERT_MEETING)
            .withUpdateMeetingReturning(MEETING_ID, UPSERT_MEETING, Either.Left(failure))
            .arrange()

        assertEquals(UpdateMeetingUseCase.Result.Success.Partial(MeetingSaveWarning.RemoveParticipantsFailed), useCase(MEETING_ID, UPSERT_MEETING))
    }

    @Test
    fun givenSavedMeetingAdditionFails_whenUpdating_thenMapsAffectedParticipantsAndPreservesCause() = runTest {
        val failedUser = UPSERT_MEETING.otherParticipants.single()
        val meeting = UPSERT_MEETING.copy(otherParticipants = listOf(failedUser, UserId("added", failedUser.domain)))
        val cause = CoreFailure.MissingKeyPackages(setOf(failedUser))
        val failure = MeetingDataSource.SavedMeetingFailure(
            meetingId = MEETING_ID,
            conversationId = CONVERSATION_ID,
            reason = cause,
            stage = MeetingDataSource.SavedMeetingFailure.Stage.ADD_PARTICIPANTS,
            participants = meeting.otherParticipants
        )
        val (_, useCase) = Arrangement()
            .withInsertIncompleteUsersSuccess(meeting)
            .withUpdateMeetingReturning(MEETING_ID, meeting, Either.Left(failure))
            .arrange()

        val result = assertIs<UpdateMeetingUseCase.Result.Success.Partial>(useCase(MEETING_ID, meeting))
        val warning = assertIs<MeetingSaveWarning.AddParticipantsFailed>(result.warning)

        assertEquals(setOf(failedUser), warning.participants.keys)
        assertSame(cause, warning.participants[failedUser])
    }

    @Test
    fun givenNetworkOrUnexpectedUpdateFailure_whenInvoking_thenPreservesOriginalCause() = runTest {
        val failures = listOf(NetworkFailure.NoNetworkConnection(null), CoreFailure.Unknown(IllegalStateException("update failed")))
        failures.forEach { failure ->
            val (_, useCase) = Arrangement()
                .withInsertIncompleteUsersSuccess(UPSERT_MEETING)
                .withUpdateMeetingReturning(MEETING_ID, UPSERT_MEETING, Either.Left(failure))
                .arrange()

            val result = assertIs<UpdateMeetingUseCase.Result.Failure.Other>(useCase(MEETING_ID, UPSERT_MEETING))

            assertSame(failure, result.coreFailure)
        }
    }

    private class Arrangement : CryptoTransactionProviderArrangement by CryptoTransactionProviderArrangementImpl() {
        val meetingRepository = mock<MeetingRepository>(mode = MockMode.autoUnit)
        val userRepository = mock<UserRepository>(mode = MockMode.autoUnit)
        val refreshUsersWithoutMetadata = mock<RefreshUsersWithoutMetadataUseCase>(mode = MockMode.autoUnit)
        val resetMLSConversation = mock<ResetMLSConversationUseCase>(mode = MockMode.autoUnit)

        fun withInsertIncompleteUsersSuccess(meeting: UpdateMeeting) = apply {
            everySuspend { userRepository.insertOrIgnoreIncompleteUsers(meeting.otherParticipants) } returns Either.Right(Unit)
        }

        fun withUpdateMeetingReturning(
            meetingId: MeetingId,
            meeting: UpdateMeeting,
            result: Either<CoreFailure, MLSAdditionResult>
        ) = apply {
            everySuspend {
                meetingRepository.updateMeeting(
                    meetingId = meetingId,
                    meeting = meeting,
                    generateOccurrencesFrom = any(),
                    generateOccurrencesUntil = any(),
                    transactionContext = transactionContext
                )
            } returns result
        }

        fun withResetConversationReturning(conversationId: ConversationId, result: ResetMLSConversationResult) = apply {
            everySuspend {
                resetMLSConversation(conversationId, transactionContext, MlsResetCause.INVALID_LEAF_NODE_INDEX)
            } returns result
        }

        suspend fun arrange(): Pair<Arrangement, UpdateMeetingUseCase> {
            withTransactionReturning(Either.Right(MLSAdditionResult.Empty))
            return this to UpdateMeetingUseCaseImpl(
                meetingRepository = meetingRepository,
                userRepository = userRepository,
                refreshUsersWithoutMetadata = refreshUsersWithoutMetadata,
                resetMLSConversation = resetMLSConversation,
                transactionProvider = cryptoTransactionProvider,
            )
        }
    }

    private companion object {
        val MEETING_ID = MeetingId("meetingId", "domain")
        val CONVERSATION_ID = ConversationId("conversationId", "domain")
        val UPSERT_MEETING = UpdateMeeting(
            title = "Meeting",
            startTime = Instant.parse("2026-08-01T12:00:00.000Z"),
            endTime = Instant.parse("2026-08-01T13:00:00.000Z"),
            tzid = "Europe/Berlin",
            recurrence = Meeting.Recurrence(
                frequency = Meeting.Recurrence.Frequency.WEEKLY,
                interval = 1L,
                until = Instant.parse("2026-12-01T00:00:00.000Z")
            ),
            otherParticipants = listOf(UserId("participant", "domain")),
            type = Meeting.Type.SCHEDULED,
        )
    }
}
