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
package com.wire.kalium.logic.data.conversation

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.MLSFailure
import okio.Buffer

/** After an external join, CoreCrypto reports a past-epoch message as this failure; storage errors are Other too, so match it exactly. */
internal inline fun isPastEpochDecryptFailure(failure: CoreFailure, message: ByteArray, localEpoch: () -> ULong?): Boolean =
    failure == MLSFailure.Other(CORE_CRYPTO_DECRYPT_FAILURE) &&
        mlsMessageHeader(message)?.epoch?.let { messageEpoch -> localEpoch()?.let { messageEpoch < it } } == true

internal const val CORE_CRYPTO_DECRYPT_FAILURE = "An application message failed to decrypt"

internal class MLSMessageHeader(val groupId: ByteArray, val epoch: ULong)

internal fun mlsMessageHeader(message: ByteArray): MLSMessageHeader? = runCatching {
    val buffer = Buffer().write(message)
    // MLSMessage: version (mls10) and wire format (public or private), then group_id<V> and the epoch.
    check(buffer.readShort().toInt() == MLS_10 && buffer.readShort().toInt() in PUBLIC_MESSAGE..PRIVATE_MESSAGE)
    val first = buffer.readByte().toInt() and BYTE_MASK
    // A <V> length is 1, 2 or 4 bytes; the top two bits of its first byte give the size.
    val lengthBytes = 1 shl (first ushr VARINT_SIZE_SHIFT)
    check(lengthBytes <= MAX_VARINT_BYTES)
    var groupIdLength = (first and VARINT_VALUE_MASK).toLong()
    repeat(lengthBytes - 1) {
        groupIdLength = (groupIdLength shl Byte.SIZE_BITS) or (buffer.readByte().toLong() and BYTE_MASK.toLong())
    }
    val groupId = buffer.readByteArray(groupIdLength)
    MLSMessageHeader(groupId, buffer.readLong().toULong())
}.getOrNull()

private const val MLS_10 = 1
private const val PUBLIC_MESSAGE = 1
private const val PRIVATE_MESSAGE = 2
private const val BYTE_MASK = 0xFF
private const val VARINT_SIZE_SHIFT = 6
private const val VARINT_VALUE_MASK = 0x3F
private const val MAX_VARINT_BYTES = 4
