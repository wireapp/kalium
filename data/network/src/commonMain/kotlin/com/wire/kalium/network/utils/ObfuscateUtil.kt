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

import com.wire.kalium.logger.ID_HINT_LENGTH
import com.wire.kalium.logger.UUID_REGEX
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
                     * The log data policy is docs/adr/0020-log-data-policy.md.
                     * If you ever need to change it, change the ADR and do it centrally (redactor),
                     * not by sprinkling obfuscation across models.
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
private val PUSH_TOKENS_PATH = listOf("push", "tokens")

/** `meeting/{domain}/{}/{}`: the two segments after the domain are fully masked. */
private const val MASKED_PAIR_PATH = "meeting"
private const val MASKED_PAIR_END = 3

/** Query keys whose value is content, or a credential not covered by [sensitiveLogKeys] or [credentialKeyParts]. Masked in full. */
private val maskedQueryKeys = setOf("code", "key", "sig", "q", "email", "phone", "handle")

/** A query key that contains one of these, such as `access_token` or `X-Amz-Signature`, names a credential. */
private val credentialKeyParts = listOf("token", "signature", "credential")

/** Query keys whose value is an ID, so it gets the ID hint. A UUID under any other key gets it too. */
private val idQueryKeys = setOf("client", "client_id", "skip_own", "since", "sync_marker")

/**
 * Returns the URL in a form that is safe to log in every build: `host/path?query`.
 * The host, the domains and the path words are not secret, so they stay in clear. What a rule covers is masked:
 * - A path segment shaped like an ID (UUID, client ID, asset key) keeps its first 7 characters, then `***`.
 *   In a `uuid@domain` segment the domain stays in clear. Credential segments, such as the push token in
 *   `push/tokens/{token}`, are fully masked.
 * - A query value is masked when its key is a credential (`code`, `key`, `password`, `access_token`, ...) or content
 *   (`q`, `email`, ...) or contains `token`, `signature` or `credential`. It gets the ID hint when its key is an ID
 *   (`client`, `since`, ...) or the value is a UUID.
 *   Every other value, such as `size`, `page` or `cursor`, stays in clear.
 * - An ID no longer than its hint is fully masked, because the hint would show all of it.
 * Everything that stays in clear is URL-encoded, so a value cannot break the log line.
 * The scheme, user info, port and fragment are dropped. Only the first value of a repeated query key is logged.
 *
 * Example: `https://nginz-https.acme-corp.com/v9/users/acme-corp.com/9a1d6c0e-...?client=5f2b9e7c4d1a&size=20` logs as
 * `nginz-https.acme-corp.com/v9/users/acme-corp.com/9a1d6c0***?client=5f2b9e7***&size=20`.
 */
fun obfuscatePath(url: Url): String {
    val segments = url.segments
    val path = segments.mapIndexed { index, segment ->
        segment.obfuscatePathSegment(previous = segments.subList(0, index))
    }.joinToString(separator = "/", prefix = "/")
    val hostAndPath = url.host.encodeURLParameter() + path

    val params = url.parameters.entries().filter { it.value.isNotEmpty() }
    if (params.isEmpty()) return hostAndPath

    val query = params.joinToString("&") { (key, values) ->
        "${key.encodeURLParameter()}=${values.first().obfuscateQueryValue(key.lowercase())}"
    }

    return "$hostAndPath?$query"
}

private const val SCHEME_SEPARATOR = "://"
private val urlSchemes = listOf("https", "http", "wss", "ws")
private val urlEndChars = charArrayOf(' ', '\t', '\n', '\u000B', '\u000C', '\r', '"', '<', '>', '`')

/**
 * Returns [text], such as an exception message or a stack trace, with each URL in its [obfuscatePath] form.
 * The whole query is masked, because the text can hold a URL that no rule was written for, such as a redirect target.
 *
 * It searches for `://` instead of using a regex, because a regex scan of a stack trace takes milliseconds on Kotlin/Native.
 */
fun obfuscateUrls(text: String): String {
    var separator = text.indexOf(SCHEME_SEPARATOR)
    if (separator < 0) return text

    val result = StringBuilder(text.length)
    var copiedUntil = 0
    while (separator >= 0) {
        val hostStart = separator + SCHEME_SEPARATOR.length
        val scheme = urlSchemes.firstOrNull { text.startsWith(it, startIndex = separator - it.length, ignoreCase = true) }
        val urlEnd = if (scheme == null) hostStart else text.indexOfAnyOrEnd(urlEndChars, hostStart)
        if (scheme != null && urlEnd > hostStart) {
            val urlStart = separator - scheme.length
            result.appendRange(text, copiedUntil, urlStart).append(obfuscateFoundUrl(text.substring(urlStart, urlEnd)))
            copiedUntil = urlEnd
        }
        separator = text.indexOf(SCHEME_SEPARATOR, startIndex = urlEnd)
    }
    return result.appendRange(text, copiedUntil, text.length).toString()
}

private fun String.indexOfAnyOrEnd(chars: CharArray, startIndex: Int): Int {
    val index = indexOfAny(chars, startIndex)
    return if (index < 0) length else index
}

/** Masks [found], a URL cut out of a text. Punctuation at its end belongs to the text, so it is kept. */
private fun obfuscateFoundUrl(found: String): String {
    val url = found.trimEnd('.', ',', ';', ':', '\'', ')', ']', '}')
    val hostAndPath = runCatching { obfuscatePath(Url(url.substringBefore('?'))) }.getOrDefault(MASKED_VALUE)
    val query = if ('?' in url) "?$MASKED_VALUE" else ""
    return hostAndPath + query + found.substring(url.length)
}

private fun String.obfuscatePathSegment(previous: List<String>): String = when {
    previous.takeLast(PUSH_TOKENS_PATH.size) == PUSH_TOKENS_PATH -> MASKED_SEGMENT
    MASKED_PAIR_PATH in previous.takeLast(MASKED_PAIR_END).dropLast(1) -> MASKED_SEGMENT
    '@' in this -> substringBefore('@').obfuscatePathSegment(previous) + "@" + substringAfter('@').encodeURLParameter()
    isIdShaped() -> idHint(MASKED_SEGMENT)
    else -> encodeURLParameter()
}

private fun String.obfuscateQueryValue(lowerKey: String): String = when {
    lowerKey in maskedQueryKeys || lowerKey in sensitiveLogKeys || credentialKeyParts.any { it in lowerKey } -> MASKED_VALUE
    // Query values use the strict UUID shape: numbers such as size=500 are hex-shaped, and a path segment never is one.
    lowerKey in idQueryKeys || UUID_REGEX.matches(this) -> idHint(MASKED_VALUE)
    else -> encodeURLParameter()
}

/** An ID is hexadecimal digits and hyphens with at least one digit: UUIDs, client IDs and asset keys such as `3-1-<uuid>`. */
private fun String.isIdShaped(): Boolean =
    isNotEmpty() && any { it in '0'..'9' } && all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == '-' }

/** The first [ID_HINT_LENGTH] characters, then `***`, or [mask] when the hint would show the whole value. */
private fun String.idHint(mask: String): String =
    if (length <= ID_HINT_LENGTH) mask else take(ID_HINT_LENGTH).encodeURLParameter() + MASKED_VALUE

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

/**
 * Lowercase names of the HTTP headers whose values are safe to log.
 * Any other header is logged by name only, so a new credential header can't leak by default.
 */
val loggableHttpHeaders by lazy {
    setOf(
        "accept",
        "accept-encoding",
        "accept-language",
        "cache-control",
        "connection",
        "content-encoding",
        "content-length",
        "content-type",
        "date",
        "etag",
        "user-agent",
        "x-request-id"
    )
}

@Deprecated("Use sensitiveLogKeys instead")
val sensitiveJsonKeys: List<String> get() = sensitiveLogKeys

private val sensitiveJsonObjects by lazy {
    listOf("qualified_id", "qualified_ids", "qualified_users", "content", "payload")
}
private val notSensitiveJsonKeys by lazy { listOf("type", "time") }
private val notSensitiveJsonArray by lazy { listOf("payload") }
