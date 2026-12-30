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

import com.wire.kalium.util.string.IgnoreJS
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@IgnoreJS
class DateTimeUtilTest {

    private val isoDateTimeStringWith0Millis = "2022-12-20T17:30:00.000Z"
    private val isoDateTimeStringWith0MillisMinus1s = "2022-12-20T17:29:59.000Z"
    private val epochMillis = 1671557400000
    private val regex = Regex(DateTimeUtil.iso8601Regex)

    @Test
    fun givenAnInstantWithMillisEqualTo0_whenParsingToIsoString_thenMillisShouldNotBeIgnored() {
        val instant = Instant.fromEpochMilliseconds(epochMillis)
        val result = DateTimeUtil.fromInstantToIsoDateTimeString(instant)
        assertEquals(isoDateTimeStringWith0Millis, result)
    }

    @Test
    fun givenAnIsoDateTimeStringMillisEqualTo0_whenParsingToInstantAndBackToIsoString_thenMillisShouldNotBeIgnored() {
        val instant = Instant.parse(isoDateTimeStringWith0Millis)
        val result = DateTimeUtil.fromInstantToIsoDateTimeString(instant)
        assertEquals(isoDateTimeStringWith0Millis, result)
    }

    @Test
    fun givenAnIsoDateTimeStringMillisEqualTo0_whenParsingToEpochMillisAndBackToIsoString_thenMillisShouldNotBeIgnored() {
        val epochMillis = DateTimeUtil.fromIsoDateTimeStringToEpochMillis(isoDateTimeStringWith0Millis)
        val result = DateTimeUtil.fromEpochMillisToIsoDateTimeString(epochMillis)
        assertEquals(isoDateTimeStringWith0Millis, result)
    }

    @Test
    fun givenAnIsoDateTimeStringMillisEqualTo0_whenSubtractingMillis_thenValueShouldBeValid() {
        val expected = isoDateTimeStringWith0MillisMinus1s
        val result = DateTimeUtil.minusMilliseconds(isoDateTimeStringWith0Millis, 1000)
        assertEquals(expected, result)
    }

    @Test
    fun whenGettingCurrentIsoDateTimeString_thenMillisShouldNotBeIgnored() {
        val result = DateTimeUtil.currentIsoDateTimeString()
        assertTrue(regex.matches(result))
    }

    @Test
    fun whenGettingCurrentInstant_thenPrecisionShouldBeTruncatedToMilliseconds() {
        val currentTime = Instant.parse("2022-12-20T17:30:00.123456789Z")
        val clock = object : Clock {
            override fun now(): Instant = currentTime
        }

        val result = DateTimeUtil.currentInstant(clock)

        assertEquals(Instant.parse("2022-12-20T17:30:00.123Z"), result)
        assertEquals("2022-12-20T17:30:00.123Z", DateTimeUtil.fromInstantToIsoDateTimeString(result))
    }

    @Test
    fun givenTwoSameValidIsoDateTimeStrings_whenCalculatingDifference_thenValueShouldBeValid() {
        val result = DateTimeUtil.calculateMillisDifference(isoDateTimeStringWith0MillisMinus1s, isoDateTimeStringWith0Millis)
        assertEquals(1000, result)
    }

    @Test
    fun givenTwoSameValidIsoDateTimeStrings_whenCalculatingDifference_thenValueShouldBe0() {
        val result = DateTimeUtil.calculateMillisDifference(isoDateTimeStringWith0Millis, isoDateTimeStringWith0Millis)
        assertEquals(0, result)
    }
}
