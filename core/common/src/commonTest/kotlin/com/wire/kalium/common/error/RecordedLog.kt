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
package com.wire.kalium.common.error

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Severity
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logger.KaliumLogLevel
import com.wire.kalium.logger.KaliumLogger

/** Runs [block] and returns everything it logged through [kaliumLogger]. */
internal inline fun recordLog(block: () -> Unit): String {
    val writer = RecordingLogWriter()
    val previous = kaliumLogger
    kaliumLogger = KaliumLogger(KaliumLogger.Config(KaliumLogLevel.VERBOSE, listOf(writer)), "test")
    try {
        block()
    } finally {
        kaliumLogger = previous
    }
    return writer.messages.joinToString("\n")
}

internal class RecordingLogWriter : LogWriter() {
    val messages = mutableListOf<String>()

    override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
        messages += message
    }
}
