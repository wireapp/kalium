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
package com.wire.kalium.logic.data.auth.verification

import co.touchlab.stately.collections.ConcurrentMutableMap

/** Remembers the code a user logged in with, so that registering the client does not ask for it again. */
internal class VerificationCodeStorage {

    private data class Key(val serverConfigId: String, val email: String)

    private val codes = ConcurrentMutableMap<Key, String>()

    fun store(serverConfigId: String, email: String, code: String) {
        codes[key(serverConfigId, email)] = code
    }

    fun get(serverConfigId: String, email: String): String? = codes[key(serverConfigId, email)]

    fun clear(serverConfigId: String, email: String) {
        codes.remove(key(serverConfigId, email))
    }

    private fun key(serverConfigId: String, email: String) = Key(serverConfigId, email.lowercase())
}
