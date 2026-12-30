/*
 * Wire
 * Copyright (C) 2025 Wire Swiss GmbH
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
package com.wire.kalium.logic.data.mls

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.MLSFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.cryptography.MlsCoreCryptoContext
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.mls.MLSAdditionResult
import com.wire.kalium.logic.data.id.GroupID
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementImpl
import com.wire.kalium.logic.util.shouldFail
import com.wire.kalium.logic.util.shouldSucceed
import kotlinx.coroutines.test.runTest
import kotlin.time.Clock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MLSMissingUsersMessageRejectionHandlerTest {

    private val cryptoTransactionProviderArrangement: CryptoTransactionProviderArrangement = CryptoTransactionProviderArrangementImpl()

    @Test
    fun givenConversationIsNotMLS_whenHandling_thenShouldReturnConversationDoesNotSupportMLS() = runTest {
        handle(protocolGetter = { Either.Right(Conversation.ProtocolInfo.Proteus) })
            .shouldFail { failure -> assertIs<MLSFailure.ConversationDoesNotSupportMLS>(failure) }
    }

    @Test
    fun givenEmptyMissingUserList_whenHandling_thenShouldReturnSucceed() = runTest {
        handle(
            missingUsers = emptyList(),
            protocolGetter = { throw IllegalStateException("This should not be called in this test") }
        ).shouldSucceed()
    }

    @Test
    fun givenGettingProtocolFails_whenHandling_thenShouldBubbleUpTheFailure() = runTest {
        val expectedFailure = CoreFailure.DevelopmentAPINotAllowedOnProduction

        handle(protocolGetter = { Either.Left(expectedFailure) })
            .shouldFail { failure -> assertEquals(expectedFailure, failure) }
    }

    @Test
    fun givenMLSCapableConversationAndUserList_whenHandling_thenShouldAttemptToAddMembers() = runTest {
        var addedUsers: List<UserId>? = null

        handle(
            memberAdder = MLSMemberAdder { users -> Either.Right(MLSAdditionResult.Empty).also { addedUsers = users } },
            protocolGetter = { Either.Right(MLS_PROTOCOL_INFO) }
        ).shouldSucceed()

        assertEquals(listOf(TestUser.OTHER_USER_ID), addedUsers)
    }

    @Test
    fun givenAddingMemberFails_whenHandling_thenShouldBubbleUpTheFailure() = runTest {
        val expectedFailure = CoreFailure.DevelopmentAPINotAllowedOnProduction

        handle(
            memberAdder = MLSMemberAdder { Either.Left(expectedFailure) },
            protocolGetter = { Either.Right(MLS_PROTOCOL_INFO) }
        ).shouldFail { failure -> assertEquals(expectedFailure, failure) }
    }

    private suspend fun handle(
        missingUsers: List<UserId> = listOf(TestUser.OTHER_USER_ID),
        memberAdder: MLSMemberAdder = MLSMemberAdder { throw IllegalStateException("This should not be called in this test") },
        protocolGetter: ConversationProtocolGetter
    ): Either<CoreFailure, Unit> = MLSMissingUsersMessageRejectionHandlerImpl(
        mlsMemberAdder = memberAdder,
        protocolGetter = protocolGetter,
        logger = KaliumLogger.disabled()
    ).handle(
        cryptoTransactionProviderArrangement.transactionContext,
        MockConversation.ID,
        GROUP_ID,
        NetworkFailure.MlsMessageRejectedFailure.GroupOutOfSync(missingUsers)
    )

    private fun MLSMemberAdder(addMembers: suspend (List<UserId>) -> Either<CoreFailure, MLSAdditionResult>) =
        object : MLSMemberAdder {
            override suspend fun addMemberToMLSGroup(
                mlsContext: MlsCoreCryptoContext,
                groupID: GroupID,
                userIdList: List<UserId>,
                cipherSuite: CipherSuite,
                allowPartialMemberList: Boolean
            ): Either<CoreFailure, MLSAdditionResult> = addMembers(userIdList)
        }

    private companion object {
        val GROUP_ID = GroupID("test")
        val MLS_PROTOCOL_INFO = Conversation.ProtocolInfo.MLS(
            GROUP_ID,
            Conversation.ProtocolInfo.MLSCapable.GroupState.ESTABLISHED,
            0UL,
            Clock.System.now(),
            CipherSuite.MLS_128_DHKEMP256_AES128GCM_SHA256_P256
        )
    }
}
