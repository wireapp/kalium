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
import com.lemonappdev.konsist.api.declaration.KoClassDeclaration
import com.lemonappdev.konsist.api.verify.assertTrue
import kotlin.test.Test

/** Without a scope, everyone who asks for the object gets their own copy of it, of its state, and of what it takes. */
class AccountGraphRulesTest {
    private val production = Konsist.scopeFromProduction()
    private val injectedClasses = production.classes().filter { it.hasAnnotationWithName("Inject") }
    private val providers = production.functions().filter { it.hasAnnotationWithName("Provides") }

    private val classesWithOwnState = production.classes().filter { clazz -> clazz.anyPropertyText { STATE.containsMatchIn(it) } }.toSet()
    private val statefulClasses = classesWithOwnState +
        production.classes().filter { clazz -> clazz.anyPropertyText { it.constructsAnyOf(classesWithOwnState) } }

    @Test
    fun injectedClassesThatHoldStateExistOncePerAccount() {
        injectedClasses.filter { it in statefulClasses }.assertOncePerAccount()
    }

    @Test
    fun providedObjectsThatHoldStateExistOncePerAccount() {
        providers.filter { it.text.constructsAnyOf(statefulClasses) }.assertTrue { it.hasAnnotationWithName("SingleIn") }
    }

    @Test
    fun repositoriesExistOncePerAccount() {
        injectedClasses.filter { REPOSITORY.containsMatchIn(it.name) }.assertOncePerAccount()
    }

    @Test
    fun injectedClassesThatOthersShareExistOncePerAccount() {
        val boundTypes = production.properties()
            .filter { it.hasAnnotationWithName("Binds") }
            .groupBy({ it.receiverType?.name }, { it.text.substringAfterLast(": ") })
        val consumers = (injectedClasses.flatMap { it.primaryConstructor?.parameters.orEmpty() } + providers.flatMap { it.parameters })
            .groupingBy { it.type.name.removePrefix("Lazy<").trimEnd('>', '?') }
            .eachCount()

        injectedClasses
            .filter { clazz -> (boundTypes[clazz.name].orEmpty() + clazz.name).sumOf { consumers[it] ?: 0 } > 1 }
            .assertOncePerAccount()
    }

    private fun List<KoClassDeclaration>.assertOncePerAccount() = assertTrue { it.hasAnnotationWithName("SingleIn") }

    private fun KoClassDeclaration.anyPropertyText(predicate: (String) -> Boolean) =
        properties(includeNested = false).any { predicate(it.text) }

    private fun String.constructsAnyOf(classes: Collection<KoClassDeclaration>): Boolean {
        val names = classes.map { it.name }
        return CONSTRUCTOR_CALL.findAll(this).any { it.groupValues[1] in names }
    }

    private companion object {
        val REPOSITORY = Regex("(Repository|RepositoryImpl|DataSource)$")
        val CONSTRUCTOR_CALL = Regex("""\b([A-Z]\w+)\(""")
        val STATE = Regex(
            """\bvar\b|\b(Mutex|Semaphore|Atomic\w+|CompletableDeferred)\b.*\(|\bMutable(State|Shared)Flow\b|""" +
                """\b[mM]utable(Map|List|Set)|\bConcurrentMutableMap\b|\bJob\b|\bChannel<"""
        )
    }
}
