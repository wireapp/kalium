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
package com.wire.kalium.persistence.golden

import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.message.ButtonEntity
import com.wire.kalium.persistence.dao.message.MessageEntity
import com.wire.kalium.persistence.dao.message.PollVoteEntity
import com.wire.kalium.persistence.dao.reaction.MessageReactionUserEntity
import kotlin.time.Instant
import java.lang.reflect.Modifier

/**
 * Prints query results as stable text: byte arrays by content, maps and sets sorted, and null fields left out.
 * A message that was already printed in full is printed as its id, so that only real differences take up space.
 */
internal class GoldenPrinter {
    /** Prints [values] sorted, for queries without an `ORDER BY`. Unlike a set, it keeps duplicates. */
    class AnyOrder(val values: Iterable<Any?>)

    private val lines = mutableListOf<String>()
    private val known = mutableMapOf<String, String>()

    fun section(name: String) {
        lines += "\n# $name"
    }

    /** Prints [value] in full and uses [id] for it from now on. */
    fun define(id: String, value: Any?) {
        val text = print(value)
        known[text] = id
        lines += "$id = $text"
    }

    fun value(name: String, value: Any?) {
        lines += "$name: ${short(value)}"
    }

    fun list(name: String, values: Iterable<Any?>, ordered: Boolean = true) {
        val printed = values.map(::short).let { if (ordered) it else it.sorted() }
        lines += "$name (${printed.size}${if (ordered) "" else ", any order"}):"
        lines += printed.map { "  $it" }
    }

    fun text(): String = lines.joinToString("\n", postfix = "\n").trimStart()

    /** Parts of a message that the queries join together without an `ORDER BY`. */
    private fun hasNoFixedOrder(part: Any?) = part is ButtonEntity || part is PollVoteEntity ||
        part is MessageReactionUserEntity || part is MessageEntity.Mention

    private fun short(value: Any?): String = print(value).let { known[it] ?: it }

    private fun print(value: Any?): String = when (value) {
        null -> "null"
        is String -> "'$value'"
        is ByteArray -> value.joinToString("", "x'", "'") { "%02x".format(it) }
        is AnyOrder -> value.values.map(::print).sorted().joinToString(", ", "[", "]")
        is Map<*, *> -> value.entries.map { "${print(it.key)}: ${print(it.value)}" }.sorted().joinToString(", ", "{", "}")
        is Set<*> -> value.map(::print).sorted().joinToString(", ", "{", "}")
        is Iterable<*> -> value.map(::print).let { if (hasNoFixedOrder(value.firstOrNull())) it.sorted() else it }
            .joinToString(", ", "[", "]")
        is Pair<*, *> -> "(${print(value.first)}, ${print(value.second)})"
        is Enum<*>, is Number, is Boolean, is Instant, is QualifiedIDEntity -> value.toString()
        else -> printFields(value)
    }

    private fun printFields(value: Any): String = value.javaClass.declaredFields
        .filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
        .mapNotNull { field ->
            field.isAccessible = true
            field.get(value)?.let { "${field.name}=${print(it)}" }
        }
        .joinToString(", ", "${value.javaClass.simpleName}(", ")")
}
