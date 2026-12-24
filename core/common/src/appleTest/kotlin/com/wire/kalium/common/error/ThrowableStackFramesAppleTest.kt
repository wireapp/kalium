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

import com.wire.crypto.CoreCryptoException
import com.wire.crypto.E2eiException
import com.wire.crypto.EpochChangedReportingException
import com.wire.crypto.InternalException
import com.wire.crypto.LoggingException
import com.wire.crypto.MlsException
import com.wire.crypto.MlsTransportException
import com.wire.crypto.NewHistoryClientReportingException
import com.wire.crypto.PkiEnvironmentHooksException
import com.wire.kalium.cryptography.exceptions.ProteusException
import co.touchlab.sqliter.DatabaseConfiguration
import co.touchlab.sqliter.createDatabaseManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlin.experimental.ExperimentalNativeApi
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import com.wire.crypto.ProteusException as CoreCryptoProteusException

@OptIn(ExperimentalNativeApi::class)
class ThrowableStackFramesAppleTest {

    private val thrown: Exception = thrownException()

    @Test
    fun givenUrlInCoreCryptoMessages_whenLoggingThem_thenItIsMasked() {
        val message = "request to https://acme.example/order?value=sample-value failed"

        listOf(CoreCryptoException.Mls(MlsException.Other(message)), E2eiException.HookFailed(message)).forEach { exception ->
            val log = recordLog { wrapMLSRequest<Unit> { throw exception } }

            assertContains(log, "acme.example/order?***")
            assertFalse("sample-value" in log, log)
        }
    }

    @Test
    fun givenThrownException_whenWrappingStorageRequests_thenLogHasItsFirstFrame() = runTest {
        assertHasFrame(recordLog { wrapStorageRequest<Unit> { throw thrown } })
        assertHasFrame(recordLog { wrapStorageNullableRequest<Unit> { throw thrown } })
        assertHasFrame(recordLog { flow<Unit?> { throw thrown }.wrapStorageRequest().first() })
    }

    @Test
    fun givenThrownException_whenWrappingProteusRequest_thenLogHasItsFirstFrame() {
        val proteusException = ProteusException("failed", ProteusException.Code.UNKNOWN_ERROR, null, thrown)

        assertHasFrame(recordLog { wrapProteusRequest<Unit> { throw proteusException } })
        assertHasFrame(recordLog { wrapProteusRequest<Unit> { throw thrown } })
    }

    @Test
    fun givenThrownException_whenWrappingMLSRequest_thenLogHasItsFirstFrame() {
        val mlsException = CommonizedMLSException(MLSFailure.Generic(thrown), thrown)

        assertHasFrame(recordLog { wrapMLSRequest<Unit> { throw mlsException } })
        assertHasFrame(recordLog { wrapMLSRequest<Unit> { throw thrown } })
    }

    @Test
    fun givenThrownException_whenWrappingE2EIRequest_thenLogHasItsFirstFrame() {
        assertHasFrame(recordLog { wrapE2EIRequest<Unit> { throw thrown } })
    }

    @Test
    fun givenWrappedException_whenLoggingIt_thenSharedFramesAreCounted() {
        val log = recordLog { wrapStorageRequest<Unit> { failWrapped() } }

        assertContains(log, Regex("""\.\.\. \d+ more"""))
    }

    @Test
    fun givenCoreCryptoE2eiError_whenWrappingE2EIRequest_thenLogNamesBothClasses() {
        val log = recordLog {
            wrapE2EIRequest<Unit> { throw CoreCryptoException.E2ei(E2eiException.NoTrustAnchor()) }
        }

        assertContains(log, "CoreCryptoException.E2ei")
        assertContains(log, "NoTrustAnchor")
    }

    @Test
    fun givenCoreCryptoExceptions_whenLoggingThem_thenTheirMessagesStay() {
        listOf(
            CoreCryptoException.Other("sample reason") to "sample reason",
            IllegalStateException("hidden", MlsException.Other("sample reason")) to "sample reason",
            IllegalStateException("hidden", CoreCryptoProteusException.Other(SAMPLE_CODE.toUShort())) to "errorCode=$SAMPLE_CODE",
            ProteusException("sample reason", ProteusException.Code.UNKNOWN_ERROR, null, null) to "sample reason",
            E2eiException.HookFailed("sample reason") to "sample reason",
            MlsTransportException.MessageRejected("sample reason") to "sample reason",
            PkiEnvironmentHooksException.Exception("sample reason") to "sample reason",
            EpochChangedReportingException.Ffi("sample reason") to "sample reason",
            LoggingException.Ffi("sample reason") to "sample reason",
            NewHistoryClientReportingException.Ffi("sample reason") to "sample reason",
            InternalException("sample reason") to "sample reason",
        ).forEach { (exception, message) ->
            assertContains(StorageFailure.Generic(exception).toString(), message)
        }
    }

    @Test
    fun givenDatabaseConstraintError_whenWrappingStorageRequest_thenLogKeepsItsMessage() {
        val configuration = DatabaseConfiguration(name = "failure-log-text.db", version = 1, create = {}, inMemory = true)
        val connection = createDatabaseManager(configuration).createMultiThreadedConnection()

        val log = try {
            connection.rawExecSql("CREATE TABLE Message (id TEXT UNIQUE)")
            connection.rawExecSql("INSERT INTO Message VALUES ('a')")
            recordLog {
                wrapStorageRequest<Unit> { connection.rawExecSql("INSERT INTO Message VALUES ('a')") }
            }
        } finally {
            connection.close()
        }

        assertContains(log, "UNIQUE constraint failed: Message.id")
    }

    private fun assertHasFrame(log: String) = assertContains(log, thrown.getStackTrace().first())

    private fun thrownException(): Exception = try {
        throw IllegalStateException("thrown")
    } catch (e: IllegalStateException) {
        e
    }

    private fun fail(): Nothing = throw IllegalStateException("inner")

    private fun failDeeper(): Nothing = fail()

    private fun failWrapped(): Nothing = try {
        failDeeper()
    } catch (e: IllegalStateException) {
        throw IllegalStateException("outer", e)
    }

    private companion object {
        const val SAMPLE_CODE = 7
    }
}
