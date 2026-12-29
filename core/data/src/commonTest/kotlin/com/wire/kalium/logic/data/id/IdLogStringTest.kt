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

package com.wire.kalium.logic.data.id

import com.wire.kalium.logic.data.conversation.ClientId
import kotlin.test.Test
import kotlin.test.assertEquals

class IdLogStringTest {

    @Test
    fun givenIds_whenConvertingToLogString_thenTheyAreHintedAndDomainStays() {
        assertEquals("9a1d6c0***@example.com", QualifiedID(UUID, "example.com").toLogString())
        assertEquals("9a1d6c0***", QualifiedID(UUID, "").toLogString())
        assertEquals("9a1d6c0***", PlainId(UUID).toLogString())
        assertEquals("5f2b9e7***", ClientId("5f2b9e7c4d1a").toLogString())
        assertEquals("AAEAAvn***", GroupID("AAEAAvnOHAkSwUfvrbGZjGJC9Zc=").toLogString())
        assertEquals("confere***", SubconversationId("conference").toLogString())
    }

    @Test
    fun givenIdNoLongerThanItsHint_whenConvertingToLogString_thenItIsFullyMasked() {
        assertEquals("***@example.com", QualifiedID("5f2b9e7", "example.com").toLogString())
        assertEquals("***", PlainId("abc").toLogString())
        assertEquals("***", ClientId("5f2b9e7").toLogString())
        assertEquals("***", GroupID("abc").toLogString())
        assertEquals("***", SubconversationId("abc").toLogString())
        assertEquals("", ClientId("").toLogString())
    }

    private companion object {
        const val UUID = "9a1d6c0e-3b5f-4c5e-8f2a-1e0f7b6d4c3a"
    }
}
