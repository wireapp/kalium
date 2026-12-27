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
package com.wire.kalium.logic.util

import com.wire.kalium.logger.KaliumLogLevel
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.logic.data.event.Event
import com.wire.kalium.common.logger.logStructuredJson
import kotlin.time.Clock
import kotlin.time.Instant

internal class EventProcessingLogger(
    private val logger: KaliumLogger,
    private val event: Event,
    private val startOfProcessing: Instant
) {

    fun logComplete(
        status: EventLoggingStatus,
        extraInfo: Array<out Pair<String, Any>> = arrayOf()
    ) = with(logger.withFeatureId(KaliumLogger.Companion.ApplicationFlow.EVENT_RECEIVER)) {
        val duration = Clock.System.now() - startOfProcessing

        val logMap = event.toLogMap().toMutableMap()
        logMap += extraInfo

        logMap["eventPerformanceData"] = mapOf("timeTakenInMillis" to duration.inWholeMilliseconds)

        when (status) {
            EventLoggingStatus.SUCCESS -> {
                logMap["outcome"] = "success"
                logStructuredJson(KaliumLogLevel.INFO, "Success handling event", logMap)
            }

            EventLoggingStatus.FAILURE -> {
                logMap["outcome"] = "failure"
                logStructuredJson(KaliumLogLevel.ERROR, "Failure handling event", logMap)
            }

            EventLoggingStatus.SKIPPED -> {
                logMap["outcome"] = "skipped"
                logStructuredJson(KaliumLogLevel.WARN, "Skipped handling event", logMap)
            }
        }
    }

    fun logSuccess(vararg extraInfo: Pair<String, Any>) {
        logComplete(EventLoggingStatus.SUCCESS, extraInfo)
    }

    fun logFailure(failure: CoreFailure? = null, vararg extraInfo: Pair<String, Any>) {
        if (failure != null) {
            logComplete(EventLoggingStatus.FAILURE, arrayOf("error" to failure, *extraInfo))
        } else {
            logComplete(EventLoggingStatus.FAILURE, extraInfo)
        }
    }
}

internal enum class EventLoggingStatus {
    SUCCESS,
    FAILURE,
    SKIPPED
}

internal fun KaliumLogger.createEventProcessingLogger(
    event: Event
) = EventProcessingLogger(this, event, Clock.System.now())
