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

package com.wire.kalium.network

import kotlin.test.Test
import kotlin.test.assertEquals

class IosClientHeadersTest {
    @Test
    fun sendsVersionAndBuildTogether() {
        assertEquals(mapOf("Wire-Client" to "iOS", "Wire-Client-Version" to "4.14+178889"), iosClientHeaders("4.14", "178889"))
    }

    @Test
    fun omitsIncompleteVersion() {
        assertEquals(mapOf("Wire-Client" to "iOS"), iosClientHeaders(null, "178889"))
        assertEquals(mapOf("Wire-Client" to "iOS"), iosClientHeaders("4.14", ""))
    }
}
