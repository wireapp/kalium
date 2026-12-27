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

package com.wire.kalium.logic.data.message.mention

/**
 * Orders [candidates] for a typed mention: full name starts with [query], then a word of the name, then the handle
 * starts with it, then the name and the handle contain it. Each group is sorted by name.
 */
fun <T> rankMentionCandidates(
    candidates: List<T>,
    query: String,
    name: (T) -> String?,
    handle: (T) -> String?,
): List<T> = when {
    query.isEmpty() -> candidates
    query.first().isWhitespace() -> emptyList()
    else -> {
        val rules: List<(T) -> Boolean> = listOf(
            { name(it)?.startsWith(query, true) == true },
            { name(it)?.split(NON_ALPHANUMERIC)?.any { token -> token.startsWith(query, true) } == true },
            { handle(it)?.startsWith(query, true) == true },
            { name(it)?.contains(query, true) == true },
            { handle(it)?.contains(query, true) == true },
        )
        val found = mutableSetOf<T>()
        rules.flatMap { rule ->
            candidates.filter { it !in found && rule(it) }.sortedBy(name).also { found += it }
        }
    }
}

private val NON_ALPHANUMERIC = Regex("[^\\w]")
