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
package com.wire.backup.encryption

import com.ionspin.kotlin.crypto.pwhash.crypto_pwhash_SALTBYTES
import kotlinx.coroutines.test.runTest
import okio.Buffer
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class XChaChaPoly1305EncryptedStreamTest {

    private val stream = EncryptedStream.XChaCha20Poly1305

    @Test
    fun givenEncryptedMessageAndCorrectAuthentication_whenDecrypting_thenShouldReturnOriginalMessage() = runTest {
        val messageToEncrypt = "Hello Alice!"
        testCorrectDecryptionOfMessage(messageToEncrypt.encodeToByteArray())
    }

    @Test
    fun givenEncryptedMessagesOfSizesAroundPageLimits_whenDecrypting_thenShouldReturnOriginalMessage() = runTest {
        listOf(1, 4095, 4096, 4097, 8191, 8192, 8193).forEach { size ->
            testCorrectDecryptionOfMessage(Random.Default.nextBytes(size))
        }
    }

    @Test
    fun givenEncryptedMessageAndWrongAdditionalData_whenDecrypting_thenShouldFailDecryption() = runTest {
        testFailedDecryptionWith { it.copy(additionalData = "INCORRECT".encodeToByteArray().toUByteArray()) }
    }

    @Test
    fun givenEncryptedMessageAndWrongSalt_whenDecrypting_thenShouldFailDecryption() = runTest {
        testFailedDecryptionWith { it.copy(salt = UByteArray(crypto_pwhash_SALTBYTES) { 42U }) }
    }

    @Test
    fun givenEncryptedMessageAndWrongPassword_whenDecrypting_thenShouldFailDecryption() = runTest {
        testFailedDecryptionWith { it.copy(passphrase = "WRONG PASSWORD") }
    }

    private suspend fun testCorrectDecryptionOfMessage(message: ByteArray) {
        val authenticationData = newAuthenticationData()
        val decryptedBuffer = Buffer()

        val result = stream.decrypt(encrypt(message, authenticationData), decryptedBuffer, authenticationData)

        assertEquals(DecryptionResult.Success, result, "Message size: ${message.size}")
        assertContentEquals(message, decryptedBuffer.readByteArray(), "Message size: ${message.size}")
    }

    private suspend fun testFailedDecryptionWith(
        changeAuthentication: (XChaChaPoly1305AuthenticationData) -> XChaChaPoly1305AuthenticationData
    ) {
        val authenticationData = newAuthenticationData()
        val encryptedBuffer = encrypt("Hello Alice!".encodeToByteArray(), authenticationData)

        val result = stream.decrypt(encryptedBuffer, Buffer(), changeAuthentication(authenticationData))

        assertEquals(DecryptionResult.Failure.AuthenticationFailure, result)
    }

    private suspend fun encrypt(message: ByteArray, authenticationData: XChaChaPoly1305AuthenticationData): Buffer {
        val encryptedBuffer = Buffer()
        stream.encrypt(Buffer().write(message), encryptedBuffer, authenticationData)
        return encryptedBuffer
    }

    private fun newAuthenticationData() = XChaChaPoly1305AuthenticationData(
        passphrase = "password",
        salt = XChaChaPoly1305AuthenticationData.newSalt(),
        additionalData = "additionalData".encodeToByteArray().toUByteArray()
    )
}
