/*
 * Wire
 * Copyright (C) 2026 Wire Swiss GmbH
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.wire.kalium.logic.data.conversation

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.MLSFailure
import okio.Buffer

/** After an external join, CoreCrypto reports a past-epoch message as this failure; storage errors are Other too, so match it exactly. */
inline fun isPastEpochDecryptFailure(failure: CoreFailure, message: ByteArray, localEpoch: () -> ULong?): Boolean =
    failure == MLSFailure.Other(CORE_CRYPTO_DECRYPT_FAILURE) &&
        mlsMessageHeader(message)?.epoch?.let { messageEpoch -> localEpoch()?.let { messageEpoch < it } } == true

const val CORE_CRYPTO_DECRYPT_FAILURE = "An application message failed to decrypt"

class MLSMessageHeader(val groupId: ByteArray, val epoch: ULong, val isCommit: Boolean)

fun mlsMessageHeader(message: ByteArray): MLSMessageHeader? = runCatching {
    val buffer = Buffer().write(message)
    // MLSMessage: version (mls10) and wire format (public or private), then group_id<V> and the epoch.
    check(buffer.readShort().toInt() == MLS_10)
    val wireFormat = buffer.readShort().toInt()
    check(wireFormat in PUBLIC_MESSAGE..PRIVATE_MESSAGE)
    val groupId = buffer.readByteArray(buffer.readVarint())
    val epoch = buffer.readLong().toULong()
    // A public message has the sender and authenticated_data<V> before the content type; a private one has it next.
    val isCommit = runCatching {
        if (wireFormat == PUBLIC_MESSAGE) {
            if (buffer.readByte().toInt() in MEMBER_SENDER..EXTERNAL_SENDER) buffer.skip(Int.SIZE_BYTES.toLong())
            buffer.skip(buffer.readVarint())
        }
        buffer.readByte().toInt() == COMMIT
    }.getOrDefault(false)
    MLSMessageHeader(groupId, epoch, isCommit)
}.getOrNull()

// A <V> length is 1, 2 or 4 bytes; the top two bits of its first byte give the size.
private fun Buffer.readVarint(): Long {
    val first = readByte().toInt() and BYTE_MASK
    val lengthBytes = 1 shl (first ushr VARINT_SIZE_SHIFT)
    check(lengthBytes <= MAX_VARINT_BYTES)
    var length = (first and VARINT_VALUE_MASK).toLong()
    repeat(lengthBytes - 1) { length = (length shl Byte.SIZE_BITS) or (readByte().toLong() and BYTE_MASK.toLong()) }
    return length
}

private const val MLS_10 = 1
private const val PUBLIC_MESSAGE = 1
private const val PRIVATE_MESSAGE = 2
private const val BYTE_MASK = 0xFF
private const val VARINT_SIZE_SHIFT = 6
private const val VARINT_VALUE_MASK = 0x3F
private const val MAX_VARINT_BYTES = 4
private const val MEMBER_SENDER = 1
private const val EXTERNAL_SENDER = 2
private const val COMMIT = 3
