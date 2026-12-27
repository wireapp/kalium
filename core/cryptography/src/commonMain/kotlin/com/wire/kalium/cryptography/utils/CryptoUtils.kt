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

package com.wire.kalium.cryptography.utils

import com.wire.kalium.cryptography.kaliumLogger
import okio.Buffer
import okio.HashingSink
import okio.Sink
import okio.Source
import okio.blackholeSink
import okio.buffer
import okio.use

fun calcSHA256(bytes: ByteArray): ByteArray =
    Buffer().use { it.write(bytes).sha256().toByteArray() }

internal fun AES256Key.requireValidSize() {
    require(data.size == AES256_KEY_SIZE_BYTES) { "AES-256 keys must contain exactly $AES256_KEY_SIZE_BYTES bytes" }
}

/** Returns null if reading [dataSource] fails. */
@Suppress("TooGenericExceptionCaught")
fun calcFileSHA256(dataSource: Source): ByteArray? =
    try {
        // Not through peek(), which would keep the whole file in memory.
        HashingSink.sha256(blackholeSink()).use { sink ->
            dataSource.buffer().readAll(sink)
            sink.hash.toByteArray()
        }
    } catch (e: Exception) {
        kaliumLogger.e("There was an error while calculating the SHA256")
        null
    }

/**
 * The first 16 bytes of the result are the initialisation vector.
 * @throws IllegalArgumentException if [key] is not exactly 32 bytes
 */
expect fun encryptDataWithAES256(
    data: PlainData,
    key: AES256Key = generateRandomAES256Key()
): EncryptedData

/** @throws IllegalArgumentException if [secretKey] is not exactly 32 bytes */
expect fun decryptDataWithAES256(data: EncryptedData, secretKey: AES256Key): PlainData

/**
 * Returns the size of the encrypted data in bytes, including the initialisation vector it starts with.
 * A failure throws on Apple, but is only logged on JVM and Android, where the returned size does not show it.
 * @throws IllegalArgumentException if [key] is not exactly 32 bytes
 */
expect fun encryptFileWithAES256(source: Source, key: AES256Key, sink: Sink): Long

/**
 * Returns the size of the decrypted data in bytes. A failure throws on Apple, but is only logged on JVM and Android,
 * where the size written so far is returned.
 * @throws IllegalArgumentException if [secretKey] is not exactly 32 bytes
 */
expect fun decryptFileWithAES256(source: Source, sink: Sink, secretKey: AES256Key): Long

expect fun generateRandomAES256Key(): AES256Key

private const val AES256_KEY_SIZE_BYTES = 32
