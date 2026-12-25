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
package com.wire.kalium.logic.architecture

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.verify.assertTrue
import kotlin.test.Test

/** Without a scope, everyone who asks for the object gets their own copy of its lock, cache or job. */
class AccountGraphRulesTest {
    private val production = Konsist.scopeFromProduction()
    private val statefulClasses = production.classes()
        .filter { clazz -> clazz.properties(includeNested = false).any { STATE.containsMatchIn(it.text) } }

    @Test
    fun injectedClassesThatHoldStateExistOncePerAccount() {
        statefulClasses
            .filter { it.hasAnnotationWithName("Inject") }
            .assertTrue { it.hasAnnotationWithName("SingleIn") }
    }

    @Test
    fun providedObjectsThatHoldStateExistOncePerAccount() {
        val statefulNames = statefulClasses.map { it.name }.toSet()
        production.functions()
            .filter { it.hasAnnotationWithName("Provides") }
            .filter { function -> CONSTRUCTOR_CALL.findAll(function.text).any { it.groupValues[1] in statefulNames } }
            .assertTrue { it.hasAnnotationWithName("SingleIn") }
    }

    private companion object {
        val CONSTRUCTOR_CALL = Regex("""\b([A-Z]\w+)\(""")
        val STATE = Regex(
            """\bvar\b|\b(Mutex|Semaphore|Atomic\w+|CompletableDeferred)\b.*\(|\bMutable(State|Shared)Flow\b|""" +
                """\b[mM]utable(Map|List|Set)|\bConcurrentMutableMap\b|\bJob\b|\bChannel<"""
        )
    }
}
