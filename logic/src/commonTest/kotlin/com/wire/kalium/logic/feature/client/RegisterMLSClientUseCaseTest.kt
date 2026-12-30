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

package com.wire.kalium.logic.feature.client

import com.wire.kalium.cryptography.MLSClient
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.logic.configuration.E2EISettings
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.client.MLSClientProvider
import com.wire.kalium.logic.data.keypackage.KeyPackageLimitsProvider
import com.wire.kalium.logic.data.keypackage.KeyPackageRepository
import com.wire.kalium.logic.data.mls.CipherSuite
import com.wire.kalium.logic.feature.client.RegisterMLSClientUseCaseTest.Arrangement.Companion.E2EI_TEAM_SETTINGS
import com.wire.kalium.logic.feature.client.RegisterMLSClientUseCaseTest.Arrangement.Companion.MLS_CIPHER_SUITE
import com.wire.kalium.logic.framework.TestClient
import com.wire.kalium.common.functional.Either
import com.wire.kalium.cryptography.MLSCiphersuite
import com.wire.kalium.cryptography.MlsCoreCryptoContext
import com.wire.kalium.logic.data.client.toModel
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementImpl
import com.wire.kalium.logic.util.shouldFail
import com.wire.kalium.logic.util.shouldSucceed
import com.wire.kalium.util.DateTimeUtil
import io.mockative.any
import io.mockative.coEvery
import io.mockative.coVerify
import io.mockative.eq
import io.mockative.every
import io.mockative.mock
import io.mockative.once
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RegisterMLSClientUseCaseTest {
    @Test
    fun givenRegisterMLSClientUseCaseAndE2EIIsRequired_whenInvokedAndE2EIIsEnrolled_thenRegisterMLSClient() =
        runTest {
            val e2eiIsRequired = true
            val (arrangement, registerMLSClient) = Arrangement()
                .withGetMLSClientSuccessful()
                .withIsMLSClientInitialisedReturns()
                .withGettingE2EISettingsReturns(Either.Right(E2EI_TEAM_SETTINGS.copy(isRequired = e2eiIsRequired)))
                .withGetPublicKey(Arrangement.MLS_PUBLIC_KEY, Arrangement.MLS_CIPHER_SUITE)
                .withRegisterMLSClient(Either.Right(Unit))
                .withSetShouldJoinPendingMLSConversations(Either.Right(Unit))
                .withKeyPackageLimits(Arrangement.REFILL_AMOUNT)
                .withUploadKeyPackagesSuccessful()
                .withMLSTransaction<List<ByteArray>>()
                .arrange()

            val result = registerMLSClient(TestClient.CLIENT_ID)

            result.shouldSucceed()

            assertIs<RegisterMLSClientResult.Success>(result.value)

            coVerify {
                arrangement.clientRepository.registerMLSClient(
                    eq(TestClient.CLIENT_ID),
                    eq(Arrangement.MLS_PUBLIC_KEY),
                    eq(MLS_CIPHER_SUITE.toModel())
                )
            }.wasInvoked(exactly = once)

            coVerify {
                arrangement.mlsContext.generateKeyPackages(eq(Arrangement.REFILL_AMOUNT))
            }.wasInvoked(exactly = once)
            coVerify {
                arrangement.keyPackageRepository.uploadKeyPackages(eq(TestClient.CLIENT_ID), eq(Arrangement.KEY_PACKAGES))
            }.wasInvoked(exactly = once)
        }

    @Test
    fun givenRegisterMLSClientUseCaseAndE2EIIsRequired_whenInvokedAndE2EIIsNotEnrolled_thenNotRegisterMLSClient() =
        runTest {
            val e2eiIsRequired = true
            val e2eiIsEnrolled = false
            val (arrangement, registerMLSClient) = Arrangement()
                .withGetMLSClientSuccessful()
                .withIsMLSClientInitialisedReturns(false)
                .withGettingE2EISettingsReturns(Either.Right(E2EI_TEAM_SETTINGS.copy(isRequired = e2eiIsRequired)))
                .withGetPublicKey(Arrangement.MLS_PUBLIC_KEY, Arrangement.MLS_CIPHER_SUITE)
                .withRegisterMLSClient(Either.Right(Unit))
                .withKeyPackageLimits(Arrangement.REFILL_AMOUNT)
                .withUploadKeyPackagesSuccessful()
                .arrange()

            val result = registerMLSClient(TestClient.CLIENT_ID)

            result.shouldSucceed()

            assertIs<RegisterMLSClientResult.E2EICertificateRequired>(result.value)

            coVerify {
                arrangement.clientRepository.registerMLSClient(
                    eq(TestClient.CLIENT_ID),
                    eq(Arrangement.MLS_PUBLIC_KEY),
                    eq(MLS_CIPHER_SUITE.toModel())
                )
            }.wasNotInvoked()

            coVerify {
                arrangement.keyPackageRepository.uploadKeyPackages(any(), any())
            }.wasNotInvoked()
        }

    @Test
    fun givenRegisterMLSClientUseCaseAndE2EIIsNotRequired_whenInvoked_thenRegisterMLSClient() =
        runTest {
            val e2eiIsRequired = false
            val (arrangement, registerMLSClient) = Arrangement()
                .withGetMLSClientSuccessful()
                .withGettingE2EISettingsReturns(Either.Right(E2EI_TEAM_SETTINGS.copy(isRequired = e2eiIsRequired)))
                .withGetPublicKey(Arrangement.MLS_PUBLIC_KEY, Arrangement.MLS_CIPHER_SUITE)
                .withRegisterMLSClient(Either.Right(Unit))
                .withSetShouldJoinPendingMLSConversations(Either.Right(Unit))
                .withKeyPackageLimits(Arrangement.REFILL_AMOUNT)
                .withUploadKeyPackagesSuccessful()
                .withMLSTransaction<List<ByteArray>>()
                .arrange()

            val result = registerMLSClient(TestClient.CLIENT_ID)

            result.shouldSucceed()

            assertIs<RegisterMLSClientResult.Success>(result.value)

            coVerify {
                arrangement.clientRepository.registerMLSClient(
                    eq(TestClient.CLIENT_ID),
                    eq(Arrangement.MLS_PUBLIC_KEY),
                    eq(MLS_CIPHER_SUITE.toModel())
                )
            }.wasInvoked(exactly = once)

            coVerify {
                arrangement.mlsContext.generateKeyPackages(eq(Arrangement.REFILL_AMOUNT))
            }.wasInvoked(exactly = once)
            coVerify {
                arrangement.keyPackageRepository.uploadKeyPackages(eq(TestClient.CLIENT_ID), eq(Arrangement.KEY_PACKAGES))
            }.wasInvoked(exactly = once)
        }

    @Test
    fun givenRegistration_whenUploadingKeyPackages_thenTheyAreUploadedAfterTheTransactionHasReturned() = runTest {
        var transactionReturned = false
        var uploadedAfterTransaction = false
        val (arrangement, registerMLSClient) = Arrangement()
            .withGetMLSClientSuccessful()
            .withGettingE2EISettingsReturns(Either.Right(E2EI_TEAM_SETTINGS.copy(isRequired = false)))
            .withGetPublicKey(Arrangement.MLS_PUBLIC_KEY, Arrangement.MLS_CIPHER_SUITE)
            .withRegisterMLSClient(Either.Right(Unit))
            .withSetShouldJoinPendingMLSConversations(Either.Right(Unit))
            .withKeyPackageLimits(Arrangement.REFILL_AMOUNT)
            .withUploadKeyPackagesSuccessful()
            .arrange()
        coEvery {
            arrangement.mlsClient.transaction<List<ByteArray>>(any(), any())
        }.invokes { args ->
            @Suppress("UNCHECKED_CAST")
            val block = args[1] as suspend (MlsCoreCryptoContext) -> List<ByteArray>
            block(arrangement.mlsContext).also { transactionReturned = true }
        }
        coEvery {
            arrangement.keyPackageRepository.uploadKeyPackages(eq(TestClient.CLIENT_ID), any())
        }.invokes { _ ->
            uploadedAfterTransaction = transactionReturned
            Either.Right(Unit)
        }

        registerMLSClient(TestClient.CLIENT_ID).shouldSucceed()

        assertTrue(uploadedAfterTransaction)
    }

    @Test
    fun givenUploadFails_whenRegistering_thenFailureIsPropagated() = runTest {
        val failure = CoreFailure.Unknown(null)
        val (_, registerMLSClient) = Arrangement()
            .withGetMLSClientSuccessful()
            .withGettingE2EISettingsReturns(Either.Right(E2EI_TEAM_SETTINGS.copy(isRequired = false)))
            .withGetPublicKey(Arrangement.MLS_PUBLIC_KEY, Arrangement.MLS_CIPHER_SUITE)
            .withRegisterMLSClient(Either.Right(Unit))
            .withSetShouldJoinPendingMLSConversations(Either.Right(Unit))
            .withKeyPackageLimits(Arrangement.REFILL_AMOUNT)
            .withUploadKeyPackagesSuccessful()
            .withUploadKeyPackagesFailing(failure)
            .withMLSTransaction<List<ByteArray>>()
            .arrange()

        registerMLSClient(TestClient.CLIENT_ID).shouldFail()
    }

    @Test
    fun givenMLSClientIsRegistered_whenInvoked_thenPendingConversationsAreFlaggedBeforeUploadingKeyPackages() = runTest {
        var flaggedBeforeUpload = false
        var flagged = false
        val (arrangement, registerMLSClient) = Arrangement()
            .withGetMLSClientSuccessful()
            .withGettingE2EISettingsReturns(Either.Right(E2EI_TEAM_SETTINGS.copy(isRequired = false)))
            .withGetPublicKey(Arrangement.MLS_PUBLIC_KEY, Arrangement.MLS_CIPHER_SUITE)
            .withRegisterMLSClient(Either.Right(Unit))
            .withKeyPackageLimits(Arrangement.REFILL_AMOUNT)
            .withUploadKeyPackagesSuccessful()
            .withMLSTransaction<List<ByteArray>>()
            .arrange()
        coEvery {
            arrangement.userConfigRepository.setShouldJoinPendingMLSConversations(any())
        }.invokes { _ ->
            flagged = true
            Either.Right(Unit)
        }
        coEvery {
            arrangement.keyPackageRepository.uploadKeyPackages(eq(TestClient.CLIENT_ID), any())
        }.invokes { _ ->
            flaggedBeforeUpload = flagged
            Either.Right(Unit)
        }

        registerMLSClient(TestClient.CLIENT_ID).shouldSucceed()

        coVerify {
            arrangement.userConfigRepository.setShouldJoinPendingMLSConversations(eq(true))
        }.wasInvoked(exactly = once)
        assertTrue(flaggedBeforeUpload)
    }

    @Test
    fun givenMLSClientRegistrationFails_whenInvoked_thenPendingConversationsAreNotFlagged() = runTest {
        val (arrangement, registerMLSClient) = Arrangement()
            .withGetMLSClientSuccessful()
            .withGettingE2EISettingsReturns(Either.Right(E2EI_TEAM_SETTINGS.copy(isRequired = false)))
            .withGetPublicKey(Arrangement.MLS_PUBLIC_KEY, Arrangement.MLS_CIPHER_SUITE)
            .withRegisterMLSClient(Either.Left(CoreFailure.Unknown(null)))
            .arrange()

        registerMLSClient(TestClient.CLIENT_ID).shouldFail()

        coVerify {
            arrangement.userConfigRepository.setShouldJoinPendingMLSConversations(any())
        }.wasNotInvoked()
    }

    @Test
    fun givenFlaggingPendingConversationsFails_whenInvoked_thenKeyPackagesAreNotUploaded() = runTest {
        val (arrangement, registerMLSClient) = Arrangement()
            .withGetMLSClientSuccessful()
            .withGettingE2EISettingsReturns(Either.Right(E2EI_TEAM_SETTINGS.copy(isRequired = false)))
            .withGetPublicKey(Arrangement.MLS_PUBLIC_KEY, Arrangement.MLS_CIPHER_SUITE)
            .withRegisterMLSClient(Either.Right(Unit))
            .withSetShouldJoinPendingMLSConversations(Either.Left(StorageFailure.DataNotFound))
            .arrange()

        registerMLSClient(TestClient.CLIENT_ID).shouldFail { assertIs<StorageFailure.DataNotFound>(it) }

        coVerify {
            arrangement.keyPackageRepository.uploadKeyPackages(any(), any())
        }.wasNotInvoked()
    }

    private class Arrangement {
        val mlsClient = mock(MLSClient::class)
        val mlsContext = mock(MlsCoreCryptoContext::class)
        var mlsClientProvider = mock(MLSClientProvider::class)
        val clientRepository = mock(ClientRepository::class)
        val keyPackageRepository = mock(KeyPackageRepository::class)
        val keyPackageLimitsProvider = mock(KeyPackageLimitsProvider::class)
        val userConfigRepository = mock(UserConfigRepository::class)

        suspend fun withGettingE2EISettingsReturns(result: Either<StorageFailure, E2EISettings>) = apply {
            coEvery {
                userConfigRepository.getE2EISettings()
            }.returns(result)
        }

        suspend fun withIsMLSClientInitialisedReturns(result: Boolean = true) = apply {
            coEvery {
                mlsClientProvider.isMLSClientInitialised()
            }.returns(result)
        }

        suspend fun withRegisterMLSClient(result: Either<CoreFailure, Unit>) = apply {
            coEvery {
                clientRepository.registerMLSClient(any(), any(), any())
            }.returns(result)
            coEvery {
                userConfigRepository.setShouldJoinPendingMLSConversations(any())
            }.returns(Either.Right(Unit))
        }

        suspend fun withSetShouldJoinPendingMLSConversations(result: Either<StorageFailure, Unit>) = apply {
            coEvery {
                userConfigRepository.setShouldJoinPendingMLSConversations(any())
            }.returns(result)
        }

        fun withKeyPackageLimits(refillAmount: Int) = apply {
            every {
                keyPackageLimitsProvider.refillAmount()
            }.returns(refillAmount)
        }

        suspend fun withUploadKeyPackagesSuccessful() = apply {
            coEvery {
                mlsContext.generateKeyPackages(any())
            }.returns(KEY_PACKAGES)
            coEvery {
                keyPackageRepository.uploadKeyPackages(eq(TestClient.CLIENT_ID), any())
            }.returns(Either.Right(Unit))
        }

        suspend fun withUploadKeyPackagesFailing(failure: CoreFailure) = apply {
            coEvery {
                keyPackageRepository.uploadKeyPackages(eq(TestClient.CLIENT_ID), any())
            }.returns(Either.Left(failure))
        }

        suspend fun withGetPublicKey(publicKey: ByteArray, cipherSuite: MLSCiphersuite) = apply {
            coEvery {
                mlsClient.getPublicKey()
            }.returns(publicKey to cipherSuite)
        }

        suspend fun withGetMLSClientSuccessful() = apply {
            coEvery {
                mlsClientProvider.getMLSClient(any())
            }.returns(Either.Right(mlsClient))
        }

        suspend fun <R> withMLSTransaction() = apply {
            coEvery {
                mlsClient.transaction<R>(any(), any())
            }.invokes { args ->
                @Suppress("UNCHECKED_CAST")
                val block = args[1] as suspend (MlsCoreCryptoContext) -> R
                block(mlsContext)
            }
        }

        suspend fun arrange() = this to RegisterMLSClientUseCaseImpl(
            mlsClientProvider,
            clientRepository,
            keyPackageRepository,
            keyPackageLimitsProvider,
            userConfigRepository
        )

        companion object {
            val MLS_PUBLIC_KEY = "public_key".encodeToByteArray()
            val MLS_CIPHER_SUITE = MLSCiphersuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
            const val REFILL_AMOUNT = 100
            val KEY_PACKAGES = listOf("kp".encodeToByteArray())
            val RANDOM_URL = "https://random.rn"
            val E2EI_TEAM_SETTINGS = E2EISettings(
                true, RANDOM_URL, DateTimeUtil.currentInstant(), false, null
            )
        }
    }
}
