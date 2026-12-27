/*
 * Wire
 * Copyright (C) 2023 Wire Swiss GmbH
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
package com.wire.kalium.logic.feature.e2ei

import com.wire.kalium.cryptography.CryptoCertificateStatus
import com.wire.kalium.cryptography.WireIdentity
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.MLSFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.conversation.mls.NameAndHandle
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.e2ei.usecase.IsOtherUserE2EIVerifiedUseCaseImpl
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.feature.user.IsE2EIEnabledUseCase
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementImpl
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GetUserE2eiCertificateStatusUseCaseTest {

    @Test
    fun givenErrorOnGettingUserIdentity_whenGetUserE2eiCertificateStatus_thenNotActivatedResult() =
        runTest {
            val (_, getUserE2eiCertificateStatus) = arrange {
                withE2EIEnabledAndMLSEnabled(true)
                withUserIdentity(Either.Left(MLSFailure.WrongEpoch))
                withNameAndHandle(Either.Right(NAME_AND_HANDLE))
            }

            val result = getUserE2eiCertificateStatus(USER_ID)

            assertFalse(result)
        }

    @Test
    fun givenEmptyWireIdentityList_whenGetUserE2eiCertificateStatus_thenNotActivatedResult() =
        runTest {
            val (_, getUserE2eiCertificateStatus) = arrange {
                withE2EIEnabledAndMLSEnabled(true)
                withUserIdentity(Either.Right(listOf()))
                withNameAndHandle(Either.Right(NAME_AND_HANDLE))
            }

            val result = getUserE2eiCertificateStatus(USER_ID)

            assertFalse(result)
        }

    @Test
    fun givenInvalidIdentityOrDifferentProfile_whenGetUserE2eiCertificateStatus_thenResultIsFalse() =
        runTest {
            data class Case(
                val name: String,
                val identities: List<WireIdentity> = listOf(WIRE_IDENTITY),
                val nameAndHandle: Either<StorageFailure, NameAndHandle> = Either.Right(NAME_AND_HANDLE)
            )

            val expired = WIRE_IDENTITY.copy(status = CryptoCertificateStatus.EXPIRED)
            val revoked = WIRE_IDENTITY.copy(status = CryptoCertificateStatus.REVOKED)
            listOf(
                Case("one identity is expired", identities = listOf(WIRE_IDENTITY, expired)),
                Case("one identity is revoked", identities = listOf(WIRE_IDENTITY, revoked)),
                Case("identities are expired and revoked", identities = listOf(expired, revoked)),
                Case("user has another name", nameAndHandle = Either.Right(NAME_AND_HANDLE.copy(name = "another user displayName"))),
                Case("user has another handle", nameAndHandle = Either.Right(NAME_AND_HANDLE.copy(handle = "anotherUserHandle"))),
                Case("name and handle are absent", nameAndHandle = Either.Left(StorageFailure.DataNotFound)),
            ).forEach { case ->
                val (_, getUserE2eiCertificateStatus) = arrange {
                    withE2EIEnabledAndMLSEnabled(true)
                    withNameAndHandle(case.nameAndHandle)
                    withUserIdentity(Either.Right(case.identities))
                }

                assertFalse(getUserE2eiCertificateStatus(USER_ID), case.name)
            }
        }

    @Test
    fun givenE2EIAndMLSIsDisabled_whenGettingUserE2EICertificateStatus_thenFailureNotActivatedIsReturned() =
        runTest {
            // given
            val (arrangement, getUserE2eiCertificateStatus) = arrange {
                withE2EIEnabledAndMLSEnabled(false)
            }

            // when
            val result = getUserE2eiCertificateStatus(USER_ID)

            // then
            assertFalse(result)

            verifySuspend(VerifyMode.not) {
                arrangement.mlsConversationRepository.getUserIdentity(any(), any())
            }
        }

    @Test
    fun givenOneWireIdentityIsOk_whenUserNameAndHandleSameAsInIdentity_thenResultIsTrue() =
        runTest {
            val (_, getUserE2eiCertificateStatus) = arrange {
                withE2EIEnabledAndMLSEnabled(true)
                withNameAndHandle(Either.Right(NAME_AND_HANDLE))
                withUserIdentity(Either.Right(listOf(WIRE_IDENTITY)))
            }

            val result = getUserE2eiCertificateStatus(USER_ID)

            assertTrue(result)
        }

    private class Arrangement(private val block: suspend Arrangement.() -> Unit) :
        CryptoTransactionProviderArrangement by CryptoTransactionProviderArrangementImpl() {
        val mlsConversationRepository = mock<MLSConversationRepository>(mode = MockMode.autoUnit)
        val isE2EIEnabledUseCase = mock<IsE2EIEnabledUseCase>(mode = MockMode.autoUnit)
        val userRepository = mock<UserRepository>(mode = MockMode.autoUnit)

        suspend fun arrange() = run {
            runBlocking { block() }
            withMLSTransactionReturning(Either.Right(Unit))
            this@Arrangement to IsOtherUserE2EIVerifiedUseCaseImpl(
                mlsConversationRepository = mlsConversationRepository,
                isE2EIEnabledUseCase = isE2EIEnabledUseCase,
                userRepository = userRepository,
                transactionProvider = cryptoTransactionProvider
            )
        }

        suspend fun withE2EIEnabledAndMLSEnabled(result: Boolean) {
            everySuspend { isE2EIEnabledUseCase.invoke() } returns result
        }

        suspend fun withUserIdentity(result: Either<CoreFailure, List<WireIdentity>>) {
            everySuspend { mlsConversationRepository.getUserIdentity(any(), any()) } returns result
        }

        suspend fun withNameAndHandle(result: Either<StorageFailure, NameAndHandle>) {
            everySuspend { userRepository.getNameAndHandle(any()) } returns result
        }
    }

    private companion object {
        suspend fun arrange(configuration: suspend Arrangement.() -> Unit) = Arrangement(configuration).arrange()

        private val USER_ID = UserId("value", "domain")
        private val NAME_AND_HANDLE = NameAndHandle("user displayName", "userHandle")
        private val WIRE_IDENTITY = getMockedIdentity(USER_ID, NAME_AND_HANDLE)
    }
}
