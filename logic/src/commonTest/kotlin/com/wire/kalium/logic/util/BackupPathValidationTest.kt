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

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackupPathValidationTest {

    @Test
    fun givenSafeEntryNames_whenValidating_thenTheyAreAccepted() {
        listOf(
            "user.db",
            "nested/folder/file.json",
            "file..name.txt",
            "..hidden",
            "./file.txt",
        ).forEach { assertFalse(isInvalidEntryPathDestination(it), "Expected '$it' to be accepted") }
    }

    @Test
    fun givenEscapingEntryNames_whenValidating_thenTheyAreRejected() {
        listOf(
            "../evil.txt",
            "nested/../../evil.txt",
            "nested/..",
            "..",
            "/etc/evil.txt",
            "..\\evil.txt",
            "nested\\..\\..\\evil.txt",
            "\\evil.txt",
            "C:evil.txt",
            "C:\\evil.txt",
        ).forEach { assertTrue(isInvalidEntryPathDestination(it), "Expected '$it' to be rejected") }
    }
}
