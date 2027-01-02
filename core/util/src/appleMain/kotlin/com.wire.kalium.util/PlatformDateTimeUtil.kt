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

import kotlinx.datetime.DateTimePeriod
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlin.time.Instant

@Suppress("MagicNumber")
actual open class PlatformDateTimeUtil actual constructor() {

    actual fun fromInstantToIsoDateTimeString(instant: Instant): String {
        // Truncate to milliseconds to ensure consistent precision across platforms
        val truncatedInstant = Instant.fromEpochMilliseconds(instant.toEpochMilliseconds())
        val str = truncatedInstant.toString()

        // Normalize to always have exactly 3 decimal places (.SSS format)
        return str.replace(Regex("""(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})(?:\.(\d+))?Z""")) { match ->
            val dateTimePart = match.groupValues[1]
            val fractionPart = match.groupValues[2].ifEmpty { "0" }
            val normalizedFraction = fractionPart.padEnd(3, '0').take(3)
            "$dateTimePart.${normalizedFraction}Z"
        }
    }

    actual fun fromInstantToSimpleDateTimeString(instant: Instant): String {
        val str = instant.toString()
        // Extract just the date and time parts without fractional seconds
        return str.replace(Regex("""(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2}).*""")) { match ->
            "${match.groupValues[1]}-${match.groupValues[2]}-" +
                    "${match.groupValues[3]}_${match.groupValues[4]}:" +
                    "${match.groupValues[5]}:${match.groupValues[6]}"
        }
    }
}

actual open class PlatformTzidUtil actual constructor() {
    actual fun isTimeZoneSupported(tzid: String): Boolean = toTimeZoneOrNull(tzid) != null
    actual fun plusDaysOrNull(instant: Instant, days: Int, tzid: String): Instant? = toTimeZoneOrNull(tzid)?.let { timeZone ->
        instant.plus(DateTimePeriod(days = days), timeZone)
    }
    private fun toTimeZoneOrNull(tzid: String): TimeZone? = runCatching { TimeZone.of(tzid) }.getOrNull()
}
