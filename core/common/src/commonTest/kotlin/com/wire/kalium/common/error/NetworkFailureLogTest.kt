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
package com.wire.kalium.common.error

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Severity
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logger.KaliumLogLevel
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.network.exceptions.KaliumException
import com.wire.kalium.network.utils.NetworkResponse
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame

class NetworkFailureLogTest {

    @Test
    fun givenRequestFailsWithUrlInItsMessage_whenWrapping_thenLogsHideTheUrlSecretsAndTheFailureKeepsItsCause() {
        val url = "https://api.example.com/v19/push/tokens/sample-token?access_token=sample-value"
        val cause = IOException("Request failed: {NSErrorFailingURLStringKey=$url, NSErrorFailingURLKey=$url, timeout [url=$url]}")
        val exception = KaliumException.GenericError(cause)
        val logs = mutableListOf(exception.toString())
        val previousLogger = kaliumLogger
        val writer = object : LogWriter() {
            override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
                logs += message
            }
        }
        kaliumLogger = KaliumLogger(KaliumLogger.Config(KaliumLogLevel.VERBOSE, listOf(writer)), "test")

        val result = try {
            wrapApiRequest<Unit> { NetworkResponse.Error(exception) }
        } finally {
            kaliumLogger = previousLogger
        }

        assertEquals(2, logs.size)
        logs.forEach { log ->
            assertFalse("sample-" in log, log)
            assertContains(log, "IOException: Request failed")
            assertContains(log, "api.example.com/v19/push/tokens/{}?***")
        }
        val failure = assertIs<NetworkFailure.NoNetworkConnection>(assertIs<Either.Left<*>>(result).value)
        assertSame(cause, failure.cause?.cause)
    }
}
