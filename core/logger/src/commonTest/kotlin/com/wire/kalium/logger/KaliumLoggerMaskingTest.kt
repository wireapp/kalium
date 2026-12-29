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
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KaliumLoggerMaskingTest {

    private val writer = CapturingLogWriter()
    private val logger = capturingLogger(writer)

    @Test
    fun givenUuidInMessage_whenLogging_thenItIsHinted() = assertLogged(
        UUID to HINT,
        "$UUID failed" to "$HINT failed",
        "id=$UUID" to "id=$HINT",
        "abc${UUID}xyz" to "abc${HINT}xyz",
        "12${UUID}34" to "12${HINT}34",
        "asset 3-1-$UUID" to "asset 3-1-$HINT",
        UUID.uppercase() to "9A1D6C0***",
        "$UUID,$OTHER_UUID $UUID$OTHER_UUID" to "$HINT,$OTHER_HINT $HINT$OTHER_HINT",
        "$UUID@example.com" to "$HINT@example.com",
        "{\"id\":\"$UUID\",\"size\":1}" to "{\"id\":\"$HINT\",\"size\":1}",
        "-$UUID-" to "-$HINT-",
        "${UUID.dropLast(1)} ${UUID.replace("-", "")} a-b--c-" to "${UUID.dropLast(1)} ${UUID.replace("-", "")} a-b--c-",
        "$UUID-3b5f-4c5e-8f2a-1e0f7b6d4c3a" to "$HINT-3b5f-4c5e-8f2a-1e0f7b6d4c3a",
        "" to "",
    )

    @Test
    fun givenUuidInTag_whenLogging_thenTagIsHintedAndStillParsed() {
        logger.withUserDeviceData { KaliumLogger.UserClientData("$UUID@example.com", "5f2b9e7***") }
            .withTextTag("sync")
            .i("message")

        val tag = writer.lines.single().tag
        assertEquals("featureId:sync[$HINT@example.com|5f2b9e7***]", tag)
        val attributes = KaliumLogger.LogAttributes.getInfoFromTagString(tag)
        assertEquals("$HINT@example.com", attributes.userClientData?.userId)
        assertEquals("5f2b9e7***", attributes.userClientData?.clientId)
    }

    @Test
    fun givenUuidAndPathInException_whenLogging_thenTheyAreMaskedAndClassesCausesAndFramesStay() {
        val cause = IllegalStateException("cannot read /data/user/0/com.wire/files/a.txt")
        val error = RuntimeException("user $UUID failed", cause)
        val frames = error.stackTraceToString().lines().filter { it.trimStart().startsWith("at ") }

        logger.e("sync failed", error)

        val line = writer.lines.single()
        assertNull(line.throwable)
        assertTrue(line.message.startsWith("sync failed\n"), line.message)
        assertContains(line.message, "RuntimeException: user $HINT failed")
        assertContains(line.message, "Caused by: ")
        assertContains(line.message, "IllegalStateException: cannot read ***")
        assertFalse(UUID in line.message, line.message)
        assertFalse("/data/user/" in line.message, line.message)
        assertTrue(frames.isNotEmpty())
        frames.forEach { assertContains(line.message, it) }
    }

    @Test
    fun givenUuidOnlyInCauseOrSuppressedException_whenLogging_thenItIsHinted() {
        val suppressed = RuntimeException("request failed").apply { addSuppressed(IllegalStateException("close $UUID")) }
        listOf(RuntimeException("request failed", IllegalStateException("user $UUID")), suppressed).forEach { error ->
            writer.lines.clear()

            logger.e("sync failed", error)

            val line = writer.lines.single()
            assertNull(line.throwable)
            assertContains(line.message, HINT)
            assertFalse(UUID in line.message, line.message)
        }
    }

    @Test
    fun givenPathOnlyInExceptionMessage_whenLogging_thenWritersDoNotGetTheException() {
        val error = object : RuntimeException("cannot read /data/user/0/com.wire/files/a.txt") {
            override fun toString(): String = "read failed"
        }

        logger.e("sync failed", error)

        val line = writer.lines.single()
        assertNull(line.throwable)
        assertFalse("/data/user/" in line.message, line.message)
    }

    @Test
    fun givenCyclicCauses_whenLogging_thenEachExceptionIsReadOnce() {
        val first = LinkedException()
        val second = LinkedException()
        first.next = second
        second.next = first

        logger.e("sync failed", first)

        assertSame(first, writer.lines.single().throwable)
        assertEquals(1, first.causeReads)
        assertEquals(1, second.causeReads)
    }

    @Test
    fun givenLocalPaths_whenLogging_thenTheyAreMasked() = assertLogged(
        *ROOTS.map { "open ${it}folder/a.txt" to "open ***" }.toTypedArray(),
        *ROOTS.map { "${it}folder/a.txt" to "***" }.toTypedArray(),
        "file:///data/user/0/com.wire/a.jpg" to "file://***",
        "file:/Users/someone/a.jpg" to "file:***",
        "java.io.FileNotFoundException: /data/user/0/com.wire/files/my photo (1).jpg: open failed: ENOENT" to
            "java.io.FileNotFoundException: ***: open failed: ENOENT",
        "saved /storage/emulated/0/my holiday, [2].jpg" to "saved ***",
        "{\"path\":\"/storage/emulated/0/a b.png\",\"size\":1}" to "{\"path\":\"***\",\"size\":1}",
        "first\n/tmp/a b\nlast" to "first\n***\nlast",
        "first\r\n/tmp/a\r\nlast" to "first\r\n***\r\nlast",
        "from /tmp/a: to /tmp/b: done" to "from ***: to ***: done",
        "[/sdcard/a] (path=/mnt/b)" to "[***",
        "at /data/data/com.wire/a.txt" to "at ***",
        "    at /home/someone/a.txt" to "    at ***",
        "at 3 /home/someone/a.txt" to "at 3 ***",
        "at run (/home/someone/test.js:1:22)" to "at run (***",
        "    in run (/home/someone/test.js:1:22)" to "    in run (***",
        "    at step 0x1 /home/someone/a.txt" to "    at step 0x1 ***",
        "    at 3 /data/user/0/x" to "    at 3 ***",
        "    at 3 /data/user/0/x 0x1" to "    at 3 ***",
        "{\"error\":\"cannot open \\\"/data/user/0/a/a.jpg\\\"\",\"code\":5}" to
            "{\"error\":\"cannot open \\\"***\\\"\",\"code\":5}",
        "\\\\\\\"/tmp/a\\\\\\\" done" to "\\\\\\\"***\\\\\\\" done",
        "    at run (/home/someone/test.js:1:22)\nopen /tmp/a\n    at run (/home/someone/test.js:1:22)" to
            "    at run (/home/someone/test.js:1:22)\nopen ***\n    at run (/home/someone/test.js:1:22)",
        "user $UUID at /var/mobile/$UUID/a.txt" to "user $HINT at ***",
    )

    @Test
    fun givenUuidOnlyInTextOfException_whenLogging_thenItIsHinted() {
        val error = object : RuntimeException("request failed") {
            override fun toString(): String = "request failed for $UUID"
        }

        logger.e("sync failed", error)

        val line = writer.lines.single()
        assertNull(line.throwable)
        assertFalse(UUID in line.message, line.message)
    }

    @Test
    fun givenExceptionWithNothingToMask_whenLogging_thenWritersGetTheSameException() {
        val error = RuntimeException("request failed", IllegalStateException("no route for /v7/conversations"))

        logger.e("sync failed", error)

        val line = writer.lines.single()
        assertSame(error, line.throwable)
        assertEquals("sync failed", line.message)
    }

    @Test
    fun givenApiPathUrlOrStackFrame_whenLogging_thenItStaysInClear() = listOf(
        "GET /v7/conversations",
        "GET https://example.com/home/x",
        "example.com/v9/users/tmp/data",
        "files/home/a.txt and ./tmp/a.txt",
        "content://media/external/1",
        "a-/tmp/x a%/tmp/x a_/tmp/x a./tmp/x",
        "    at 3   test.kexe   0x0000000104   kfun:example#run(){} + 12 (/Users/someone/src/File.kt:12:34)",
        "    at 4   test.kexe   0x0000000104   kfun:example#run(){} + 12 /Users/someone/src/File.kt",
        "    at run (/home/someone/test.js:1:22)",
        "    at /private/var/folders/x/test.js:1:22",
        "\tat com.wire.Example.run(Example.kt:12)",
    ).let { texts -> assertLogged(*(texts + texts.joinToString("\n")).map { it to it }.toTypedArray()) }

    @Test
    fun givenCallTraceLine_whenLogging_thenItsIdsStayInFull() = assertLogged(
        "CALL_TRACE v=1 boot=$UUID role=APP seq=1 event=BIND attempt=$OTHER_UUID".let { it to it },
    )

    @Test
    fun givenMaskedText_whenLogging_thenItDoesNotChange() = assertLogged(
        "user $HINT@example.com *** file://*** example.com/users/9a1d6c0***?client=5f2b9e7***".let { it to it },
    )

    @Test
    fun givenWriterThatIsNotLoggable_whenLogging_thenItIsNotCalled() {
        val silent = CapturingLogWriter(loggable = false)

        capturingLogger(silent, writer).i("message")

        assertEquals(0, silent.lines.size)
        assertEquals(1, writer.lines.size)
    }

    private fun assertLogged(vararg cases: Pair<String, String>) = cases.forEach { (message, expected) ->
        writer.lines.clear()
        logger.i(message)
        assertEquals(expected, writer.lines.single().message, message)
    }

    private companion object {
        const val UUID = "9a1d6c0e-3b5f-4c5e-8f2a-1e0f7b6d4c3a"
        const val HINT = "9a1d6c0***"
        const val OTHER_UUID = "5f2b9e7c-4d1a-4b6e-9c3d-2a8f1e0d7b6c"
        const val OTHER_HINT = "5f2b9e7***"
        val ROOTS = listOf(
            "/data/user/", "/data/user_de/", "/data/data/", "/data/media/", "/storage/", "/sdcard/", "/mnt/",
            "/var/mobile/", "/private/var/", "/var/folders/", "/var/tmp/", "/Users/", "/Volumes/", "/home/", "/tmp/",
            "/private/tmp/",
        )
    }
}

/** Its cause ends after [MAX_CAUSE_READS] reads, so a walk that does not remember what it saw still ends. */
private class LinkedException : RuntimeException("request failed") {
    var next: Throwable? = null
    var causeReads = 0
        private set

    override val cause: Throwable?
        get() = next.takeIf { ++causeReads < MAX_CAUSE_READS }

    private companion object {
        const val MAX_CAUSE_READS = 100
    }
}

internal data class LoggedLine(val message: String, val tag: String, val throwable: Throwable?)

internal class CapturingLogWriter(private val loggable: Boolean = true) : LogWriter() {
    val lines = mutableListOf<LoggedLine>()

    override fun isLoggable(tag: String, severity: Severity): Boolean = loggable

    override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
        lines += LoggedLine(message, tag, throwable)
    }
}

internal fun capturingLogger(vararg writers: LogWriter) = KaliumLogger(
    config = KaliumLogger.Config(KaliumLogLevel.VERBOSE, writers.toList()),
    tag = "test",
)
