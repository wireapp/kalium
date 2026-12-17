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

import android.content.Context
import android.os.Build

@Volatile
private var clientHeaders = mapOf("Wire-Client" to "Android")

internal actual val wireClientHeaders: Map<String, String> get() = clientHeaders

@Suppress("DEPRECATION")
fun configureAndroidClientHeaders(context: Context) {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    val build = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
    configureAndroidClientHeaders(info.versionName, build)
}

internal fun configureAndroidClientHeaders(versionName: String?, build: Long) {
    // Strip Wire's short build code and optional flavor, keeping prereleases such as -beta.3.
    val version = versionName?.replace(Regex("-[0-9]{1,5}(-[a-zA-Z]+)?$"), "")
    clientHeaders = buildMap {
        put("Wire-Client", "Android")
        if (!version.isNullOrBlank()) put("Wire-Client-Version", "$version+$build")
    }
}
