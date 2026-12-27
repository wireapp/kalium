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

package com.wire.kalium.cryptography.exceptions

open class ProteusException(message: String?, val code: Code, val intCode: Int?, cause: Throwable? = null) : Exception(message, cause) {

    constructor(message: String?, code: Int, cause: Throwable? = null) : this(
        message,
        fromNativeCode(code),
        code,
        cause
    )

    enum class Code {
        SESSION_NOT_FOUND,

        /**
         * Usually the user should be informed and the session reinitialised.
         * If the remote fingerprint was previously verified, it will need to be
         * verified anew in order to exclude any potential MITM.
         */
        REMOTE_IDENTITY_CHANGED,

        /** The message is incomplete or has otherwise been tampered with. */
        INVALID_SIGNATURE,

        /**
         * The message is well-formed but cannot be decrypted, e.g. because it is used to
         * initialise a session but does not contain a prekey, or the session does not contain
         * the appropriate key material. The problem should be reported to the user, as it might
         * be necessary for both peers to re-initialise their sessions.
         */
        INVALID_MESSAGE,

        /** The message was already decrypted with the same session and can be safely discarded. */
        DUPLICATE_MESSAGE,

        /** Too many intermediate messages are missing since the last decrypted one. The message should be dropped. */
        TOO_DISTANT_FUTURE,

        /** The key material for the message is no longer available. The message should be dropped. */
        OUTDATED_MESSAGE,

        /** A message or key is malformed or encoded in a way that cannot be understood. */
        DECODE_ERROR,

        /** Loading or persisting key material failed. The operation may be retried a limited number of times. */
        STORAGE_ERROR,

        /** The local identity is incomplete or does not match. This is typically a programmer error. */
        IDENTITY_ERROR,

        /** The prekey that a session-initialising message refers to could not be found. */
        PREKEY_NOT_FOUND,

        /**
         * A last resort error raised from native code to signal a severe problem, like a violation of a
         * critical invariant, that would otherwise have caused a crash.
         *
         * Sessions which might have been involved must no longer be used, as their in-memory state may be
         * corrupt. They should be closed and may be reloaded to retry the operation(s).
         */
        PANIC,

        UNKNOWN_ERROR,

        LOCAL_FILES_NOT_FOUND
    }

    companion object {

        @Suppress("MagicNumber")
        fun fromNativeCode(code: Int): Code {
            return when (code) {
                1 -> Code.STORAGE_ERROR
                2 -> Code.SESSION_NOT_FOUND
                3 -> Code.DECODE_ERROR
                4 -> Code.REMOTE_IDENTITY_CHANGED
                5 -> Code.INVALID_SIGNATURE
                6 -> Code.INVALID_MESSAGE
                7 -> Code.DUPLICATE_MESSAGE
                8 -> Code.TOO_DISTANT_FUTURE
                9 -> Code.OUTDATED_MESSAGE
                13 -> Code.IDENTITY_ERROR
                14 -> Code.PREKEY_NOT_FOUND
                15 -> Code.PANIC
                else -> Code.UNKNOWN_ERROR
            }
        }

        /**
         * [Mapping sources](https://github.com/wireapp/proteus/blob/develop/crates/proteus-traits/src/lib.rs)
         *
         * [Mapping source README](https://github.com/wireapp/wire-web-core/blob/7383e108f5e9d15d0b82c41ed504964667463cfc/packages/proteus/README.md)
         */
        fun fromProteusCode(code: Int): Code {
            @Suppress("MagicNumber")
            return when (code) {
                501 -> Code.STORAGE_ERROR
                3, 301, 302, 303 -> Code.DECODE_ERROR
                204 -> Code.REMOTE_IDENTITY_CHANGED
                206, 207, 210, 405, 406, 407 -> Code.INVALID_SIGNATURE
                200, 201, 202, 205, 213 -> Code.INVALID_MESSAGE
                209 -> Code.DUPLICATE_MESSAGE
                211, 212 -> Code.TOO_DISTANT_FUTURE
                208 -> Code.OUTDATED_MESSAGE
                300 -> Code.IDENTITY_ERROR
                101 -> Code.PREKEY_NOT_FOUND
                5 -> Code.PANIC
                else -> Code.UNKNOWN_ERROR
            }
        }
    }
}

class ProteusStorageMigrationException(override val message: String, val rootCause: Throwable? = null) :
    ProteusException(message, Int.MIN_VALUE, null)
