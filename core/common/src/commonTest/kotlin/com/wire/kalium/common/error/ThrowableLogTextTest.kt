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

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class ThrowableLogTextTest {

    @Test
    fun givenCyclicCause_whenRenderingClassChain_thenEachExceptionIsListedOnce() {
        val first = LinkedException()
        val second = LinkedException(first)
        first.link = second

        assertEquals(2, occurrences(first.toClassChain()))
    }

    @Test
    fun givenEqualButDistinctExceptions_whenRenderingClassChain_thenBothAreListed() {
        val exception = EqualException(EqualException(null))

        assertEquals(2, occurrences(exception.toClassChain()))
    }

    @Test
    fun givenChainLongerThanTheLimit_whenRenderingClassChain_thenItStops() {
        val exception = (1..10).fold(LinkedException()) { cause, _ -> LinkedException(cause) }

        assertEquals(8, occurrences(exception.toClassChain()))
    }

    @Test
    fun givenAnonymousException_whenRenderingClassChain_thenPrintsThrowable() {
        val exception = object : Exception("hidden") {}

        assertEquals(exception.className() ?: "Throwable", exception.toClassChain())
        assertFalse("hidden" in exception.toClassChain())
    }

    @Test
    fun givenSuppressedException_whenRenderingLogString_thenPrintsItsClassOnly() {
        val exception = IllegalStateException("outer")
        exception.addSuppressed(IllegalArgumentException("hidden"))

        val text = exception.toLogString()

        assertContains(text, Regex("""Suppressed: [\w.]*IllegalArgumentException"""))
        assertFalse("hidden" in text)
    }

    private fun occurrences(text: String): Int = text.split("Exception").size - 1

    private class LinkedException(var link: Throwable? = null) : Exception() {
        override val cause: Throwable? get() = link
    }

    private class EqualException(override val cause: Throwable?) : Exception() {
        override fun equals(other: Any?): Boolean = other is EqualException
        override fun hashCode(): Int = 0
    }
}
