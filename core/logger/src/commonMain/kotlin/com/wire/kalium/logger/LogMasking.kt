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

package com.wire.kalium.logger

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Severity
import kotlin.concurrent.Volatile

/** The log setting of the build, shared by every [KaliumLogger]. An app sets it before it opens a session. */
object LogMasking {
    /** False: UUIDs are hints and local paths are masked. True: both are logged in full. Credentials are masked either way. */
    @Volatile
    var showIdsAndLocalPaths: Boolean = false
}

/** Applies [LogMasking] to the message, the tag and the exception text of a line, then passes it to [writers]. */
internal class MaskingLogWriter(private val writers: List<LogWriter>) : LogWriter() {

    override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
        val loggable = writers.filter { it.isLoggable(tag, severity) }
        if (loggable.isEmpty()) return

        var safeMessage = message
        var safeTag = tag
        var safeThrowable = throwable
        if (!LogMasking.showIdsAndLocalPaths) {
            // A call trace holds only random IDs, and the tool that reads it needs them in full.
            if (!message.startsWith(CALL_TRACE_PREFIX)) safeMessage = maskIdsAndLocalPaths(message)
            safeTag = maskIdsAndLocalPaths(tag)
            // Kotlin/Native cannot copy stack frames to another exception, so the masked trace moves into the message.
            if (throwable != null && throwable.holdsIdsOrLocalPaths()) {
                safeMessage = "$safeMessage\n${maskIdsAndLocalPaths(throwable.stackTraceToString())}"
                safeThrowable = null
            }
        }
        loggable.forEach { it.log(severity, safeMessage, safeTag, safeThrowable) }
    }
}

internal const val CALL_TRACE_PREFIX = "CALL_TRACE "

private const val MASK = "***"
private const val UUID_SHAPE = "00000000-0000-0000-0000-000000000000"
private val firstUuidHyphen = UUID_SHAPE.indexOf('-')

private val localRoots = listOf(
    "/data/user/", "/data/user_de/", "/data/data/", "/data/media/", "/storage/", "/sdcard/", "/mnt/",
    "/var/mobile/", "/private/var/", "/var/folders/", "/var/tmp/", "/Users/", "/Volumes/", "/home/", "/tmp/",
    "/private/tmp/",
)
private const val FILE_SCHEME = "file://"
private const val PATH_PUNCTUATION = "/._-%"
private val frameLocation = Regex(":\\d+:\\d+\\)?$")

/**
 * Whether this exception, a cause or a suppressed one has text to mask. It reads their texts, not the stack trace,
 * because Kotlin/Native takes milliseconds to render one.
 */
private fun Throwable.holdsIdsOrLocalPaths(): Boolean {
    val pending = mutableListOf(this)
    val seen = mutableSetOf<Throwable>()
    while (pending.isNotEmpty()) {
        val next = pending.removeAt(pending.lastIndex)
        if (!seen.add(next)) continue
        // A writer can read the message even when toString() leaves it out.
        if (listOfNotNull(next.toString(), next.message).any { maskIdsAndLocalPaths(it) != it }) return true
        next.cause?.let(pending::add)
        pending.addAll(next.suppressedExceptions)
    }
    return false
}

/**
 * Returns [text] with each UUID as its hint and each path under a known local root as `***`, or [text] itself
 * when it holds neither. It does not use a regex over the text, because that takes milliseconds on Kotlin/Native.
 */
private fun maskIdsAndLocalPaths(text: String): String {
    var result: StringBuilder? = null
    var copiedUntil = 0

    fun replace(start: Int, end: Int, replacement: String) {
        val builder = result ?: StringBuilder(text.length).also { result = it }
        builder.append(text, copiedUntil, start).append(replacement)
        copiedUntil = end
    }

    var index = 0
    val stackFrames = StackFrames(text)
    while (index < text.length) {
        val char = text[index]
        if (char == '-') {
            val start = index - firstUuidHyphen
            if (start >= copiedUntil && text.hasUuidAt(start)) {
                replace(start + ID_HINT_LENGTH, start + UUID_SHAPE.length, MASK)
            }
        } else if (char == '/' && text.hasLocalPathAt(index) && !stackFrames.holdsSourcePathAt(index)) {
            replace(index, text.localPathEnd(index), MASK)
        }
        index = maxOf(index + 1, copiedUntil)
    }

    return result?.append(text, copiedUntil, text.length)?.toString() ?: text
}

private fun String.hasUuidAt(start: Int): Boolean =
    start + UUID_SHAPE.length <= length && UUID_SHAPE.indices.all { offset ->
        val char = this[start + offset]
        if (UUID_SHAPE[offset] == '-') char == '-' else char in '0'..'9' || char in 'a'..'f' || char in 'A'..'F'
    }

/** A root counts at the start of a path only, so `/v7/home/` and `example.com/home/` stay in clear. */
private fun String.hasLocalPathAt(index: Int): Boolean {
    if (localRoots.none { startsWith(it, index) }) return false
    val previous = getOrNull(index - 1)
    return previous == null ||
            !(previous.isLetterOrDigit() || previous in PATH_PUNCTUATION) ||
            startsWith(FILE_SCHEME, index - FILE_SCHEME.length)
}

/**
 * A path ends at a line break, `"` or `: `. File names can hold spaces, brackets and commas. Backslashes before a
 * `"` escape it, as in nested JSON, so they stay.
 */
private fun String.localPathEnd(start: Int): Int {
    var end = start
    while (end < length && this[end] !in "\n\r\"" && !startsWith(": ", end)) end++
    if (getOrNull(end) == '"') {
        while (this[end - 1] == '\\') end--
    }
    return end
}

/**
 * Kotlin/Native and JavaScript stack frames hold source paths, which name the code and not the user's files. This
 * works a line out once, at the first index asked for in it, so the indexes must come in ascending order.
 */
private class StackFrames(private val text: String) {
    private var lineEnd = -1
    private var sourcePathsStart = Int.MAX_VALUE

    fun holdsSourcePathAt(index: Int): Boolean {
        if (index > lineEnd) {
            val lineStart = text.lastIndexOf('\n', index) + 1
            lineEnd = text.indexOf('\n', index).let { if (it < 0) text.length else it }
            sourcePathsStart = sourcePathsStart(lineStart, text.substring(lineStart, lineEnd).trimEnd())
        }
        return index >= sourcePathsStart
    }

    /** The index from which the paths of [line] are source paths, or [Int.MAX_VALUE] when none is. */
    private fun sourcePathsStart(lineStart: Int, line: String): Int {
        val frame = line.trimStart()
        // A native frame has a number, then an address, then the path.
        val address = if (frame.getOrNull("at ".length)?.isDigit() == true) line.indexOf(" 0x") else -1
        return when {
            frame.length == line.length || !frame.startsWith("at ") -> Int.MAX_VALUE
            frameLocation.containsMatchIn(frame) -> lineStart
            address >= 0 -> lineStart + address
            else -> Int.MAX_VALUE
        }
    }
}
