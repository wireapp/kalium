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

package com.wire.kalium.logic.sync.slow

import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logger.KaliumLogger.Companion.ApplicationFlow.SYNC
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationsUseCase
import com.wire.kalium.logic.data.event.EventRepository
import com.wire.kalium.logic.data.sync.SlowSyncStep
import com.wire.kalium.logic.feature.connection.SyncConnectionsUseCase
import com.wire.kalium.logic.feature.conversation.SyncConversationsUseCase
import com.wire.kalium.logic.feature.conversation.mls.OneOnOneResolver
import com.wire.kalium.logic.feature.featureConfig.SyncFeatureConfigsUseCase
import com.wire.kalium.logic.feature.legalhold.FetchLegalHoldForSelfUserFromRemoteUseCase
import com.wire.kalium.logic.feature.team.SyncSelfTeamUseCase
import com.wire.kalium.logic.feature.user.SyncContactsUseCase
import com.wire.kalium.logic.feature.user.SyncSelfUserUseCase
import com.wire.kalium.logic.feature.user.UpdateSelfUserSupportedProtocolsUseCase
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.foldToEitherWhileRight
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.sync.KaliumSyncException
import com.wire.kalium.logic.sync.slow.migration.steps.SyncMigrationStep
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

internal interface SlowSyncWorker {

    /**
     * Performs all [SlowSyncStep] in the correct order,
     * emits the current ongoing step.
     */
    suspend fun slowSyncStepsFlow(migrationSteps: List<SyncMigrationStep>): Flow<SlowSyncStep>
}

@Suppress("LongParameterList")
internal class SlowSyncWorkerImpl(
    private val eventRepository: EventRepository,
    private val syncSelfUser: SyncSelfUserUseCase,
    private val syncFeatureConfigs: SyncFeatureConfigsUseCase,
    private val updateSupportedProtocols: UpdateSelfUserSupportedProtocolsUseCase,
    private val syncConversations: SyncConversationsUseCase,
    private val syncConnections: SyncConnectionsUseCase,
    private val syncSelfTeam: SyncSelfTeamUseCase,
    private val syncContacts: SyncContactsUseCase,
    private val joinMLSConversations: JoinExistingMLSConversationsUseCase,
    private val fetchLegalHoldForSelfUserFromRemoteUseCase: FetchLegalHoldForSelfUserFromRemoteUseCase,
    private val oneOnOneResolver: OneOnOneResolver,
    private val clock: Clock = Clock.System,
    logger: KaliumLogger = kaliumLogger
) : SlowSyncWorker {

    private val logger = logger.withFeatureId(SYNC)

    override suspend fun slowSyncStepsFlow(migrationSteps: List<SyncMigrationStep>): Flow<SlowSyncStep> = flow {

        suspend fun Either<CoreFailure, Unit>.continueWithStep(
            slowSyncStep: SlowSyncStep,
            step: suspend () -> Either<CoreFailure, Unit>
        ) = flatMap { performStep(slowSyncStep, step) }

        logger.d("Starting SlowSync")

        val streamPositionToSaveOnSuccess = getStreamPositionToSaveOnSuccess()

        performStep(SlowSyncStep.MIGRATION) {
            migrationSteps.foldToEitherWhileRight(Unit) { step, _ ->
                step()
            }
        }
            .continueWithStep(SlowSyncStep.SELF_USER, syncSelfUser::invoke)
            .continueWithStep(SlowSyncStep.FEATURE_FLAGS, syncFeatureConfigs::invoke)
            .continueWithStep(SlowSyncStep.UPDATE_SUPPORTED_PROTOCOLS) { updateSupportedProtocols.invoke().map { } }
            .continueWithStep(SlowSyncStep.CONVERSATIONS, syncConversations::invoke)
            .continueWithStep(SlowSyncStep.CONNECTIONS, syncConnections::invoke)
            .continueWithStep(SlowSyncStep.SELF_TEAM, syncSelfTeam::invoke)
            .continueWithStep(SlowSyncStep.LEGAL_HOLD) { fetchLegalHoldForSelfUserFromRemoteUseCase().map { } }
            .continueWithStep(SlowSyncStep.CONTACTS, syncContacts::invoke)
            .continueWithStep(SlowSyncStep.JOINING_MLS_CONVERSATIONS, joinMLSConversations::invoke)
            .continueWithStep(SlowSyncStep.RESOLVE_ONE_ON_ONE_PROTOCOLS, oneOnOneResolver::resolveAllOneOnOneConversations)
            .flatMap {
                saveStreamPositionIfNeeded(streamPositionToSaveOnSuccess)
            }
            .onFailure {
                throw KaliumSyncException("Failure during SlowSync", it)
            }
    }

    private suspend fun saveStreamPositionIfNeeded(streamPositionToSaveOnSuccess: StreamPositionToSave): Either<CoreFailure, Unit> =
        when (streamPositionToSaveOnSuccess) {
            is StreamPositionToSave.EventId -> {
                logger.i("Saving last processed event ID to complete SlowSync: ${streamPositionToSaveOnSuccess.eventId}")
                eventRepository.updateLastProcessedEventId(streamPositionToSaveOnSuccess.eventId)
            }

            is StreamPositionToSave.EmptyNotificationStream -> {
                logger.i("Marking the notification stream as empty to complete SlowSync")
                eventRepository.markNotificationStreamEmpty(streamPositionToSaveOnSuccess.since)
            }

            StreamPositionToSave.None -> {
                logger.i("Skipping saving last processed event ID to complete SlowSync")
                Either.Right(Unit)
            }
        }

    private suspend fun getStreamPositionToSaveOnSuccess(): StreamPositionToSave = when {
        hasLastProcessedEventId() -> {
            logger.i("Last processed event ID already exists, skipping fetch")
            StreamPositionToSave.None
        }

        eventRepository.hasRecentEmptyNotificationStreamMarker(clock.now()) -> {
            logger.i("Notification stream was already marked as empty, skipping fetch")
            StreamPositionToSave.None
        }

        hasEmptyNotificationStreamMarker() -> {
            // The marker expired while offline. The most recent event ID would skip the events received meanwhile,
            // so refresh the marker and keep reading the stream from its beginning.
            logger.i("Empty notification stream marker expired, refreshing it instead of fetching the most recent event ID")
            StreamPositionToSave.EmptyNotificationStream(since = clock.now())
        }

        else -> fetchMostRecentStreamPosition()
    }

    // A storage failure other than DataNotFound fails the slow sync, so it is retried: without knowing the stream
    // position, fetching the most recent event ID could skip the pending events.
    private suspend fun hasLastProcessedEventId(): Boolean = eventRepository.lastProcessedEventId().fold({ failure ->
        if (failure !is StorageFailure.DataNotFound) {
            throw KaliumSyncException("Failure during SlowSync. Unable to read the last processed event ID", failure)
        }
        false
    }, { true })

    private suspend fun hasEmptyNotificationStreamMarker(): Boolean = eventRepository.hasEmptyNotificationStreamMarker().fold({ failure ->
        throw KaliumSyncException("Failure during SlowSync. Unable to read the empty notification stream marker", failure)
    }, { it })

    private suspend fun fetchMostRecentStreamPosition(): StreamPositionToSave {
        logger.i("Last processed event ID does not exist, fetching most recent event ID from remote")
        val fetchStartedAt = clock.now()
        return eventRepository.fetchMostRecentEventId().fold({ failure ->
            if (failure !is CoreFailure.NotificationStreamEmpty) {
                throw KaliumSyncException("Failure during SlowSync. Unable to fetch most recent event ID", failure)
            }
            logger.w("No notification is visible to this client, incremental sync will start from the beginning of the stream")
            StreamPositionToSave.EmptyNotificationStream(since = fetchStartedAt)
        }, { eventId ->
            StreamPositionToSave.EventId(eventId)
        })
    }

    private suspend fun FlowCollector<SlowSyncStep>.performStep(
        slowSyncStep: SlowSyncStep,
        step: suspend () -> Either<CoreFailure, Unit>
    ): Either<CoreFailure, Unit> {
        // Check for cancellation
        currentCoroutineContext().ensureActive()

        emit(slowSyncStep)
        return step()
    }

    private sealed interface StreamPositionToSave {
        data object None : StreamPositionToSave
        data class EventId(val eventId: String) : StreamPositionToSave
        data class EmptyNotificationStream(val since: Instant) : StreamPositionToSave
    }
}
