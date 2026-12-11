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

package com.wire.kalium.cryptography.backup.legacy

import okio.Buffer

@OptIn(ExperimentalUnsignedTypes::class)
data class BackupHeader(
    val format: String,
    val version: String,
    val salt: UByteArray,
    val hashedUserId: UByteArray,
    val opslimit: Int,
    val memlimit: Int
) {

    private val extraGap = byteArrayOf(0x00)

    fun toByteArray(): ByteArray {
        val buffer = Buffer()
        buffer.write(format.encodeToByteArray())
        buffer.write(extraGap)
        buffer.write(version.encodeToByteArray())
        buffer.write(salt.toByteArray())
        buffer.write(hashedUserId.toByteArray())
        buffer.writeInt(opslimit)
        buffer.writeInt(memlimit)

        return buffer.readByteArray()
    }

    enum class HeaderDecodingErrors {
        INVALID_USER_ID, INVALID_VERSION, INVALID_FORMAT
    }
}
