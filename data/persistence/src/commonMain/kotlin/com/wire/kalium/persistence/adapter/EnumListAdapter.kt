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

package com.wire.kalium.persistence.adapter

import app.cash.sqldelight.ColumnAdapter

internal inline fun <reified T : Enum<T>> enumListAdapter(): ColumnAdapter<List<T>, String> = object : ColumnAdapter<List<T>, String> {
    override fun decode(databaseValue: String): List<T> =
        if (databaseValue.isEmpty()) emptyList() else databaseValue.split(",").map { enumValueOf<T>(it) }

    override fun encode(value: List<T>): String = value.joinToString(separator = ",")
}
