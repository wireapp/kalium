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

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.flatMapLeft
import com.wire.kalium.common.functional.foldToEitherWhileRight
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.common.functional.right
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logger.KaliumLogger.Companion.ApplicationFlow.SYNC
import com.wire.kalium.logic.data.client.CryptoTransactionProvider
import com.wire.kalium.logic.data.client.IsClientAsyncNotificationsCapableProvider
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationsUseCase
import com.wire.kalium.logic.data.event.EventRepository
import com.wire.kalium.logic.data.sync.SlowSyncProgress
import com.wire.kalium.logic.data.sync.SlowSyncStep
import com.wire.kalium.logic.di.account.AccountScope
import com.wire.kalium.logic.feature.connection.SyncConnectionsUseCase
import com.wire.kalium.logic.feature.conversation.SyncConversationsUseCase
import com.wire.kalium.logic.feature.conversation.mls.OneOnOneResolver
import com.wire.kalium.logic.feature.debug.OptimizeDatabaseResult
import com.wire.kalium.logic.feature.debug.OptimizeDatabaseUseCase
import com.wire.kalium.logic.feature.featureConfig.SyncFeatureConfigsUseCase
import com.wire.kalium.logic.feature.legalhold.FetchLegalHoldForSelfUserFromRemoteUseCase
import com.wire.kalium.logic.feature.meeting.SyncMeetingsUseCase
import com.wire.kalium.logic.feature.meeting.asEither
import com.wire.kalium.logic.feature.team.SyncSelfTeamUseCase
import com.wire.kalium.logic.feature.user.SyncContactsUseCase
import com.wire.kalium.logic.feature.user.SyncSelfUserUseCase
import com.wire.kalium.logic.feature.user.SyncUserPropertiesUseCase
import com.wire.kalium.logic.feature.user.UpdateSelfUserSupportedProtocolsUseCase
import com.wire.kalium.logic.feature.user.toEither
import com.wire.kalium.logic.sync.KaliumSyncException
import com.wire.kalium.logic.sync.slow.migration.steps.SyncMigrationStep
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.OptionalBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlin.time.measureTime
import kotlin.time.measureTimedValue

internal fun interface MLSJoinProgressListener {
    operator fun invoke(progress: SlowSyncProgress)
}

internal interface SlowSyncWorker {

    /**
     * Performs all [SlowSyncStep] in the correct order,
     * emits the current ongoing step.
     */
    suspend fun slowSyncStepsFlow(migrationSteps: List<SyncMigrationStep>): Flow<SlowSyncStep>
}

@Suppress("LongParameterList")
@Inject
@SingleIn(AccountScope::class)
internal class SlowSyncWorkerImpl(
    private val isClientAsyncNotificationsCapableProvider: IsClientAsyncNotificationsCapableProvider,
    private val eventRepository: EventRepository,
    private val syncSelfUser: SyncSelfUserUseCase,
    private val syncUserProperties: SyncUserPropertiesUseCase,
    private val syncFeatureConfigs: SyncFeatureConfigsUseCase,
    private val updateSupportedProtocols: UpdateSelfUserSupportedProtocolsUseCase,
    private val syncConversations: SyncConversationsUseCase,
    private val syncConnections: SyncConnectionsUseCase,
    private val syncSelfTeam: SyncSelfTeamUseCase,
    private val syncContacts: SyncContactsUseCase,
    private val joinMLSConversations: JoinExistingMLSConversationsUseCase,
    private val fetchLegalHoldForSelfUserFromRemoteUseCase: FetchLegalHoldForSelfUserFromRemoteUseCase,
    private val oneOnOneResolver: OneOnOneResolver,
    private val transactionProvider: CryptoTransactionProvider,
    private val optimizer: OptimizeDatabaseUseCase,
    private val syncMeetings: SyncMeetingsUseCase,
    @OptionalBinding private val clock: Clock = Clock.System,
    logger: KaliumLogger = kaliumLogger,
    private val onJoinProgress: MLSJoinProgressListener = MLSJoinProgressListener {},
) : SlowSyncWorker {

    private val logger = logger.withFeatureId(SYNC)

    @OptIn(ExperimentalTime::class)
    override suspend fun slowSyncStepsFlow(migrationSteps: List<SyncMigrationStep>): Flow<SlowSyncStep> = flow {

        suspend fun Either<CoreFailure, Unit>.continueWithStep(
            slowSyncStep: SlowSyncStep,
            step: suspend () -> Either<CoreFailure, Unit>
        ) = flatMap { performStep(slowSyncStep, step) }

        suspend fun Either<CoreFailure, Unit>.continueWithOptionalStep(
            shouldRun: Boolean,
            slowSyncStep: SlowSyncStep,
            step: suspend () -> Either<CoreFailure, Unit>
        ) = if (shouldRun) {
            continueWithStep(slowSyncStep, step)
        } else {
            this
        }

        logger.d("Starting SlowSync")
        val lastSavedEventIdState = getLastSavedEventIdState(
            isClientAsyncNotificationsCapable = isClientAsyncNotificationsCapableProvider.isClientAsyncNotificationsCapable()
        )

        val timeTaken = measureTime {
            performStep(SlowSyncStep.MIGRATION) {
                migrationSteps.foldToEitherWhileRight(Unit) { step, _ ->
                    step()
                }
            }
                .continueWithStep(SlowSyncStep.SELF_USER, syncSelfUser::invoke)
                .continueWithStep(SlowSyncStep.USER_PROPERTIES) {
                    // result of this step is intentionally ignored
                    syncUserProperties.invoke()
                        .onFailure {
                            kaliumLogger.e("Failure during User Properties Sync $it")
                        }.flatMapLeft { Unit.right() }
                }
                .continueWithStep(SlowSyncStep.FEATURE_FLAGS, syncFeatureConfigs::invoke)
                .continueWithStep(SlowSyncStep.UPDATE_SUPPORTED_PROTOCOLS) { updateSupportedProtocols.invoke().toEither().map { } }
                .continueWithStep(SlowSyncStep.CONVERSATIONS, syncConversations::invoke)
                .continueWithStep(SlowSyncStep.CONNECTIONS, syncConnections::invoke)
                .continueWithStep(SlowSyncStep.SELF_TEAM, syncSelfTeam::invoke)
                .continueWithStep(SlowSyncStep.LEGAL_HOLD) { fetchLegalHoldForSelfUserFromRemoteUseCase().map { } }
                .continueWithStep(SlowSyncStep.CONTACTS, syncContacts::invoke)
                .continueWithOptionalStep(syncMeetings.isEnabled(), SlowSyncStep.MEETINGS) { syncMeetings().asEither() }
                .continueWithStep(SlowSyncStep.JOINING_MLS_CONVERSATIONS) {
                    // If a last saved event ID already exists, pending events may still contain the
                    // commit that establishes this MLS group, so slow sync must not force an
                    // external-commit join here.
                    joinMLSConversations(
                        allowJoinByExternalCommit = !lastSavedEventIdState.hasExistingLastSavedEventId,
                        onProgress = { onJoinProgress(it) },
                    )
                }
                .continueWithStep(SlowSyncStep.RESOLVE_ONE_ON_ONE_PROTOCOLS) {
                    transactionProvider.transaction(SlowSyncStep.RESOLVE_ONE_ON_ONE_PROTOCOLS.name) {
                        oneOnOneResolver.resolveAllOneOnOneConversations(
                            transactionContext = it,
                            allowJoinByExternalCommit = !lastSavedEventIdState.hasExistingLastSavedEventId
                        )
                    }
                }
                .continueWithStep(SlowSyncStep.OPTIMIZE_DB, ::optimizeDatabase)
                .flatMap {
                    saveStreamPositionIfNeeded(lastSavedEventIdState.streamPositionToSaveOnSuccess)
                }
                .onFailure {
                    throw KaliumSyncException("Failure during SlowSync", it)
                }
        }
        logger.i("SlowSync took $timeTaken")
    }

    private suspend fun saveStreamPositionIfNeeded(streamPositionToSaveOnSuccess: StreamPositionToSave): Either<CoreFailure, Unit> =
        when (streamPositionToSaveOnSuccess) {
            is StreamPositionToSave.EventId -> {
                logger.i("Saving last saved event ID to complete SlowSync: ${streamPositionToSaveOnSuccess.eventId}")
                eventRepository.updateLastSavedEventId(streamPositionToSaveOnSuccess.eventId)
            }

            is StreamPositionToSave.EmptyNotificationStream -> {
                logger.i("Marking the notification stream as empty to complete SlowSync")
                eventRepository.markNotificationStreamEmpty(streamPositionToSaveOnSuccess.since)
            }

            StreamPositionToSave.None -> {
                logger.i("Skipping saving last saved event ID to complete SlowSync")
                Either.Right(Unit)
            }
        }

    private suspend fun getLastSavedEventIdState(
        isClientAsyncNotificationsCapable: Boolean
    ): LastSavedEventIdState {
        val hasLastEventId = hasLastSavedEventId()
        val isStreamMarkedEmpty = !hasLastEventId && !isClientAsyncNotificationsCapable &&
            eventRepository.hasRecentEmptyNotificationStreamMarker(clock.now())
        val hasExpiredStreamMarker = !hasLastEventId && !isClientAsyncNotificationsCapable && !isStreamMarkedEmpty &&
            hasEmptyNotificationStreamMarker()
        val streamPositionToSaveOnSuccess = when {
            hasLastEventId -> {
                logger.i("Last saved event ID already exists, skipping fetch")
                StreamPositionToSave.None
            }

            isClientAsyncNotificationsCapable -> {
                logger.i("Last saved event ID does not exist, but async notifications are enabled, skipping fetch")
                StreamPositionToSave.None
            }

            isStreamMarkedEmpty -> {
                logger.i("Notification stream was already marked as empty, skipping fetch")
                StreamPositionToSave.None
            }

            hasExpiredStreamMarker -> {
                // The marker expired while offline. The most recent event ID would skip the events received meanwhile,
                // so refresh the marker and keep reading the stream from its beginning.
                logger.i("Empty notification stream marker expired, refreshing it instead of fetching the most recent event ID")
                StreamPositionToSave.EmptyNotificationStream(since = clock.now())
            }

            else -> fetchMostRecentStreamPosition()
        }
        return LastSavedEventIdState(
            // The stream is read from its beginning with a marker, so joins come from it, not from external commits.
            hasExistingLastSavedEventId = hasLastEventId || isStreamMarkedEmpty || hasExpiredStreamMarker,
            streamPositionToSaveOnSuccess = streamPositionToSaveOnSuccess
        )
    }

    // A storage failure other than DataNotFound fails the slow sync, so it is retried: without knowing the stream
    // position, fetching the most recent event ID could skip the pending events.
    private suspend fun hasLastSavedEventId(): Boolean = eventRepository.lastSavedEventId().fold({ failure ->
        if (failure !is StorageFailure.DataNotFound) {
            throw KaliumSyncException("Failure during SlowSync. Unable to read the last saved event ID", failure)
        }
        false
    }, { true })

    private suspend fun hasEmptyNotificationStreamMarker(): Boolean = eventRepository.hasEmptyNotificationStreamMarker().fold({ failure ->
        throw KaliumSyncException("Failure during SlowSync. Unable to read the empty notification stream marker", failure)
    }, { it })

    private suspend fun fetchMostRecentStreamPosition(): StreamPositionToSave {
        logger.i("Last saved event ID does not exist, fetching most recent event ID from remote")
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
    ): Either<CoreFailure, Unit> = measureTimedValue {
        // Check for cancellation
        currentCoroutineContext().ensureActive()

        emit(slowSyncStep)
        step()
    }.run {
        logger.i("SlowSync step '$slowSyncStep' took $duration")
        value
    }

    private suspend fun optimizeDatabase(): Either<CoreFailure, Unit> =
        when (val result = optimizer()) {
            OptimizeDatabaseResult.Success -> Unit.right()
            is OptimizeDatabaseResult.Failure -> {
                logger.w("Database optimization failed during slow sync; continuing: ${result.error}")
                Unit.right()
            }
        }

    private data class LastSavedEventIdState(
        val hasExistingLastSavedEventId: Boolean,
        val streamPositionToSaveOnSuccess: StreamPositionToSave,
    )

    private sealed interface StreamPositionToSave {
        data object None : StreamPositionToSave
        data class EventId(val eventId: String) : StreamPositionToSave
        data class EmptyNotificationStream(val since: Instant) : StreamPositionToSave
    }
}
