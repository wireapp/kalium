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

package com.wire.kalium.logic.util

import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.persistence.dbPassphrase.PassphraseStorage
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verify
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SecurityHelperTest {

        private val passphraseStorage: PassphraseStorage = mock(mode = MockMode.autoUnit)

    private lateinit var securityHelper: SecurityHelper

    private val userId = UserId("df8703fb-bbab-4b10-a369-0ef781a17cf5", "wire.com")
    private val globalV1Alias = "global_db_passphrase_alias"
    private val globalV2Alias = "global_db_passphrase_alias_v2"
    private val userV1Alias = "user_db_secret_alias_$userId"
    private val userV2Alias = "user_db_secret_alias_v2_$userId"
    private val mlsV1Alias = "mls_db_secret_alias_$userId"
    private val mlsV2Alias = "mls_db_secret_alias_v2_$userId"
    private val proteusV1Alias = "proteus_db_secret_alias_$userId"
    private val proteusV2Alias = "proteus_db_secret_alias_v2_$userId"
    private val rootPath = "/root/path"
    private val keyAndSalt = Base64.encode(ByteArray(32) { it.toByte() } + ByteArray(16) { (0xa0 + it).toByte() })
    private val rawKeyWithSalt =
        "x'000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1fa0a1a2a3a4a5a6a7a8a9aaabacadaeaf'"

    @BeforeTest
    fun setup() {
        // Use a no-op migrator by default for tests to avoid file system dependencies
        val noOpMigrator: DatabaseMigrator = { _, _, _ -> }
        securityHelper = SecurityHelperImpl(passphraseStorage, noOpMigrator)
    }

    @Test
    fun givenExistingUserDatabaseAndOnlyV1Alias_whenGettingSecret_thenLegacySecretIsReturned() {
        val secretBytes = ByteArray(32) { it.toByte() }
        every { passphraseStorage.getPassphrase(userV2Alias) } returns null
        every { passphraseStorage.getPassphrase(userV1Alias) } returns Base64.encode(secretBytes)

        val secret = securityHelper.userDBSecret(userId, databaseExists = true)

        assertTrue(secret.value.contentEquals(secretBytes))
        verify(VerifyMode.not) { passphraseStorage.setPassphrase(any(), any()) }
    }

    @Test
    fun givenNewUserDatabaseAndNoV2Alias_whenGettingSecret_thenNewV2RawSecretIsGenerated() {
        every { passphraseStorage.getPassphrase(userV2Alias) } returns null
        every { passphraseStorage.setPassphraseIfAbsent(any(), any()) } returns Base64.encode(ByteArray(32))

        val secret = securityHelper.userDBSecret(userId, databaseExists = false)

        assertEquals(67, secret.value.size)
        assertEquals('x'.code.toByte(), secret.value.first())
        assertEquals('\''.code.toByte(), secret.value.last())
        verify(VerifyMode.exactly(1)) { passphraseStorage.setPassphraseIfAbsent(userV2Alias, any()) }
        verify(VerifyMode.not) { passphraseStorage.getPassphrase(userV1Alias) }
    }

    @Test
    fun givenV2UserAlias_whenGettingSecret_thenStoredSecretIsReturnedAsRawKey() {
        val secretBytes = ByteArray(32) { it.toByte() }
        every { passphraseStorage.getPassphrase(userV2Alias) } returns Base64.encode(secretBytes)

        val secret = securityHelper.userDBSecret(userId, databaseExists = true)

        assertEquals(
            "x'000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f'",
            secret.value.decodeToString()
        )
        verify(VerifyMode.not) { passphraseStorage.getPassphrase(userV1Alias) }
    }

    @Test
    fun givenV2UserAlias_whenGettingOptionalSecret_thenRawSecretIsReturnedForDatabaseExport() {
        val secretBytes = ByteArray(32) { it.toByte() }
        every { passphraseStorage.getPassphrase(userV2Alias) } returns Base64.encode(secretBytes)

        val secret = securityHelper.userDBOrSecretNull(userId)

        assertEquals(
            "x'000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f'",
            secret?.value?.decodeToString()
        )
        verify(VerifyMode.not) { passphraseStorage.getPassphrase(userV1Alias) }
    }

    @Test
    fun givenExistingGlobalDatabaseAndOnlyV1Alias_whenGettingKeyMaterial_thenTheLegacyKeyIsReportedAlongsideAFreshRawKey() {
        val v1SecretBytes = "historical-v1-secret".encodeToByteArray()
        every { passphraseStorage.getPassphrase(globalV2Alias) } returns Base64.encode(ByteArray(32) { (it + 1).toByte() })
        every { passphraseStorage.getPassphrase(globalV1Alias) } returns Base64.encode(v1SecretBytes)

        val keyMaterial = securityHelper.globalDBKeyMaterial(databaseExists = true)

        assertEquals(
            "x'0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20'",
            keyMaterial.rawKey.value.decodeToString()
        )
        assertTrue(keyMaterial.legacyKey.contentEquals(v1SecretBytes))
    }

    @Test
    fun givenTheLegacyGlobalAliasIsGone_whenGettingKeyMaterial_thenNoMigrationIsReported() {
        every { passphraseStorage.getPassphrase(globalV2Alias) } returns Base64.encode(ByteArray(32) { it.toByte() })
        every { passphraseStorage.getPassphrase(globalV1Alias) } returns null

        val keyMaterial = securityHelper.globalDBKeyMaterial(databaseExists = true)

        assertEquals(
            "x'000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f'",
            keyMaterial.rawKey.value.decodeToString()
        )
        assertEquals(null, keyMaterial.legacyKey)
        verify(VerifyMode.not) { passphraseStorage.setPassphrase(any(), any()) }
    }

    @Test
    fun givenCompletedGlobalMigration_whenClearingTheLegacyKey_thenTheV1AliasIsRemoved() {
        every { passphraseStorage.getPassphrase(globalV1Alias) } returns Base64.encode("historical".encodeToByteArray())
        every { passphraseStorage.clearPassphrase(any()) } returns Unit

        securityHelper.clearGlobalDBLegacyKey()

        verify(VerifyMode.exactly(1)) { passphraseStorage.clearPassphrase(globalV1Alias) }
    }

    @Test
    fun givenTheLegacyKeyIsAlreadyGone_whenClearingItAgain_thenNothingIsWritten() {
        every { passphraseStorage.getPassphrase(globalV1Alias) } returns null

        securityHelper.clearGlobalDBLegacyKey()

        verify(VerifyMode.not) { passphraseStorage.clearPassphrase(any()) }
    }

    @Test
    fun givenOnlyV1UserAlias_whenGettingOptionalSecret_thenLegacySecretIsReturnedForDatabaseExport() {
        val secretBytes = ByteArray(32) { it.toByte() }
        every { passphraseStorage.getPassphrase(userV2Alias) } returns null
        every { passphraseStorage.getPassphrase(userV1Alias) } returns Base64.encode(secretBytes)

        val secret = securityHelper.userDBOrSecretNull(userId)

        assertTrue(secret?.value?.contentEquals(secretBytes) == true)
    }

    @Test
    fun givenNoUserAliasAtAll_whenGettingOptionalSecret_thenNullIsReturned() {
        every { passphraseStorage.getPassphrase(userV2Alias) } returns null
        every { passphraseStorage.getPassphrase(userV1Alias) } returns null

        assertEquals(null, securityHelper.userDBOrSecretNull(userId))
    }

    @Test
    fun givenStoredV2SecretOfTheWrongSize_whenGettingSecret_thenItFailsInsteadOfBuildingAnInvalidRawKey() {
        every { passphraseStorage.getPassphrase(userV2Alias) } returns Base64.encode(ByteArray(16))

        assertFailsWith<IllegalArgumentException> { securityHelper.userDBSecret(userId, databaseExists = true) }
    }

    @Test
    fun givenNewGlobalDatabaseAndNoV2Alias_whenGettingSecret_thenNewV2RawSecretIsGenerated() {
        every { passphraseStorage.getPassphrase(globalV2Alias) } returns null
        every { passphraseStorage.setPassphraseIfAbsent(any(), any()) } returns Base64.encode(ByteArray(32))

        val keyMaterial = securityHelper.globalDBKeyMaterial(databaseExists = false)

        assertEquals(67, keyMaterial.rawKey.value.size)
        assertEquals(null, keyMaterial.legacyKey)
        verify(VerifyMode.exactly(1)) { passphraseStorage.setPassphraseIfAbsent(globalV2Alias, any()) }
        verify(VerifyMode.not) { passphraseStorage.getPassphrase(globalV1Alias) }
    }

    @Test
    fun givenAnotherProcessStoredAKeyFirst_whenGeneratingTheGlobalKey_thenTheStoredKeyIsUsed() {
        val storedFirst = ByteArray(32) { (it + 1).toByte() }
        every { passphraseStorage.getPassphrase(globalV2Alias) } returns null
        every { passphraseStorage.setPassphraseIfAbsent(any(), any()) } returns Base64.encode(storedFirst)

        val keyMaterial = securityHelper.globalDBKeyMaterial(databaseExists = false)

        assertEquals(
            "x'0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20'",
            keyMaterial.rawKey.value.decodeToString()
        )
        verify(VerifyMode.not) { passphraseStorage.setPassphrase(any(), any()) }
    }

    @Test
    fun givenAStoredGlobalKey_whenGettingItWithoutGenerating_thenItIsReturnedAsRawKey() {
        every { passphraseStorage.getPassphrase(globalV2Alias) } returns Base64.encode(ByteArray(32) { it.toByte() })

        val secret = securityHelper.globalDBSecretOrNull()

        assertEquals(
            "x'000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f'",
            secret?.value?.decodeToString()
        )
    }

    @Test
    fun givenNoStoredGlobalKey_whenGettingItWithoutGenerating_thenNullIsReturnedAndNothingIsStored() {
        every { passphraseStorage.getPassphrase(globalV2Alias) } returns null

        val secret = securityHelper.globalDBSecretOrNull()

        assertEquals(null, secret)
        verify(VerifyMode.not) { passphraseStorage.setPassphraseIfAbsent(any(), any()) }
        verify(VerifyMode.not) { passphraseStorage.setPassphrase(any(), any()) }
    }

    @Test
    fun givenSaltsAreStored_whenGeneratingANewUserDatabaseKey_thenAKeyAndItsSaltAreStoredTogether() {
        val stored = mutableListOf<String>()
        every { passphraseStorage.getPassphrase(userV2Alias) } returns null
        every { passphraseStorage.setPassphraseIfAbsent(userV2Alias, any()) }.calls {
            (it.args[1] as String).also(stored::add)
        }

        val secret = securityHelperWithSalts().userDBSecret(userId, databaseExists = false)

        val generated = Base64.decode(stored.single())
        assertEquals(48, generated.size)
        assertEquals("x'${generated.toHexString()}'", secret.value.decodeToString())
    }

    @Test
    fun givenSaltsAreStoredAndAnotherProcessStoredAKeyFirst_whenGettingANewGlobalDatabaseKey_thenItsKeyAndSaltAreUsed() {
        every { passphraseStorage.getPassphrase(globalV2Alias) } returns null
        every { passphraseStorage.setPassphraseIfAbsent(globalV2Alias, any()) } returns keyAndSalt

        val keyMaterial = securityHelperWithSalts().globalDBKeyMaterial(databaseExists = false)

        assertEquals(rawKeyWithSalt, keyMaterial.rawKey.value.decodeToString())
    }

    @Test
    fun givenSaltsAreStored_whenGettingAnExistingUserDatabaseKey_thenItComesWithItsSalt() {
        every { passphraseStorage.getPassphrase(userV2Alias) } returns keyAndSalt

        val secret = securityHelperWithSalts().userDBOrSecretNull(userId)

        assertEquals(rawKeyWithSalt, secret?.value?.decodeToString())
    }

    @Test
    fun givenSaltsAreStoredAndAKeyWithoutSalt_whenGettingTheGlobalDatabaseKey_thenItFailsInsteadOfBuildingAnInvalidRawKey() {
        every { passphraseStorage.getPassphrase(globalV2Alias) } returns Base64.encode(ByteArray(32))

        assertFailsWith<IllegalArgumentException> { securityHelperWithSalts().globalDBSecretOrNull() }
        assertFailsWith<IllegalArgumentException> { securityHelperWithSalts().globalDBKeyMaterial(databaseExists = false) }
    }

    @Test
    fun givenSaltsAreStored_whenGeneratingTheMlsSecret_thenItKeepsItsLength() = runTest {
        every { passphraseStorage.getPassphrase(any()) } returns null
        every { passphraseStorage.setPassphraseIfAbsent(mlsV2Alias, any()) }.calls { it.args[1] as String }

        val secret = securityHelperWithSalts().mlsDBSecret(userId, rootPath)

        assertEquals(32, secret.passphrase.size)
    }

    private fun securityHelperWithSalts() = SecurityHelperImpl(passphraseStorage, isSqlCipherSaltStored = true)

    @Test
    fun givenV2Exists_whenCallingMlsDBSecret_thenReturnsV2WithoutMigration() = runTest {
        val v2b64 = Base64.encode("newBase64".encodeToByteArray())

        setupSequencedGetPassphrase(mlsV2Alias, listOf(v2b64))
        every { passphraseStorage.setPassphrase(any(), any()) } returns Unit

        val secret = securityHelper.mlsDBSecret(userId, rootPath)

        assertTrue(secret.passphrase.contentEquals(Base64.decode(v2b64)))
        verify(VerifyMode.not) { passphraseStorage.setPassphrase(any(), any()) }
    }

    private fun setupSequencedGetPassphrase(key: String, returnList: List<String?>) = apply {
        var invocationCounter = 0
        every { passphraseStorage.getPassphrase(key) }
            .calls {
                if (invocationCounter < returnList.size) {
                    val returnValue = returnList[invocationCounter]
                    invocationCounter++
                    returnValue
                } else {
                    null
                }
            }
    }

    @Test
    fun givenNeitherV1NorV2Exist_whenCallingMlsDBSecret_thenGeneratesNewV2Secret() = runTest {
        setupSequencedGetPassphrase(mlsV2Alias, listOf(null, null))
        setupSequencedGetPassphrase(mlsV1Alias, listOf(null))
        every { passphraseStorage.setPassphraseIfAbsent(any(), any()) } returns Base64.encode(ByteArray(32))

        val secret = securityHelper.mlsDBSecret(userId, rootPath)

        assertEquals(32, secret.passphrase.size)
        verify(VerifyMode.exactly(1)) { passphraseStorage.setPassphraseIfAbsent(mlsV2Alias, any()) }
    }

    // PROTEUS DB SECRET TESTS

    @Test
    fun givenV2Exists_whenCallingProteusDBSecret_thenReturnsV2WithoutMigration() = runTest {
        val v2b64 = Base64.encode("proteusV2Secret".encodeToByteArray())

        setupSequencedGetPassphrase(proteusV2Alias, listOf(v2b64))
        every { passphraseStorage.setPassphrase(any(), any()) } returns Unit

        val secret = securityHelper.proteusDBSecret(userId, rootPath)

        assertTrue(secret.passphrase.contentEquals(Base64.decode(v2b64)))
        verify(VerifyMode.not) { passphraseStorage.setPassphrase(any(), any()) }
    }

    @Test
    fun givenNeitherV1NorV2Exist_whenCallingProteusDBSecret_thenGeneratesNewV2Secret() = runTest {
        setupSequencedGetPassphrase(proteusV2Alias, listOf(null, null))
        setupSequencedGetPassphrase(proteusV1Alias, listOf(null))
        every { passphraseStorage.setPassphraseIfAbsent(any(), any()) } returns Base64.encode(ByteArray(32))

        val secret = securityHelper.proteusDBSecret(userId, rootPath)

        assertEquals(32, secret.passphrase.size)
        verify(VerifyMode.exactly(1)) { passphraseStorage.setPassphraseIfAbsent(proteusV2Alias, any()) }
    }

    @Test
    fun givenV1ExistsForMls_whenCallingMlsDBSecret_thenMigratesToANewKeyAndStoresItAsV2() = runTest {
        testMigrationFromV1(mlsV1Alias, mlsV2Alias) { mlsDBSecret(userId, rootPath).passphrase }
    }

    @Test
    fun givenV1ExistsForProteus_whenCallingProteusDBSecret_thenMigratesToANewKeyAndStoresItAsV2() = runTest {
        testMigrationFromV1(proteusV1Alias, proteusV2Alias) { proteusDBSecret(userId, rootPath).passphrase }
    }

    private suspend fun testMigrationFromV1(v1Alias: String, v2Alias: String, getSecret: suspend SecurityHelper.() -> ByteArray) {
        val migrations = mutableListOf<Triple<String, String, ByteArray>>()
        val storedKeys = mutableListOf<String>()
        every { passphraseStorage.getPassphrase(v2Alias) } returns null
        every { passphraseStorage.getPassphrase(v1Alias) } returns "legacySecret"
        every { passphraseStorage.setPassphrase(v2Alias, any()) }.calls { storedKeys += it.args[1] as String }
        val migrator: DatabaseMigrator = { rootDir, oldKey, newKey -> migrations += Triple(rootDir, oldKey, newKey) }

        val secret = SecurityHelperImpl(passphraseStorage, migrator).getSecret()

        assertEquals(32, secret.size)
        assertTrue(secret.contentEquals(Base64.decode(storedKeys.single())))
        val (rootDir, oldKey, newKey) = migrations.single()
        assertEquals(rootPath, rootDir)
        assertEquals("legacySecret", oldKey)
        assertTrue(secret.contentEquals(newKey))
    }
}
