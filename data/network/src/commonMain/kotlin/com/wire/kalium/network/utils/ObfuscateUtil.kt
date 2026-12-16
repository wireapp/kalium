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

@file:Suppress("TooGenericExceptionCaught")

package com.wire.kalium.network.utils

import com.wire.kalium.logger.obfuscateId
import com.wire.kalium.util.serialization.toJsonElement
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.coroutines.cancellation.CancellationException

fun obfuscatedJsonMessage(text: String): String = try {
    val obj = (Json.decodeFromString(text) as JsonElement)
    obfuscatedJsonElement(obj).toString()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    "\"Error while obfuscating. Content probably not json.\""
}

fun obfuscatedJsonElement(element: JsonElement): JsonElement =
    when (element) {
        is JsonPrimitive, JsonNull -> element
        is JsonArray -> {
            if (element.jsonArray.isNotEmpty()) {
                element.jsonArray.map { obfuscatedJsonElement(it) }.toJsonElement()
            } else {
                element
            }
        }

        is JsonObject -> {
            element.jsonObject.entries.associate { entry ->
                val key = entry.key
                val lowerKey = key.lowercase()

                when {
                    /**
                     * Secrets: always redact, never log in clear (tokens, cookies, auth, etc.)
                     */
                    sensitiveLogKeys.contains(lowerKey) -> {
                        key to "***"
                    }

                    /**
                     * NOTE:
                     * The log data policy (docs/adr/0018-log-data-policy.md) says IDs get a hint:
                     * the first 7 characters, then "***". They are not logged in clear.
                     * This code does not apply that hint to ID values yet, so treat it as a gap
                     * in the code, not as permission to log IDs in clear.
                     *
                     * If you ever need to change this policy, change the ADR and do it centrally
                     * (redactor), not by sprinkling obfuscation across models.
                     */

                    /**
                     * Some nested objects may still contain secrets (payload/content/etc.) - recurse.
                     */
                    sensitiveJsonObjects.contains(lowerKey) -> {
                        key to obfuscatedJsonElement(entry.value)
                    }

                    else -> {
                        key to entry.value
                    }
                }
            }.toJsonElement()
        }
    }

private const val MASKED_VALUE = "***"
private const val MASKED_SEGMENT = "{}"

/** The segment after `push/tokens` is the device push token, a credential, so it is fully masked. */
private const val PUSH_TOKENS_SEGMENT = "tokens"

/** Query keys whose value is a credential or content. The value is fully masked, with no hint. */
private val maskedQueryKeys = setOf(
    // credentials
    "code", "key", "sig", "signature", "access_token", "refresh_token", "push_token", "password",
    // content
    "q", "email", "phone", "handle"
)

/** Query keys whose value is an ID, so it gets the ID hint. A UUID under any other key gets it too. */
private val idQueryKeys = setOf("client", "client_id", "since", "sync_marker")

private val uuidShape = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

/**
 * Returns the URL in a form that is safe to log in every build: `host/path?query`.
 * The host, the domains and the path words are not secret, so they stay in clear. What a rule covers is masked:
 * - A path segment shaped like an ID (UUID, client ID, asset key) keeps its first 7 characters, then `***`.
 *   In a `uuid@domain` segment the domain stays in clear. The push token in `push/tokens/{token}` is fully masked.
 * - A query value is masked when its key is a credential or content (`code`, `key`, `access_token`, `q`, `email`, ...)
 *   or contains `token`. It gets the ID hint when its key is an ID (`client`, `since`, ...) or the value is a UUID.
 *   Every other value, such as `size`, `page` or `cursor`, stays in clear.
 * - An ID no longer than its hint is fully masked, because the hint would show all of it.
 * Everything that stays in clear is URL-encoded, so a value cannot break the log line.
 * The scheme, user info, port and fragment are dropped. A URL without a host (Ktor reports `localhost` for it)
 * starts at the path.
 *
 * Example: `https://nginz-https.acme-corp.com/v9/users/acme-corp.com/9a1d6c0e-...?client=5f2b9e7c4d1a&size=20` logs as
 * `nginz-https.acme-corp.com/v9/users/acme-corp.com/9a1d6c0***?client=5f2b9e7***&size=20`.
 */
fun obfuscatePath(url: Url): String {
    val segments = url.segments
    val path = segments.mapIndexed { index, segment ->
        when {
            segments.getOrNull(index - 1) == PUSH_TOKENS_SEGMENT -> MASKED_SEGMENT
            else -> segment.obfuscatePathSegment()
        }
    }.joinToString(separator = "/", prefix = "/")
    // Ktor parses a relative URL as http://localhost/..., so "localhost" means there was no host to log.
    val host = if (url.host.equals("localhost", ignoreCase = true)) "" else url.host.encodeURLParameter()
    val hostAndPath = host + path

    val params = url.parameters.entries().filter { it.value.isNotEmpty() }
    if (params.isEmpty()) return hostAndPath

    val query = params.joinToString("&") { (key, values) ->
        "${key.encodeURLParameter()}=${values.first().obfuscateQueryValue(key.lowercase())}"
    }

    return "$hostAndPath?$query"
}

private fun String.obfuscatePathSegment(): String = when {
    '@' in this -> substringBefore('@').obfuscatePathSegment() + "@" + substringAfter('@').encodeURLParameter()
    isIdShaped() -> idHint(MASKED_SEGMENT)
    else -> encodeURLParameter()
}

private fun String.obfuscateQueryValue(lowerKey: String): String = when {
    lowerKey in maskedQueryKeys || "token" in lowerKey -> MASKED_VALUE
    lowerKey in idQueryKeys || uuidShape.matches(this) -> idHint(MASKED_VALUE)
    else -> encodeURLParameter()
}

/** An ID is hexadecimal digits and hyphens with at least one digit: UUIDs, client IDs and asset keys such as `3-1-<uuid>`. */
private fun String.isIdShaped(): Boolean =
    isNotEmpty() && any { it in '0'..'9' } && all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == '-' }

/** The logger's ID hint (the first 7 characters, then `***`), or [mask] when the hint would show the whole value. */
private fun String.idHint(mask: String): String {
    val shown = obfuscateId().removeSuffix(MASKED_VALUE)
    return if (shown == this) mask else shown.encodeURLParameter() + MASKED_VALUE
}

fun deleteSensitiveItemsFromJson(text: String): String {
    var logMessage = ""
    try {
        val obj = (Json.decodeFromString(text) as JsonElement)
        obj.jsonObject.entries.toMutableSet().map { entry ->
            if (notSensitiveJsonArray.contains(entry.key.lowercase())) {
                if (entry.value.jsonArray.isNotEmpty()) {
                    entry.value.jsonArray[0].jsonObject.entries.toMutableSet().map { inner ->
                        if (notSensitiveJsonKeys.contains(inner.key.lowercase())) {
                            logMessage += " ${inner.key} : ${inner.value}"
                        }
                    }
                }
            }
        }
        return logMessage

    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return "error while logging "
    }
}

val sensitiveLogKeys by lazy {
    listOf(
        "password",
        "authorization",
        "authentication",
        "authentication-info",
        "proxy-authorization",
        "proxy-authenticate",
        "proxy-authentication-info",
        "www-authenticate",
        "set-cookie",
        "cookie",
        "location",
        "x-api-key",
        "x-auth-token",
        "x-amz-meta-user",
        "sec-websocket-key",
        "sec-websocket-accept",
        "sec-websocket-version",
        "access_token",
        "refresh_token",
        "token"
    )
}

@Deprecated("Use sensitiveLogKeys instead")
val sensitiveJsonKeys: List<String> get() = sensitiveLogKeys

private val sensitiveJsonObjects by lazy {
    listOf("qualified_id", "qualified_ids", "qualified_users", "content", "payload")
}
private val notSensitiveJsonKeys by lazy { listOf("type", "time") }
private val notSensitiveJsonArray by lazy { listOf("payload") }
