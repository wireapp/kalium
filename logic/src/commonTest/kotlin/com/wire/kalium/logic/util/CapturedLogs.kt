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

package com.wire.kalium.logic.util

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Severity
import com.wire.kalium.common.logger.callingLogger
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logger.KaliumLogLevel
import com.wire.kalium.logger.KaliumLogger

/** The messages that [block] logs through the global loggers, which are restored afterwards. */
internal inline fun captureLogs(block: () -> Unit): List<String> {
    val messages = mutableListOf<String>()
    val writer = object : LogWriter() {
        override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
            messages += message
        }
    }
    val previousLogger = kaliumLogger
    val previousCallingLogger = callingLogger
    val logger = KaliumLogger(KaliumLogger.Config(KaliumLogLevel.VERBOSE, listOf(writer)), "test")
    kaliumLogger = logger
    callingLogger = logger
    try {
        block()
    } finally {
        kaliumLogger = previousLogger
        callingLogger = previousCallingLogger
    }
    return messages
}
