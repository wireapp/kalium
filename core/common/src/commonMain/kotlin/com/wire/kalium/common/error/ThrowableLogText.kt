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

import com.wire.kalium.cryptography.exceptions.ProteusException
import com.wire.kalium.network.exceptions.KaliumException
import com.wire.kalium.network.utils.obfuscateUrls

private const val MAX_CAUSE_DEPTH = 8

/** The class of each exception in the cause chain, plus messages from [messageForLog] with their URLs masked. */
internal fun Throwable.toClassChain(): String = causeChain().joinToString(", caused by ") { it.logHeader() }

/** The class chain with the stack frames of each exception. */
@PublishedApi
internal fun Throwable.toLogString(): String = buildString {
    var enclosingFrames = emptyList<String>()
    causeChain().forEachIndexed { index, throwable ->
        if (index > 0) append("\nCaused by: ")
        append(throwable.logHeader())
        val frames = throwable.stackFrames()
        val sharedCount = sharedFrameCount(frames, enclosingFrames)
        frames.dropLast(sharedCount).forEach { append("\n    at ").append(it) }
        if (sharedCount > 0) append("\n    ... $sharedCount more")
        throwable.suppressedExceptions.forEach { append("\n    Suppressed: ").append(it.logName()) }
        enclosingFrames = frames
    }
}

/** Code locations only. Empty where the platform cannot separate them from the message. */
internal expect fun Throwable.stackFrames(): List<String>

/** Class name without the message. Null for anonymous classes, and for local classes on JVM and Apple. */
internal expect fun Throwable.className(): String?

/** The message of a database or CoreCrypto exception. Null for every other exception. */
internal expect fun Throwable.messageForLog(): String?

private fun Throwable.causeChain(): List<Throwable> {
    val chain = mutableListOf(this)
    var next = cause
    // Identity, because some exceptions are data classes and can be equal to each other.
    while (next != null && chain.size < MAX_CAUSE_DEPTH && chain.none { it === next }) {
        chain.add(next)
        next = next.cause
    }
    return chain
}

private fun Throwable.logName(): String = className() ?: "Throwable"

private fun Throwable.logHeader(): String {
    // These hold backend data and no throwable, so their own text carries the status and label.
    if (this is KaliumException && this !is KaliumException.GenericError) return toString()
    // Kalium copies CoreCrypto's text into its own ProteusException.
    val keptMessage = if (this is ProteusException) message else messageForLog()
    return if (keptMessage.isNullOrEmpty()) logName() else "${logName()}: ${obfuscateUrls(keptMessage)}"
}

private val frameIndex = Regex("""^\d+\s+""")

/** How many frames at the end of [frames] repeat the end of [enclosingFrames]. Kotlin/Native numbers each frame. */
private fun sharedFrameCount(frames: List<String>, enclosingFrames: List<String>): Int =
    frames.asReversed().zip(enclosingFrames.asReversed())
        .takeWhile { (frame, enclosing) -> frame.replace(frameIndex, "") == enclosing.replace(frameIndex, "") }
        .size
