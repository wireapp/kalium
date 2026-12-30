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

package com.wire.kalium.logic.sync

import com.wire.kalium.common.error.CoreFailure
import kotlinx.coroutines.test.runTest
import okio.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals

class SyncExceptionHandlerTest {

    @Test
    fun givenCancellationException_whenHandlingException_thenShouldOnlyCallOnCancellation() = runTest {
        val (arrangement, syncExceptionHandler) = Arrangement().arrange()

        syncExceptionHandler.handleException(CancellationException())

        assertEquals(1, arrangement.onCancellationCalledCount)
        assertEquals(emptyList(), arrangement.onFailureCalledArguments)
    }

    @Test
    fun givenSyncException_whenHandlingException_thenShouldCallOnFailureWithCauseCoreFailure() = runTest {
        val coreFailure = CoreFailure.MissingClientRegistration
        val exception = KaliumSyncException("Oops", coreFailure)
        val (arrangement, syncExceptionHandler) = Arrangement().arrange()

        syncExceptionHandler.handleException(exception)

        assertEquals(listOf<CoreFailure>(coreFailure), arrangement.onFailureCalledArguments)
    }

    @Test
    fun givenNonSyncAndNonCancellationException_whenHandlingException_thenShouldCallOnFailureWithUnknownCoreFailure() = runTest {
        val exception = IOException()
        val (arrangement, syncExceptionHandler) = Arrangement().arrange()

        syncExceptionHandler.handleException(exception)

        assertEquals(listOf<CoreFailure>(CoreFailure.Unknown(exception)), arrangement.onFailureCalledArguments)
        assertEquals(0, arrangement.onCancellationCalledCount)
    }

    private class Arrangement {

        val onFailureCalledArguments = mutableListOf<CoreFailure>()

        var onCancellationCalledCount = 0

        private val syncExceptionHandler = SyncExceptionHandler({
            onCancellationCalledCount++
        }, {
            onFailureCalledArguments += it
        })

        fun arrange() = this to syncExceptionHandler
    }

}
