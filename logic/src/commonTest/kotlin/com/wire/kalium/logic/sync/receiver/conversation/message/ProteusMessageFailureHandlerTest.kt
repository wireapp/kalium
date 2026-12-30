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
package com.wire.kalium.logic.sync.receiver.conversation.message

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.ProteusFailure
import com.wire.kalium.cryptography.exceptions.ProteusException
import com.wire.kalium.cryptography.exceptions.ProteusException.Code
import kotlin.test.Test
import kotlin.test.assertEquals

class ProteusMessageFailureHandlerTest {

    @Test
    fun givenFailure_whenHandling_thenTheResolutionMatchesTheFailure() {
        listOf(
            Triple("duplicate code", proteusFailure(Code.DUPLICATE_MESSAGE, 7), ProteusMessageFailureResolution.Ignore),
            Triple(
                "unknown code with duplicate message text",
                proteusFailure(Code.UNKNOWN_ERROR, null, "exception=com.wire.crypto.ProteusException\$DuplicateMessage: "),
                ProteusMessageFailureResolution.InformUser
            ),
            Triple("too distant future", proteusFailure(Code.TOO_DISTANT_FUTURE, 8), ProteusMessageFailureResolution.RecoverSession),
            Triple("session not found", proteusFailure(Code.SESSION_NOT_FOUND, 2), ProteusMessageFailureResolution.RecoverSession),
            Triple("invalid signature", proteusFailure(Code.INVALID_SIGNATURE, 5), ProteusMessageFailureResolution.InformUser),
            Triple("non-Proteus failure", CoreFailure.InvalidEventSenderID, ProteusMessageFailureResolution.InformUser),
        ).forEach { (case, failure, expected) ->
            assertEquals(expected, ProteusMessageFailureHandler.handleFailure(failure), case)
        }
    }

    private fun proteusFailure(code: Code, intCode: Int?, message: String? = null) =
        ProteusFailure(ProteusException(message, code, intCode))
}
