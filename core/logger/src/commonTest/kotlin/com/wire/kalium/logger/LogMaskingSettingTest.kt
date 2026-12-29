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

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

@OptIn(DelicateLogMaskingApi::class)
class LogMaskingSettingTest {

    private val writer = CapturingLogWriter()
    private val logger = capturingLogger(writer)

    @AfterTest
    fun restoreSetting() {
        LogMasking.showIdsAndLocalPaths = false
    }

    @Test
    fun givenFullSetting_whenLogging_thenMessageTagAndExceptionAreUnchanged() {
        LogMasking.showIdsAndLocalPaths = true
        val error = RuntimeException("cannot read /data/user/0/com.wire/$UUID")

        logger.e("user $UUID at /tmp/a.txt", error, tag = "sync[$UUID|client]")

        val line = writer.lines.single()
        assertEquals("user $UUID at /tmp/a.txt", line.message)
        assertEquals("sync[$UUID|client]", line.tag)
        assertSame(error, line.throwable)
    }

    @Test
    fun givenSettingChangedTwice_whenLogging_thenTheLastValueAppliesToTheNextLine() {
        LogMasking.showIdsAndLocalPaths = true
        logger.i(UUID)
        LogMasking.showIdsAndLocalPaths = false
        logger.i(UUID)

        assertEquals(listOf(UUID, "9a1d6c0***"), writer.lines.map { it.message })
    }

    @Test
    fun givenFullSetting_whenConvertingToLogId_thenItIsFull() {
        assertEquals("9a1d6c0***", UUID.toLogId())
        assertEquals("9a1d6c0***", UUID.toLogId().toLogId())
        assertEquals("***", "5f2b9e7".toLogId())
        assertEquals("", "".toLogId())

        LogMasking.showIdsAndLocalPaths = true

        assertEquals(UUID, UUID.toLogId())
        assertEquals("abc", "abc".toLogId())
    }

    private companion object {
        const val UUID = "9a1d6c0e-3b5f-4c5e-8f2a-1e0f7b6d4c3a"
    }
}
