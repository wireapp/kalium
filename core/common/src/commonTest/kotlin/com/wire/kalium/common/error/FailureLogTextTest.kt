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

import com.wire.kalium.common.functional.Either
import com.wire.kalium.cryptography.exceptions.ProteusException
import com.wire.kalium.network.api.model.GenericAPIErrorResponse
import com.wire.kalium.network.exceptions.KaliumException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class FailureLogTextTest {

    @Test
    fun givenThrowingStorage_whenWrappingStorageRequest_thenLogNamesClassesWithoutPath() {
        val log = recordLog { wrapStorageRequest<Unit> { throw sample() } }

        assertClassesWithoutSamples(log, OUTER, INNER)
    }

    @Test
    fun givenThrowingStorage_whenWrappingNullableStorageRequest_thenLogNamesClassesWithoutPath() {
        val log = recordLog { wrapStorageNullableRequest<Unit> { throw sample() } }

        assertClassesWithoutSamples(log, OUTER, INNER)
    }

    @Test
    fun givenThrowingFlow_whenWrappingStorageRequest_thenLogNamesClassesWithoutPath() = runTest {
        val log = recordLog { flow<Unit?> { throw sample() }.wrapStorageRequest().first() }

        assertClassesWithoutSamples(log, OUTER, INNER)
    }

    @Test
    fun givenThrowingFlow_whenWrappingFlowStorageRequest_thenLogNamesClassesWithoutPath() = runTest {
        val log = recordLog { wrapFlowStorageRequest<Unit> { flow { throw sample() } }.first() }

        assertClassesWithoutSamples(log, OUTER, INNER)
    }

    @Test
    fun givenThrowingRequest_whenWrappingFlowStorageRequest_thenLogNamesClassesWithoutPath() = runTest {
        val log = recordLog { wrapFlowStorageRequest<Unit> { throw sample() }.first() }

        assertClassesWithoutSamples(log, OUTER, INNER)
    }

    @Test
    fun givenThrowingFlow_whenWrappingNullableFlowStorageRequest_thenLogNamesClassesWithoutPath() = runTest {
        val log = recordLog { wrapNullableFlowStorageRequest<Unit> { flow { throw sample() } }.first() }

        assertClassesWithoutSamples(log, OUTER, INNER)
    }

    @Test
    fun givenThrowingRequest_whenWrappingNullableFlowStorageRequest_thenLogNamesClassesWithoutPath() = runTest {
        val log = recordLog { wrapNullableFlowStorageRequest<Unit> { throw sample() }.first() }

        assertClassesWithoutSamples(log, OUTER, INNER)
    }

    @Test
    fun givenProteusException_whenWrappingProteusRequest_thenLogKeepsItsMessageAndCodeWithoutCauseMessage() {
        val exception = ProteusException("decode failed", ProteusException.Code.DECODE_ERROR, null, sample())

        val log = recordLog { wrapProteusRequest<Unit> { throw exception } }

        assertClassesWithoutSamples(log, "ProteusException", OUTER, INNER)
        assertContains(log, "DECODE_ERROR")
        assertContains(log, "decode failed")
    }

    @Test
    fun givenKeptMessageWithUrl_whenLoggingProteusFailure_thenTheUrlIsMaskedAndTheRestStays() {
        val exception = ProteusException("request to $URL failed", ProteusException.Code.UNKNOWN_ERROR, null, null)

        val logs = listOf(
            recordLog { wrapProteusRequest<Unit> { throw exception } },
            CoreFailure.Unknown(exception).toString(),
            StorageFailure.Generic(exception).toString(),
        )

        logs.forEach { assertContains(it, "request to $MASKED_URL failed") }
        logs.forEach { log -> listOf("sample-key", "sample-code").forEach { assertFalse(it in log, log) } }
    }

    @Test
    fun givenOtherMLSFailureWithUrl_whenConvertingToString_thenTheUrlIsMasked() {
        assertEquals("Other(message=request to $MASKED_URL failed)", MLSFailure.Other("request to $URL failed").toString())
    }

    @Test
    fun givenOtherException_whenWrappingProteusRequest_thenLogNamesClassesWithoutPath() {
        val log = recordLog { wrapProteusRequest<Unit> { throw sample() } }

        assertClassesWithoutSamples(log, OUTER, INNER)
    }

    @Test
    fun givenCommonizedMLSException_whenWrappingMLSRequest_thenLogNamesClassesWithoutPath() {
        val cause = sample()
        val exception = CommonizedMLSException(MLSFailure.Generic(cause), cause)

        val log = recordLog { wrapMLSRequest<Unit> { throw exception } }

        assertClassesWithoutSamples(log, "CommonizedMLSException", OUTER, INNER)
    }

    @Test
    fun givenOtherException_whenWrappingMLSRequest_thenLogNamesClassesWithoutPath() {
        val log = recordLog { wrapMLSRequest<Unit> { throw sample() } }

        assertClassesWithoutSamples(log, OUTER, INNER)
    }

    @Test
    fun givenException_whenWrappingE2EIRequest_thenLogNamesClassesWithoutPath() {
        val log = recordLog { wrapE2EIRequest<Unit> { throw sample() } }

        assertClassesWithoutSamples(log, OUTER, INNER)
    }

    @Test
    fun givenUnknownFailure_whenConvertingToString_thenTextIsOneLineOfClasses() {
        val text = CoreFailure.Unknown(sample()).toString()

        assertClassesWithoutSamples(text, "Unknown", OUTER, INNER)
        assertFalse('\n' in text)
    }

    @Test
    fun givenGenericMLSFailure_whenConvertingToString_thenTextIsOneLineOfClasses() {
        val text = MLSFailure.Generic(sample()).toString()

        assertClassesWithoutSamples(text, "Generic", OUTER, INNER)
        assertFalse('\n' in text)
    }

    @Test
    fun givenGenericStorageFailure_whenConvertingToString_thenTextNamesClasses() {
        val text = StorageFailure.Generic(sample()).toString()

        assertClassesWithoutSamples(text, "Generic", OUTER, INNER)
    }

    @Test
    fun givenMessageShapedLikeAFrame_whenWrappingStorageRequest_thenLogDoesNotHoldIt() {
        val log = recordLog {
            wrapStorageRequest<Unit> { throw IllegalStateException("failed\n    at $PATH") }
        }

        assertClassesWithoutSamples(log, OUTER)
    }

    @Test
    fun givenBackendErrorAsRootCause_whenConvertingToString_thenCodeAndLabelStay() {
        val exception = KaliumException.InvalidRequestError(
            GenericAPIErrorResponse(404, "Conversation not found", "no-conversation")
        )

        val text = CoreFailure.Unknown(exception).toString()

        assertContains(text, "404")
        assertContains(text, "no-conversation")
    }

    @Test
    fun givenNoRootCause_whenConvertingUnknownFailureToString_thenPrintsNull() {
        assertEquals("Unknown(rootCause=null)", CoreFailure.Unknown(null).toString())
    }

    private fun sample(): Exception = IllegalStateException("cannot open $PATH", IllegalArgumentException("bad input $URL"))

    private fun assertClassesWithoutSamples(text: String, vararg classNames: String) {
        classNames.forEach { assertContains(text, it) }
        SAMPLE_PARTS.forEach { assertFalse(it in text, "Found '$it' in: $text") }
    }

    private companion object {
        const val PATH = "/data/user/0/com.wire/files/backup.zip"
        const val URL = "https://wire.example/conversations/join?key=sample-key&code=sample-code"
        const val MASKED_URL = "wire.example/conversations/join?***"
        const val OUTER = "IllegalStateException"
        const val INNER = "IllegalArgumentException"
        val SAMPLE_PARTS = listOf("backup.zip", "com.wire/files", "wire.example", "sample-key", "sample-code")
    }
}
