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
package com.wire.kalium.util

/**
 * Extension lookup for the MIME types Kalium handles, used on platforms without a native MIME registry.
 * Covers at least every supported image, audio and video asset type.
 * Parameters such as `; charset=utf-8` are ignored.
 */
internal fun knownExtensionForMimeType(mimeType: String?): String? =
    mimeType?.substringBefore(';')?.trim()?.lowercase()?.let { knownMimeTypeExtensions[it] }

private val knownMimeTypeExtensions: Map<String, String> = mapOf(
    "image/jpg" to "jpg",
    "image/jpeg" to "jpeg",
    "image/png" to "png",
    "image/heic" to "heic",
    "image/gif" to "gif",
    "image/webp" to "webp",
    "audio/mp3" to "mp3",
    "audio/mpeg" to "mp3",
    "audio/mp4" to "m4a",
    "audio/x-m4a" to "m4a",
    "audio/ogg" to "ogg",
    "audio/wav" to "wav",
    "audio/x-wav" to "wav",
    "audio/x-pn-wav" to "wav",
    "video/mp4" to "mp4",
    "video/webm" to "webm",
    "video/3gpp" to "3gpp",
    "video/mkv" to "mkv",
    "video/quicktime" to "mov",
    "application/zip" to "zip",
    "application/pdf" to "pdf",
)
