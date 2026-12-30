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

package com.wire.kalium.logic.data.connection

import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.PersistConversationsUseCase
import com.wire.kalium.logic.data.id.toApi
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.id.toModel
import com.wire.kalium.logic.data.user.ConnectionState
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.framework.TestConnection
import com.wire.kalium.logic.framework.TestEvent
import com.wire.kalium.logic.util.arrangement.dao.MemberDAOArrangement
import com.wire.kalium.logic.util.arrangement.dao.MemberDAOArrangementImpl
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementMokkeryImpl
import com.wire.kalium.logic.util.captureLogs
import com.wire.kalium.logic.util.shouldFail
import kotlin.test.assertContains
import com.wire.kalium.logic.util.shouldSucceed
import com.wire.kalium.network.api.authenticated.connection.ConnectionDTO
import com.wire.kalium.network.api.authenticated.connection.ConnectionResponse
import com.wire.kalium.network.api.authenticated.connection.ConnectionStateDTO
import com.wire.kalium.network.api.base.authenticated.connection.ConnectionApi
import com.wire.kalium.network.api.model.ConversationId
import com.wire.kalium.network.api.model.GenericAPIErrorResponse
import com.wire.kalium.network.api.model.FederationErrorResponse
import com.wire.kalium.network.api.model.UserId as NetworkUserId
import com.wire.kalium.network.exceptions.FederationError
import com.wire.kalium.network.exceptions.KaliumException
import com.wire.kalium.network.utils.NetworkResponse
import com.wire.kalium.persistence.dao.ConnectionDAO
import com.wire.kalium.persistence.dao.ConnectionEntity
import com.wire.kalium.persistence.dao.ConversationIDEntity
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.UserDAO
import com.wire.kalium.persistence.dao.conversation.ConversationDAO
import com.wire.kalium.util.ConversationPersistenceApi
import com.wire.kalium.util.time.UNIX_FIRST_DATE
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.answering.throws
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.matcher.matches
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant

@OptIn(ConversationPersistenceApi::class)
class ConnectionRepositoryTest {

    @Test
    fun acceptedEventStorageFailureIsPropagated() = runTest {
        val (arrangement, repository) = Arrangement().arrange()
        val event = TestEvent.newConnection(status = ConnectionState.ACCEPTED)
        val failure = IllegalStateException("warning write failed")
        everySuspend { arrangement.acceptedConnectionEventPersistence.persist(any()) } throws failure

        repository.insertConnectionFromEvent(arrangement.transactionContext, event).shouldFail {
            assertEquals(failure, assertIs<StorageFailure.Generic>(it).rootCause)
        }
    }

    @Test
    fun givenConnections_whenFetchingConnections_thenConnectionsAreInsertedOrUpdatedIntoDatabase() = runTest {
        // given
        val (arrangement, connectionRepository) = Arrangement().arrange()
        arrangement
            .withSuccessfulFetchSelfUserConnectionsResponse()

        // when
        val result = connectionRepository.fetchSelfUserConnections(arrangement.transactionContext)

        // then
        verifySuspend(VerifyMode.exactly(2)) {
            arrangement.memberDAO.updateOrInsertOneOnOneMember(any(), any())
        }

        // Verifies that when fetching connections, it succeeded
        result.shouldSucceed()
    }

    @Test
    fun givenConnections_whenFetchingConnections_thenConnectionsAreInsertedOrUpdatedIntoDatabaseOnlyIfConversationsAreFound() = runTest {
        // given
        val (arrangement, connectionRepository) = Arrangement().arrange()
        arrangement
            .withSuccessfulFetchSelfUserConnectionsResponse()
            .withNotFoundGetConversationError()

        // when
        val result = connectionRepository.fetchSelfUserConnections(arrangement.transactionContext)

        // then
        verifySuspend(VerifyMode.exactly(2)) {
            arrangement.memberDAO.updateOrInsertOneOnOneMember(any(), any())
        }

        // Verifies that when fetching connections, it succeeded
        result.shouldSucceed()
    }

    @Test
    fun givenAConnectionRequest_WhenSendingAConnection_thenTheConnectionShouldBeSentAndPersistedLocally() = runTest {
        // given
        val userId = NetworkUserId("user_id", "domain_id")
        val (arrangement, connectionRepository) = Arrangement().arrange()
        arrangement
            .withSuccessfulCreateConnectionResponse(
                userId = userId
            )
            .withFetchConversationSucceed()
            .withPersistConversationsSucceed()

        // when
        val result = connectionRepository.sendUserConnection(arrangement.transactionContext, UserId(userId.value, userId.domain))

        // then
        result.shouldSucceed()
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.connectionApi.createConnection(userId)
        }
    }

    @Test
    fun givenAConnectionRequest_WhenSendingAConnectionAndReturnsAnError_thenTheConnectionShouldNotBePersisted() = runTest {
        // given
        val userId = NetworkUserId("user_id", "domain_id")
        val (arrangement, connectionRepository) = Arrangement().arrange()
        arrangement
            .withErrorOnCreateConnectionResponse(userId)
            .withFetchConversationSucceed()
            .withPersistConversationsSucceed()

        // when
        val result = connectionRepository.sendUserConnection(arrangement.transactionContext, UserId(userId.value, userId.domain))

        // then
        result.shouldFail()
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.connectionApi.createConnection(userId)
        }
        verifySuspend(VerifyMode.not) {
            arrangement.memberDAO.updateOrInsertOneOnOneMember(any(), any())
        }
        verifySuspend(VerifyMode.exactly(0)) {
            arrangement.conversationRepository.fetchConversation(any())
        }
    }

    @Test
    fun givenAConnectionRequest_WhenSendingAConnectionAndPersistingReturnsAnError_thenTheConnectionShouldNotBePersisted() = runTest {
        // given
        val userId = NetworkUserId("user_id", "domain_id")
        val expectedConnection = Arrangement.stubConnectionOne.copy(status = ConnectionStateDTO.SENT)
        val (arrangement, connectionRepository) = Arrangement().arrange()
        arrangement
            .withSuccessfulCreateConnectionResponse(
                result = expectedConnection,
                userId = userId
            )
            .withErrorOnPersistingConnectionResponse(userId)
            .withFetchConversationSucceed()
            .withPersistConversationsSucceed()

        // when
        val result = connectionRepository.sendUserConnection(arrangement.transactionContext, UserId(userId.value, userId.domain))

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.connectionApi.createConnection(userId)
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.connectionDAO.insertConnection(any())
        }
    }

    @Test
    fun givenAConnectionRequestUpdate_WhenSendingAConnectionStatusValid_thenTheConnectionShouldBePersisted() = runTest {
        // given
        val userId = NetworkUserId("user_id", "domain_id")
        val (arrangement, connectionRepository) = Arrangement().arrange()
        arrangement
            .withSuccessfulUpdateConnectionStatusResponse(userId)

        // when
        val result = connectionRepository.updateConnectionStatus(arrangement.transactionContext, UserId(userId.value, userId.domain), ConnectionState.ACCEPTED)
        result.shouldSucceed { Arrangement.stubConnectionOne }

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.connectionApi.updateConnection(userId, ConnectionStateDTO.ACCEPTED)
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.memberDAO.updateOrInsertOneOnOneMember(any(), any())
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.connectionDAO.updateConnectionStatus(
                QualifiedIDEntity("connectionId1", "domain"),
                ConnectionEntity.State.ACCEPTED
            )
        }
    }

    @Test
    fun givenAConnectionRequestUpdate_WhenSendingAConnectionStatusInvalid_thenTheConnectionShouldThrowAnError() = runTest {
        // given
        val userId = NetworkUserId("user_id", "domain_id")
        val (arrangement, connectionRepository) = Arrangement().arrange()
        arrangement.withSuccessfulUpdateConnectionStatusResponse(userId)

        // when
        val result = connectionRepository.updateConnectionStatus(arrangement.transactionContext, UserId(userId.value, userId.domain), ConnectionState.NOT_CONNECTED)

        // then
        result.shouldFail {}
        verifySuspend(VerifyMode.exactly(0)) {
            arrangement.connectionApi.updateConnection(userId, ConnectionStateDTO.ACCEPTED)
        }
        verifySuspend(VerifyMode.not) {
            arrangement.memberDAO.updateOrInsertOneOnOneMember(any(), any())
        }
    }

    @Test
    fun givenAConnectionRequestUpdate_WhenSendingAConnectionStatusFails_thenShouldThrowAFailure() = runTest {
        // given
        val userId = NetworkUserId("user_id", "domain_id")
        val (arrangement, connectionRepository) = Arrangement().arrange()
        arrangement.withErrorUpdatingConnectionStatusResponse(userId)

        // when
        val result = connectionRepository.updateConnectionStatus(arrangement.transactionContext, UserId(userId.value, userId.domain), ConnectionState.ACCEPTED)

        // then
        result.shouldFail {}
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.connectionApi.updateConnection(userId, ConnectionStateDTO.ACCEPTED)
        }
        verifySuspend(VerifyMode.not) {
            arrangement.memberDAO.updateOrInsertOneOnOneMember(any(), any())
        }
    }

    @Test
    fun givenAConnectionRequestUpdate_WhenSendingAnInvalidConnectionStatusFails_thenShouldThrowAFailure() = runTest {
        // given
        val userId = NetworkUserId("user_id", "domain_id")
        val (arrangement, connectionRepository) = Arrangement().arrange()
        arrangement.withErrorUpdatingConnectionStatusResponse(userId)

        // when
        val result = connectionRepository.updateConnectionStatus(arrangement.transactionContext, UserId(userId.value, userId.domain), ConnectionState.PENDING)

        // then
        result.shouldFail {}
        verifySuspend(VerifyMode.exactly(0)) {
            arrangement.connectionApi.updateConnection(userId, ConnectionStateDTO.PENDING)
        }
        verifySuspend(VerifyMode.not) {
            arrangement.memberDAO.updateOrInsertOneOnOneMember(any(), any())
        }
    }

    @Test
    fun givenConversationId_WhenDeletingConnection_thenDeleteConnectionDataAndConversationShouldBeTriggered() = runTest {
        // given
        val conversationId = MockConversation.ID
        val (arrangement, connectionRepository) = Arrangement().arrange()
        arrangement.withDeleteConnectionDataAndConversation(conversationId.toDao())
        val connection = TestConnection.CONNECTION.copy(
            conversationId = conversationId.value,
            qualifiedConversationId = conversationId,
        )

        // when
        val result = connectionRepository.deleteConnection(connection)

        // then
        result.shouldSucceed()
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.connectionDAO.deleteConnectionDataAndConversation(conversationId.toDao())
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userDAO.upsertConnectionStatuses(mapOf(connection.qualifiedToId.toDao() to ConnectionEntity.State.CANCELLED))
        }
    }

    @Test
    fun givenConnectionExists_whenGettingConnection_thenConnectionShouldBeReturned() = runTest {
        // given
        val (arrangement, connectionRepository) = Arrangement().arrange()
        val connection = arrangement.stubConnectionEntity
        arrangement.withGetConnection(connection)
        // when
        val result = connectionRepository.getConnection(connection.qualifiedConversationId.toModel())
        // then
        result.shouldSucceed {
            assertEquals(connection.qualifiedConversationId.toModel(), it.conversationId)
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.connectionDAO.getConnection(connection.qualifiedConversationId)
        }
    }

    @Test
    fun givenAConnectionRequestIgnore_WhenSendingAConnectionStatusValid_thenTheConnectionShouldBeUpdated() = runTest {
        // given
        val userId = NetworkUserId("user_id", "domain_id")
        val (arrangement, connectionRepository) = Arrangement().arrange()
        arrangement
            .withSuccessfulUpdateConnectionStatusResponse(userId)

        // when
        val result = connectionRepository.ignoreConnectionRequest(arrangement.transactionContext, UserId(userId.value, userId.domain))
        result.shouldSucceed { Arrangement.stubConnectionOne }

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.connectionApi.updateConnection(userId, ConnectionStateDTO.IGNORED)
        }
    }

    @Test
    fun givenIgnoredConnection_whenPersistingIt_thenOnlyItsStatusIsLogged() = runTest {
        val userId = NetworkUserId("user_id", "domain_id")
        val (arrangement, connectionRepository) = Arrangement().arrange()
        arrangement
            .withGetConnectionByUser()
            .withSuccessfulUpdateConnectionStatusResponse(userId)

        val messages = captureLogs {
            connectionRepository.ignoreConnectionRequest(arrangement.transactionContext, UserId(userId.value, userId.domain))
        }

        assertContains(messages, "INSERT CONVERSATION FROM CONNECTION NOT ENGAGED FOR IGNORED")
    }

    @Test
    fun givenAConnectionRequestIgnore_WhenSendingAConnectionStatusValid_thenTheConnectionShouldBePersisted() = runTest {
        // given
        val userId = NetworkUserId("user_id", "domain_id")
        val (arrangement, connectionRepository) = Arrangement().arrange()
        arrangement
            .withGetConnectionByUser()
            .withSuccessfulUpdateConnectionStatusResponse(userId)

        // when
        val result = connectionRepository.ignoreConnectionRequest(arrangement.transactionContext, UserId(userId.value, userId.domain))
        result.shouldSucceed { Arrangement.stubConnectionOne }

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.connectionDAO.insertConnection(
                matches {
                    it.conversationId == arrangement.connectionEntity.conversationId &&
                            it.from == arrangement.connectionEntity.from &&
                            it.qualifiedConversationId == arrangement.connectionEntity.qualifiedConversationId &&
                            it.qualifiedToId == arrangement.connectionEntity.qualifiedToId &&
                            it.status == ConnectionEntity.State.IGNORED &&
                            it.toId == arrangement.connectionEntity.toId &&
                            it.shouldNotify == arrangement.connectionEntity.shouldNotify &&
                            it.otherUser == arrangement.connectionEntity.otherUser
                }
            )
        }
    }

    @Test
    fun givenConnectionDoesNotExist_whenGettingConnection_thenErrorNotFoundShouldBeReturned() = runTest {
        // given
        val (arrangement, connectionRepository) = Arrangement().arrange()
        val connection = arrangement.stubConnectionEntity
        arrangement.withGetConnection(null)
        // when
        val result = connectionRepository.getConnection(connection.qualifiedConversationId.toModel())
        // then
        result.shouldFail {
            assertIs<StorageFailure.DataNotFound>(it)
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.connectionDAO.getConnection(connection.qualifiedConversationId)
        }
    }

    @Test
    fun givenAConnectionRequestIgnore_WhenApiUpdateFailedWithFederatedFailedDomains_thenTheConnectionShouldBeUpdated() = runTest {
        // given
        val userId = NetworkUserId("user_id", "domain_id")
        val (arrangement, connectionRepository) = Arrangement().arrange()
        arrangement
            .withErrorUpdatingConnectionStatusResponse(
                userId,
                FederationError(FederationErrorResponse.Unreachable())
            )
            .withGetConnectionByUser()

        // when
        val result = connectionRepository.ignoreConnectionRequest(arrangement.transactionContext, UserId(userId.value, userId.domain))
        result.shouldSucceed { Arrangement.stubConnectionOne }

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.connectionApi.updateConnection(userId, ConnectionStateDTO.IGNORED)
        }
    }

    @Test
    fun givenAConnectionRequestIgnore_WhenApiUpdateFailedWithFederatedFailedDomains_thenTheConnectionShouldBePersisted() = runTest {
        // given
        val userId = NetworkUserId("user_id", "domain_id")
        val (arrangement, connectionRepository) = Arrangement().arrange()
        arrangement
            .withErrorUpdatingConnectionStatusResponse(
                userId,
                FederationError(FederationErrorResponse.Unreachable())
            )
            .withGetConnectionByUser()

        // when
        val result = connectionRepository.ignoreConnectionRequest(arrangement.transactionContext, UserId(userId.value, userId.domain))
        result.shouldSucceed { Arrangement.stubConnectionOne }

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.connectionDAO.insertConnection(
                matches {
                    it.conversationId == arrangement.connectionEntity.conversationId &&
                            it.from == arrangement.connectionEntity.from &&
                            it.qualifiedConversationId == arrangement.connectionEntity.qualifiedConversationId &&
                            it.qualifiedToId == arrangement.connectionEntity.qualifiedToId &&
                            it.status == ConnectionEntity.State.IGNORED &&
                            it.toId == arrangement.connectionEntity.toId &&
                            it.shouldNotify == arrangement.connectionEntity.shouldNotify &&
                            it.otherUser == arrangement.connectionEntity.otherUser
                }
            )
        }
    }

    @Test
    fun givenAConnectionRequestIgnore_WhenApiUpdateFailedWithNonFederatedFailedDomains_thenTheConnectionNotShouldBePersisted() =
        runTest {
            // given
            val userId = NetworkUserId("user_id", "domain_id")
            val (arrangement, connectionRepository) = Arrangement().arrange()
            arrangement
                .withErrorUpdatingConnectionStatusResponse(userId)

            // when
            val result = connectionRepository.ignoreConnectionRequest(arrangement.transactionContext, UserId(userId.value, userId.domain))
            result.shouldFail { Arrangement.stubConnectionOne }

            // then
            verifySuspend(VerifyMode.exactly(0)) {
                arrangement.connectionDAO.insertConnection(
                    arrangement.stubConnectionEntity.copy(
                        status = ConnectionEntity.State.IGNORED
                    )
                )
            }
        }

    @Test
    fun givenBadConnectionRequestError_whenUpdatingRemote_thenRecoverByGettingTheCorrectStatus() = runTest {
        // given
        val userId = UserId("user_id", "domain_id")
        val expectedRecoveryResponse = Arrangement.stubConnectionOne.copy(
            qualifiedToId = userId.toApi(),
            status = ConnectionStateDTO.BLOCKED
        )
        val (arrangement, connectionRepository) = Arrangement()
            .withErrorUpdatingConnectionStatusResponse(
                userId = userId.toApi(),
                exception = KaliumException.InvalidRequestError(
                    GenericAPIErrorResponse(
                        message = "bad connection update",
                        code = 403,
                        label = "bad-conn-update"
                    )
                )
            ).withUserConnectionInfo(
                result = NetworkResponse.Success(
                    expectedRecoveryResponse,
                    emptyMap(),
                    200
                ),
                userId = userId.toApi()
            )
            .arrange()

        connectionRepository.updateRemoteConnectionStatus(arrangement.transactionContext, userId, ConnectionState.ACCEPTED)

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.connectionDAO.insertConnection(ConnectionMapperImpl().run { modelToDao(fromApiToModel(expectedRecoveryResponse)) })
        }
    }

    private class Arrangement :
        CryptoTransactionProviderArrangement by CryptoTransactionProviderArrangementMokkeryImpl(),
        MemberDAOArrangement by MemberDAOArrangementImpl() {

        val conversationDAO = mock<ConversationDAO>(mode = MockMode.autoUnit)
        val conversationRepository = mock<ConversationRepository>(mode = MockMode.autoUnit)
        val connectionDAO = mock<ConnectionDAO>(mode = MockMode.autoUnit)
        val connectionApi = mock<ConnectionApi>(mode = MockMode.autoUnit)
        val userDAO = mock<UserDAO>(mode = MockMode.autoUnit)
        val persistConversations = mock<PersistConversationsUseCase>(mode = MockMode.autoUnit)
        val acceptedConnectionEventPersistence = mock<AcceptedConnectionEventPersistence>(mode = MockMode.autoUnit)

        val connectionRepository = ConnectionDataSource(
            conversationDAO = conversationDAO,
            connectionApi = connectionApi,
            connectionDAO = connectionDAO,
            userDAO = userDAO,
            memberDAO = memberDAO,
            conversationRepository = conversationRepository,
            persistConversations = persistConversations,
            acceptedConnectionEventPersistence = acceptedConnectionEventPersistence
        )

        val stubConnectionTwo = ConnectionDTO(
            conversationId = "conversationId2",
            from = "fromId",
            lastUpdate = Instant.UNIX_FIRST_DATE,
            qualifiedConversationId = ConversationId("conversationId2", "domain"),
            qualifiedToId = NetworkUserId("connectionId2", "domain"),
            status = ConnectionStateDTO.ACCEPTED,
            toId = "connectionId2"
        )
        val stubConnectionResponse = ConnectionResponse(
            connections = listOf(stubConnectionOne, stubConnectionTwo),
            hasMore = false,
            pagingState = ""
        )
        val stubConnectionEntity = ConnectionEntity(
            conversationId = "conversationId1",
            from = "fromId",
            lastUpdateDate = Instant.UNIX_FIRST_DATE,
            qualifiedConversationId = ConversationIDEntity("conversationId", "domain"),
            qualifiedToId = ConversationIDEntity("userId", "domain"),
            status = ConnectionEntity.State.ACCEPTED,
            toId = "connectionId1"
        )

        val connectionEntity = ConnectionEntity(
            conversationId = "conversationId1",
            from = "fromId",
            lastUpdateDate = Instant.DISTANT_PAST,
            qualifiedConversationId = ConversationIDEntity("conversationId1", "domain"),
            qualifiedToId = QualifiedIDEntity("connectionId1", "domain"),
            status = ConnectionEntity.State.ACCEPTED,
            toId = "connectionId1"
        )

        suspend fun withFetchConversationSucceed(): Arrangement {
            everySuspend {
                conversationRepository.fetchConversation(any())
            }.returns(Either.Right(MockConversation.CONVERSATION_RESPONSE))
            return this
        }

        suspend fun withPersistConversationsSucceed(): Arrangement {
            everySuspend {
                persistConversations(any(), any(), any(), any())
            }.returns(Either.Right(Unit))
            return this
        }

        suspend fun withSuccessfulCreateConnectionResponse(
            result: ConnectionDTO = stubConnectionOne,
            userId: NetworkUserId
        ): Arrangement {
            everySuspend {
                connectionApi.createConnection(userId)
            }.returns(NetworkResponse.Success(result, mapOf(), 200))

            return this
        }

        suspend fun withNotFoundGetConversationError(): Arrangement = apply {
            // TODO: use withUpdateOrInsertOneOnOneMemberFailure directly in the test once it is fully refactored
            withUpdateOrInsertOneOnOneMemberFailure(
                error = Exception("error"),
            )
        }

        suspend fun withErrorOnCreateConnectionResponse(userId: NetworkUserId): Arrangement {
            everySuspend {
                connectionApi.createConnection(userId)
            }.returns(NetworkResponse.Error(KaliumException.GenericError(RuntimeException("An error the server threw!"))))

            return this
        }

        suspend fun withErrorOnPersistingConnectionResponse(userId: NetworkUserId): Arrangement = apply {
            // TODO: use withUpdateOrInsertOneOnOneMemberFailure directly in the test once it is fully refactored
            withUpdateOrInsertOneOnOneMemberFailure(
                error = RuntimeException("An error occurred persisting the data"),
                member = { it.user == QualifiedIDEntity(userId.value, userId.domain) }
            )
        }

        suspend fun withSuccessfulUpdateConnectionStatusResponse(userId: NetworkUserId): Arrangement = apply {
            everySuspend {
                connectionApi.updateConnection(userId, any())
            }.returns(NetworkResponse.Success(stubConnectionOne, mapOf(), 200))

            withUpdateOrInsertOneOnOneMemberSuccess(
                member = { it.user == QualifiedIDEntity(userId.value, userId.domain) }
            )
        }

        suspend fun withErrorUpdatingConnectionStatusResponse(
            userId: NetworkUserId,
            exception: KaliumException = KaliumException.GenericError(RuntimeException("An error the server threw!"))
        ): Arrangement = apply {
            everySuspend {
                connectionApi.updateConnection(userId, any())
            }.returns(NetworkResponse.Error(exception))
        }

        suspend fun withUserConnectionInfo(
            result: NetworkResponse<ConnectionDTO>,
            userId: com.wire.kalium.network.api.model.UserId
        ) = apply {
            everySuspend {
                connectionApi.userConnectionInfo(userId)
            }.returns(result)
        }

        suspend fun withDeleteConnectionDataAndConversation(conversationId: QualifiedIDEntity): Arrangement = apply {
            everySuspend {
                connectionDAO.deleteConnectionDataAndConversation(conversationId)
            }.returns(Unit)
        }

        suspend fun withSuccessfulFetchSelfUserConnectionsResponse(): Arrangement {
            everySuspend { connectionApi.fetchSelfUserConnections(null) }
                .returns(
                    NetworkResponse.Success(
                        stubConnectionResponse,
                        mapOf(),
                        200
                    )
                )

            return this
        }

        suspend fun withGetConnection(connection: ConnectionEntity?): Arrangement = apply {
            everySuspend {
                connectionDAO.getConnection(any())
            }.returns(connection)
        }

        suspend fun withGetConnectionByUser(): Arrangement = apply {
            everySuspend {
                connectionDAO.getConnectionByUser(any())
            }.returns(connectionEntity)
        }

        fun arrange() = this to connectionRepository

        companion object {
            val stubConnectionOne = ConnectionDTO(
                conversationId = "conversationId1",
                from = "fromId",
                lastUpdate = Instant.UNIX_FIRST_DATE,
                qualifiedConversationId = ConversationId("conversationId1", "domain"),
                qualifiedToId = NetworkUserId("connectionId1", "domain"),
                status = ConnectionStateDTO.ACCEPTED,
                toId = "connectionId1"
            )
        }
    }
}
