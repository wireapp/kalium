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
package com.wire.kalium.cells.util

import com.wire.kalium.persistence.dao.QualifiedIDEntity
import kotlin.test.Test
import kotlin.test.assertEquals

class IdMapperTest {

    @Test
    fun givenString_whenMappedToQualifiedId_thenTrimmedAndSplitAtFirstAtSign() {
        mapOf(
            "user123@wire.com" to QualifiedIDEntity(value = "user123", domain = "wire.com"),
            "user123" to QualifiedIDEntity(value = "user123", domain = ""),
            null to null,
            "" to null,
            "   " to null,
            "  user456@example.com  " to QualifiedIDEntity(value = "user456", domain = "example.com"),
            "user@subdomain@example.com" to QualifiedIDEntity(value = "user", domain = "subdomain@example.com"),
        ).forEach { (input, expected) ->
            assertEquals(expected, input.toQualifiedIdOrNull(), "Wrong result for '$input'")
        }
    }
}
