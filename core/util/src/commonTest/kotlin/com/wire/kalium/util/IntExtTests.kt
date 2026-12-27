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

package com.wire.kalium.util

import com.wire.kalium.util.int.toByteArray
import com.wire.kalium.util.int.toHexString
import com.wire.kalium.util.long.toByteArray
import com.wire.kalium.util.string.toHexString
import kotlin.test.Test
import kotlin.test.assertEquals

class IntExtTests {

    @Test
    fun givenIntOrLong_whenConvertingToByteArray_HexStringIsEqualToTheExpected() {
        listOf(
            9_223_372_036_854_775_803.toByteArray() to "7ffffffffffffffb",
            1.toByteArray() to "00000001",
            10.toByteArray() to "0000000a",
            100.toByteArray() to "00000064",
            1000.toByteArray() to "000003e8",
            10000.toByteArray() to "00002710",
            1_00_00_00_00_00.toByteArray() to "00000002540be400",
        ).forEach { (bytes, expectedHex) ->
            assertEquals(expectedHex, bytes.toHexString())
        }
    }

    @Test
    fun givenAnInteger_whenConvertingToHex_HexValueIsAsExpected(){
        val given = 2
        val expected= "0x000$given"
        assertEquals(expected, given.toHexString())
    }
}
