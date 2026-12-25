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

package com.wire.kalium.logic.sync.incremental

import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logger.KaliumLogLevel
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logger.KaliumLogger.Companion.ApplicationFlow.SYNC
import com.wire.kalium.logic.data.event.Event
import com.wire.kalium.logic.data.sync.IncrementalSyncRepository
import com.wire.kalium.logic.data.sync.IncrementalSyncStatus
import com.wire.kalium.logic.sync.SyncExceptionHandler
import com.wire.kalium.logic.sync.SyncTelemetryComponent
import com.wire.kalium.logic.sync.SyncTelemetryEvent
import com.wire.kalium.logic.sync.SyncType
import com.wire.kalium.logic.sync.UserSessionWorkScheduler
import com.wire.kalium.logic.sync.delayBeforeSyncRetry
import com.wire.kalium.logic.sync.SyncRetryController
import kotlinx.coroutines.CancellationException
import com.wire.kalium.logic.sync.logSyncTelemetry
import com.wire.kalium.logic.sync.telemetryData
import com.wire.kalium.logic.sync.provideNewSyncManagerLogger
import com.wire.kalium.logic.sync.slow.SlowSyncManager
import com.wire.kalium.logic.util.ExponentialDurationHelper
import com.wire.kalium.network.NetworkStateObserver
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.cancellable
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/**
 * Starts and Stops Incremental Sync.
 *
 * Incremental Sync consists of receiving events, such as:
 * - Messages
 * - User Updates (like name, email, avatar)
 * - Conversation Updates (name, add/remove members)
 * - Team Updates (new member, name change)
 * - Feature Flags Updates
 * And many more.
 *
 * Events come from an [EventSource]. Because [EventSource.LIVE] requires
 * a constant Websocket connection, connectivity changes may drop the
 * [IncrementalSyncStatus] down to [IncrementalSyncStatus.Failed].
 *
 * If an [Event] is lost, _e.g._ when this client becomes offline for
 * too long, SlowSync will be invalidated and [SlowSyncManager] should
 * perform a fresh SlowSync.
 *
 * This Manager retries automatically in case of failures,
 * but still doesn't actively monitor connectivity changes in general,
 * like when a mobile phone changes from Wi-Fi to Mobile Data, etc.
 *
 * @see Event
 * @see SlowSyncManager
 */
internal interface IncrementalSyncManager {

    /**
     * While collected, performs IncrementalSync, by fetching
     * and processing events, etc.
     * Emits the current [IncrementalSyncStatus] as it progresses.
     * In case of failure, will retry as needed.
     * Does not end.
     */
    fun performSyncFlow(): Flow<IncrementalSyncStatus>

    /**
     * Resets the accumulated retry backoff without interrupting an ongoing sync attempt.
     */
    fun resetRetryBackoff()

    companion object {
        val MIN_RETRY_DELAY = 1.seconds
        val MAX_RETRY_DELAY = 10.minutes
    }
}

@Suppress("LongParameterList", "FunctionNaming")
internal fun IncrementalSyncManager(
    incrementalSyncWorker: IncrementalSyncWorker,
    incrementalSyncRepository: IncrementalSyncRepository,
    incrementalSyncRecoveryHandler: IncrementalSyncRecoveryHandler,
    networkStateObserver: NetworkStateObserver,
    userScopedLogger: KaliumLogger,
    userSessionWorkScheduler: Lazy<UserSessionWorkScheduler>,
    retryController: SyncRetryController = SyncRetryController(),
    exponentialDurationHelper: ExponentialDurationHelper = ExponentialDurationHelper(
        IncrementalSyncManager.MIN_RETRY_DELAY,
        IncrementalSyncManager.MAX_RETRY_DELAY
    )
) = object : IncrementalSyncManager {

    private val logger = userScopedLogger.withFeatureId(SYNC).withTextTag("IncrementalSyncManager")

    override fun resetRetryBackoff() {
        exponentialDurationHelper.reset()
        logger.logSyncTelemetry(
            event = SyncTelemetryEvent.RETRY_BACKOFF_RESET,
            component = SyncTelemetryComponent.INCREMENTAL,
            data = mapOf("reason" to "NEW_SYNC_REQUEST")
        )
    }

    private fun coroutineExceptionHandler(attemptNetworkId: String?, onRetry: suspend () -> Unit) = SyncExceptionHandler(
        onCancellation = {
            logger.logSyncTelemetry(
                event = SyncTelemetryEvent.EXECUTION_STOPPED,
                component = SyncTelemetryComponent.INCREMENTAL,
                data = mapOf("reason" to "CANCELLED")
            )
            withContext(NonCancellable) {
                incrementalSyncRepository.updateIncrementalSyncState(IncrementalSyncStatus.Pending)
            }
        },
        onFailure = { failure ->
            try {
                val failureGeneration = retryController.generation()
                val delay = exponentialDurationHelper.next()
                logger.logSyncTelemetry(
                    event = SyncTelemetryEvent.SYNC_FAILED,
                    component = SyncTelemetryComponent.INCREMENTAL,
                    level = KaliumLogLevel.WARN,
                    data = failure.telemetryData() +
                        ("retryDelayInMillis" to delay.inWholeMilliseconds)
                )
                incrementalSyncRepository.updateIncrementalSyncState(
                    IncrementalSyncStatus.Failed(failure, delay)
                )

                incrementalSyncRecoveryHandler.recover(failure = failure) {
                    networkStateObserver.delayBeforeSyncRetry(
                        retryDelay = delay,
                        retryController = retryController,
                        failureGeneration = failureGeneration,
                        exponentialDurationHelper = exponentialDurationHelper,
                        logger = logger,
                        syncType = SyncType.INCREMENTAL,
                        onRetryStateChanged = { retry ->
                            incrementalSyncRepository.updateIncrementalSyncState(IncrementalSyncStatus.Failed(failure, delay, retry))
                        },
                        previousNetworkId = attemptNetworkId,
                    )
                    onRetry()
                }
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) {
                    incrementalSyncRepository.updateIncrementalSyncState(IncrementalSyncStatus.Pending)
                }
                throw cancelled
            }
        }
    )

    override fun performSyncFlow(): Flow<IncrementalSyncStatus> = channelFlow {
        coroutineScope {
            launch {
                // TODO: Instead of forwarding repository state, we could just emit within the flow. Killing the repository completely.
                incrementalSyncRepository.incrementalSyncState.collect {
                    send(it)
                }
            }
            // Always start sync with a fresh retry delay
            exponentialDurationHelper.reset()
            logger.logSyncTelemetry(
                event = SyncTelemetryEvent.RETRY_BACKOFF_RESET,
                component = SyncTelemetryComponent.INCREMENTAL,
                data = mapOf("reason" to "SYNC_COLLECTION_STARTED")
            )
            launch { doIncrementalSync() }
        }
    }

    /** [attemptNetworkId]: the network this attempt starts on. If it fails, switching to another network wakes the retry. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun doIncrementalSync(
        attemptNetworkId: String? = networkStateObserver.observeCurrentNetwork().value?.id,
    ): Unit = try {
        incrementalSyncWorker
            .processEventsFlow()
            .cancellable()
            .runningFold(Uuid.random().toString() to Clock.System.now()) { syncData, eventSource ->
                val syncLogger = kaliumLogger.provideNewSyncManagerLogger(SyncType.INCREMENTAL, syncData.first)
                val newState = when (eventSource) {
                    EventSource.PENDING -> {
                        syncLogger.logSyncStarted()
                        IncrementalSyncStatus.FetchingPendingEvents
                    }

                    EventSource.LIVE -> {
                        syncLogger.logSyncCompleted(duration = Clock.System.now() - syncData.second)
                        exponentialDurationHelper.reset()
                        logger.logSyncTelemetry(
                            event = SyncTelemetryEvent.RETRY_BACKOFF_RESET,
                            component = SyncTelemetryComponent.INCREMENTAL,
                            level = KaliumLogLevel.DEBUG,
                            data = mapOf("reason" to "SYNC_LIVE")
                        )
                        userSessionWorkScheduler.value.resetBackoffForPeriodicUserConfigSync()
                        IncrementalSyncStatus.Live
                    }
                }
                incrementalSyncRepository.updateIncrementalSyncState(newState)

                // when the source is LIVE, we need to generate a new syncId since it means the previous one is done
                if (eventSource == EventSource.LIVE) Uuid.random().toString() to Clock.System.now() else syncData
            }.collect()
        incrementalSyncRepository.updateIncrementalSyncState(IncrementalSyncStatus.Pending)
        logger.logSyncTelemetry(
            event = SyncTelemetryEvent.EXECUTION_STOPPED,
            component = SyncTelemetryComponent.INCREMENTAL,
            data = mapOf("reason" to "EVENT_FLOW_COMPLETED")
        )
    } catch (t: Throwable) {
        coroutineExceptionHandler(attemptNetworkId) { doIncrementalSync() }.handleException(t)
    }
}
