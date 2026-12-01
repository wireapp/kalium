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
package com.wire.kalium.logic.data.meeting

import app.cash.turbine.test
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.common.functional.isRight
import com.wire.kalium.cryptography.CryptoTransactionContext
import com.wire.kalium.cryptography.MlsCoreCryptoContext
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.ConversationRepositoryTest
import com.wire.kalium.logic.data.conversation.ConversationSyncReason
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.conversation.MutedConversationStatus
import com.wire.kalium.logic.data.conversation.PersistConversationsUseCase
import com.wire.kalium.logic.data.conversation.mls.MLSAdditionResult
import com.wire.kalium.logic.data.conversation.mls.PendingActionsRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.GroupID
import com.wire.kalium.logic.data.id.MeetingId
import com.wire.kalium.logic.data.id.toApi
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.id.toModel
import com.wire.kalium.logic.data.mls.CipherSuite
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.di.MapperProvider
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.test_util.TestNetworkException
import com.wire.kalium.network.api.authenticated.conversation.ConvProtocol
import com.wire.kalium.network.api.authenticated.conversation.ConversationRenameResponse
import com.wire.kalium.network.api.authenticated.conversation.ConversationResponse
import com.wire.kalium.network.api.authenticated.conversation.ConversationResponseDTO
import com.wire.kalium.network.api.authenticated.meeting.MeetingInvitationsRequest
import com.wire.kalium.network.api.authenticated.meeting.RotateMeetingLinkRequest
import com.wire.kalium.network.api.authenticated.meeting.MeetingDTO
import com.wire.kalium.network.api.authenticated.meeting.MeetingFrequencyDTO
import com.wire.kalium.network.api.authenticated.meeting.MeetingRecurrenceDTO
import com.wire.kalium.network.api.authenticated.meeting.UpsertMeetingResponse
import com.wire.kalium.network.api.authenticated.meeting.toMeetingDTO
import com.wire.kalium.network.api.base.authenticated.meeting.MeetingApi
import com.wire.kalium.network.utils.NetworkResponse
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import com.wire.kalium.persistence.dao.meeting.MeetingDao
import com.wire.kalium.persistence.dao.meeting.MeetingEntity
import com.wire.kalium.persistence.dao.meeting.MeetingOccurrenceDetailsEntity
import com.wire.kalium.persistence.dao.meeting.MeetingOccurrenceEntity
import com.wire.kalium.persistence.dao.meeting.MeetingOccurrencesGenerator.GenerationLimit
import com.wire.kalium.persistence.dao.meeting.MeetingParticipantEntity
import com.wire.kalium.persistence.dao.meeting.MeetingReminderEntity
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.answering.throws
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant
import com.wire.kalium.network.api.model.ConversationId as ApiConversationId
import com.wire.kalium.network.api.model.MeetingId as NetworkMeetingId
import com.wire.kalium.network.api.model.UserId as ApiUserId

class MeetingRepositoryTest {

    @Test
    fun givenLinkRotationSucceeds_whenRotating_thenPersistsUpdatedLinkAndPasswordStatus() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val creatorId = UserId("user1", "domain")
        val response = upsertMeetingResponse().copy(link = "https://wire.test/new-link", hasPassword = true)
        val updatedMeeting = response.toMeetingDTO()
        val (arrangement, repository) = Arrangement()
            .withInsertOrIgnoreIncompleteUsersSuccess(listOf(creatorId))
            .withFetchUsersIfUnknownSuccess(setOf(creatorId))
            .arrange()
        everySuspend {
            arrangement.meetingApi.rotateMeetingLink(meetingId.toApi(), RotateMeetingLinkRequest("Secret123!"))
        } returns NetworkResponse.Success(response, emptyMap(), HttpStatusCode.OK.value)

        val result = repository.rotateMeetingLink(meetingId, "Secret123!")

        val entity = requireNotNull(arrangement.meetingMapper.fromApiToDao(updatedMeeting))
        assertEquals(Either.Right(arrangement.meetingMapper.fromDaoToModel(entity)), result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingDao.upsertMeetings(listOf(entity), any())
        }
        verifySuspend(VerifyMode.not) { arrangement.meetingApi.fetchMeeting(any()) }
    }

    @Test
    fun givenLinkRotationFails_whenRotating_thenDoesNotFetchOrPersistMeeting() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val (arrangement, repository) = Arrangement().arrange()
        everySuspend {
            arrangement.meetingApi.rotateMeetingLink(meetingId.toApi(), RotateMeetingLinkRequest())
        } returns NetworkResponse.Error(TestNetworkException.generic)

        assertIs<Either.Left<CoreFailure>>(repository.rotateMeetingLink(meetingId, null))
        verifySuspend(VerifyMode.not) {
            arrangement.meetingApi.fetchMeeting(any())
            arrangement.meetingDao.upsertMeetings(any(), any())
        }
    }

    @Test
    fun whenFetchAndPersistMeetings_thenMeetingsAreFetchedAndPersistedWithNowDateTime() = runTest {
        val creatorId = UserId("user1", "domain")
        val meetingDTO = meetingDTO(creatorId = creatorId.toApi())
        val (arrangement, repository) = Arrangement()
            .withFetchMeetingsSuccess(listOf(meetingDTO))
            .withFetchConversationsSuccess()
            .withPersistConversationsSuccess()
            .withInsertOrIgnoreIncompleteUsersSuccess(listOf(creatorId))
            .withFetchUsersIfUnknownSuccess(setOf(creatorId))
            .arrange()
        val generateOccurrencesFrom = Instant.parse("2026-05-01T00:00:00Z")
        val generateOccurrencesUntil = Instant.parse("2026-07-01T00:00:00Z")
        val expectedMeetingEntity = requireNotNull(arrangement.meetingMapper.fromApiToDao(meetingDTO))
        val expectedMeeting = arrangement.meetingMapper.fromDaoToModel(expectedMeetingEntity)

        val result = repository.fetchAndPersistMeetings(arrangement.transactionContext, generateOccurrencesFrom, generateOccurrencesUntil)

        assertTrue(result.isRight())
        assertContentEquals(listOf(expectedMeeting), result.getOrNull())
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingApi.fetchMeetings()
            arrangement.meetingDao.upsertMeetings(
                meetings = listOf(expectedMeetingEntity),
                generateOccurrencesWindow = GenerationLimit.Window(generateOccurrencesFrom, generateOccurrencesUntil),
                removeMeetingsAbsentFromUpsertList = true,
            )
        }
    }

    @Test
    fun whenFetchAndPersistMeetings_thenCreatorsAndConversationsArePreparedOnceBeforePersistingMeetings() = runTest {
        val creatorId = UserId("user1", "domain")
        val meetings = listOf(
            meetingDTO(
                meetingId = NetworkMeetingId("meeting1", "domain"),
                conversationId = ApiConversationId("conversation1", "domain"),
                creatorId = creatorId.toApi(),
                title = "Meeting 1"
            ),
            meetingDTO(
                meetingId = NetworkMeetingId("meeting2", "domain"),
                conversationId = ApiConversationId("conversation1", "domain"),
                creatorId = creatorId.toApi(),
                title = "Meeting 2"
            )
        )
        val (arrangement, repository) = Arrangement()
            .withFetchMeetingsSuccess(meetings)
            .withFetchConversationsSuccess()
            .withPersistConversationsSuccess()
            .withInsertOrIgnoreIncompleteUsersSuccess(listOf(creatorId))
            .withFetchUsersIfUnknownSuccess(setOf(creatorId))
            .arrange()
        val expectedMeetingEntities = meetings.map { requireNotNull(arrangement.meetingMapper.fromApiToDao(it)) }

        val result = repository.fetchAndPersistMeetings(arrangement.transactionContext)

        assertTrue(result.isRight())
        verifySuspend(VerifyMode.exhaustiveOrder) {
            arrangement.userRepository.insertOrIgnoreIncompleteUsers(userIds = listOf(creatorId))
            arrangement.userRepository.fetchUsersIfUnknownByIds(ids = setOf(creatorId))
            arrangement.conversationRepository.fetchConversationListDetails(meetings.map { it.conversationId.toModel() }.distinct())
            arrangement.persistConversations(
                arrangement.transactionContext, listOf(ConversationRepositoryTest.CONVERSATION_RESPONSE), false, any()
            )
            arrangement.meetingDao.upsertMeetings(
                meetings = expectedMeetingEntities,
                generateOccurrencesWindow = any(),
                removeMeetingsAbsentFromUpsertList = true,
            )
        }
    }

    @Test
    fun givenEmptyMeetingResponse_whenFetching_thenRemoveStaleMeetingsWithoutFetchingConversations() = runTest {
        val (arrangement, repository) = Arrangement()
            .withFetchMeetingsSuccess(emptyList())
            .arrange()

        val result = repository.fetchAndPersistMeetings(arrangement.transactionContext)

        assertEquals(Either.Right(emptyList()), result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingDao.upsertMeetings(emptyList(), any(), true)
        }
        verifySuspend(VerifyMode.not) {
            arrangement.conversationRepository.fetchConversationListDetails(any())
            arrangement.userRepository.insertOrIgnoreIncompleteUsers(any())
        }
    }

    @Test
    fun givenOnlyUnsupportedMeetings_whenFetching_thenRemoveStaleMeetingsWithoutFetchingConversations() = runTest {
        val unsupported = meetingDTO(
            recurrence = MeetingRecurrenceDTO(frequency = MeetingFrequencyDTO.WEEKLY, interval = 7L, until = null)
        )
        val (arrangement, repository) = Arrangement()
            .withFetchMeetingsSuccess(listOf(unsupported))
            .arrange()

        val result = repository.fetchAndPersistMeetings(arrangement.transactionContext)

        assertEquals(Either.Right(emptyList()), result)

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingDao.upsertMeetings(emptyList(), any(), true)
        }
        verifySuspend(VerifyMode.not) {
            arrangement.conversationRepository.fetchConversationListDetails(any())
            arrangement.userRepository.insertOrIgnoreIncompleteUsers(any())
        }
    }

    @Test
    fun givenMeetingListFetchFailure_whenFetching_thenFailWithoutChangingStoredMeetings() = runTest {
        val arrangement = Arrangement()
        everySuspend { arrangement.meetingApi.fetchMeetings() } returns NetworkResponse.Error(TestNetworkException.generic)
        val (_, repository) = arrangement.arrange()

        assertIs<Either.Left<CoreFailure>>(repository.fetchAndPersistMeetings(arrangement.transactionContext))
        verifySuspend(VerifyMode.not) {
            arrangement.userRepository.insertOrIgnoreIncompleteUsers(any())
            arrangement.conversationRepository.fetchConversationListDetails(any())
            arrangement.meetingDao.upsertMeetings(any(), any(), any())
        }
    }

    @Test
    fun givenConversationFetchFailure_whenFetchingMeetings_thenContinueMeetingPersistence() = runTest {
        val dto = meetingDTO()
        val arrangement = Arrangement().withFetchMeetingsSuccess(listOf(dto))
            .withInsertOrIgnoreIncompleteUsersSuccess(listOf(dto.creatorId.toModel()))
            .withFetchUsersIfUnknownSuccess(setOf(dto.creatorId.toModel()))
        everySuspend { arrangement.conversationRepository.fetchConversationListDetails(any()) } returns
            Either.Left(NetworkFailure.NoNetworkConnection(null))
        val (_, repository) = arrangement.arrange()

        assertTrue(repository.fetchAndPersistMeetings(arrangement.transactionContext).isRight())
        verifySuspend(VerifyMode.exactly(1)) { arrangement.meetingDao.upsertMeetings(any(), any(), true) }
        verifySuspend(VerifyMode.not) { arrangement.persistConversations(any(), any(), any(), any()) }
    }

    @Test
    fun givenConversationPersistenceFailure_whenFetchingMeetings_thenContinueMeetingPersistence() = runTest {
        val dto = meetingDTO()
        val (arrangement, repository) = Arrangement().withFetchMeetingsSuccess(listOf(dto))
            .withInsertOrIgnoreIncompleteUsersSuccess(listOf(dto.creatorId.toModel()))
            .withFetchUsersIfUnknownSuccess(setOf(dto.creatorId.toModel()))
            .withFetchConversationsSuccess()
            .withPersistConversationsFailure(StorageFailure.DataNotFound)
            .arrange()

        assertTrue(repository.fetchAndPersistMeetings(arrangement.transactionContext).isRight())
        verifySuspend(VerifyMode.exactly(1)) { arrangement.meetingDao.upsertMeetings(any(), any(), true) }
    }

    @Test
    fun givenMeetingPersistenceFailure_whenFetching_thenReturnFetchedMeetingsWithoutFailingSync() = runTest {
        val dto = meetingDTO()
        val arrangement = Arrangement().withFetchMeetingsSuccess(listOf(dto))
            .withInsertOrIgnoreIncompleteUsersSuccess(listOf(dto.creatorId.toModel()))
            .withFetchUsersIfUnknownSuccess(setOf(dto.creatorId.toModel()))
            .withFetchConversationsSuccess().withPersistConversationsSuccess()
        everySuspend { arrangement.meetingDao.upsertMeetings(any(), any(), true) } throws RuntimeException("storage failure")
        val (_, repository) = arrangement.arrange()
        val expected = arrangement.meetingMapper.fromDaoToModel(requireNotNull(arrangement.meetingMapper.fromApiToDao(dto)))

        assertEquals(Either.Right(listOf(expected)), repository.fetchAndPersistMeetings(arrangement.transactionContext))
    }

    @Test
    fun whenFetchAndPersistMeeting_thenMeetingIsFetchedAndPersistedWithNowDateTime() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val creatorId = UserId("user1", "domain")
        val meetingDTO = meetingDTO(meetingId = meetingId.toApi(), creatorId = creatorId.toApi())
        val (arrangement, repository) = Arrangement()
            .withFetchMeetingSuccess(meetingId, meetingDTO)
            .withInsertOrIgnoreIncompleteUsersSuccess(listOf(creatorId))
            .withFetchUsersIfUnknownSuccess(setOf(creatorId))
            .arrange()
        val generateOccurrencesFrom = Instant.parse("2026-05-01T00:00:00Z")
        val generateOccurrencesUntil = Instant.parse("2026-07-01T00:00:00Z")
        val expectedMeetingEntity = requireNotNull(arrangement.meetingMapper.fromApiToDao(meetingDTO))
        val expectedMeeting = arrangement.meetingMapper.fromDaoToModel(expectedMeetingEntity)

        val result = repository.fetchAndPersistMeeting(meetingId, generateOccurrencesFrom, generateOccurrencesUntil)

        assertTrue(result.isRight())
        assertEquals(expectedMeeting, result.getOrNull())
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingApi.fetchMeeting(meetingId = meetingId.toApi())
            arrangement.meetingDao.upsertMeetings(
                meetings = listOf(expectedMeetingEntity),
                generateOccurrencesWindow = GenerationLimit.Window(generateOccurrencesFrom, generateOccurrencesUntil)
            )
        }
    }

    @Test
    fun whenFetchAndPersistMeeting_thenCreatorIsPreparedOnceBeforePersistingMeeting() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val creatorId = UserId("user1", "domain")
        val meetingDTO = meetingDTO(meetingId = meetingId.toApi(), creatorId = creatorId.toApi())
        val (arrangement, repository) = Arrangement()
            .withFetchMeetingSuccess(meetingId, meetingDTO)
            .withInsertOrIgnoreIncompleteUsersSuccess(listOf(creatorId))
            .withFetchUsersIfUnknownSuccess(setOf(creatorId))
            .arrange()
        val expectedMeetingEntity = requireNotNull(arrangement.meetingMapper.fromApiToDao(meetingDTO))

        val result = repository.fetchAndPersistMeeting(meetingId)

        assertTrue(result.isRight())
        verifySuspend(VerifyMode.exhaustiveOrder) {
            arrangement.userRepository.insertOrIgnoreIncompleteUsers(userIds = listOf(creatorId))
            arrangement.userRepository.fetchUsersIfUnknownByIds(ids = setOf(creatorId))
            arrangement.meetingDao.upsertMeetings(meetings = listOf(expectedMeetingEntity), generateOccurrencesWindow = any())
        }
    }

    @Test
    fun givenUnsupportedMeeting_whenFetchAndPersistMeeting_thenReturnsMeetingNotSupportedFailureAndMeetingIsNotPersistedLocally() =
        runTest {
            val meetingId = MeetingId("meeting1", "domain")
            val meetingDTO = meetingDTO(
                meetingId = meetingId.toApi(),
                recurrence = MeetingRecurrenceDTO(frequency = MeetingFrequencyDTO.WEEKLY, interval = 7L, until = null)
            )
            val (arrangement, repository) = Arrangement()
                .withFetchMeetingSuccess(meetingId, meetingDTO)
                .arrange()

            val result = repository.fetchAndPersistMeeting(meetingId)

            assertEquals(MeetingDataSource.MeetingNotSupportedFailure, assertIs<Either.Left<CoreFailure>>(result).value)
            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.meetingApi.fetchMeeting(meetingId.toApi())
            }
            verifySuspend(VerifyMode.not) {
                arrangement.userRepository.insertOrIgnoreIncompleteUsers(any())
                arrangement.userRepository.fetchUsersIfUnknownByIds(any())
                arrangement.meetingDao.upsertMeetings(any(), any())
            }
        }

    @Test
    fun givenApiFetchMeetingFails_whenFetchAndPersistMeeting_thenReturnsNetworkFailureAndMeetingIsNotPersistedLocally() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val (arrangement, repository) = Arrangement()
            .withFetchMeetingFailure(meetingId)
            .arrange()

        val result = repository.fetchAndPersistMeeting(meetingId)

        assertIs<Either.Left<NetworkFailure.ServerMiscommunication>>(result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingApi.fetchMeeting(meetingId.toApi())
        }
        verifySuspend(VerifyMode.not) {
            arrangement.meetingDao.upsertMeetings(any(), any())
        }
    }

    @Test
    fun givenPersistingMeetingFails_whenFetchAndPersistMeeting_thenReturnsStorageFailure() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val creatorId = UserId("user1", "domain")
        val meetingDTO = meetingDTO(meetingId = meetingId.toApi(), creatorId = creatorId.toApi())
        val persistenceException = RuntimeException("An error occurred persisting the meeting")
        val (arrangement, repository) = Arrangement()
            .withFetchMeetingSuccess(meetingId, meetingDTO)
            .withInsertOrIgnoreIncompleteUsersSuccess(listOf(creatorId))
            .withFetchUsersIfUnknownSuccess(setOf(creatorId))
            .withPersistMeetingFailure(persistenceException)
            .arrange()

        val result = repository.fetchAndPersistMeeting(meetingId)

        assertIs<Either.Left<StorageFailure.Generic>>(result).also {
            assertSame(persistenceException, it.value.rootCause)
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingApi.fetchMeeting(meetingId.toApi())
            arrangement.meetingDao.upsertMeetings(any(), any())
        }
    }

    @Test
    fun whenSyncMeetingOccurrences_thenDaoMethodsAreCalledWithProperDateTimes() = runTest {
        val (arrangement, repository) = Arrangement().arrange()
        val generateOccurrencesUntil = Instant.parse("2026-07-01T00:00:00Z")
        val removeOlderThan = Instant.parse("2026-05-01T00:00:00Z")

        val result = repository.syncMeetingOccurrences(removeOlderThan, generateOccurrencesUntil)

        assertTrue(result.isRight())
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingDao.removeOutdatedMeetings(removeOlderThan)
            arrangement.meetingDao.insertMissingOccurrences(GenerationLimit.Window(removeOlderThan, generateOccurrencesUntil))
        }
    }

    @Test
    fun givenDaoReturnsMeeting_whenGetMeeting_thenReturnsMappedMeeting() = runTest {
        val meetingId = MEETING_ENTITY.meetingId.toModel()
        val (arrangement, repository) = Arrangement()
            .withStoredMeeting(MEETING_ENTITY)
            .arrange()

        val result = repository.getMeeting(meetingId)

        assertIs<Either.Right<Meeting>>(result).also {
            assertEquals(arrangement.meetingMapper.fromDaoToModel(MEETING_ENTITY), result.value)
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingDao.getMeeting(meetingId.toDao())
        }
    }

    @Test
    fun givenDaoReturnsNoMeeting_whenGetMeeting_thenReturnsDataNotFound() = runTest {
        val meetingId = MeetingId("missing-meeting", "domain")
        val (arrangement, repository) = Arrangement()
            .withMissingStoredMeeting(meetingId)
            .arrange()

        val result = repository.getMeeting(meetingId)

        assertIs<Either.Left<StorageFailure.DataNotFound>>(result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingDao.getMeeting(meetingId.toDao())
        }
    }

    @Test
    fun givenApiDeleteSucceeds_whenDeleteMeeting_thenMeetingIsDeletedLocally() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val (arrangement, repository) = Arrangement()
            .withDeleteMeetingSuccess(meetingId)
            .arrange()

        val result = repository.deleteMeeting(meetingId)

        assertTrue(result.isRight())
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingApi.deleteMeeting(meetingId.toApi())
            arrangement.meetingDao.deleteMeeting(meetingId.toDao())
        }
    }

    @Test
    fun givenApiDeleteFails_whenDeleteMeeting_thenMeetingIsNotDeletedLocally() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val (arrangement, repository) = Arrangement()
            .withDeleteMeetingFailure(meetingId)
            .arrange()

        val result = repository.deleteMeeting(meetingId)

        assertIs<Either.Left<NetworkFailure.ServerMiscommunication>>(result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingApi.deleteMeeting(meetingId.toApi())
        }
        verifySuspend(VerifyMode.not) {
            arrangement.meetingDao.deleteMeeting(meetingId.toDao())
        }
    }

    @Test
    fun givenRemoteDeletionSucceedsButLocalDeletionFails_whenDeleting_thenReturnsCleanupFailure() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val exception = RuntimeException("local cleanup failed")
        val (arrangement, repository) = Arrangement()
            .withDeleteMeetingSuccess(meetingId)
            .withDeleteMeetingLocallyFailure(meetingId, exception)
            .arrange()

        val result = repository.deleteMeeting(meetingId)

        val failure = assertIs<Either.Left<MeetingDataSource.DeleteCleanupFailure>>(result).value
        assertSame(exception, assertIs<StorageFailure.Generic>(failure.reason).rootCause)
        verifySuspend(VerifyMode.exactly(1)) { arrangement.meetingApi.deleteMeeting(meetingId.toApi()) }
    }

    @Test
    fun whenDeleteMeetingLocally_thenMeetingIsDeletedLocallyWithoutApiCall() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val (arrangement, repository) = Arrangement().arrange()

        val result = repository.deleteMeetingLocally(meetingId)

        assertTrue(result.isRight())
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingDao.deleteMeeting(meetingId.toDao())
        }
        verifySuspend(VerifyMode.not) {
            arrangement.meetingApi.deleteMeeting(meetingId.toApi())
        }
    }

    @Test
    fun givenDaoDeleteFails_whenDeleteMeetingLocally_thenStorageFailureIsReturned() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val deleteException = RuntimeException("Meeting delete failed")
        val (arrangement, repository) = Arrangement()
            .withDeleteMeetingLocallyFailure(meetingId, deleteException)
            .arrange()

        val result = repository.deleteMeetingLocally(meetingId)

        assertSame(deleteException, assertIs<Either.Left<StorageFailure.Generic>>(result).value.rootCause)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingDao.deleteMeeting(meetingId.toDao())
        }
        verifySuspend(VerifyMode.not) {
            arrangement.meetingApi.deleteMeeting(meetingId.toApi())
        }
    }

    @Suppress("UnusedFlow")
    @Test
    fun givenDaoReturnsOccurrence_whenGetNextUnfinishedMeetingOccurrence_thenReturnsMappedOccurrence() = runTest {
        val meetingId = MEETING_OCCURRENCE_DETAILS.meeting.meetingId.toModel()
        val from = Instant.parse("2026-06-01T10:00:00Z")
        val occurrenceId = MEETING_OCCURRENCE_DETAILS.occurrence.occurrenceId
        val (arrangement, repository) = Arrangement()
            .withNextUnfinishedMeetingOccurrenceId(meetingId, from, occurrenceId)
            .withMeetingOccurrenceDetailsFlow(occurrenceId, flowOf(MEETING_OCCURRENCE_DETAILS))
            .arrange()

        val result = repository.getNextUnfinishedMeetingOccurrence(meetingId, from)

        assertIs<Either.Right<MeetingOccurrence>>(result).also {
            assertEquals(arrangement.meetingMapper.fromDaoToModel(MEETING_OCCURRENCE_DETAILS), result.value)
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingDao.getNextUnfinishedMeetingOccurrenceDetailsId(meetingId.toDao(), from)
            arrangement.meetingDao.getMeetingOccurrenceDetailsFlow(occurrenceId)
        }
    }

    @Test
    fun givenDaoReturnsNoOccurrenceId_whenGetNextUnfinishedMeetingOccurrence_thenReturnDataNotFound() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val from = Instant.parse("2026-06-01T10:00:00Z")
        val (arrangement, repository) = Arrangement()
            .withNextUnfinishedMeetingOccurrenceId(meetingId, from, null)
            .arrange()

        val result = repository.getNextUnfinishedMeetingOccurrence(meetingId, from)

        assertIs<Either.Left<StorageFailure.DataNotFound>>(result)
        verifySuspend(VerifyMode.exactly(1)) { arrangement.meetingDao.getNextUnfinishedMeetingOccurrenceDetailsId(meetingId.toDao(), from) }
    }

    @Test
    fun givenSuccess_whenCreateNewMeeting_thenMlsGroupIsEstablishedWithParticipantsAndSelf() = runTest {
        val createMeeting = CREATE_MEETING
        val groupId = "group-id"
        val generateOccurrencesFrom = Instant.parse("2026-05-01T00:00:00Z")
        val generateOccurrencesUntil = Instant.parse("2026-07-01T00:00:00Z")
        val response = upsertMeetingResponse(
            groupId = groupId,
            epoch = 0UL,
        ).copy(link = "https://wire.example/meeting-join/?key=a&code=b")
        val (arrangement, repository) = Arrangement()
            .withCreateNewMeetingSuccess(createMeeting, response)
            .withPersistConversationsSuccess()
            .withTransactionMlsContext()
            .withMlsGroupEstablished(expectedMLSAdditionResult)
            .arrange()
        val expectedMeetingEntity = requireNotNull(arrangement.meetingMapper.fromApiToDao(response.toMeetingDTO()))

        val result = repository.createNewMeeting(
            meeting = createMeeting,
            generateOccurrencesFrom = generateOccurrencesFrom,
            generateOccurrencesUntil = generateOccurrencesUntil,
            transactionContext = arrangement.transactionContext,
        )

        assertTrue(result.isRight())
        assertEquals(CreateNewMeetingResult(response.conversation.id.toModel(), expectedMLSAdditionResult, meetingId = response.meetingId.toModel()), result.getOrNull())
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingApi.createNewMeeting(arrangement.meetingMapper.fromModelToCreateApi(createMeeting))
            arrangement.persistConversations(
                transactionContext = arrangement.transactionContext,
                conversations = listOf(response.conversation),
                invalidateMembers = true,
                reason = ConversationSyncReason.Other
            )
            arrangement.meetingDao.upsertMeetings(
                meetings = listOf(expectedMeetingEntity),
                generateOccurrencesWindow = GenerationLimit.Window(generateOccurrencesFrom, generateOccurrencesUntil)
            )
            arrangement.mlsConversationRepository.establishMLSGroup(
                mlsContext = arrangement.mlsContext,
                groupID = GroupID(groupId),
                members = createMeeting.otherParticipants + arrangement.selfUserId,
                publicKeys = null,
                allowSkippingUsersWithoutKeyPackages = true
            )
        }
    }

    @Test
    fun givenApiCreateFails_whenCreateNewMeeting_thenLocalStateIsNotUpdated() = runTest {
        val createMeeting = CREATE_MEETING
        val (arrangement, repository) = Arrangement()
            .withCreateNewMeetingFailure(createMeeting)
            .arrange()

        val result = repository.createNewMeeting(
            meeting = createMeeting,
            transactionContext = arrangement.transactionContext,
        )

        assertIs<Either.Left<NetworkFailure.ServerMiscommunication>>(result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingApi.createNewMeeting(arrangement.meetingMapper.fromModelToCreateApi(createMeeting))
        }
        verifySuspend(VerifyMode.not) {
            arrangement.persistConversations(any(), any(), any(), any())
            arrangement.meetingDao.upsertMeetings(any(), any())
            arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any())
        }
    }

    @Test
    fun givenPersistConversationsFails_whenCreateNewMeeting_thenMeetingIsNotPersistedAndMlsGroupIsNotEstablished() = runTest {
        val createMeeting = CREATE_MEETING
        val response = upsertMeetingResponse()
        val failure = NetworkFailure.NoNetworkConnection(null)
        val (arrangement, repository) = Arrangement()
            .withCreateNewMeetingSuccess(createMeeting, response)
            .withPersistConversationsFailure(failure)
            .arrange()

        val result = repository.createNewMeeting(
            meeting = createMeeting,
            transactionContext = arrangement.transactionContext,
        )

        assertEquals(failure, assertIs<Either.Left<MeetingDataSource.SavedMeetingFailure>>(result).value.reason)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingApi.createNewMeeting(arrangement.meetingMapper.fromModelToCreateApi(createMeeting))
            arrangement.persistConversations(
                transactionContext = arrangement.transactionContext,
                conversations = listOf(response.conversation),
                invalidateMembers = true,
                reason = ConversationSyncReason.Other
            )
        }
        verifySuspend(VerifyMode.not) {
            arrangement.meetingDao.upsertMeetings(any(), any())
            arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any())
        }
    }

    @Test
    fun givenMeetingPersistenceFails_whenCreateNewMeeting_thenFailureIsReturnedAndMlsGroupIsNotEstablished() = runTest {
        val createMeeting = CREATE_MEETING
        val response = upsertMeetingResponse()
        val error = RuntimeException("Meeting persistence failed")
        val (arrangement, repository) = Arrangement()
            .withCreateNewMeetingSuccess(createMeeting, response)
            .withPersistConversationsSuccess()
            .withPersistMeetingFailure(error)
            .arrange()
        val expectedMeetingEntity = requireNotNull(arrangement.meetingMapper.fromApiToDao(response.toMeetingDTO()))

        val result = repository.createNewMeeting(
            meeting = createMeeting,
            transactionContext = arrangement.transactionContext,
        )

        assertIs<Either.Left<MeetingDataSource.SavedMeetingFailure>>(result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingApi.createNewMeeting(arrangement.meetingMapper.fromModelToCreateApi(createMeeting))
            arrangement.persistConversations(
                transactionContext = arrangement.transactionContext,
                conversations = listOf(response.conversation),
                invalidateMembers = true,
                reason = ConversationSyncReason.Other
            )
            arrangement.meetingDao.upsertMeetings(
                meetings = listOf(expectedMeetingEntity),
                generateOccurrencesWindow = any()
            )
        }
        verifySuspend(VerifyMode.not) {
            arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any())
        }
    }

    @Test
    fun givenEstablishMlsGroupFails_whenCreateNewMeeting_thenEstablishMlsFailureIsReturnedAndRecoveryIsEnqueued() = runTest {
        val createMeeting = CREATE_MEETING
        val response = upsertMeetingResponse()
        val failure = CoreFailure.MissingKeyPackages(setOf(TestUser.OTHER.id))
        val (arrangement, repository) = Arrangement()
            .withCreateNewMeetingSuccess(createMeeting, response)
            .withPersistConversationsSuccess()
            .withTransactionMlsContext()
            .withMlsGroupEstablishmentFailure(failure)
            .arrange()
        val expectedMeetingEntity = requireNotNull(arrangement.meetingMapper.fromApiToDao(response.toMeetingDTO()))

        val result = repository.createNewMeeting(
            meeting = createMeeting,
            transactionContext = arrangement.transactionContext,
        )

        val resultFailure = assertIs<Either.Left<MeetingDataSource.EstablishMLSFailure>>(result).value
        assertEquals(response.conversation.id.toModel(), resultFailure.conversationId)
        assertIs<CoreFailure.MissingKeyPackages>(resultFailure.reason)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingApi.createNewMeeting(arrangement.meetingMapper.fromModelToCreateApi(createMeeting))
            arrangement.persistConversations(
                transactionContext = arrangement.transactionContext,
                conversations = listOf(response.conversation),
                invalidateMembers = true,
                reason = ConversationSyncReason.Other
            )
            arrangement.meetingDao.upsertMeetings(
                meetings = listOf(expectedMeetingEntity),
                generateOccurrencesWindow = any()
            )
            arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any())
            arrangement.pendingActionsRepository.enqueuePendingMLSGroupJoin(response.conversation.id.toModel())
        }
    }

    @Test
    fun givenMlsGroupAlreadyEstablished_whenCreateNewMeeting_thenMlsGroupIsNotEstablishedAgain() = runTest {
        val createMeeting = CREATE_MEETING
        val response = upsertMeetingResponse(epoch = 1UL)
        val (arrangement, repository) = Arrangement()
            .withCreateNewMeetingSuccess(createMeeting, response)
            .withPersistConversationsSuccess()
            .arrange()
        val expectedMeetingEntity = requireNotNull(arrangement.meetingMapper.fromApiToDao(response.toMeetingDTO()))

        val result = repository.createNewMeeting(
            meeting = createMeeting,
            transactionContext = arrangement.transactionContext,
        )

        assertTrue(result.isRight())
        assertEquals(CreateNewMeetingResult(response.conversation.id.toModel(), MLSAdditionResult.Empty, meetingId = response.meetingId.toModel()), result.getOrNull())
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingApi.createNewMeeting(arrangement.meetingMapper.fromModelToCreateApi(createMeeting))
            arrangement.persistConversations(
                transactionContext = arrangement.transactionContext,
                conversations = listOf(response.conversation),
                invalidateMembers = true,
                reason = ConversationSyncReason.Other
            )
            arrangement.meetingDao.upsertMeetings(
                meetings = listOf(expectedMeetingEntity),
                generateOccurrencesWindow = any()
            )
        }
        verifySuspend(VerifyMode.not) {
            arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any())
            arrangement.pendingActionsRepository.enqueuePendingMLSGroupJoin(any())
        }
    }

    @Test
    fun givenApiUpdateSucceeds_whenUpdateMeeting_thenMeetingAndConversationArePersisted() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val meeting = UPDATE_MEETING
        val response = upsertMeetingResponse(epoch = 1UL)
        val generateOccurrencesFrom = Instant.parse("2026-05-01T00:00:00Z")
        val generateOccurrencesUntil = Instant.parse("2026-07-01T00:00:00Z")
        val conversationId = response.conversationId.toModel()
        val conversation = meetingConversation(conversationId = conversationId)
        val (arrangement, repository) = Arrangement()
            .withStoredMeeting(MEETING_ENTITY.copy(meetingId = meetingId.toDao(), conversationId = conversationId.toDao()))
            .withConversation(conversation)
            .withConversationMembers(conversationId, listOf(TestUser.SELF.id) + meeting.otherParticipants)
            .withUpdateMeetingSuccess(meetingId, meeting, response)
            .withChangeConversationNameSuccess(conversationId, meeting.title)
            .withPersistConversationsSuccess()
            .arrange()
        val responseWithUpdatedConversationName = response.withConversationName(meeting.title)
        val expectedMeetingEntity = requireNotNull(
            arrangement.meetingMapper.fromApiToDao(responseWithUpdatedConversationName.toMeetingDTO())
        )

        val result = repository.updateMeeting(
            meetingId = meetingId,
            meeting = meeting,
            generateOccurrencesFrom = generateOccurrencesFrom,
            generateOccurrencesUntil = generateOccurrencesUntil,
            transactionContext = arrangement.transactionContext,
        )

        assertTrue(result.isRight())
        assertEquals(MLSAdditionResult.Empty, result.getOrNull())
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingDao.getMeeting(meetingId.toDao())
            arrangement.conversationRepository.getConversationById(conversationId)
            arrangement.conversationRepository.getConversationMembers(conversationId = conversationId)
            arrangement.meetingApi.updateMeeting(
                meetingId = meetingId.toApi(),
                request = arrangement.meetingMapper.fromModelToUpdateApi(meeting)
            )
            arrangement.conversationRepository.changeConversationName(
                conversationId = conversationId,
                conversationName = meeting.title
            )
            arrangement.persistConversations(
                transactionContext = arrangement.transactionContext,
                conversations = listOf(responseWithUpdatedConversationName.conversation),
                invalidateMembers = true,
                reason = ConversationSyncReason.Other,
            )
            arrangement.meetingDao.upsertMeetings(
                meetings = listOf(expectedMeetingEntity),
                generateOccurrencesWindow = GenerationLimit.Window(generateOccurrencesFrom, generateOccurrencesUntil)
            )
        }
    }

    @Test
    fun givenApiUpdateFails_whenUpdateMeeting_thenMeetingIsNotPersistedLocally() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val meeting = UPDATE_MEETING
        val conversationId = MEETING_ENTITY.conversationId.toModel()
        val conversation = meetingConversation(conversationId = conversationId)
        val (arrangement, repository) = Arrangement()
            .withStoredMeeting(MEETING_ENTITY.copy(meetingId = meetingId.toDao(), conversationId = conversationId.toDao()))
            .withConversation(conversation)
            .withConversationMembers(conversationId, listOf(TestUser.SELF.id) + meeting.otherParticipants)
            .withUpdateMeetingFailure(meetingId, meeting)
            .arrange()

        val result = repository.updateMeeting(
            meetingId = meetingId,
            meeting = meeting,
            transactionContext = arrangement.transactionContext,
        )

        assertIs<Either.Left<NetworkFailure.ServerMiscommunication>>(result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingDao.getMeeting(meetingId.toDao())
            arrangement.conversationRepository.getConversationById(conversationId)
            arrangement.meetingApi.updateMeeting(
                meetingId = meetingId.toApi(),
                request = arrangement.meetingMapper.fromModelToUpdateApi(meeting)
            )
        }
        verifySuspend(VerifyMode.not) {
            arrangement.persistConversations(any(), any(), any(), any())
            arrangement.meetingDao.upsertMeetings(any(), any())
            arrangement.conversationRepository.changeConversationName(any(), any())
        }
    }

    @Test
    fun givenPersistingMeetingFails_whenUpdateMeeting_thenReturnsStorageFailure() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val meeting = UPDATE_MEETING
        val response = upsertMeetingResponse(epoch = 1UL)
        val generateOccurrencesFrom = Instant.parse("2026-05-01T00:00:00Z")
        val generateOccurrencesUntil = Instant.parse("2026-07-01T00:00:00Z")
        val conversationId = response.conversationId.toModel()
        val conversation = meetingConversation(conversationId = conversationId)
        val persistenceException = RuntimeException("An error occurred persisting the meeting")
        val (arrangement, repository) = Arrangement()
            .withStoredMeeting(MEETING_ENTITY.copy(meetingId = meetingId.toDao(), conversationId = conversationId.toDao()))
            .withConversation(conversation)
            .withConversationMembers(conversationId, listOf(TestUser.SELF.id) + meeting.otherParticipants)
            .withUpdateMeetingSuccess(meetingId, meeting, response)
            .withChangeConversationNameSuccess(conversationId, meeting.title)
            .withPersistConversationsSuccess()
            .withPersistMeetingFailure(persistenceException)
            .arrange()
        val responseWithUpdatedConversationName = response.withConversationName(meeting.title)
        val expectedMeetingEntity = requireNotNull(
            arrangement.meetingMapper.fromApiToDao(responseWithUpdatedConversationName.toMeetingDTO())
        )

        val result = repository.updateMeeting(
            meetingId = meetingId,
            meeting = meeting,
            generateOccurrencesFrom = generateOccurrencesFrom,
            generateOccurrencesUntil = generateOccurrencesUntil,
            transactionContext = arrangement.transactionContext,
        )

        assertSame(
            persistenceException,
            assertIs<StorageFailure.Generic>(assertIs<Either.Left<MeetingDataSource.SavedMeetingFailure>>(result).value.reason).rootCause
        )
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingDao.getMeeting(meetingId.toDao())
            arrangement.conversationRepository.getConversationById(conversationId)
            arrangement.conversationRepository.getConversationMembers(conversationId = conversationId)
            arrangement.meetingApi.updateMeeting(
                meetingId = meetingId.toApi(),
                request = arrangement.meetingMapper.fromModelToUpdateApi(meeting)
            )
            arrangement.conversationRepository.changeConversationName(
                conversationId = conversationId,
                conversationName = meeting.title
            )
            arrangement.persistConversations(
                transactionContext = arrangement.transactionContext,
                conversations = listOf(responseWithUpdatedConversationName.conversation),
                invalidateMembers = true,
                reason = ConversationSyncReason.Other,
            )
            arrangement.meetingDao.upsertMeetings(
                meetings = listOf(expectedMeetingEntity),
                generateOccurrencesWindow = GenerationLimit.Window(generateOccurrencesFrom, generateOccurrencesUntil)
            )
        }
    }

    @Test
    fun givenUpdatingMlsMembersFails_whenUpdateMeeting_thenSavedMeetingAndParticipantFailureAreReturned() = runTest {
        val participantToAdd = UserId("participant-add", "domain")
        val meetingId = MeetingId("meeting1", "domain")
        val meeting = UPDATE_MEETING.copy(otherParticipants = listOf(participantToAdd))
        val groupId = GroupID("group-id")
        val mlsCipherSuiteTag = 1
        val conversationId = MEETING_ENTITY.conversationId.toModel()
        val conversation = meetingConversation(
            conversationId = conversationId,
            groupId = groupId,
            cipherSuite = CipherSuite.fromTag(mlsCipherSuiteTag)
        )
        val failure = CoreFailure.MissingKeyPackages(setOf(participantToAdd))
        val (arrangement, repository) = Arrangement()
            .withStoredMeeting(MEETING_ENTITY.copy(meetingId = meetingId.toDao(), conversationId = conversationId.toDao()))
            .withConversation(conversation)
            .withConversationMembers(conversationId, listOf(TestUser.SELF.id))
            .withMlsContext()
            .withAddMembersToMlsGroupFailure(groupId, listOf(participantToAdd), failure)
            .withUpdateMeetingSuccess(meetingId, meeting, upsertMeetingResponse(epoch = 1UL))
            .withChangeConversationNameSuccess(conversationId, meeting.title)
            .withPersistConversationsSuccess()
            .arrange()

        val result = repository.updateMeeting(
            meetingId = meetingId,
            meeting = meeting,
            transactionContext = arrangement.transactionContext,
        )

        val savedFailure = assertIs<Either.Left<MeetingDataSource.SavedMeetingFailure>>(result).value
        assertEquals(failure, savedFailure.reason)
        assertEquals(MeetingDataSource.SavedMeetingFailure.Stage.ADD_PARTICIPANTS, savedFailure.stage)
        assertEquals(listOf(participantToAdd), savedFailure.participants)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationRepository.changeConversationName(any(), any())
            arrangement.meetingDao.upsertMeetings(any(), any())
            arrangement.persistConversations(any(), any(), any(), any())
            arrangement.meetingApi.updateMeeting(any(), any())
            arrangement.meetingDao.getMeeting(meetingId.toDao())
            arrangement.conversationRepository.getConversationById(conversationId)
            arrangement.conversationRepository.getConversationMembers(conversationId = conversationId)
            arrangement.mlsConversationRepository.addMemberToMLSGroup(
                mlsContext = arrangement.mlsContext,
                groupID = groupId,
                userIdList = listOf(participantToAdd),
                cipherSuite = CipherSuite.fromTag(mlsCipherSuiteTag),
                allowPartialMemberList = true,
            )
        }
        verifySuspend(VerifyMode.not) {
            arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any())
            arrangement.mlsConversationRepository.removeMembersFromMLSGroup(any(), any(), any())
        }
    }

    @Test
    fun givenParticipantRemovalFails_whenUpdating_thenMeetingIsPersistedAndRemovalWarningIsReturned() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val groupId = GroupID("group-id")
        val response = upsertMeetingResponse(epoch = 1UL)
        val conversationId = response.conversationId.toModel()
        val conversation = meetingConversation(conversationId = conversationId, groupId = groupId)
        val failure = CoreFailure.Unknown(null)
        val (arrangement, repository) = Arrangement()
            .withStoredMeeting(MEETING_ENTITY.copy(meetingId = meetingId.toDao(), conversationId = conversationId.toDao()))
            .withConversation(conversation)
            .withConversationMembers(conversationId, listOf(TestUser.SELF.id, TestUser.OTHER.id))
            .withMlsContext()
            .withRemoveMembersFromMlsGroupFailure(groupId, listOf(TestUser.OTHER.id), failure)
            .withUpdateMeetingSuccess(meetingId, UPDATE_MEETING.copy(otherParticipants = emptyList()), response)
            .withChangeConversationNameSuccess(conversationId, UPDATE_MEETING.title)
            .withPersistConversationsSuccess()
            .arrange()

        val result = repository.updateMeeting(meetingId, UPDATE_MEETING.copy(otherParticipants = emptyList()), transactionContext = arrangement.transactionContext)

        val savedFailure = assertIs<Either.Left<MeetingDataSource.SavedMeetingFailure>>(result).value
        assertEquals(MeetingDataSource.SavedMeetingFailure.Stage.REMOVE_PARTICIPANTS, savedFailure.stage)
        verifySuspend(VerifyMode.order) {
            arrangement.conversationRepository.getConversationMembers(conversationId)
            arrangement.meetingApi.updateMeeting(any(), any())
            arrangement.meetingDao.upsertMeetings(any(), any())
            arrangement.mlsConversationRepository.removeMembersFromMLSGroup(any(), groupId, listOf(TestUser.OTHER.id))
        }
        verifySuspend(VerifyMode.not) { arrangement.mlsConversationRepository.addMemberToMLSGroup(any(), any(), any(), any(), any()) }
    }

    @Test
    fun givenUpdatingConversationNameFails_whenUpdateMeeting_thenPersistedButUpdateConversationNameFailureIsReturned() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val meeting = UPDATE_MEETING
        val response = upsertMeetingResponse(epoch = 1UL)
        val conversationId = response.conversationId.toModel()
        val conversation = meetingConversation(conversationId = conversationId)
        val failure = CoreFailure.Unknown(RuntimeException("An error occurred updating the conversation name"))
        val (arrangement, repository) = Arrangement()
            .withStoredMeeting(MEETING_ENTITY.copy(meetingId = meetingId.toDao(), conversationId = conversationId.toDao()))
            .withConversation(conversation)
            .withConversationMembers(conversationId, listOf(TestUser.SELF.id) + meeting.otherParticipants)
            .withUpdateMeetingSuccess(meetingId, meeting, response)
            .withChangeConversationNameFailure(conversationId, meeting.title, failure)
            .withPersistConversationsSuccess()
            .arrange()
        val expectedMeetingEntity = requireNotNull(arrangement.meetingMapper.fromApiToDao(response.toMeetingDTO()))

        val result = repository.updateMeeting(
            meetingId = meetingId,
            meeting = meeting,
            transactionContext = arrangement.transactionContext,
        )

        val resultFailure = assertIs<Either.Left<MeetingDataSource.UpdateConversationNameFailure>>(result).value
        assertEquals(failure, resultFailure.reason)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingDao.getMeeting(meetingId.toDao())
            arrangement.conversationRepository.getConversationById(conversationId)
            arrangement.conversationRepository.getConversationMembers(conversationId = conversationId)
            arrangement.meetingApi.updateMeeting(
                meetingId = meetingId.toApi(),
                request = arrangement.meetingMapper.fromModelToUpdateApi(meeting)
            )
            arrangement.conversationRepository.changeConversationName(conversationId = conversationId, conversationName = meeting.title)
            arrangement.persistConversations(
                transactionContext = arrangement.transactionContext,
                conversations = listOf(response.conversation),
                invalidateMembers = true,
                reason = ConversationSyncReason.Other,
            )
            arrangement.meetingDao.upsertMeetings(meetings = listOf(expectedMeetingEntity), generateOccurrencesWindow = any())
        }
        verifySuspend(VerifyMode.not) {
            arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any())
            arrangement.mlsConversationRepository.addMemberToMLSGroup(any(), any(), any(), any(), any())
            arrangement.mlsConversationRepository.removeMembersFromMLSGroup(any(), any(), any())
        }
    }

    @Test
    fun givenMeetingConversationMlsGroupIsNotEstablished_whenUpdateMeeting_thenEstablishesMlsGroup() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val groupId = GroupID("group-id")
        val meeting = UPDATE_MEETING
        val response = upsertMeetingResponse(
            protocol = ConvProtocol.MLS,
            groupId = groupId.value,
            epoch = 0UL,
            mlsCipherSuiteTag = 1,
        )
        val expectedMlsAdditionResult = MLSAdditionResult(setOf(TestUser.OTHER.id), emptySet(), emptySet())
        val conversationId = response.conversationId.toModel()
        val conversation = meetingConversation(
            conversationId = conversationId,
            groupId = groupId,
            epoch = 0UL,
            cipherSuite = CipherSuite.fromTag(1),
            groupState = Conversation.ProtocolInfo.MLSCapable.GroupState.PENDING_JOIN
        )
        val (arrangement, repository) = Arrangement()
            .withStoredMeeting(MEETING_ENTITY.copy(meetingId = meetingId.toDao(), conversationId = conversationId.toDao()))
            .withConversation(conversation)
            .withUpdateMeetingSuccess(meetingId, meeting, response)
            .withChangeConversationNameSuccess(conversationId, meeting.title)
            .withPersistConversationsSuccess()
            .withMlsContext()
            .withEstablishMlsGroupSuccess(groupId, meeting.otherParticipants + TestUser.SELF.id, expectedMlsAdditionResult)
            .arrange()
        val responseWithUpdatedConversationName = response.withConversationName(meeting.title)
        val expectedMeetingEntity = requireNotNull(
            arrangement.meetingMapper.fromApiToDao(responseWithUpdatedConversationName.toMeetingDTO())
        )

        val result = repository.updateMeeting(
            meetingId = meetingId,
            meeting = meeting,
            transactionContext = arrangement.transactionContext,
        )

        assertTrue(result.isRight())
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingDao.getMeeting(meetingId.toDao())
            arrangement.conversationRepository.getConversationById(conversationId)
            arrangement.meetingApi.updateMeeting(
                meetingId = meetingId.toApi(),
                request = arrangement.meetingMapper.fromModelToUpdateApi(meeting)
            )
            arrangement.conversationRepository.changeConversationName(
                conversationId = conversationId,
                conversationName = meeting.title
            )
            arrangement.persistConversations(
                transactionContext = arrangement.transactionContext,
                conversations = listOf(responseWithUpdatedConversationName.conversation),
                invalidateMembers = true,
                reason = ConversationSyncReason.Other,
            )
            arrangement.meetingDao.upsertMeetings(meetings = listOf(expectedMeetingEntity), generateOccurrencesWindow = any())
            arrangement.mlsConversationRepository.establishMLSGroup(
                mlsContext = arrangement.mlsContext,
                groupID = groupId,
                members = meeting.otherParticipants + TestUser.SELF.id,
                publicKeys = null,
                allowSkippingUsersWithoutKeyPackages = true
            )
        }
        verifySuspend(VerifyMode.not) {
            arrangement.conversationRepository.getConversationMembers(any())
            arrangement.mlsConversationRepository.addMemberToMLSGroup(any(), any(), any(), any(), any())
            arrangement.mlsConversationRepository.removeMembersFromMLSGroup(any(), any(), any())
        }
    }

    @Test
    fun givenEstablishedMlsGroupAndParticipantsChanged_whenUpdateMeeting_thenMlsMembersAreUpdated() = runTest {
        val participantToKeep = UserId("participant-keep", "domain")
        val participantToAdd = UserId("participant-add", "domain")
        val participantToRemove = UserId("participant-remove", "domain")
        val meetingId = MeetingId("meeting1", "domain")
        val meeting = UPDATE_MEETING.copy(otherParticipants = listOf(participantToKeep, participantToAdd))
        val groupId = GroupID("group-id")
        val mlsCipherSuiteTag = 1
        val response = upsertMeetingResponse(
            protocol = ConvProtocol.MLS,
            groupId = groupId.value,
            epoch = 1UL,
            mlsCipherSuiteTag = mlsCipherSuiteTag
        )
        val expectedMlsAdditionResult = MLSAdditionResult(setOf(participantToAdd), emptySet(), emptySet())
        val conversationId = response.conversationId.toModel()
        val conversation = meetingConversation(
            conversationId = conversationId,
            groupId = groupId,
            cipherSuite = CipherSuite.fromTag(mlsCipherSuiteTag)
        )
        val (arrangement, repository) = Arrangement()
            .withStoredMeeting(MEETING_ENTITY.copy(meetingId = meetingId.toDao(), conversationId = conversationId.toDao()))
            .withConversation(conversation)
            .withConversationMembers(conversationId, listOf(TestUser.SELF.id, participantToKeep, participantToRemove))
            .withMlsContext()
            .withRemoveMembersFromMlsGroupSuccess(groupId, listOf(participantToRemove))
            .withAddMembersToMlsGroupSuccess(groupId, listOf(participantToAdd), expectedMlsAdditionResult)
            .withUpdateMeetingSuccess(meetingId, meeting, response)
            .withChangeConversationNameSuccess(conversationId, meeting.title)
            .withPersistConversationsSuccess()
            .arrange()
        val responseWithUpdatedConversationName = response.withConversationName(meeting.title)
        val expectedMeetingEntity = requireNotNull(
            arrangement.meetingMapper.fromApiToDao(responseWithUpdatedConversationName.toMeetingDTO())
        )

        val result = repository.updateMeeting(
            meetingId = meetingId,
            meeting = meeting,
            transactionContext = arrangement.transactionContext,
        )

        assertTrue(result.isRight())
        assertEquals(expectedMlsAdditionResult, result.getOrNull())
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingDao.getMeeting(meetingId.toDao())
            arrangement.conversationRepository.getConversationById(conversationId)
            arrangement.conversationRepository.getConversationMembers(conversationId = conversationId)
            arrangement.mlsConversationRepository.removeMembersFromMLSGroup(
                mlsContext = arrangement.mlsContext,
                groupID = groupId,
                userIdList = listOf(participantToRemove),
            )
            arrangement.mlsConversationRepository.addMemberToMLSGroup(
                mlsContext = arrangement.mlsContext,
                groupID = groupId,
                userIdList = listOf(participantToAdd),
                cipherSuite = CipherSuite.fromTag(mlsCipherSuiteTag),
                allowPartialMemberList = true,
            )
            arrangement.meetingApi.updateMeeting(
                meetingId = meetingId.toApi(),
                request = arrangement.meetingMapper.fromModelToUpdateApi(meeting)
            )
            arrangement.conversationRepository.changeConversationName(
                conversationId = conversationId,
                conversationName = meeting.title
            )
            arrangement.persistConversations(
                transactionContext = arrangement.transactionContext,
                conversations = listOf(responseWithUpdatedConversationName.conversation),
                invalidateMembers = true,
                reason = ConversationSyncReason.Other,
            )
            arrangement.meetingDao.upsertMeetings(
                meetings = listOf(expectedMeetingEntity),
                generateOccurrencesWindow = any()
            )
        }
        verifySuspend(VerifyMode.not) {
            arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any())
        }
    }

    @Test
    fun givenEstablishedMlsGroupAndParticipantsUnchanged_whenUpdateMeeting_thenMlsMembersAreNotUpdated() = runTest {
        val participantOne = UserId("participant-one", "domain")
        val participantTwo = UserId("participant-two", "domain")
        val meetingId = MeetingId("meeting1", "domain")
        val meeting = UPDATE_MEETING.copy(otherParticipants = listOf(participantOne, participantTwo))
        val groupId = GroupID("group-id")
        val mlsCipherSuiteTag = 1
        val response = upsertMeetingResponse(
            protocol = ConvProtocol.MLS,
            groupId = groupId.value,
            epoch = 1UL,
            mlsCipherSuiteTag = mlsCipherSuiteTag
        )
        val conversationId = response.conversationId.toModel()
        val conversation = meetingConversation(
            conversationId = conversationId,
            groupId = groupId,
            cipherSuite = CipherSuite.fromTag(mlsCipherSuiteTag)
        )
        val (arrangement, repository) = Arrangement()
            .withStoredMeeting(MEETING_ENTITY.copy(meetingId = meetingId.toDao(), conversationId = conversationId.toDao()))
            .withConversation(conversation)
            .withConversationMembers(conversationId, listOf(TestUser.SELF.id, participantOne, participantTwo))
            .withUpdateMeetingSuccess(meetingId, meeting, response)
            .withChangeConversationNameSuccess(conversationId, meeting.title)
            .withPersistConversationsSuccess()
            .arrange()
        val responseWithUpdatedConversationName = response.withConversationName(meeting.title)
        val expectedMeetingEntity = requireNotNull(
            arrangement.meetingMapper.fromApiToDao(responseWithUpdatedConversationName.toMeetingDTO())
        )

        val result = repository.updateMeeting(
            meetingId = meetingId,
            meeting = meeting,
            transactionContext = arrangement.transactionContext,
        )

        assertTrue(result.isRight())
        assertEquals(MLSAdditionResult.Empty, result.getOrNull())
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingDao.getMeeting(meetingId.toDao())
            arrangement.conversationRepository.getConversationById(conversationId)
            arrangement.conversationRepository.getConversationMembers(conversationId = conversationId)
            arrangement.meetingApi.updateMeeting(
                meetingId = meetingId.toApi(),
                request = arrangement.meetingMapper.fromModelToUpdateApi(meeting)
            )
            arrangement.conversationRepository.changeConversationName(
                conversationId = conversationId,
                conversationName = meeting.title
            )
            arrangement.persistConversations(
                transactionContext = arrangement.transactionContext,
                conversations = listOf(responseWithUpdatedConversationName.conversation),
                invalidateMembers = true,
                reason = ConversationSyncReason.Other,
            )
            arrangement.meetingDao.upsertMeetings(
                meetings = listOf(expectedMeetingEntity),
                generateOccurrencesWindow = any()
            )
        }
        verifySuspend(VerifyMode.not) {
            arrangement.mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any())
            arrangement.mlsConversationRepository.addMemberToMLSGroup(any(), any(), any(), any(), any())
            arrangement.mlsConversationRepository.removeMembersFromMLSGroup(any(), any(), any())
        }
    }

    @Test
    fun observedOccurrencesPreserveParticipantSelectionAndNullableAvatarsForEveryConversationType() = runTest {
        val avatarId = QualifiedIDEntity("asset", "assets.example")
        val otherId = QualifiedIDEntity("other", "remote.example")
        val participants = listOf(
            MeetingParticipantEntity(MEETING_ENTITY.conversationId, MEETING_ENTITY.creatorId, "Creator", 4, avatarId),
            MeetingParticipantEntity(MEETING_ENTITY.conversationId, otherId, "Other", 7, null)
        )
        listOf(
            ConversationEntity.Type.MEETING to MeetingOccurrence.ConversationType.Meeting,
            ConversationEntity.Type.ONE_ON_ONE to MeetingOccurrence.ConversationType.OneOnOne,
            ConversationEntity.Type.GROUP to MeetingOccurrence.ConversationType.Group,
            ConversationEntity.Type.CHANNEL to MeetingOccurrence.ConversationType.Channel(true)
        ).forEach { (type, expectedType) ->
            val details = MEETING_OCCURRENCE_DETAILS.copy(conversationType = type, participants = participants)
            val (_, repository) = Arrangement()
                .withMeetingOccurrenceDetailsFlow(details.occurrence.occurrenceId, flowOf(details, details.copy(participants = participants.take(1))))
                .arrange()
            repository.observeMeetingOccurrence(details.occurrence.occurrenceId).test {
                val occurrence = requireNotNull(awaitItem())
                assertEquals(expectedType, occurrence.conversationType)
                assertEquals(
                    listOf(
                        MeetingOccurrence.Participant(MEETING_ENTITY.creatorId.toModel(), "Creator", 4, avatarId.toModel()),
                        MeetingOccurrence.Participant(otherId.toModel(), "Other", 7, null)
                    ), occurrence.participants
                )
                assertEquals(listOf(MEETING_ENTITY.creatorId.toModel()), awaitItem()?.participants?.map { it.userId })
                awaitComplete()
            }
        }
    }

    @Test
    fun givenReminderEntity_whenGettingNextReminder_thenMapsAllFields() = runTest {
        val reminderStart = Instant.parse("2026-06-01T10:00:00Z")
        val from = Instant.parse("2026-06-01T09:00:00Z")
        val entity = meetingReminderEntity(1, reminderStart)
        val (arrangement, repository) = Arrangement()
            .withGetNextMeetingReminder(from, entity)
            .arrange()

        assertEquals(arrangement.meetingMapper.fromDaoToModel(entity), repository.getNextMeetingReminder(from))
    }

    @Test
    fun givenReminderEntities_whenGettingRemindersWithin_thenPreservesOrderAndMapsFields() = runTest {
        val reminderStart = Instant.parse("2026-06-01T10:00:00Z")
        val start = Instant.parse("2026-06-01T09:00:00Z")
        val end = Instant.parse("2026-06-01T12:00:00Z")
        val secondReminderStart = Instant.parse("2026-06-01T11:00:00Z")
        val entities = listOf(meetingReminderEntity(1, reminderStart), meetingReminderEntity(2, secondReminderStart))
        val (arrangement, repository) = Arrangement()
            .withGetMeetingRemindersWithin(start, end, entities)
            .arrange()

        assertEquals(entities.map { arrangement.meetingMapper.fromDaoToModel(it) }, repository.getMeetingRemindersWithin(start, end))
    }

    @Test
    fun givenChangedEmailInvitees_whenUpdating_thenOnlyAddedAndRemovedAddressesUseInvitationEndpoints() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val meeting = UPDATE_MEETING.copy(invitedEmails = listOf("kept@example.com", "added@example.com"))
        val response = upsertMeetingResponse(epoch = 1UL).copy(invitedEmails = meeting.invitedEmails)
        val conversationId = response.conversationId.toModel()
        val arrangement = Arrangement()
            .withStoredMeeting(MEETING_ENTITY.copy(
                meetingId = meetingId.toDao(), conversationId = conversationId.toDao(),
                invitedEmails = listOf("KEPT@example.com", "removed@example.com")
            ))
            .withConversation(meetingConversation(conversationId = conversationId))
            .withConversationMembers(conversationId, listOf(TestUser.SELF.id) + meeting.otherParticipants)
            .withUpdateMeetingSuccess(meetingId, meeting, response)
            .withChangeConversationNameSuccess(conversationId, meeting.title)
            .withPersistConversationsSuccess()
            .withInsertOrIgnoreIncompleteUsersSuccess(listOf(response.creatorId.toModel()))
            .withFetchUsersIfUnknownSuccess(setOf(response.creatorId.toModel()))
        everySuspend { arrangement.meetingApi.addInvitations(any(), any()) } returns
            NetworkResponse.Success(Unit, mapOf(), HttpStatusCode.OK.value)
        everySuspend { arrangement.meetingApi.deleteInvitations(any(), any()) } returns
            NetworkResponse.Success(Unit, mapOf(), HttpStatusCode.OK.value)
        val (_, repository) = arrangement.arrange()

        val result = repository.updateMeeting(meetingId, meeting, transactionContext = arrangement.transactionContext)

        assertTrue(result.isRight())
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.meetingApi.addInvitations(meetingId.toApi(), MeetingInvitationsRequest(listOf("added@example.com")))
            arrangement.meetingApi.deleteInvitations(meetingId.toApi(), MeetingInvitationsRequest(listOf("removed@example.com")))
            arrangement.meetingDao.upsertMeetings(
                meetings = listOf(requireNotNull(arrangement.meetingMapper.fromApiToDao(response.toMeetingDTO()))),
                generateOccurrencesWindow = any(),
            )
        }
        verifySuspend(VerifyMode.exactly(0)) { arrangement.meetingApi.fetchMeeting(any()) }
    }

    @Test
    fun givenInvitationRequestFails_whenUpdating_thenFailureIsReturnedAndMeetingIsNotUpdated() = runTest {
        val meetingId = MeetingId("meeting1", "domain")
        val arrangement = Arrangement().withStoredMeeting(MEETING_ENTITY.copy(meetingId = meetingId.toDao()))
        everySuspend { arrangement.meetingApi.addInvitations(any(), any()) } returns NetworkResponse.Error(TestNetworkException.generic)
        val (_, repository) = arrangement.arrange()

        val result = repository.updateMeeting(
            meetingId, UPDATE_MEETING.copy(invitedEmails = listOf("added@example.com")),
            transactionContext = arrangement.transactionContext,
        )

        assertTrue(result is Either.Left)
        verifySuspend(VerifyMode.exactly(0)) {
            arrangement.meetingApi.updateMeeting(any(), any())
            arrangement.meetingApi.fetchMeeting(any())
        }
    }

    @Test
    fun givenOneInvitationRequestFails_whenUpdating_thenReturnsFailureWithoutFetchingOrUpdatingMeeting() = runTest {
        listOf(true, false).forEach { removalFails ->
            val meetingId = MeetingId("meeting1", "domain")
            val arrangement = Arrangement()
                .withStoredMeeting(MEETING_ENTITY.copy(
                    meetingId = meetingId.toDao(),
                    invitedEmails = listOf("removed@example.com")
                ))
            everySuspend { arrangement.meetingApi.addInvitations(any(), any()) } returns if (removalFails) {
                NetworkResponse.Success(Unit, mapOf(), HttpStatusCode.OK.value)
            } else {
                NetworkResponse.Error(TestNetworkException.generic)
            }
            everySuspend { arrangement.meetingApi.deleteInvitations(any(), any()) } returns if (removalFails) {
                NetworkResponse.Error(TestNetworkException.generic)
            } else {
                NetworkResponse.Success(Unit, mapOf(), HttpStatusCode.OK.value)
            }
            val (_, repository) = arrangement.arrange()

            val result = repository.updateMeeting(
                meetingId,
                UPDATE_MEETING.copy(invitedEmails = listOf("added@example.com")),
                transactionContext = arrangement.transactionContext,
            )

            assertTrue(result is Either.Left)
            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.meetingApi.addInvitations(meetingId.toApi(), MeetingInvitationsRequest(listOf("added@example.com")))
                arrangement.meetingApi.deleteInvitations(meetingId.toApi(), MeetingInvitationsRequest(listOf("removed@example.com")))
            }
            verifySuspend(VerifyMode.exactly(0)) {
                arrangement.meetingApi.updateMeeting(any(), any())
                arrangement.meetingApi.fetchMeeting(any())
                arrangement.meetingDao.upsertMeetings(any(), any(), any())
            }
        }
    }

    @Test
    fun givenGuestJoinSucceeds_whenJoining_thenPersistConversationAndMeetingWithoutRemovingOtherMeetings() = runTest {
        val meeting = upsertMeetingResponse()
        val creatorId = meeting.creatorId.toModel()
        val (arrangement, repository) = Arrangement()
            .withPersistConversationsSuccess()
            .withInsertOrIgnoreIncompleteUsersSuccess(listOf(creatorId))
            .withFetchUsersIfUnknownSuccess(setOf(creatorId))
            .arrange()
        everySuspend { arrangement.meetingApi.joinViaCode("domain", "key", "code", "password") } returns
            NetworkResponse.Success(meeting, mapOf(), HttpStatusCode.OK.value)
        val entity = requireNotNull(arrangement.meetingMapper.fromApiToDao(meeting.toMeetingDTO()))

        val result = repository.joinViaCode("domain", "key", "code", "password", arrangement.transactionContext)

        assertEquals(Either.Right(arrangement.meetingMapper.fromDaoToModel(entity)), result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.persistConversations(
                transactionContext = arrangement.transactionContext,
                conversations = listOf(meeting.conversation),
                invalidateMembers = true,
                reason = ConversationSyncReason.Other,
            )
            arrangement.meetingDao.upsertMeetings(listOf(entity), any(), false)
        }
        verifySuspend(VerifyMode.not) {
            arrangement.conversationRepository.fetchConversationListDetails(any())
        }
    }

    @Test
    fun givenGuestConversationPersistenceFails_whenJoining_thenDoNotPersistMeeting() = runTest {
        val meeting = upsertMeetingResponse()
        val creatorId = meeting.creatorId.toModel()
        val failure = StorageFailure.DataNotFound
        val (arrangement, repository) = Arrangement()
            .withPersistConversationsFailure(failure)
            .withInsertOrIgnoreIncompleteUsersSuccess(listOf(creatorId))
            .withFetchUsersIfUnknownSuccess(setOf(creatorId))
            .arrange()
        everySuspend { arrangement.meetingApi.joinViaCode("domain", "key", "code", null) } returns
            NetworkResponse.Success(meeting, mapOf(), HttpStatusCode.OK.value)

        val result = repository.joinViaCode("domain", "key", "code", null, arrangement.transactionContext)

        assertEquals(Either.Left(failure), result)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.persistConversations(
                transactionContext = arrangement.transactionContext,
                conversations = listOf(meeting.conversation),
                invalidateMembers = true,
                reason = ConversationSyncReason.Other,
            )
        }
        verifySuspend(VerifyMode.not) {
            arrangement.conversationRepository.fetchConversationListDetails(any())
            arrangement.meetingDao.upsertMeetings(any(), any(), any())
        }
    }

    @Test
    fun givenGuestJoinFails_whenJoining_thenDoNotPersistMeetingOrConversation() = runTest {
        val (arrangement, repository) = Arrangement().arrange()
        everySuspend { arrangement.meetingApi.joinViaCode("domain", "key", "code", null) } returns
            NetworkResponse.Error(TestNetworkException.generic)

        val result = repository.joinViaCode("domain", "key", "code", null, arrangement.transactionContext)

        assertIs<Either.Left<CoreFailure>>(result)
        verifySuspend(VerifyMode.not) {
            arrangement.persistConversations(any(), any(), any(), any())
            arrangement.meetingDao.upsertMeetings(any(), any(), any())
        }
    }

    inner class Arrangement {
        internal val selfUserId = TestUser.SELF.id
        internal val meetingDao = mock<MeetingDao>(mode = MockMode.autoUnit)
        internal val meetingApi = mock<MeetingApi>(mode = MockMode.autoUnit)
        internal val persistConversations = mock<PersistConversationsUseCase>(mode = MockMode.autoUnit)
        internal val mlsConversationRepository = mock<MLSConversationRepository>(mode = MockMode.autoUnit)
        internal val conversationRepository = mock<ConversationRepository>(mode = MockMode.autoUnit)
        internal val pendingActionsRepository = mock<PendingActionsRepository>(mode = MockMode.autoUnit)
        internal val userRepository = mock<UserRepository>(mode = MockMode.autoUnit)
        internal val transactionContext = mock<CryptoTransactionContext>(mode = MockMode.autoUnit)
        internal val mlsContext = mock<MlsCoreCryptoContext>(mode = MockMode.autoUnit)
        internal val meetingMapper = MapperProvider.meetingMapper()
        internal val conversationMapper = MapperProvider.conversationMapper(selfUserId)
        internal val idMapper = MapperProvider.idMapper()

        internal fun withFetchConversationsSuccess() = apply {
            everySuspend { conversationRepository.fetchConversationListDetails(any()) } returns Either.Right(
                ConversationResponseDTO(listOf(ConversationRepositoryTest.CONVERSATION_RESPONSE), emptyList(), emptyList())
            )
        }

        internal fun withFetchMeetingsSuccess(result: List<MeetingDTO>) = apply {
            everySuspend { meetingApi.fetchMeetings() } returns NetworkResponse.Success(result, mapOf(), HttpStatusCode.OK.value)
        }

        internal fun withInsertOrIgnoreIncompleteUsersSuccess(userIds: List<UserId>) = apply {
            everySuspend { userRepository.insertOrIgnoreIncompleteUsers(userIds) } returns Either.Right(Unit)
        }

        internal fun withFetchUsersIfUnknownSuccess(userIds: Set<UserId>) = apply {
            everySuspend { userRepository.fetchUsersIfUnknownByIds(userIds) } returns Either.Right(Unit)
        }

        internal fun withFetchMeetingSuccess(id: MeetingId, result: MeetingDTO) = apply {
            everySuspend { meetingApi.fetchMeeting(id.toApi()) } returns NetworkResponse.Success(result, mapOf(), HttpStatusCode.OK.value)
        }

        internal fun withFetchMeetingFailure(id: MeetingId) = apply {
            everySuspend { meetingApi.fetchMeeting(id.toApi()) } returns NetworkResponse.Error(TestNetworkException.generic)
        }

        internal fun withDeleteMeetingSuccess(meetingId: MeetingId) = apply {
            everySuspend { meetingApi.deleteMeeting(meetingId.toApi()) } returns NetworkResponse.Success(
                Unit,
                mapOf(),
                HttpStatusCode.OK.value
            )
        }

        internal fun withDeleteMeetingFailure(meetingId: MeetingId) = apply {
            everySuspend { meetingApi.deleteMeeting(meetingId.toApi()) } returns NetworkResponse.Error(TestNetworkException.generic)
        }

        internal fun withDeleteMeetingLocallyFailure(meetingId: MeetingId, error: RuntimeException) = apply {
            everySuspend { meetingDao.deleteMeeting(meetingId.toDao()) } throws error
        }

        internal fun withNextUnfinishedMeetingOccurrenceId(meetingId: MeetingId, from: Instant, result: String?) = apply {
            everySuspend { meetingDao.getNextUnfinishedMeetingOccurrenceDetailsId(meetingId.toDao(), from) } returns result
        }

        internal fun withMeetingOccurrenceDetailsFlow(occurrenceId: String, result: Flow<MeetingOccurrenceDetailsEntity?>) = apply {
            everySuspend { meetingDao.getMeetingOccurrenceDetailsFlow(occurrenceId) } returns result
        }

        internal fun withCreateNewMeetingSuccess(meeting: CreateMeeting, response: UpsertMeetingResponse) = apply {
            everySuspend {
                meetingApi.createNewMeeting(meetingMapper.fromModelToCreateApi(meeting))
            } returns NetworkResponse.Success(
                value = response,
                headers = mapOf(),
                httpCode = HttpStatusCode.Created.value
            )
        }

        internal fun withCreateNewMeetingFailure(meeting: CreateMeeting) = apply {
            everySuspend {
                meetingApi.createNewMeeting(meetingMapper.fromModelToCreateApi(meeting))
            } returns NetworkResponse.Error(TestNetworkException.generic)
        }

        internal fun withPersistConversationsSuccess() = apply {
            everySuspend { persistConversations(any(), any(), any(), any()) } returns Either.Right(Unit)
        }

        internal fun withPersistConversationsFailure(failure: CoreFailure) = apply {
            everySuspend { persistConversations(any(), any(), any(), any()) } returns Either.Left(failure)
        }

        internal fun withPersistMeetingFailure(error: RuntimeException) = apply {
            everySuspend { meetingDao.upsertMeetings(any(), any()) } throws error
        }

        internal fun withStoredMeeting(storedMeeting: MeetingEntity) = apply {
            everySuspend { meetingDao.getMeeting(storedMeeting.meetingId) } returns storedMeeting
        }

        internal fun withMissingStoredMeeting(meetingId: MeetingId) = apply {
            everySuspend { meetingDao.getMeeting(meetingId.toDao()) } returns null
        }

        internal fun withTransactionMlsContext() = apply {
            every { transactionContext.mls } returns mlsContext
        }

        internal fun withMlsGroupEstablished(result: MLSAdditionResult) = apply {
            everySuspend { mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any()) } returns Either.Right(result)
        }

        internal fun withMlsGroupEstablishmentFailure(failure: CoreFailure) = apply {
            everySuspend { mlsConversationRepository.establishMLSGroup(any(), any(), any(), any(), any()) } returns Either.Left(failure)
        }

        internal fun withUpdateMeetingSuccess(meetingId: MeetingId, meeting: UpdateMeeting, result: UpsertMeetingResponse) = apply {
            everySuspend {
                meetingApi.updateMeeting(meetingId = meetingId.toApi(), request = meetingMapper.fromModelToUpdateApi(meeting))
            } returns NetworkResponse.Success(result, mapOf(), HttpStatusCode.OK.value)
        }

        internal fun withUpdateMeetingFailure(meetingId: MeetingId, meeting: UpdateMeeting) = apply {
            everySuspend {
                meetingApi.updateMeeting(meetingId = meetingId.toApi(), request = meetingMapper.fromModelToUpdateApi(meeting))
            } returns NetworkResponse.Error(TestNetworkException.generic)
        }

        internal fun withMlsContext() = apply {
            every { transactionContext.mls } returns mlsContext
        }

        internal fun withConversationMembers(conversationId: ConversationId, result: List<UserId>) = apply {
            everySuspend { conversationRepository.getConversationMembers(conversationId) } returns Either.Right(result)
        }

        internal fun withConversation(conversation: Conversation) = apply {
            everySuspend { conversationRepository.getConversationById(conversation.id) } returns Either.Right(conversation)
        }

        internal fun withChangeConversationNameSuccess(conversationId: ConversationId, name: String) = apply {
            everySuspend {
                conversationRepository.changeConversationName(conversationId, name)
            } returns Either.Right(ConversationRenameResponse.Unchanged)
        }

        internal fun withChangeConversationNameFailure(conversationId: ConversationId, name: String, failure: CoreFailure) = apply {
            everySuspend { conversationRepository.changeConversationName(conversationId, name) } returns Either.Left(failure)
        }

        internal fun withRemoveMembersFromMlsGroupFailure(groupId: GroupID, members: List<UserId>, failure: CoreFailure) = apply {
            everySuspend { mlsConversationRepository.removeMembersFromMLSGroup(any(), groupId, members) } returns Either.Left(failure)
        }

        internal fun withRemoveMembersFromMlsGroupSuccess(groupId: GroupID, members: List<UserId>) = apply {
            everySuspend {
                mlsConversationRepository.removeMembersFromMLSGroup(any(), groupId, members)
            } returns Either.Right(Unit)
        }

        internal fun withAddMembersToMlsGroupSuccess(groupId: GroupID, members: List<UserId>, result: MLSAdditionResult) = apply {
            everySuspend {
                mlsConversationRepository.addMemberToMLSGroup(any(), groupId, members, any(), true)
            } returns Either.Right(result)
        }

        internal fun withAddMembersToMlsGroupFailure(groupId: GroupID, members: List<UserId>, failure: CoreFailure) = apply {
            everySuspend {
                mlsConversationRepository.addMemberToMLSGroup(any(), groupId, members, any(), true)
            } returns Either.Left(failure)
        }

        internal fun withEstablishMlsGroupSuccess(groupId: GroupID, members: List<UserId>, result: MLSAdditionResult) = apply {
            everySuspend {
                mlsConversationRepository.establishMLSGroup(any(), groupId, members, null, true)
            } returns Either.Right(result)
        }

        internal fun withGetNextMeetingReminder(from: Instant, result: MeetingReminderEntity) = apply {
            everySuspend { meetingDao.getNextMeetingReminder(from) } returns result
        }

        internal fun withGetMeetingRemindersWithin(start: Instant, end: Instant, result: List<MeetingReminderEntity>) = apply {
            everySuspend { meetingDao.getMeetingRemindersWithin(start, end) } returns result
        }

        internal fun arrange() = this to MeetingDataSource(
            selfUserId = selfUserId,
            meetingDAO = meetingDao,
            meetingApi = meetingApi,
            persistConversations = persistConversations,
            mlsConversationRepository = mlsConversationRepository,
            conversationRepository = conversationRepository,
            pendingActionsRepository = pendingActionsRepository,
            userRepository = userRepository,
            meetingMapper = meetingMapper,
            conversationMapper = conversationMapper,
            idMapper = idMapper,
        )
    }

    private val MEETING_ENTITY = MeetingEntity(
        meetingId = QualifiedIDEntity("meeting1", "domain"),
        conversationId = QualifiedIDEntity("conversation1", "domain"),
        creatorId = QualifiedIDEntity("creator1", "domain"),
        createdAt = Instant.parse("2026-06-01T08:00:00Z"),
        updatedAt = null,
        title = "Meeting 1",
        startTime = Instant.parse("2026-06-01T10:00:00Z"),
        endTime = Instant.parse("2026-06-01T11:00:00Z"),
        tzid = "Europe/Berlin",
        recurrence = null,
    )
    private val MEETING_OCCURRENCE_DETAILS = MeetingOccurrenceDetailsEntity(
        occurrence = MeetingOccurrenceEntity(
            occurrenceId = "occurrence1",
            meetingId = MEETING_ENTITY.meetingId,
            occurrenceStart = Instant.parse("2026-06-01T10:00:00Z"),
            occurrenceEnd = Instant.parse("2026-06-01T11:00:00Z"),
        ),
        meeting = MEETING_ENTITY,
        conversationName = "Conversation 1",
        conversationType = ConversationEntity.Type.GROUP,
        channelAccess = null,
        selfUserId = MEETING_ENTITY.creatorId,
    )

    private val CREATE_MEETING = CreateMeeting(
        title = "Meeting 1",
        startTime = Instant.parse("2026-06-01T10:00:00Z"),
        endTime = Instant.parse("2026-06-01T11:00:00Z"),
        tzid = "Europe/Berlin",
        recurrence = Meeting.Recurrence(
            frequency = Meeting.Recurrence.Frequency.WEEKLY,
            interval = 1L,
            until = Instant.parse("2026-12-01T00:00:00Z")
        ),
        otherParticipants = listOf(TestUser.OTHER.id)
    )

    private val UPDATE_MEETING = UpdateMeeting(
        title = CREATE_MEETING.title,
        startTime = CREATE_MEETING.startTime,
        endTime = CREATE_MEETING.endTime,
        tzid = CREATE_MEETING.tzid,
        recurrence = CREATE_MEETING.recurrence,
        otherParticipants = CREATE_MEETING.otherParticipants,
        type = Meeting.Type.SCHEDULED,
    )

    private val expectedMLSAdditionResult = MLSAdditionResult(setOf(TestUser.OTHER.id), emptySet(), emptySet())

    private fun meetingDTO(
        meetingId: NetworkMeetingId = NetworkMeetingId("meeting1", "domain"),
        conversationId: ApiConversationId = ApiConversationId("conversation1", "domain"),
        creatorId: ApiUserId = ApiUserId("user1", "domain"),
        title: String = "Meeting 1",
        recurrence: MeetingRecurrenceDTO? = null,
    ) = MeetingDTO(
        meetingId = meetingId,
        conversationId = conversationId,
        creatorId = creatorId,
        createdAt = Instant.parse("2026-06-01T00:00:00Z"),
        updatedAt = null,
        title = title,
        startTime = Instant.parse("2026-06-01T10:00:00Z"),
        endTime = Instant.parse("2026-06-01T11:00:00Z"),
        tzid = "Europe/Berlin",
        recurrence = recurrence,
    )

    private fun upsertMeetingResponse(
        protocol: ConvProtocol = ConvProtocol.MLS,
        groupId: String? = "group-id",
        epoch: ULong? = 0UL,
        mlsCipherSuiteTag: Int? = null,
        recurrence: MeetingRecurrenceDTO? = MeetingRecurrenceDTO(
            frequency = MeetingFrequencyDTO.WEEKLY,
            interval = 1L,
            until = Instant.parse("2026-12-01T00:00:00Z")
        ),
        conversationId: ApiConversationId = ApiConversationId("conversation1", "domain")
    ) = UpsertMeetingResponse(
        meetingId = NetworkMeetingId("meeting1", "domain"),
        conversationId = conversationId,
        creatorId = ApiUserId("user1", "domain"),
        createdAt = Instant.parse("2026-06-01T00:00:00Z"),
        updatedAt = null,
        title = "Meeting 1",
        startTime = Instant.parse("2026-06-01T10:00:00Z"),
        endTime = Instant.parse("2026-06-01T11:00:00Z"),
        tzid = "Europe/Berlin",
        recurrence = recurrence,
        conversation = ConversationRepositoryTest.CONVERSATION_RESPONSE.copy(
            id = conversationId,
            groupId = groupId,
            epoch = epoch,
            protocol = protocol,
            mlsCipherSuiteTag = mlsCipherSuiteTag,
            conversationGroupType = ConversationResponse.GroupType.Meeting,
        )
    )

    private fun UpsertMeetingResponse.withConversationName(conversationName: String) =
        copy(conversation = conversation.copy(name = conversationName))

    private fun meetingConversation(
        conversationId: ConversationId,
        groupId: GroupID = GroupID("group-id"),
        epoch: ULong = 1UL,
        cipherSuite: CipherSuite = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519,
        groupState: Conversation.ProtocolInfo.MLSCapable.GroupState = Conversation.ProtocolInfo.MLSCapable.GroupState.ESTABLISHED,
    ) = Conversation(
        id = conversationId,
        name = "GROUP Name",
        type = Conversation.Type.Group.Meeting,
        teamId = null,
        protocol = Conversation.ProtocolInfo.MLS(
            groupId = groupId,
            groupState = groupState,
            epoch = epoch,
            keyingMaterialLastUpdate = Instant.parse("2026-06-01T00:00:00Z"),
            cipherSuite = cipherSuite,
        ),
        mutedStatus = MutedConversationStatus.AllAllowed,
        removedBy = null,
        lastNotificationDate = null,
        lastModifiedDate = Instant.parse("2022-03-30T15:36:00.000Z"),
        lastReadDate = Instant.parse("2022-03-30T15:36:00.000Z"),
        access = listOf(Conversation.Access.CODE, Conversation.Access.INVITE),
        accessRole = listOf(Conversation.AccessRole.NON_TEAM_MEMBER, Conversation.AccessRole.GUEST),
        creatorId = "someValue",
        receiptMode = Conversation.ReceiptMode.DISABLED,
        messageTimer = null,
        userMessageTimer = null,
        archived = false,
        archivedDateTime = null,
        mlsVerificationStatus = Conversation.VerificationStatus.NOT_VERIFIED,
        proteusVerificationStatus = Conversation.VerificationStatus.NOT_VERIFIED,
        legalHoldStatus = Conversation.LegalHoldStatus.DISABLED,
    )

    private fun meetingReminderEntity(index: Int, reminderStart: Instant) = MeetingReminderEntity(
        occurrenceId = "occurrence$index",
        meetingId = QualifiedIDEntity("meeting$index", "domain"),
        conversationId = QualifiedIDEntity("conversation$index", "domain"),
        title = "Meeting $index",
        startTime = reminderStart,
    )
}
