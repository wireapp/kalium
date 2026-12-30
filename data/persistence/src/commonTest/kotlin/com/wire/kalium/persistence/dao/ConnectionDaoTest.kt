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

package com.wire.kalium.persistence.dao

import com.wire.kalium.persistence.BaseDatabaseTest
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import com.wire.kalium.persistence.utils.stubs.newConversationEntity
import com.wire.kalium.persistence.utils.stubs.newUserEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ConnectionDaoTest : BaseDatabaseTest() {

    private val connection1 = connectionEntity("1")
    private val connection2 = connectionEntity("2")

    lateinit var db: UserDatabaseBuilder
    private val selfUserId = UserIDEntity("selfValue", "selfDomain")

    @BeforeTest
    fun setUp() {
        deleteDatabase(selfUserId)
        db = createDatabase(selfUserId, encryptedDBSecret, true)
    }

    @Test
    fun connectionDeletionAlsoRemovesConversationAndPendingDelivery() = runTest {
        val conversation = newConversationEntity(connection1.qualifiedConversationId)
        db.conversationDAO.insertConversation(conversation)
        db.connectionDAO.insertConnection(connection1)
        db.pendingDeliveryConfirmationDAO.enqueue(conversation.id, "pending-message")

        db.connectionDAO.deleteConnectionDataAndConversation(conversation.id)

        assertEquals(null, db.connectionDAO.getConnection(conversation.id))
        assertEquals(null, db.conversationDAO.getConversationById(conversation.id))
        assertEquals(emptyList(), db.pendingDeliveryConfirmationDAO.getPendingAfter(0, 10))
    }

    @Test
    fun givenConnection_ThenConnectionCanBeInserted() = runTest {
        db.connectionDAO.insertConnection(connection1)
        val result = db.connectionDAO.getConnectionRequests().first()
        assertEquals(connection1, result[0])
    }

    @Test
    fun givenConnectionWithoutShouldNotifyFlag_ThenConnectionCanBeInsertedAndDefaultFlagIsUsed() = runTest {
        db.connectionDAO.insertConnection(connection1.copy(shouldNotify = null))
        val result = db.connectionDAO.getConnectionRequests().first()
        assertEquals(connection1, result[0])
    }

    @Test
    fun givenConnection_WhenInsertingAlreadyExistedConnection_ThenShouldNotifyStaysOldOne() = runTest {
        db.connectionDAO.insertConnection(connection1)
        db.connectionDAO.insertConnection(connection1.copy(shouldNotify = false))
        val result = db.connectionDAO.getConnectionRequests().first()
        assertEquals(connection1, result[0])
    }

    @Test
    fun givenConnection_WhenUpdateNotifyFlag_ThenItIsUpdated() = runTest {
        db.connectionDAO.insertConnection(connection1)
        db.connectionDAO.updateNotificationFlag(false, connection1.qualifiedToId)
        val result = db.connectionDAO.getConnectionRequests().first()
        assertEquals(false, result[0].shouldNotify)
    }

    @Test
    fun givenRequests_WhenOneUserIsAccepted_ThenTheUserAndOnlyTheirRequestAreAccepted() = runTest {
        val otherRequest = connection2.copy(qualifiedToId = QualifiedIDEntity("other", "wire.com"), toId = "other")
        db.connectionDAO.insertConnection(connection1)
        db.connectionDAO.insertConnection(otherRequest)

        db.connectionDAO.updateConnectionStatus(connection1.qualifiedToId, ConnectionEntity.State.ACCEPTED)

        assertEquals(listOf(otherRequest.qualifiedToId), db.connectionDAO.getConnectionRequests().first().map { it.qualifiedToId })
        assertEquals(ConnectionEntity.State.ACCEPTED, db.connectionDAO.getConnection(connection1.qualifiedConversationId)?.status)
        assertEquals(ConnectionEntity.State.ACCEPTED, db.userDAO.getUserDetailsByQualifiedID(connection1.qualifiedToId)?.connectionStatus)
    }

    @Test
    fun givenFewConnections_WhenUpdateNotifyFlagForAll_ThenItIsUpdated() = runTest {
        db.connectionDAO.insertConnection(connection1)
        db.connectionDAO.insertConnection(connection2)
        db.connectionDAO.setAllConnectionsAsNotified()
        val result = db.connectionDAO.getConnectionRequests().first()
        assertEquals(false, result[0].shouldNotify)
        assertEquals(false, result[1].shouldNotify)
    }

    @Test
    fun givenConnectionExists_WhenGettingConnection_ThenItIsReturned() = runTest {
        db.connectionDAO.insertConnection(connection1)
        val result = db.connectionDAO.getConnection(connection1.qualifiedConversationId)
        assertEquals(connection1, result)
    }

    @Test
    fun givenConnectionNotExists_WhenGettingConnection_ThenNullIsReturned() = runTest {
        val result = db.connectionDAO.getConnection(connection1.qualifiedConversationId)
        assertEquals(null, result)
    }

    @Test
    fun givenConnectionsWithEachUserType_WhenRetrievingConnections_ThenUserTypesAreUnchanged() = runTest {
        val users = UserTypeEntity.entries.map { newUserEntity(it.name).copy(userType = it) }
        users.forEach { user ->
            db.userDAO.upsertUser(user)
            db.connectionDAO.insertConnection(connectionEntity(user.id.value, user))
        }

        val result = db.connectionDAO.getConnectionRequests().first()

        assertEquals(users.size, result.size)
        assertEquals(users.associate { it.id to it.userType }, result.associate { it.qualifiedToId to it.otherUser?.userType })
    }

    companion object {
        private val OTHER_USER_ID = QualifiedIDEntity("me", "wire.com")

        private fun connectionEntity(id: String, otherUser: UserEntity? = null) = ConnectionEntity(
            conversationId = id,
            from = "from_string",
            lastUpdateDate = Instant.parse("2022-03-30T15:36:00.000Z"),
            qualifiedConversationId = QualifiedIDEntity(id, "wire.com"),
            qualifiedToId = otherUser?.id ?: OTHER_USER_ID,
            status = ConnectionEntity.State.PENDING,
            toId = (otherUser?.id ?: OTHER_USER_ID).value,
            shouldNotify = true,
            otherUser = otherUser
        )
    }
}
