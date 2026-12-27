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

actual open class PlatformDateTimeUtil actual constructor() {

    actual fun fromInstantToIsoDateTimeString(instant: Instant): String =
        instant.toString() // TODO:"Implement own JS method"

    actual fun fromInstantToSimpleDateTimeString(instant: Instant): String =
        instant.toString() // TODO:"Implement own JS method"
}

actual open class PlatformTzidUtil actual constructor() {
    actual fun isTimeZoneSupported(tzid: String): Boolean = toTimeZoneOrNull(tzid) != null
    actual fun plusDaysOrNull(instant: Instant, days: Int, tzid: String): Instant? = toTimeZoneOrNull(tzid)?.let { timeZone ->
        instant.plus(DateTimePeriod(days = days), timeZone)
    }
    private fun toTimeZoneOrNull(tzid: String): TimeZone? {
        ensureJsTimezoneDataLoaded()
        return runCatching { TimeZone.of(tzid) }.getOrNull()
    }
}
