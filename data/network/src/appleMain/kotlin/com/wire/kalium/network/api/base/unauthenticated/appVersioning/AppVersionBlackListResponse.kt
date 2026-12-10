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

package com.wire.kalium.network.api.base.unauthenticated.appVersioning

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
actual data class AppVersionBlackListResponse(
    @SerialName("min_version") val minimumAccepted: String? = null,
    @SerialName("exclude") val blacklisted: List<String>? = null,
    @SerialName("prism") val prism: PrismAppVersionBlackList? = null
) {
    actual fun isAppNeedsToBeUpdated(currentAppVersion: Int): Boolean {
        return prism?.let {
            val minimumAccepted = it.minimumAccepted.toIntOrNull()
            minimumAccepted != null &&
                (currentAppVersion < minimumAccepted || it.blacklisted.contains(currentAppVersion.toString()))
        } ?: false
    }
}

@Serializable
data class PrismAppVersionBlackList(
    @SerialName("min_version") val minimumAccepted: String,
    @SerialName("exclude") val blacklisted: List<String>
)

actual fun appVersioningUrlPlatformPath(): String = "ios"
