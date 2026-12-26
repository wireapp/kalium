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

package com.wire.kalium.logic.data.meeting

import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.MLSFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.error.wrapApiRequest
import com.wire.kalium.common.error.wrapStorageRequest
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.functional.mapLeft
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.cryptography.CryptoTransactionContext
import com.wire.kalium.logic.data.client.wrapInMLSContext
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.ConversationMapper
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.ConversationSyncReason
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.conversation.PersistConversationsUseCase
import com.wire.kalium.logic.data.conversation.mls.MLSAdditionResult
import com.wire.kalium.logic.data.conversation.mls.PendingActionsRepository
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.IdMapper
import com.wire.kalium.logic.data.id.MeetingId
import com.wire.kalium.logic.data.id.toApi
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.id.toModel
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.di.MapperProvider
import com.wire.kalium.logic.di.account.AccountScope
import com.wire.kalium.logic.di.account.SelfUserId
import com.wire.kalium.network.api.authenticated.conversation.ConvProtocol
import com.wire.kalium.network.api.authenticated.conversation.ConversationRenameResponse
import com.wire.kalium.network.api.authenticated.meeting.MeetingDTO
import com.wire.kalium.network.api.authenticated.meeting.RotateMeetingLinkRequest
import com.wire.kalium.network.api.authenticated.meeting.MeetingInvitationsRequest
import com.wire.kalium.network.api.authenticated.meeting.UpsertMeetingResponse
import com.wire.kalium.network.api.authenticated.meeting.toMeetingDTO
import com.wire.kalium.network.api.base.authenticated.meeting.MeetingApi
import com.wire.kalium.persistence.dao.meeting.MeetingDao
import com.wire.kalium.persistence.dao.meeting.MeetingOccurrencesGenerator.GenerationLimit
import com.wire.kalium.util.DateTimeUtil.asStartOfDay
import com.wire.kalium.util.DateTimeUtil.currentInstant
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.time.Instant
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Suppress("TooManyFunctions")
internal interface MeetingRepository {
    suspend fun fetchAndPersistMeetings(
        transactionContext: CryptoTransactionContext,
        generateOccurrencesFrom: Instant = occurrenceOutdatedThreshold(),
        generateOccurrencesUntil: Instant = occurrenceGenerationUntil()
    ): Either<CoreFailure, List<Meeting>>

    suspend fun fetchAndPersistMeeting(
        meetingId: MeetingId,
        generateOccurrencesFrom: Instant = occurrenceOutdatedThreshold(),
        generateOccurrencesUntil: Instant = occurrenceGenerationUntil()
    ): Either<CoreFailure, Meeting>

    suspend fun syncMeetingOccurrences(
        removeOlderThan: Instant = occurrenceOutdatedThreshold(),
        generateOccurrencesUntil: Instant = occurrenceGenerationUntil()
    ): Either<CoreFailure, Unit>

    suspend fun observeMeetingOccurrence(occurrenceId: String): Flow<MeetingOccurrence?>

    suspend fun getPaginatedMeetingOccurrences(
        pagingConfig: PagingConfig,
        startingOffset: Long,
        from: Instant = currentInstant().asStartOfDay(),
    ): Flow<PagingData<MeetingOccurrence>>

    fun observeMeeting(meetingId: MeetingId): Flow<Meeting?>
    suspend fun getMeeting(meetingId: MeetingId): Either<StorageFailure, Meeting>

    suspend fun deleteMeeting(meetingId: MeetingId): Either<CoreFailure, Unit>

    suspend fun deleteMeetingLocally(meetingId: MeetingId): Either<StorageFailure, Unit>

    suspend fun getMeetingsByConversationId(conversationId: ConversationId): Either<StorageFailure, List<Meeting>>

    suspend fun deleteMeetingsByConversationId(conversationId: ConversationId): Either<StorageFailure, Unit>

    suspend fun createNewMeeting(
        meeting: CreateMeeting,
        generateOccurrencesFrom: Instant = occurrenceOutdatedThreshold(),
        generateOccurrencesUntil: Instant = occurrenceGenerationUntil(),
        transactionContext: CryptoTransactionContext,
    ): Either<CoreFailure, CreateNewMeetingResult>

    suspend fun updateMeeting(
        meetingId: MeetingId,
        meeting: UpdateMeeting,
        generateOccurrencesFrom: Instant = occurrenceOutdatedThreshold(),
        generateOccurrencesUntil: Instant = occurrenceGenerationUntil(),
        transactionContext: CryptoTransactionContext,
    ): Either<CoreFailure, MLSAdditionResult>

    suspend fun getNextUnfinishedMeetingOccurrence(
        meetingId: MeetingId,
        from: Instant = currentInstant()
    ): Either<StorageFailure, MeetingOccurrence>

    fun observeMeetingReminderChanges(): Flow<Unit>
    suspend fun getNextMeetingReminder(from: Instant): MeetingReminder?
    suspend fun getMeetingRemindersWithin(startInclusive: Instant, endExclusive: Instant): List<MeetingReminder>
    suspend fun rotateMeetingLink(meetingId: MeetingId, password: String?): Either<CoreFailure, Meeting>

    suspend fun joinViaCode(
        domain: String,
        key: String,
        code: String,
        password: String?,
        transactionContext: CryptoTransactionContext,
    ): Either<CoreFailure, Meeting>
}

@Suppress("LongParameterList", "TooManyFunctions", "LargeClass")
@Inject
@SingleIn(AccountScope::class)
internal class MeetingDataSource(
    @SelfUserId private val selfUserId: UserId,
    private val meetingDAO: MeetingDao,
    private val meetingApi: MeetingApi,
    private val persistConversations: PersistConversationsUseCase,
    private val mlsConversationRepository: MLSConversationRepository,
    private val conversationRepository: ConversationRepository,
    private val pendingActionsRepository: PendingActionsRepository,
    private val userRepository: UserRepository,
    private val meetingMapper: MeetingMapper = MapperProvider.meetingMapper(),
    private val conversationMapper: ConversationMapper = MapperProvider.conversationMapper(selfUserId),
    private val idMapper: IdMapper = MapperProvider.idMapper(),
) : MeetingRepository {
    override suspend fun fetchAndPersistMeetings(
        transactionContext: CryptoTransactionContext,
        generateOccurrencesFrom: Instant,
        generateOccurrencesUntil: Instant
    ): Either<CoreFailure, List<Meeting>> =
        wrapApiRequest {
            meetingApi.fetchMeetings()
        }.map { meetings ->
            meetings.mapNotNull { meetingMapper.fromApiToDao(it) }
        }.onSuccess { meetingsToPersist ->
            val creatorIds = meetingsToPersist.map { it.creatorId.toModel() }.toSet()
            if (creatorIds.isNotEmpty()) {
                // in case the creator is not yet known, probably deleted, we insert an incomplete user to avoid
                // foreign key constraint violation and try to fetch the user details from the server if possible
                userRepository.insertOrIgnoreIncompleteUsers(creatorIds.toList())
                userRepository.fetchUsersIfUnknownByIds(creatorIds)
            }
            val conversationIds = meetingsToPersist.map { it.conversationId.toModel() }.distinct()
            if (conversationIds.isNotEmpty()) {
                conversationRepository.fetchConversationListDetails(conversationIds).flatMap {
                    persistConversations(transactionContext, it.conversationsFound, false)
                }
            }

            wrapStorageRequest {
                meetingDAO.upsertMeetings(
                    meetings = meetingsToPersist,
                    generateOccurrencesWindow = GenerationLimit.Window(generateOccurrencesFrom, generateOccurrencesUntil),
                    removeMeetingsAbsentFromUpsertList = true,
                )
            }
        }.map {
            it.map { meetingMapper.fromDaoToModel(it) }
        }

    override suspend fun fetchAndPersistMeeting(
        meetingId: MeetingId,
        generateOccurrencesFrom: Instant,
        generateOccurrencesUntil: Instant
    ): Either<CoreFailure, Meeting> =
        wrapApiRequest {
            meetingApi.fetchMeeting(meetingId.toApi())
        }.flatMap { persistMeeting(it, generateOccurrencesFrom, generateOccurrencesUntil) }

    private suspend fun persistMeeting(
        meetingDTO: MeetingDTO,
        generateOccurrencesFrom: Instant = occurrenceOutdatedThreshold(),
        generateOccurrencesUntil: Instant = occurrenceGenerationUntil(),
    ): Either<CoreFailure, Meeting> =
        meetingMapper.fromApiToDao(meetingDTO)?.let { meetingEntity ->
            // in case the creator is not yet known, probably deleted, we insert an incomplete user to avoid
            // foreign key constraint violation and try to fetch the user details from the server if possible
            userRepository.insertOrIgnoreIncompleteUsers(listOf(meetingEntity.creatorId.toModel()))
            userRepository.fetchUsersIfUnknownByIds(setOf(meetingEntity.creatorId.toModel()))
            wrapStorageRequest {
                meetingDAO.upsertMeetings(
                    meetings = listOf(meetingEntity),
                    generateOccurrencesWindow = GenerationLimit.Window(generateOccurrencesFrom, generateOccurrencesUntil)
                )
                meetingMapper.fromDaoToModel(meetingEntity)
            }
        } ?: Either.Left(MeetingNotSupportedFailure)

    override suspend fun syncMeetingOccurrences(
        removeOlderThan: Instant,
        generateOccurrencesUntil: Instant
    ): Either<CoreFailure, Unit> = wrapStorageRequest {
        meetingDAO.removeOutdatedMeetings(removeOlderThan)
        meetingDAO.insertMissingOccurrences(GenerationLimit.Window(removeOlderThan, generateOccurrencesUntil))
    }

    override suspend fun observeMeetingOccurrence(occurrenceId: String): Flow<MeetingOccurrence?> =
        meetingDAO.getMeetingOccurrenceDetailsFlow(occurrenceId)
            .map { it?.let(meetingMapper::fromDaoToModel) }
            .distinctUntilChanged()

    override suspend fun getPaginatedMeetingOccurrences(
        pagingConfig: PagingConfig,
        startingOffset: Long,
        from: Instant,
    ) = meetingDAO.getPaginatedMeetingOccurrenceDetails(
        pagingConfig = pagingConfig,
        startingOffset = startingOffset,
        from = from,
    ).pagingDataFlow.map { pagingData -> pagingData.map(meetingMapper::fromDaoToModel) }

    override fun observeMeeting(meetingId: MeetingId): Flow<Meeting?> =
        meetingDAO.observeMeeting(meetingId.toDao())
            .map { it?.let(meetingMapper::fromDaoToModel) }
            .distinctUntilChanged()

    override suspend fun getMeeting(meetingId: MeetingId): Either<StorageFailure, Meeting> = wrapStorageRequest {
        meetingDAO.getMeeting(meetingId.toDao())?.let(meetingMapper::fromDaoToModel)
    }

    override suspend fun deleteMeeting(meetingId: MeetingId): Either<CoreFailure, Unit> = withContext(NonCancellable) {
        wrapApiRequest {
            meetingApi.deleteMeeting(meetingId.toApi())
        }.flatMap {
            deleteMeetingLocally(meetingId).mapLeft { DeleteCleanupFailure(it) }
        }
    }

    override suspend fun deleteMeetingLocally(meetingId: MeetingId): Either<StorageFailure, Unit> = wrapStorageRequest {
        meetingDAO.deleteMeeting(meetingId.toDao())
    }

    override suspend fun getMeetingsByConversationId(conversationId: ConversationId): Either<StorageFailure, List<Meeting>> =
        withContext(NonCancellable) {
            wrapStorageRequest {
                meetingDAO.getMeetingsByConversationId(conversationId.toDao()).map(meetingMapper::fromDaoToModel)
            }
        }

    override suspend fun deleteMeetingsByConversationId(conversationId: ConversationId): Either<StorageFailure, Unit> =
        withContext(NonCancellable) {
            wrapStorageRequest {
                meetingDAO.deleteMeetingsByConversationId(conversationId.toDao())
            }
        }

    override suspend fun getNextUnfinishedMeetingOccurrence(
        meetingId: MeetingId,
        from: Instant
    ): Either<StorageFailure, MeetingOccurrence> = wrapStorageRequest {
        meetingDAO.getNextUnfinishedMeetingOccurrenceDetailsId(meetingId.toDao(), from)?.let { occurrenceId ->
            meetingDAO.getMeetingOccurrenceDetailsFlow(occurrenceId).firstOrNull()?.let(meetingMapper::fromDaoToModel)
        }
    }

    override suspend fun createNewMeeting(
        meeting: CreateMeeting,
        generateOccurrencesFrom: Instant,
        generateOccurrencesUntil: Instant,
        transactionContext: CryptoTransactionContext,
    ): Either<CoreFailure, CreateNewMeetingResult> = withContext(NonCancellable) {
        wrapApiRequest {
            meetingApi.createNewMeeting(request = meetingMapper.fromModelToCreateApi(meeting))
        }.flatMap { response ->
            response.persist(
                transactionContext = transactionContext,
                otherParticipants = meeting.otherParticipants,
                generateOccurrencesFrom = generateOccurrencesFrom,
                generateOccurrencesUntil = generateOccurrencesUntil
            ).mapLeft { failure ->
                when (failure) {
                    is EstablishMLSFailure -> failure
                    else -> SavedMeetingFailure(
                        meetingId = response.meetingId.toModel(),
                        conversationId = response.conversation.id.toModel(),
                        reason = failure,
                        stage = SavedMeetingFailure.Stage.CONVERSATION_SETUP
                    )
                }
            }.map { result ->
                CreateNewMeetingResult(response.conversation.id.toModel(), result, response.meetingId.toModel())
            }
        }
    }

    override suspend fun updateMeeting(
        meetingId: MeetingId,
        meeting: UpdateMeeting,
        generateOccurrencesFrom: Instant,
        generateOccurrencesUntil: Instant,
        transactionContext: CryptoTransactionContext
    ): Either<CoreFailure, MLSAdditionResult> =
        wrapStorageRequest {
            meetingDAO.getMeeting(meetingId.toDao())
        }.flatMap { meetingEntity ->
            updateInvitations(meetingEntity.invitedEmails, meetingId, meeting)
                .flatMap {
                    conversationRepository.getConversationById(conversationId = meetingEntity.conversationId.toModel())
                }
        }.flatMap { conversation ->
            currentMembersForUpdate(conversation).flatMap { currentMembers ->
                wrapApiRequest {
                    meetingApi.updateMeeting(meetingId = meetingId.toApi(), request = meetingMapper.fromModelToUpdateApi(meeting))
                }.flatMap { response ->
                    response.updateConversationName(conversation = conversation, upsertMeeting = meeting) { updatedResponse ->
                        updatedResponse.persist(
                            transactionContext = transactionContext,
                            otherParticipants = meeting.otherParticipants,
                            generateOccurrencesFrom = generateOccurrencesFrom,
                            generateOccurrencesUntil = generateOccurrencesUntil
                        ).flatMap { establishmentResult ->
                            updateMembers(conversation, meeting, currentMembers, transactionContext).map { additionResult ->
                                if (establishmentResult == MLSAdditionResult.Empty) additionResult else establishmentResult
                            }
                        }
                    }.mapLeft { failure ->
                        when (failure) {
                            is EstablishMLSFailure, is UpdateConversationNameFailure -> failure
                            is ParticipantUpdateFailure -> SavedMeetingFailure(
                                meetingId = meetingId,
                                conversationId = conversation.id,
                                reason = failure.reason,
                                stage = failure.stage,
                                participants = failure.participants
                            )
                            else -> SavedMeetingFailure(
                                meetingId = meetingId,
                                conversationId = conversation.id,
                                reason = failure,
                                stage = SavedMeetingFailure.Stage.CONVERSATION_SETUP
                            )
                        }
                    }
                }
            }
        }

    // Capture membership before persistence invalidates it; apply changes only after the meeting is saved locally.
    private suspend fun currentMembersForUpdate(conversation: Conversation): Either<CoreFailure, List<UserId>> {
        val protocol = conversation.protocol as? Conversation.ProtocolInfo.MLSCapable
        return if (protocol?.groupState == Conversation.ProtocolInfo.MLSCapable.GroupState.ESTABLISHED) {
            conversationRepository.getConversationMembers(conversation.id).map { it.filterNot { member -> member == selfUserId } }
        } else {
            Either.Right(emptyList())
        }
    }

    private suspend fun updateInvitations(
        existing: List<String>,
        meetingId: MeetingId,
        meeting: UpdateMeeting,
    ): Either<CoreFailure, Unit> {
        val toAdd = meeting.invitedEmails.filter { email -> existing.none { it.equals(email, ignoreCase = true) } }
        val toRemove = existing.filter { email -> meeting.invitedEmails.none { it.equals(email, ignoreCase = true) } }
        val adding = if (toAdd.isEmpty()) Either.Right(Unit) else wrapApiRequest {
            meetingApi.addInvitations(meetingId.toApi(), MeetingInvitationsRequest(toAdd))
        }
        val removing = if (toRemove.isEmpty()) Either.Right(Unit) else wrapApiRequest {
            meetingApi.deleteInvitations(meetingId.toApi(), MeetingInvitationsRequest(toRemove))
        }
        return adding.flatMap { removing }
    }

    private suspend fun updateMembers(
        conversation: Conversation,
        upsertMeeting: UpdateMeeting,
        currentMembers: List<UserId>,
        transactionContext: CryptoTransactionContext,
    ): Either<CoreFailure, MLSAdditionResult> {
        val protocol = conversation.protocol as? Conversation.ProtocolInfo.MLSCapable
        return if (protocol?.groupState == Conversation.ProtocolInfo.MLSCapable.GroupState.ESTABLISHED) {
            updateMembers(
                mlsCapableProtocol = protocol,
                membersToAdd = upsertMeeting.otherParticipants.filterNot { it in currentMembers },
                membersToRemove = currentMembers.filterNot { it in upsertMeeting.otherParticipants },
                transactionContext = transactionContext
            )
        } else {
            Either.Right(MLSAdditionResult.Empty)
        }
    }

    private suspend fun updateMembers(
        mlsCapableProtocol: Conversation.ProtocolInfo.MLSCapable,
        membersToAdd: List<UserId>,
        membersToRemove: List<UserId>,
        transactionContext: CryptoTransactionContext,
    ): Either<CoreFailure, MLSAdditionResult> =
        if ((membersToAdd + membersToRemove).isNotEmpty()) {
            transactionContext.wrapInMLSContext { mlsContext ->
                when {
                    membersToRemove.isNotEmpty() -> mlsConversationRepository.removeMembersFromMLSGroup(
                        mlsContext = mlsContext,
                        groupID = mlsCapableProtocol.groupId,
                        userIdList = membersToRemove,
                    ).mapLeft { ParticipantUpdateFailure(it, SavedMeetingFailure.Stage.REMOVE_PARTICIPANTS) }

                    else -> Either.Right(Unit)
                }.flatMap {
                    when {
                        membersToAdd.isNotEmpty() -> mlsConversationRepository.addMemberToMLSGroup(
                            mlsContext = mlsContext,
                            groupID = mlsCapableProtocol.groupId,
                            userIdList = membersToAdd,
                            cipherSuite = mlsCapableProtocol.cipherSuite,
                            allowPartialMemberList = true
                        ).mapLeft { ParticipantUpdateFailure(it, SavedMeetingFailure.Stage.ADD_PARTICIPANTS, membersToAdd) }

                        else -> Either.Right(MLSAdditionResult.Empty)
                    }
                }
            }
        } else {
            // no members to add and remove, or no group ID or cipher suite tag, so nothing to do
            Either.Right(MLSAdditionResult.Empty)
        }

    private suspend fun <T> UpsertMeetingResponse.updateConversationName(
        conversation: Conversation,
        upsertMeeting: UpdateMeeting,
        action: suspend (UpsertMeetingResponse) -> Either<CoreFailure, T>,
    ): Either<CoreFailure, T> {
        val changeConversationNameResult = when {
            conversation.name == upsertMeeting.title -> Either.Right(ConversationRenameResponse.Unchanged) // no need to execute the change
            else -> conversationRepository.changeConversationName(conversationId = conversation.id, conversationName = upsertMeeting.title)
        }
        val updatedResponse = changeConversationNameResult.fold(
            { this },
            { this.copy(conversation = this.conversation.copy(name = upsertMeeting.title)) }
        )
        return action(updatedResponse).flatMap { actionResult ->
            changeConversationNameResult.fold(
                { Either.Left(UpdateConversationNameFailure(conversationId = conversation.id, reason = it)) },
                { Either.Right(actionResult) }
            )
        }
    }

    private suspend fun UpsertMeetingResponse.persist(
        transactionContext: CryptoTransactionContext,
        otherParticipants: List<UserId>,
        generateOccurrencesFrom: Instant,
        generateOccurrencesUntil: Instant,
    ): Either<CoreFailure, MLSAdditionResult> = when (val meetingEntity = meetingMapper.fromApiToDao(toMeetingDTO())) {
        null -> Either.Right(MLSAdditionResult.Empty)
        else -> persistConversations(
            transactionContext = transactionContext,
            conversations = listOf(conversation),
            invalidateMembers = true,
            reason = ConversationSyncReason.Other,
        ).flatMap {
            wrapStorageRequest {
                meetingDAO.upsertMeetings(
                    meetings = listOf(meetingEntity),
                    generateOccurrencesWindow = GenerationLimit.Window(generateOccurrencesFrom, generateOccurrencesUntil)
                )
            }.flatMap {
                establishMLSGroupIfNeeded(transactionContext = transactionContext, otherParticipants = otherParticipants)
            }
        }
    }

    private suspend fun UpsertMeetingResponse.establishMLSGroupIfNeeded(
        transactionContext: CryptoTransactionContext,
        otherParticipants: List<UserId>,
    ): Either<CoreFailure, MLSAdditionResult> = when {
        conversation.protocol == ConvProtocol.PROTEUS // non MLS-capable protocol, no need to establish MLS
                || conversation.groupId == null // no group ID, cannot establish MLS
                || conversation.epoch != 0UL -> // not the first epoch, so already established MLS, no need to do it again
            Either.Right(MLSAdditionResult.Empty)

        else -> transactionContext.wrapInMLSContext {
            mlsConversationRepository.establishMLSGroup(
                mlsContext = it,
                groupID = idMapper.fromGroupIDEntity(conversation.groupId!!),
                members = otherParticipants + selfUserId,
                publicKeys = conversationMapper.fromApiModel(conversation.publicKeys),
                allowSkippingUsersWithoutKeyPackages = true
            ).onFailure {
                if (it.isMLSRetryableError()) {
                    pendingActionsRepository.enqueuePendingMLSGroupJoin(conversationId = conversation.id.toModel())
                }
            }.mapLeft {
                EstablishMLSFailure(
                    conversationId = conversation.id.toModel(),
                    reason = it,
                    meetingId = meetingId.toModel(),
                )
            }
        }
    }

    override fun observeMeetingReminderChanges(): Flow<Unit> = meetingDAO.observeMeetingReminderChanges()

    override suspend fun getNextMeetingReminder(from: Instant): MeetingReminder? =
        meetingDAO.getNextMeetingReminder(from)?.let(meetingMapper::fromDaoToModel)

    override suspend fun getMeetingRemindersWithin(startInclusive: Instant, endExclusive: Instant): List<MeetingReminder> =
        meetingDAO.getMeetingRemindersWithin(startInclusive, endExclusive).map { meetingMapper.fromDaoToModel(it) }

    override suspend fun rotateMeetingLink(meetingId: MeetingId, password: String?): Either<CoreFailure, Meeting> =
        wrapApiRequest {
            meetingApi.rotateMeetingLink(meetingId.toApi(), RotateMeetingLinkRequest(password))
        }.flatMap { persistMeeting(it.toMeetingDTO()) }

    private fun CoreFailure.isMLSRetryableError() = when (this) {
        is NetworkFailure.FederatedBackendFailure.RetryableFailure,
        is CoreFailure.MissingKeyPackages,
        is MLSFailure.MessageRejected -> true

        else -> false
    }

    data class SavedMeetingFailure(
        val meetingId: MeetingId,
        val conversationId: ConversationId,
        val reason: CoreFailure,
        val stage: Stage,
        val participants: List<UserId> = emptyList(),
    ) : CoreFailure.FeatureFailure() {
        enum class Stage { CONVERSATION_SETUP, ADD_PARTICIPANTS, REMOVE_PARTICIPANTS }
    }
    data class DeleteCleanupFailure(val reason: CoreFailure) : CoreFailure.FeatureFailure()
    private data class ParticipantUpdateFailure(
        val reason: CoreFailure,
        val stage: SavedMeetingFailure.Stage,
        val participants: List<UserId> = emptyList(),
    ) : CoreFailure.FeatureFailure()
    data class EstablishMLSFailure(
        val conversationId: ConversationId,
        val reason: CoreFailure,
        val meetingId: MeetingId,
    ) : CoreFailure.FeatureFailure()
    data class UpdateConversationNameFailure(val conversationId: ConversationId, val reason: CoreFailure) : CoreFailure.FeatureFailure()
    data object MeetingNotSupportedFailure : CoreFailure.FeatureFailure()

    override suspend fun joinViaCode(
        domain: String,
        key: String,
        code: String,
        password: String?,
        transactionContext: CryptoTransactionContext,
    ): Either<CoreFailure, Meeting> = wrapApiRequest {
        meetingApi.joinViaCode(domain, key, code, password)
    }.flatMap { response ->
        val entity = meetingMapper.fromApiToDao(response.toMeetingDTO())
            ?: return@flatMap Either.Left(MeetingNotSupportedFailure)
        val creatorId = entity.creatorId.toModel()
        userRepository.insertOrIgnoreIncompleteUsers(listOf(creatorId))
        userRepository.fetchUsersIfUnknownByIds(setOf(creatorId))
        persistConversations(
            transactionContext = transactionContext,
            conversations = listOf(response.conversation),
            invalidateMembers = true,
            reason = ConversationSyncReason.Other,
        ).flatMap {
            wrapStorageRequest {
                meetingDAO.upsertMeetings(
                    meetings = listOf(entity),
                    generateOccurrencesWindow = GenerationLimit.Window(occurrenceOutdatedThreshold(), occurrenceGenerationUntil())
                )
                meetingMapper.fromDaoToModel(entity)
            }
        }
    }
}

internal data class CreateNewMeetingResult(
    val conversationId: ConversationId,
    val mlsAdditionResult: MLSAdditionResult,
    val meetingId: MeetingId,
)
