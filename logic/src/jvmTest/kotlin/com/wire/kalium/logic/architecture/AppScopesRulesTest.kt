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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An app includes these scopes in its Metro graph, which then provides their properties and parameterless functions by type. */
class AppScopesRulesTest {
    private val production = Konsist.scopeFromProduction()
    private val scopes = production.classes()
        .filter { it.name.endsWith("Scope") && it.hasPublicModifier }

    private data class Member(val scope: String, val name: String, val type: String, val isInternal: Boolean)

    private val members = scopes.flatMap { it.members() }

    @Test
    fun internalMembersHaveATypeThatAppsCannotAskFor() {
        val internalTypes = (production.classes() + production.interfaces())
            .filter { it.hasInternalModifier }.map { it.name }.toSet()

        assertEquals(emptyList(), members.filter { it.isInternal && it.type.substringBefore('.') !in internalTypes })
    }

    @Test
    fun noTypeIsOfferedTwice() {
        assertTrue(scopes.map { it.name }.containsAll(listOf("UserSessionScope", "GlobalKaliumScope", "CallsScope", "CellsScope")))

        assertEquals(sameTypeForDifferentBehaviour, members.groupBy { it.type }.filterValues { it.size > 1 }.keys)
    }

    /** An app has to choose between these itself. */
    private val sameTypeForDifferentBehaviour = setOf("RecoverMLSConversationsForUserUseCase", "VerifyBackupUseCase")

    /** Without overrides: every scope is a `CoroutineScope`, so apps cannot ask for a `CoroutineContext`. */
    private fun KoClassDeclaration.members(): List<Member> {
        val properties = properties(includeNested = false)
            .filter { !it.hasPrivateModifier && !it.hasOverrideModifier }
            .map { Member(name, it.name, requireNotNull(it.type) { "$name.${it.name} needs an explicit type" }.name, it.hasInternalModifier) }
        val functions = functions(includeNested = false, includeLocal = false)
            .filter { !it.hasPrivateModifier && !it.hasOverrideModifier && it.parameters.isEmpty() }
            .mapNotNull { function -> function.returnType?.let { Member(name, function.name, it.name, function.hasInternalModifier) } }
            .filter { it.type != "Unit" }
        return properties + functions
    }
}
