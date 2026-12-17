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
package com.wire.kalium.network

import io.ktor.http.HttpMessageBuilder
import kotlin.concurrent.Volatile

/** Sent to Wire backends only, as `Wire-Client: name` and `Wire-Client-Version: version`. */
data class WireClientInfo(val name: String, val version: String)

// Set by the container factories and read when Wire backend clients send, like KaliumUserAgentProvider.
internal object WireClientInfoProvider {
    @Volatile
    var info: WireClientInfo? = null

    fun set(info: WireClientInfo?) {
        if (info != null) this.info = info
    }
}

internal fun HttpMessageBuilder.wireClientHeaders() {
    val info = WireClientInfoProvider.info ?: return
    headers["Wire-Client"] = info.name
    headers["Wire-Client-Version"] = info.version
}
