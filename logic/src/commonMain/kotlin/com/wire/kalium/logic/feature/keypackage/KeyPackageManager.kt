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

package com.wire.kalium.logic.feature.keypackage

import com.wire.kalium.common.functional.getOrElse
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.sync.IncrementalSyncRepository
import com.wire.kalium.logic.data.sync.IncrementalSyncStatus
import com.wire.kalium.logic.di.account.AccountCoroutineScope
import com.wire.kalium.logic.di.account.AccountScope
import com.wire.kalium.logic.feature.TimestampKeyRepository
import com.wire.kalium.logic.feature.TimestampKeys.LAST_KEY_PACKAGE_COUNT_CHECK
import com.wire.kalium.logic.featureFlags.FeatureSupport
import com.wire.kalium.util.KaliumDispatcher
import com.wire.kalium.util.KaliumDispatcherImpl
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.hours

// Other clients claim this client's key packages without the local count changing, so check the backend count at the
// first live sync an hour after the last check.
internal val KEY_PACKAGE_COUNT_CHECK_DURATION = 1.hours

/**
 * Observes the MLS key package count and uploads new key packages when necessary.
 */
internal interface KeyPackageManager {
    fun start()
    fun scheduleRefill()
}

@Suppress("LongParameterList")
@Inject
@SingleIn(AccountScope::class)
internal class KeyPackageManagerImpl(
    private val featureSupport: FeatureSupport,
    private val incrementalSyncRepository: IncrementalSyncRepository,
    private val clientRepository: Lazy<ClientRepository>,
    private val refillKeyPackagesUseCase: Lazy<RefillKeyPackagesUseCase>,
    private val keyPackageCountUseCase: Lazy<MLSKeyPackageCountUseCase>,
    private val timestampKeyRepository: Lazy<TimestampKeyRepository>,
    @AccountCoroutineScope sessionScope: CoroutineScope,
    kaliumDispatcher: KaliumDispatcher = KaliumDispatcherImpl
) : KeyPackageManager {
    /**
     * A dispatcher with limited parallelism of 1.
     * This means using this dispatcher only a single coroutine will be processed at a time.
     */
    private val dispatcher = kaliumDispatcher.default.limitedParallelism(1)

    private val refillKeyPackagesScope = CoroutineScope(sessionScope.coroutineContext + dispatcher)

    // Batches commit separately, so without this two refills could read the same count and both top up.
    private val refillMutex = Mutex()

    override fun start() {
        refillKeyPackagesScope.launch {
            incrementalSyncRepository.incrementalSyncState.collect { syncState ->
                ensureActive()
                if (syncState is IncrementalSyncStatus.Live) {
                    refillKeyPackagesIfNeeded(forceCheck = false)
                }
            }
        }
    }

    override fun scheduleRefill() {
        refillKeyPackagesScope.launch {
            refillKeyPackagesIfNeeded(forceCheck = true)
        }
    }

    private suspend fun refillKeyPackagesIfNeeded(forceCheck: Boolean) {
        if (!hasRegisteredMLSClient()) return
        refillMutex.withLock {
            if (forceCheck || isBackendCountCheckDue() || localCountNeedsRefill()) {
                kaliumLogger.i("Checking if we need to refill key packages")
                when (val result = refillKeyPackagesUseCase.value()) {
                    is RefillKeyPackagesResult.Success -> timestampKeyRepository.value.reset(LAST_KEY_PACKAGE_COUNT_CHECK)
                    is RefillKeyPackagesResult.Failure -> kaliumLogger.w("Error while refilling key packages: ${result.failure}")
                }
            }
        }
    }

    private suspend fun isBackendCountCheckDue(): Boolean =
        timestampKeyRepository.value.hasPassed(LAST_KEY_PACKAGE_COUNT_CHECK, KEY_PACKAGE_COUNT_CHECK_DURATION).getOrElse(false)

    private suspend fun hasRegisteredMLSClient(): Boolean =
        featureSupport.isMLSSupported && clientRepository.value.hasRegisteredMLSClient().getOrElse(false)

    private suspend fun localCountNeedsRefill(): Boolean =
        when (val result = keyPackageCountUseCase.value(fromAPI = false)) {
            is MLSKeyPackageCountResult.Success -> result.needsRefill
            // if that fails, during the next sync we will check again! so it doesn't matter to skip one time!
            else -> false
        }
}
