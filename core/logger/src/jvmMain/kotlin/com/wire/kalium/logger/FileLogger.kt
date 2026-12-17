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

package com.wire.kalium.logger

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Severity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.time.Duration.Companion.seconds

class FileLogger(outputFile: File) : LogWriter() {

    private val writer = outputFile.bufferedWriter()
    private var closed = false

    init {
        val flusher = CoroutineScope(Dispatchers.IO).launch {
            while (isActive) {
                delay(5.seconds)
                synchronized(writer) {
                    if (!closed) writer.flush()
                }
            }
        }

        // Cancellation alone cannot stop a flush already in progress. Other shutdown hooks may also log.
        Runtime.getRuntime().addShutdownHook(
            Thread {
                flusher.cancel()
                synchronized(writer) {
                    closed = true
                    writer.close()
                }
            }
        )
    }

    override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
        val stackTrace = throwable?.stackTraceToString()
        synchronized(writer) {
            if (closed) return
            writer.write("$severity: ($tag) $message")
            writer.newLine()
            if (stackTrace != null) {
                writer.write(stackTrace)
                writer.newLine()
            }
        }
    }
}
