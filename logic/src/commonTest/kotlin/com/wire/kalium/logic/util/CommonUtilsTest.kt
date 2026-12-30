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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days

class CommonUtilsTest {

    @Test
    fun givenDurationOfLessThanAWeek_thenInWholeWeeksReturnsZero() {
        assertEquals(0, 6.days.inWholeWeeks)
    }

    @Test
    fun givenDurationOfMoreThanAWeek_thenInWholeWeeksReturnsOne() {
        assertEquals(1, 7.days.inWholeWeeks)
    }

    @Test
    fun givenDurationOfMoreThanTwoWeeks_thenInWholeWeeksReturnsTwo() {
        assertEquals(2, 15.days.inWholeWeeks)
    }

    // Most authors define extension in a way that doesn't allow more than one in the same file name,
    // .tar.gz actually represents nested transformations, .tar is only for informational purposes and `gz` is the final extension.
    @Test
    fun givenFileNames_whenGettingTheirFileExtension_thenReturnOnlyTheFinalExtension() {
        val expectedExtensions = mapOf(
            "some_dummy_image_file.jpg" to "jpg",
            "some.dummy.file.jpg" to "jpg",
            ".dummy.file.jpg" to "jpg",
            "some_dummy_file.tar.gz" to "gz",
            ".dummy" to null,
            "file" to null,
            "" to null,
        )
        for ((fileName, expected) in expectedExtensions) {
            assertEquals(expected, fileName.fileExtension(), "Extension of \"$fileName\"")
        }
    }

    @Test
    fun givenNameCopyCounterAndExtension_whenBuildingFileName_thenAppendOnlyThePresentParts() {
        assertEquals("abc", buildFileName("abc", extension = null, copyCounter = 0))
        assertEquals("abc (2)", buildFileName("abc", extension = null, copyCounter = 2))
        assertEquals("abc.jpg", buildFileName("abc", extension = "jpg", copyCounter = 0))
        assertEquals("abc (2).jpg", buildFileName("abc", extension = "jpg", copyCounter = 2))
        assertEquals("ab.c (2).jpg", buildFileName("ab.c", extension = "jpg", copyCounter = 2))
        assertEquals("ab(1) (2).jpg", buildFileName("ab(1)", extension = "jpg", copyCounter = 2))
    }

    @Test
    fun givenFileNames_whenSplittingExtensionAndCopyCounter_thenReturnNameCounterAndExtension() {
        val expectedParts = mapOf(
            "some_dummy_image_file.jpg" to Triple("some_dummy_image_file", 0, "jpg"),
            "some_dummy_image_file.tar.gz" to Triple("some_dummy_image_file.tar", 0, "gz"),
            "some_dummy_image_file (2).jpg" to Triple("some_dummy_image_file", 2, "jpg"),
            "some_dummy_image_file" to Triple("some_dummy_image_file", 0, null),
            "some_dummy_image_file (2)" to Triple("some_dummy_image_file", 2, null),
            "some_dummy_image_file(1).jpg" to Triple("some_dummy_image_file(1)", 0, "jpg"),
            "some_dummy_image_file(1) (2).jpg" to Triple("some_dummy_image_file(1)", 2, "jpg"),
            ".some_dummy_image_file (2).jpg" to Triple(".some_dummy_image_file", 2, "jpg"),
            ".some_dummy_image_file (2)" to Triple(".some_dummy_image_file", 2, null),
            ".some_dummy_image_file.jpg" to Triple(".some_dummy_image_file", 0, "jpg"),
            ".some_dummy_image_file" to Triple(".some_dummy_image_file", 0, null),
            "" to Triple("", 0, null),
        )
        for ((fileName, expected) in expectedParts) {
            assertEquals(expected, fileName.splitFileExtensionAndCopyCounter(), "Parts of \"$fileName\"")
        }
    }
}
