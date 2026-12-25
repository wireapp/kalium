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

class AccountGraphRulesTest {

    /** Without a scope, everyone who asks for the object gets their own copy of its lock, cache or job. */
    @Test
    fun injectedClassesThatHoldStateExistOncePerAccount() {
        Konsist.scopeFromProduction()
            .classes()
            .filter { clazz -> clazz.hasAnnotationWithName("Inject") }
            .filter { clazz -> clazz.properties(includeNested = false).any { STATE.containsMatchIn(it.text) } }
            .assertTrue { it.hasAnnotationWithName("SingleIn") }
    }

    private companion object {
        val STATE = Regex("""(?<!lateinit )\bvar\b|\bMutex\(|\bMutable(State|Shared)Flow\b|\b[mM]utable(Map|List|Set)|\bConcurrentMutableMap\b|\bJob\b|\bChannel<""")
    }
}
