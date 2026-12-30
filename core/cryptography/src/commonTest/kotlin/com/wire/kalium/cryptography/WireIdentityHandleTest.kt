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
package com.wire.kalium.cryptography

import kotlin.test.Test
import kotlin.test.assertEquals

class WireIdentityHandleTest {

    @Test
    fun givenRawHandle_whenCreatingWireIdentityHandle_thenItIsCorrectlyParsed() {
        mapOf(
            "sch.eme://%40han.dle@dom.ain" to WireIdentity.Handle("sch.eme", "han.dle", "dom.ain"),
            "sch.eme://%40han.dle" to WireIdentity.Handle("sch.eme", "han.dle", ""),
            "sch.eme://han.dle@dom.ain" to WireIdentity.Handle("sch.eme", "han.dle", "dom.ain"),
            "sch.eme://han.dle" to WireIdentity.Handle("sch.eme", "han.dle", ""),
            "%40han.dle@dom.ain" to WireIdentity.Handle("", "han.dle", "dom.ain"),
            "%40han.dle" to WireIdentity.Handle("", "han.dle", ""),
            "han.dle@dom.ain" to WireIdentity.Handle("", "han.dle", "dom.ain"),
            "han.dle" to WireIdentity.Handle("", "han.dle", ""),
        ).forEach { (rawValue, expected) ->
            assertEquals(expected, WireIdentity.Handle.fromString(rawValue, expected.domain), "Raw value: $rawValue")
        }
    }
}
