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

package com.wire.kalium.network.exceptions

import com.wire.kalium.network.api.authenticated.message.QualifiedSendMessageResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class ProteusClientsChangedErrorTest {

    @Test
    fun givenClientsInError_whenConvertingToString_thenIdsAreHinted() {
        val error = ProteusClientsChangedError(
            QualifiedSendMessageResponse.MissingDevicesResponse(
                time = Instant.DISTANT_PAST,
                missing = mapOf("example.com" to mapOf("9a1d6c0e-3b5f-4c5e-8f2a-1e0f7b6d4c3a" to listOf("5f2b9e7c4d1a"))),
                redundant = emptyMap(),
                deleted = emptyMap(),
                failedToConfirmClients = null
            )
        )

        assertEquals(
            "ProteusClientsChangedError(missing={9a1d6c0***@example.com=[5f2b9e7***]}, redundant={}, deleted={}, failedToConfirm=null)",
            error.toString()
        )
    }
}
