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

import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import app.cash.turbine.test
import com.wire.kalium.persistence.BaseDatabaseTest
import com.wire.kalium.persistence.dao.asset.AssetDAO
import com.wire.kalium.persistence.dao.asset.AssetEntity
import com.wire.kalium.persistence.dao.call.CallDAO
import com.wire.kalium.persistence.dao.call.CallEntity
import com.wire.kalium.persistence.dao.client.ClientDAO
import com.wire.kalium.persistence.dao.client.InsertClientParam
import com.wire.kalium.persistence.dao.conversation.ConversationDAO
import com.wire.kalium.persistence.dao.conversation.ConversationDetailsWithEventsEntity
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import com.wire.kalium.persistence.dao.conversation.ConversationExtensions
import com.wire.kalium.persistence.dao.conversation.ConversationFilterEntity
import com.wire.kalium.persistence.dao.conversation.ConversationGuestLinkEntity
import com.wire.kalium.persistence.dao.conversation.ConversationViewEntity
import com.wire.kalium.persistence.dao.conversation.E2EIConversationClientInfoEntity
import com.wire.kalium.persistence.dao.conversation.EpochChangesDataEntity
import com.wire.kalium.persistence.dao.conversation.MLS_DEFAULT_LAST_KEY_MATERIAL_UPDATE_MILLI
import com.wire.kalium.persistence.dao.conversation.NameAndHandleEntity
import com.wire.kalium.persistence.dao.conversation.ProposalTimerEntity
import com.wire.kalium.persistence.dao.member.MemberDAO
import com.wire.kalium.persistence.dao.member.MemberEntity
import com.wire.kalium.persistence.dao.message.MessageDAO
import com.wire.kalium.persistence.dao.message.MessageEntity
import com.wire.kalium.persistence.dao.message.MessageEntityContent
import com.wire.kalium.persistence.dao.message.draft.MessageDraftDAO
import com.wire.kalium.persistence.dao.pendingaction.PendingActionDAO
import com.wire.kalium.persistence.dao.pendingaction.PendingActionEntity
import com.wire.kalium.persistence.dao.pendingaction.PendingActionType
import com.wire.kalium.persistence.dao.unread.UnreadEventTypeEntity
import com.wire.kalium.persistence.utils.IgnoreIOS
import com.wire.kalium.persistence.utils.stubs.newConversationEntity
import com.wire.kalium.persistence.utils.stubs.newDraftMessageEntity
import com.wire.kalium.persistence.utils.stubs.newRegularMessageEntity
import com.wire.kalium.persistence.utils.stubs.newSystemMessageEntity
import com.wire.kalium.persistence.utils.stubs.newUserEntity
import com.wire.kalium.util.DateTimeUtil
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.random.Random
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

@Suppress("LargeClass")
class ConversationDAOTest : BaseDatabaseTest() {

    private lateinit var conversationDAO: ConversationDAO
    private lateinit var clientDao: ClientDAO
    private lateinit var connectionDAO: ConnectionDAO
    private lateinit var messageDAO: MessageDAO
    private lateinit var messageDraftDAO: MessageDraftDAO
    private lateinit var userDAO: UserDAO
    private lateinit var teamDAO: TeamDAO
    private lateinit var memberDAO: MemberDAO
    private lateinit var assertDAO: AssetDAO
    private lateinit var callDAO: CallDAO
    private lateinit var pendingActionDAO: PendingActionDAO
    private val selfUserId = UserIDEntity("selfValue", "selfDomain")

    @BeforeTest
    fun setUp() {
        deleteDatabase(selfUserId)
        val db = createDatabase(selfUserId, encryptedDBSecret, enableWAL = true)
        conversationDAO = db.conversationDAO
        clientDao = db.clientDAO
        connectionDAO = db.connectionDAO
        messageDAO = db.messageDAO
        messageDraftDAO = db.messageDraftDAO
        userDAO = db.userDAO
        teamDAO = db.teamDAO
        memberDAO = db.memberDAO
        assertDAO = db.assetDAO
        callDAO = db.callDAO
        pendingActionDAO = db.pendingActionDAO
    }

    @Test
    fun givenDriveConversations_whenFetchingCellGroups_thenMeetingsAreExcluded() = runTest(dispatcher) {
        val conversations = insertDriveConversations()

        val result = conversationDAO.getCellGroupConversations()

        assertEquals(
            conversations.filter { it.type != ConversationEntity.Type.MEETING }.map { it.id }.toSet(),
            result.map { it.id }.toSet()
        )
    }

    @Test
    fun givenDriveConversations_whenFetchingPages_thenMeetingsDoNotConsumePageSlots() = runTest(dispatcher) {
        val conversations = insertDriveConversations()
        val expected = listOf(conversations[1], conversations[3], conversations[4], conversations[5]).map { it.id }

        val firstPage = conversationDAO.getCellGroupConversationsPaged(limit = 2, offset = 0)
        val secondPage = conversationDAO.getCellGroupConversationsPaged(limit = 2, offset = 2)
        val lastPage = conversationDAO.getCellGroupConversationsPaged(limit = 2, offset = 4)

        assertEquals(expected.take(2), firstPage.map { it.id })
        assertEquals(expected.drop(2), secondPage.map { it.id })
        assertTrue(lastPage.isEmpty())
    }

    @Test
    fun givenDriveConversations_whenSearchingCellGroups_thenMatchingMeetingsAreExcluded() = runTest(dispatcher) {
        val conversations = insertDriveConversations()

        val result = conversationDAO.getCellGroupConversationsPaged(limit = 10, offset = 0, query = "tEaM")

        assertEquals(listOf(conversations[1].id, conversations[3].id, conversations[4].id), result.map { it.id })
    }

    private suspend fun insertDriveConversations(): List<ConversationEntity> {
        val conversations = listOf(
            "Team A" to ConversationEntity.Type.MEETING,
            "Team B" to ConversationEntity.Type.GROUP,
            "Team C" to ConversationEntity.Type.MEETING,
            "Team D" to ConversationEntity.Type.CHANNEL,
            "Team E" to ConversationEntity.Type.GROUP,
            "Unrelated" to ConversationEntity.Type.GROUP,
        ).mapIndexed { index, (name, type) ->
            conversationEntity5.copy(
                id = QualifiedIDEntity("drive-$index", "test"),
                name = name,
                type = type,
                wireCell = "cell-$index",
            )
        }
        conversationDAO.insertConversations(conversations)
        return conversations
    }

    @Test
    fun givenConversationIsInserted_whenFetchingById_thenConversationIsReturned() = runTest(dispatcher) {
        conversationDAO.insertConversation(conversationEntity1)
        insertTeamUserAndMember(team, user1, conversationEntity1.id)
        val result = conversationDAO.getConversationDetailsById(conversationEntity1.id)
        assertEquals(conversationEntity1.toViewEntity(user1), result)
    }

    @Test
    fun givenConversationFlowPreviouslyObservedMissingValue_whenConversationInserted_thenGetConversationByIdShouldReadFreshValue() =
        runTest(dispatcher) {
            assertNull(conversationDAO.observeConversationById(conversationEntity1.id).first())

            conversationDAO.insertConversation(conversationEntity1)

            val result = conversationDAO.getConversationById(conversationEntity1.id)
            assertNotNull(result)
            assertEquals(conversationEntity1.id, result.id)
            assertEquals(conversationEntity1.name, result.name)
        }

    @Test
    fun givenConversationDetailsFlowPreviouslyObservedMissingValue_whenConversationInserted_thenGetConversationDetailsByIdShouldReadFreshValue() =
        runTest(dispatcher) {
            assertNull(conversationDAO.observeConversationDetailsById(conversationEntity1.id).first())

            conversationDAO.insertConversation(conversationEntity1)
            insertTeamUserAndMember(team, user1, conversationEntity1.id)

            val result = conversationDAO.getConversationDetailsById(conversationEntity1.id)
            assertEquals(conversationEntity1.toViewEntity(user1), result)
        }

    @Test
    fun givenListOfConversations_ThenMultipleConversationsCanBeInsertedAtOnce() = runTest(dispatcher) {
        conversationDAO.insertConversations(listOf(conversationEntity1, conversationEntity2))
        insertTeamUserAndMember(team, user1, conversationEntity1.id)
        insertTeamUserAndMember(team, user2, conversationEntity2.id)
        val result1 = conversationDAO.getConversationDetailsById(conversationEntity1.id)
        val result2 = conversationDAO.getConversationDetailsById(conversationEntity2.id)
        assertEquals(conversationEntity1.toViewEntity(user1), result1)
        assertEquals(conversationEntity2.toViewEntity(user2), result2)
    }

    @Test
    fun givenExistingConversation_ThenConversationCanBeDeleted() = runTest(dispatcher) {
        conversationDAO.insertConversation(conversationEntity1)
        val deleteResult = conversationDAO.deleteConversationByQualifiedID(conversationEntity1.id)
        val getResult = try {
            conversationDAO.getConversationDetailsById(conversationEntity1.id)
        } catch (npe: NullPointerException) {
            null
        }
        assertTrue(deleteResult)
        assertNull(getResult)
    }

    @Test
    fun givenExistingConversation_WhenReinserting_ThenGroupStateIsUpdated() = runTest(dispatcher) {
        conversationDAO.insertConversation(conversationEntity2)
        conversationDAO.insertConversation(
            conversationEntity2.copy(
                protocolInfo = mlsProtocolInfo1.copy(
                    groupState = ConversationEntity.GroupState.PENDING_JOIN
                )
            )
        )
        val result = conversationDAO.getConversationById(conversationEntity2.id)
        assertEquals(ConversationEntity.GroupState.PENDING_JOIN, (result?.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupState)
    }

    @Test
    fun givenExistingConversation_ThenConversationCanBeUpdated() = runTest(dispatcher) {
        conversationDAO.insertConversation(conversationEntity1)
        insertTeamUserAndMember(team, user1, conversationEntity1.id)
        val updatedConversation1Entity = conversationEntity1.copy(name = "Updated conversation1")
        conversationDAO.updateConversation(updatedConversation1Entity)
        val result = conversationDAO.getConversationDetailsById(conversationEntity1.id)
        assertEquals(updatedConversation1Entity.toViewEntity(user1), result)
    }

    @Test
    fun givenExistingConversation_ThenConversationCanBeRetrievedByGroupID() = runTest {
        conversationDAO.insertConversation(conversationEntity2)
        insertTeamUserAndMember(team, user2, conversationEntity2.id)
        val result = conversationDAO.getConversationByGroupID(
            (conversationEntity2.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId
        )
        assertEquals(conversationEntity2, result)
    }

    @Test
    fun givenExistingMixedConversation_ThenConversationIdCanBeRetrievedByGroupID() = runTest {
        conversationDAO.insertConversation(conversationEntity6)
        insertTeamUserAndMember(team, user2, conversationEntity6.id)
        val result =
            conversationDAO.getConversationIdByGroupID((conversationEntity6.protocolInfo as ConversationEntity.ProtocolInfo.Mixed).groupId)
        assertEquals(conversationEntity6.id, result)
    }

    @Test
    fun givenExistingMLSConversation_ThenConversationIdCanBeRetrievedByGroupID() = runTest {
        conversationDAO.insertConversation(conversationEntity2)
        insertTeamUserAndMember(team, user2, conversationEntity2.id)
        val result =
            conversationDAO.getConversationIdByGroupID((conversationEntity2.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId)
        assertEquals(conversationEntity2.id, result)
    }

    @Test
    fun givenExistingMixedConversation_ThenConversationCanBeRetrievedByGroupState() = runTest {
        conversationDAO.insertConversation(conversationEntity6)
        conversationDAO.insertConversation(conversationEntity3)
        insertTeamUserAndMember(team, user2, conversationEntity6.id)
        val result =
            conversationDAO.getConversationsByGroupState(ConversationEntity.GroupState.ESTABLISHED)
        assertEquals(listOf(conversationEntity6), result)
    }

    @Test
    fun givenExistingGroupConversations_WhenGetConversationIds_ThenAllGroupTypesWithGivenProtocolAreReturned() = runTest {
        val channel = conversationEntity5.copy(
            id = QualifiedIDEntity("channel", "test"),
            type = ConversationEntity.Type.CHANNEL
        )
        val meeting = conversationEntity5.copy(
            id = QualifiedIDEntity("meeting", "test"),
            type = ConversationEntity.Type.MEETING
        )
        conversationDAO.insertConversation(conversationEntity4)
        conversationDAO.insertConversation(conversationEntity5)
        conversationDAO.insertConversation(channel)
        conversationDAO.insertConversation(meeting)
        insertTeamUserAndMember(team, user2, conversationEntity5.id)
        val result =
            conversationDAO.getConversationIds(ConversationEntity.Type.GROUP, ConversationEntity.Protocol.PROTEUS)
        assertEquals(setOf(conversationEntity5.id, channel.id, meeting.id), result.toSet())
    }

    @Test
    fun givenExistingConversations_WhenGetConversationIds_ThenConversationsWithGivenTeamIdIsReturned() = runTest {
        conversationDAO.insertConversation(conversationEntity1)
        conversationDAO.insertConversation(conversationEntity4)
        conversationDAO.insertConversation(conversationEntity5)
        insertTeamUserAndMember(team, user2, conversationEntity5.id)

        val result =
            conversationDAO.getConversationIds(ConversationEntity.Type.GROUP, ConversationEntity.Protocol.PROTEUS, teamId)

        assertEquals(listOf(conversationEntity5.id), result)
    }

    @Test
    fun givenExistingConversations_WhenGetConversationIdsWithoutTeamId_ThenConversationsWithAllTeamIdsAreReturned() = runTest {
        conversationDAO.insertConversation(conversationEntity4.copy(protocolInfo = ConversationEntity.ProtocolInfo.Proteus))
        conversationDAO.insertConversation(conversationEntity5.copy(teamId = null))
        insertTeamUserAndMember(team, user2, conversationEntity5.id)

        val result =
            conversationDAO.getConversationIds(ConversationEntity.Type.GROUP, ConversationEntity.Protocol.PROTEUS)

        assertEquals(setOf(conversationEntity4.id, conversationEntity5.id), result.toSet())
    }

    @Test
    fun givenExistingConversations_WhenGetConversationIds_ThenConversationsWithGivenTypeIsReturned() = runTest {
        conversationDAO.insertConversation(conversationEntity1.copy(type = ConversationEntity.Type.SELF))
        conversationDAO.insertConversation(conversationEntity5.copy(type = ConversationEntity.Type.ONE_ON_ONE))
        insertTeamUserAndMember(team, user2, conversationEntity5.id)
        val result =
            conversationDAO.getConversationIds(ConversationEntity.Type.SELF, ConversationEntity.Protocol.PROTEUS)
        assertEquals(listOf(conversationEntity1.id), result)
    }

    @Test
    fun givenExistingMLSConversation_ThenConversationCanBeRetrievedByGroupState() = runTest {
        conversationDAO.insertConversation(conversationEntity2)
        conversationDAO.insertConversation(conversationEntity3)
        insertTeamUserAndMember(team, user2, conversationEntity2.id)
        val result =
            conversationDAO.getConversationsByGroupState(ConversationEntity.GroupState.ESTABLISHED)
        assertEquals(listOf(conversationEntity2), result)
    }

    @Test
    fun givenAllMembersAreMlsCapable_WhenGetTeamConversationIdsReadyToBeFinalised_ThenConversationIsReturned() = runTest {
        val allProtocols = setOf(SupportedProtocolEntity.PROTEUS, SupportedProtocolEntity.MLS)
        val selfUser = user1.copy(id = selfUserId, supportedProtocols = allProtocols)
        userDAO.upsertUser(selfUser)

        conversationDAO.insertConversation(conversationEntity6)
        insertTeamUserAndMember(team, user2.copy(supportedProtocols = allProtocols), conversationEntity6.id)
        insertTeamUserAndMember(team, user3.copy(supportedProtocols = allProtocols), conversationEntity6.id)

        val result = conversationDAO.getTeamConversationIdsReadyToCompleteMigration(teamId)

        assertEquals(listOf(conversationEntity6.id), result)
    }

    @Test
    fun givenOnlySomeMembersAreMlsCapable_WhenGetTeamConversationIdsReadyToBeFinalised_ThenConversationIsNotReturned() = runTest {
        val allProtocols = setOf(SupportedProtocolEntity.PROTEUS, SupportedProtocolEntity.MLS)
        val selfUser = user1.copy(id = selfUserId, supportedProtocols = allProtocols)
        userDAO.upsertUser(selfUser)

        conversationDAO.insertConversation(conversationEntity5)
        insertTeamUserAndMember(team, user2.copy(supportedProtocols = allProtocols), conversationEntity5.id)
        insertTeamUserAndMember(team, user3.copy(supportedProtocols = setOf(SupportedProtocolEntity.PROTEUS)), conversationEntity5.id)

        val result = conversationDAO.getTeamConversationIdsReadyToCompleteMigration(teamId)

        assertTrue(result.isEmpty())
    }

    @Test
    fun givenExistingConversation_ThenConversationGroupStateCanBeUpdated() = runTest(dispatcher) {
        conversationDAO.insertConversation(
            conversationEntity3.copy(
                protocolInfo = ConversationEntity.ProtocolInfo.MLS(
                    groupId = (conversationEntity3.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId,
                    groupState = ConversationEntity.GroupState.ESTABLISHED,
                    epoch = 123UL,
                    cipherSuite = ConversationEntity.CipherSuite.MLS_256_DHKEMP521_AES256GCM_SHA512_P521,
                    keyingMaterialLastUpdate = Instant.DISTANT_PAST
                )
            )
        )

        conversationDAO.updateConversationGroupState(
            ConversationEntity.GroupState.PENDING_WELCOME_MESSAGE,
            conversationEntity3.protocolInfo.groupId
        )
        val result = conversationDAO.getConversationDetailsById(conversationEntity3.id)
        assertEquals(
            ConversationEntity.GroupState.PENDING_WELCOME_MESSAGE,
            (result?.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupState
        )
    }

    @Test
    fun givenExistingConversation_ThenConversationGroupStateCanBeUpdatedByConversationId() = runTest(dispatcher) {
        conversationDAO.insertConversation(
            conversationEntity3.copy(
                protocolInfo = ConversationEntity.ProtocolInfo.MLS(
                    groupId = (conversationEntity3.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId,
                    groupState = ConversationEntity.GroupState.ESTABLISHED,
                    epoch = 123UL,
                    cipherSuite = ConversationEntity.CipherSuite.MLS_256_DHKEMP521_AES256GCM_SHA512_P521,
                    keyingMaterialLastUpdate = Instant.DISTANT_PAST
                )
            )
        )

        conversationDAO.updateConversationGroupStateByConversationId(
            ConversationEntity.GroupState.PENDING_WELCOME_MESSAGE,
            conversationEntity3.id
        )
        val result = conversationDAO.getConversationDetailsById(conversationEntity3.id)
        assertEquals(
            ConversationEntity.GroupState.PENDING_WELCOME_MESSAGE,
            (result?.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupState
        )
    }

    @Test
    fun givenExistingConversation_ThenConversationGroupStateCanBeUpdatedToEstablished() = runTest(dispatcher) {
        conversationDAO.insertConversation(
            conversationEntity3.copy(
                protocolInfo = ConversationEntity.ProtocolInfo.MLS(
                    groupId = (conversationEntity3.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId,
                    groupState = ConversationEntity.GroupState.ESTABLISHED,
                    epoch = 123UL,
                    cipherSuite = ConversationEntity.CipherSuite.MLS_256_DHKEMP521_AES256GCM_SHA512_P521,
                    keyingMaterialLastUpdate = Instant.DISTANT_PAST
                )
            )
        )
        conversationDAO.updateMlsGroupStateAndCipherSuite(
            ConversationEntity.GroupState.PENDING_WELCOME_MESSAGE,
            ConversationEntity.CipherSuite.MLS_256_DHKEMP521_AES256GCM_SHA512_P521,
            conversationEntity3.protocolInfo.groupId,
        )
        val result = conversationDAO.getConversationDetailsById(conversationEntity3.id)
        assertEquals(
            ConversationEntity.GroupState.PENDING_WELCOME_MESSAGE,
            (result?.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupState
        )
        assertEquals(
            ConversationEntity.CipherSuite.MLS_256_DHKEMP521_AES256GCM_SHA512_P521,
            result.protocolInfo.cipherSuite
        )
    }

    @Test
    fun givenExistingConversation_ThenConversationIsUpdatedOnInsert() = runTest(dispatcher) {
        conversationDAO.insertConversation(conversationEntity1)
        insertTeamUserAndMember(team, user1, conversationEntity1.id)
        val updatedConversation1Entity = conversationEntity1.copy(name = "Updated conversation1")
        conversationDAO.insertConversation(updatedConversation1Entity)
        val result = conversationDAO.getConversationDetailsById(conversationEntity1.id)
        assertEquals(updatedConversation1Entity.toViewEntity(user1), result)
    }

    @Test
    fun givenAnExistingConversation_WhenUpdatingTheMutingStatus_ThenConversationShouldBeUpdated() = runTest(dispatcher) {
        conversationDAO.insertConversation(conversationEntity3)
        conversationDAO.updateConversationMutedStatus(
            conversationId = conversationEntity3.id,
            mutedStatus = ConversationEntity.MutedStatus.ONLY_MENTIONS_AND_REPLIES_ALLOWED,
            mutedStatusTimestamp = Instant.fromEpochMilliseconds(1649702788L)
        )

        val result = conversationDAO.getConversationDetailsById(conversationEntity3.id)

        assertEquals(ConversationEntity.MutedStatus.ONLY_MENTIONS_AND_REPLIES_ALLOWED, result?.mutedStatus)
    }

    @Test
    @IgnoreIOS
    fun givenConversation_whenInsertingStoredConversation_thenLastChangesTimeIsNotChanged() = runTest(dispatcher) {
        val convStored = conversationEntity1.copy(
            lastNotificationDate = Instant.parse("2022-04-30T15:36:00.000Z"),
            lastModifiedDate = Instant.parse("2022-03-30T15:36:00.000Z"),
            name = "old name"
        )
        val convAfterSync = conversationEntity1.copy(
            lastNotificationDate = Instant.parse("2023-04-30T15:36:00.000Z"),
            lastModifiedDate = Instant.parse("2023-03-30T15:36:00.000Z"),
            name = "new name"
        )

        val expected = convAfterSync.copy(
            lastModifiedDate = Instant.parse("2022-03-30T15:36:00.000Z"),
            lastNotificationDate = Instant.parse("2022-04-30T15:36:00.000Z")
        )
        conversationDAO.insertConversation(convStored)
        insertTeamUserAndMember(team, user1, convStored.id)
        conversationDAO.insertConversation(convAfterSync)

        val actual = conversationDAO.getConversationDetailsById(convAfterSync.id)
        assertEquals(expected.toViewEntity(user1), actual)
    }

    @Test
    fun givenConversation_whenUpdatingAccessInfo_thenItsUpdated() = runTest(dispatcher) {
        val convStored = conversationEntity1.copy(
            accessRole = listOf(ConversationEntity.AccessRole.TEAM_MEMBER), access = listOf(ConversationEntity.Access.INVITE)
        )
        val newAccessRole = listOf(
            ConversationEntity.AccessRole.TEAM_MEMBER,
            ConversationEntity.AccessRole.NON_TEAM_MEMBER,
            ConversationEntity.AccessRole.SERVICE
        )
        val newAccess = listOf(ConversationEntity.Access.INVITE, ConversationEntity.Access.CODE)
        val expected = convStored.copy(access = newAccess, accessRole = newAccessRole)
        conversationDAO.insertConversation(convStored)
        insertTeamUserAndMember(team, user1, conversationEntity1.id)

        conversationDAO.updateAccess(convStored.id, newAccess, newAccessRole)

        conversationDAO.getConversationDetailsById(convStored.id).also { actual ->
            assertEquals(expected.toViewEntity(user1), actual)
        }

    }

    @Test
    fun givenOlderTargetAndNewerSources_whenUpdatingModifiedDateToMaxOfSources_thenTargetDateIsUpdatedToSourceMax() =
        runTest(dispatcher) {
            val targetId = QualifiedIDEntity("target", "wire.com")
            val sourceId1 = QualifiedIDEntity("source1", "wire.com")
            val sourceId2 = QualifiedIDEntity("source2", "wire.com")

            conversationDAO.insertConversation(
                newConversationEntity(
                    id = targetId,
                    lastModified = Instant.fromEpochMilliseconds(10)
                )
            )
            conversationDAO.insertConversation(
                newConversationEntity(
                    id = sourceId1,
                    lastModified = Instant.fromEpochMilliseconds(20)
                )
            )
            conversationDAO.insertConversation(
                newConversationEntity(
                    id = sourceId2,
                    lastModified = Instant.fromEpochMilliseconds(30)
                )
            )

            conversationDAO.updateConversationModifiedDateToMaxOfSources(
                targetId = targetId,
                sourceIds = listOf(sourceId1, sourceId2)
            )

            val updatedTarget = conversationDAO.getConversationById(targetId)

            assertNotNull(updatedTarget)
            assertEquals(Instant.fromEpochMilliseconds(30), updatedTarget.lastModifiedDate)
        }

    @Test
    fun givenNewerTargetAndOlderSources_whenUpdatingModifiedDateToMaxOfSources_thenTargetDateIsNotDecreased() =
        runTest(dispatcher) {
            val targetId = QualifiedIDEntity("target", "wire.com")
            val sourceId1 = QualifiedIDEntity("source1", "wire.com")
            val sourceId2 = QualifiedIDEntity("source2", "wire.com")

            conversationDAO.insertConversation(
                newConversationEntity(
                    id = targetId,
                    lastModified = Instant.fromEpochMilliseconds(30)
                )
            )
            conversationDAO.insertConversation(
                newConversationEntity(
                    id = sourceId1,
                    lastModified = Instant.fromEpochMilliseconds(1)
                )
            )
            conversationDAO.insertConversation(
                newConversationEntity(
                    id = sourceId2,
                    lastModified = Instant.fromEpochMilliseconds(2)
                )
            )

            conversationDAO.updateConversationModifiedDateToMaxOfSources(
                targetId = targetId,
                sourceIds = listOf(sourceId1, sourceId2)
            )

            val updatedTarget = conversationDAO.getConversationById(targetId)

            assertNotNull(updatedTarget)
            assertEquals(Instant.fromEpochMilliseconds(30), updatedTarget.lastModifiedDate)
        }

    @Test
    fun givenExistingConversation_whenUpdatingTheConversationLastReadDate_ThenTheConversationHasTheDate() = runTest(dispatcher) {
        // given
        val expectedLastReadDate = Instant.fromEpochMilliseconds(1648654560000)

        conversationDAO.insertConversation(conversationEntity3)

        // when
        conversationDAO.updateConversationReadDate(conversationEntity3.id, expectedLastReadDate)

        // then
        val actual = conversationDAO.getConversationDetailsById(conversationEntity3.id)

        assertNotNull(actual)
        assertEquals(expectedLastReadDate, actual.lastReadDate)
        assertEquals(expectedLastReadDate, conversationDAO.getConversationLastReadDate(conversationEntity3.id))
    }

    @Test
    fun givenExistingConversation_whenUpdatingTheConversationSeenDate_thenEmitTheNewConversationStateWithTheUpdatedSeenDate() =
        runTest(dispatcher) {
            // given
            val expectedConversationSeenDate = Instant.fromEpochMilliseconds(1648654560000)

            teamDAO.insertTeam(team)
            launch {
                // when
                conversationDAO.observeConversationDetailsById(conversationEntity3.id).test {
                    // then
                    val initialConversation = awaitItem()

                    assertTrue(initialConversation == null)

                    conversationDAO.insertConversation(conversationEntity3)

                    val conversationAfterInsert = awaitItem()

                    assertTrue(conversationAfterInsert != null)

                    conversationDAO.updateConversationReadDate(conversationEntity3.id, expectedConversationSeenDate)

                    val conversationAfterUpdate = awaitItem()

                    assertTrue(conversationAfterUpdate != null)
                    assertEquals(conversationAfterUpdate.lastReadDate, expectedConversationSeenDate)
                }
            }.join()
        }

    @Test
    fun givenConversationsHaveLastReadDateBeforeModified_whenGettingUnReadConversationCount_ThenReturnTheExpectedCount() = runTest {
        // given
        conversationDAO.insertConversation(
            newConversationEntity(
                id = QualifiedIDEntity("1", "someDomain"),
                lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
                lastModified = Instant.parse("2000-01-01T12:30:00.000Z")
            )
        )
        conversationDAO.insertConversation(
            newConversationEntity(
                id = QualifiedIDEntity("2", "someDomain"),
                lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
                lastModified = Instant.parse("2000-01-01T12:30:00.000Z")
            )
        )
        conversationDAO.insertConversation(
            newConversationEntity(
                id = QualifiedIDEntity("3", "someDomain"),
                lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
                lastModified = Instant.parse("2000-01-01T12:30:00.000Z")
            )
        )
        conversationDAO.insertConversation(
            newConversationEntity(
                id = QualifiedIDEntity("3", "someDomain"),
                lastReadDate = Instant.parse("2000-01-01T12:30:00.000Z"),
                lastModified = Instant.parse("2000-01-01T12:00:00.000Z")
            )
        )

    }

    @Test
    fun givenNewValue_whenUpdatingProtocol_thenItsUpdatedAndReportedAsChanged() = runTest(dispatcher) {
        val conversation = conversationEntity5.copy(receiptMode = ConversationEntity.ReceiptMode.ENABLED)
        val groupId = "groupId"
        val updatedCipherSuite = ConversationEntity.CipherSuite.MLS_256_DHKEMP521_AES256GCM_SHA512_P521
        val updatedProtocol = ConversationEntity.Protocol.MLS

        conversationDAO.insertConversation(conversation)
        val changed =
            conversationDAO.updateConversationProtocolAndCipherSuite(conversation.id, groupId, updatedProtocol, updatedCipherSuite)

        assertTrue(changed)
        assertEquals(conversationDAO.getConversationDetailsById(conversation.id)?.protocol, updatedProtocol)
        assertEquals(conversationDAO.getConversationDetailsById(conversation.id)?.mlsGroupId, groupId)
        assertEquals(conversationDAO.getConversationDetailsById(conversation.id)?.mlsCipherSuite, updatedCipherSuite)
        assertEquals(
            ConversationEntity.ReceiptMode.DISABLED,
            conversationDAO.getConversationDetailsById(conversation.id)?.receiptMode
        )
    }

    @Test
    fun givenReadReceiptsEnabled_whenUpdatingProtocolToMixed_thenReadReceiptsRemainEnabled() = runTest(dispatcher) {
        val conversation = conversationEntity5.copy(receiptMode = ConversationEntity.ReceiptMode.ENABLED)

        conversationDAO.insertConversation(conversation)
        conversationDAO.updateConversationProtocolAndCipherSuite(
            conversation.id,
            groupID = "groupId",
            protocol = ConversationEntity.Protocol.MIXED,
            cipherSuite = ConversationEntity.CipherSuite.UNKNOWN
        )

        assertEquals(
            ConversationEntity.ReceiptMode.ENABLED,
            conversationDAO.getConversationDetailsById(conversation.id)?.receiptMode
        )
    }

    @Test
    fun givenOneOnOneConversation_whenUpdatingProtocolToMLS_thenReadReceiptsRemainEnabled() = runTest(dispatcher) {
        val conversation = conversationEntity5.copy(
            type = ConversationEntity.Type.ONE_ON_ONE,
            receiptMode = ConversationEntity.ReceiptMode.ENABLED
        )

        conversationDAO.insertConversation(conversation)
        conversationDAO.updateConversationProtocolAndCipherSuite(
            conversation.id,
            groupID = "groupId",
            protocol = ConversationEntity.Protocol.MLS,
            cipherSuite = ConversationEntity.CipherSuite.MLS_256_DHKEMP521_AES256GCM_SHA512_P521
        )

        assertEquals(
            ConversationEntity.ReceiptMode.ENABLED,
            conversationDAO.getConversationDetailsById(conversation.id)?.receiptMode
        )
    }

    @Test
    fun givenSameValue_whenUpdatingProtocol_thenItsReportedAsUnchanged() = runTest {
        val conversation = conversationEntity5
        val updatedProtocol = ConversationEntity.Protocol.PROTEUS

        conversationDAO.insertConversation(conversation)
        val changed = conversationDAO.updateConversationProtocolAndCipherSuite(
            conversation.id,
            null,
            updatedProtocol,
            cipherSuite = ConversationEntity.CipherSuite.UNKNOWN
        )

        assertFalse(changed)
    }

    @Test
    fun givenMLSConversation_whenUpdatingKeyingMaterialLastUpdate_thenItsUpdated() = runTest {
        // given
        val conversation = conversationEntity2
        val conversationProtocolInfo = conversation.protocolInfo as ConversationEntity.ProtocolInfo.MLS
        val newUpdate = Instant.parse("2023-03-30T15:36:00.000Z")
        val expected =
            conversationProtocolInfo.copy(keyingMaterialLastUpdate = newUpdate)
        conversationDAO.insertConversation(conversationEntity2)
        // when
        conversationDAO.updateKeyingMaterial(conversationProtocolInfo.groupId, newUpdate)
        // then
        assertEquals(expected, conversationDAO.getConversationByGroupID(conversationProtocolInfo.groupId)?.protocolInfo)
    }

    @Test
    fun givenListMLSConversationsWithUpdateTime_whenPartOfThemNeedUpdate_thenGetConversationsByKeyingMaterialUpdateReturnsCorrectGroups() =
        runTest {
            // given
            // established updated group
            val updatedConversation = conversationEntity2
            val updatedDate = Instant.DISTANT_FUTURE
            val updatedGroupId = (updatedConversation.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId
            teamDAO.insertTeam(team)
            conversationDAO.insertConversation(updatedConversation)
            conversationDAO.updateKeyingMaterial(updatedGroupId, updatedDate)

            // pending outdated group
            val outDatedConversation1 = conversationEntity3
            val outdatedDate1 = Instant.DISTANT_PAST
            val outdatedGroupId1 = (outDatedConversation1.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId
            conversationDAO.insertConversation(outDatedConversation1)
            conversationDAO.updateKeyingMaterial(outdatedGroupId1, outdatedDate1)

            // established outdated group
            val outDatedConversation2 = conversationEntity4
            val outdatedDate2 = Instant.DISTANT_PAST
            val outdatedGroupId2 = (outDatedConversation2.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId
            conversationDAO.insertConversation(outDatedConversation2)
            insertSelfMember(outDatedConversation2.id)
            conversationDAO.updateKeyingMaterial(outdatedGroupId2, outdatedDate2)

            // then
            assertEquals(listOf(outdatedGroupId2), conversationDAO.getConversationsByKeyingMaterialUpdate(90.days))
        }

    @Test
    fun givenMLSConversationNeedsKeyingMaterialUpdateButSelfUserIsNotMember_whenGettingConversationsByKeyingMaterialUpdate_thenItIsNotReturned() =
        runTest {
            // given
            val conversation = conversationEntity4
            val groupId = (conversation.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId
            conversationDAO.insertConversation(conversation)
            conversationDAO.updateKeyingMaterial(groupId, Instant.DISTANT_PAST)

            // then
            assertEquals(emptyList(), conversationDAO.getConversationsByKeyingMaterialUpdate(90.days))
        }

    @Test
    fun givenDeletedMLSConversationNeedsKeyingMaterialUpdateAndSelfUserIsMember_whenGettingConversationsByKeyingMaterialUpdate_thenItIsNotReturned() =
        runTest {
            // given
            val conversation = conversationEntity4
            val groupId = (conversation.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId
            conversationDAO.insertConversation(conversation)
            insertSelfMember(conversation.id)
            conversationDAO.setConversationDeletedLocally(conversation.id, true)
            conversationDAO.updateKeyingMaterial(groupId, Instant.DISTANT_PAST)

            // then
            assertEquals(emptyList(), conversationDAO.getConversationsByKeyingMaterialUpdate(90.days))
        }

    @Test
    fun givenConversationWithMessages_whenDeletingAll_ThenTheConversationHasNoMessages() =
        runTest {
            // given
            val conversation = conversationEntity1

            teamDAO.insertTeam(team)
            conversationDAO.insertConversation(conversation)
            userDAO.upsertUser(user1)

            val messages = buildList {
                repeat(10) {
                    add(
                        newRegularMessageEntity(
                            id = it.toString(),
                            conversationId = conversation.id,
                            senderUserId = user1.id,
                        )
                    )
                }
                add(
                    newRegularMessageEntity(
                        content = MessageEntityContent.Asset(
                            assetSizeInBytes = 123L,
                            assetName = "assetName",
                            assetMimeType = "assetMimeType",
                            assetOtrKey = ByteArray(32),
                            assetSha256Key = ByteArray(32),
                            assetId = "assetId",
                            assetEncryptionAlgorithm = "assetEncryptionAlgorithm"
                        ),
                        id = "11",
                        conversationId = conversation.id,
                        senderUserId = user1.id,
                        visibility = MessageEntity.Visibility.VISIBLE
                    )
                )
            }

            assertDAO.insertAsset(
                AssetEntity(
                    key = "assetId",
                    dataSize = 123,
                    dataPath = "dataPath",
                    domain = "domain",
                    downloadedDate = null
                )
            )

            messageDAO.insertOrIgnoreMessages(messages)

            // File cleanup must retain every reference until deletion succeeds.
            assertDAO.deleteMessageFiles(conversation.id, null) { }
            conversationDAO.clearContent(conversation.id)

            // then
            messageDAO.getMessagesByConversationAndVisibility(
                conversation.id,
                100,
                0,
                listOf(MessageEntity.Visibility.VISIBLE)
            ).first().also { result ->
                assertTrue(result.isEmpty())
            }

            assertDAO.getAssetByKey("assetId").first().also { result ->
                assertNull(result)
            }
        }

    @Test
    fun adminlessReminderLifecyclePreservesFirstTimestampUntilHardDeletion() = runTest(dispatcher) {
        val conversation = newConversationEntity("adminless")
        val user = newUserEntity("adminless")
        val message = newRegularMessageEntity(conversationId = conversation.id, senderUserId = user.id)
        val firstTimestamp = Instant.parse("2026-08-30T12:00:00Z")
        conversationDAO.insertConversation(conversation)
        userDAO.upsertUser(user)
        messageDAO.insertOrIgnoreMessage(message)

        conversationDAO.observeConversationDetailsById(conversation.id).test {
            assertNull(awaitItem()?.adminlessGroupDeletionTimestamp)
            conversationDAO.insertAdminlessGroupDelete(conversation.id, firstTimestamp)
            assertEquals(firstTimestamp, awaitItem()?.adminlessGroupDeletionTimestamp)
            cancelAndIgnoreRemainingEvents()
        }

        conversationDAO.insertAdminlessGroupDelete(conversation.id, Instant.parse("2026-09-01T12:00:00Z"))
        assertEquals(firstTimestamp, conversationDAO.getConversationDetailsById(conversation.id)?.adminlessGroupDeletionTimestamp)

        conversationDAO.clearContent(conversation.id)
        assertNull(messageDAO.getMessageById(message.id, conversation.id))
        assertEquals(firstTimestamp, conversationDAO.getConversationDetailsById(conversation.id)?.adminlessGroupDeletionTimestamp)

        conversationDAO.deleteConversationByQualifiedID(conversation.id)
        conversationDAO.insertConversation(conversation)
        assertNull(conversationDAO.getConversationDetailsById(conversation.id)?.adminlessGroupDeletionTimestamp)
    }
// Mateusz : This test is failing because of some weird issue, I do not want to block this feature
// Therefore I will comment it, I am in very unstable and low bandwith internet now and to run test
// I need new version of xCode which will take me ages to download untill I am home from the trip
//     @Test
//     fun givenAConversationHasAssets_whenGettingConversationAssets_ThenReturnThoseAssets() =
//         runTest {
//             // given
//             val conversation = conversationEntity1
//
//             conversationDAO.insertConversation(conversation)
//             userDAO.insertUser(user1)
//
//             val messages = listOf(
//                 newRegularMessageEntity(
//                     id = 1.toString(),
//                     content = MessageEntityContent.Asset(
//                         assetSizeInBytes = 0,
//                         assetName = null,
//                         assetMimeType = "",
//                         assetDownloadStatus = null,
//                         assetOtrKey = byteArrayOf(),
//                         assetSha256Key = byteArrayOf(),
//                         assetId = "",
//                         assetToken = null,
//                         assetDomain = null,
//                         assetEncryptionAlgorithm = null,
//                         assetWidth = null,
//                         assetHeight = null,
//                         assetDurationMs = null,
//                         assetNormalizedLoudness = null
//                     ),
//                     conversationId = conversation.id,
//                     senderUserId = user1.id,
//                 ),
//                 newRegularMessageEntity(
//                     id = 2.toString(),
//                     content = MessageEntityContent.Asset(
//                         assetSizeInBytes = 0,
//                         assetName = null,
//                         assetMimeType = "",
//                         assetDownloadStatus = null,
//                         assetOtrKey = byteArrayOf(),
//                         assetSha256Key = byteArrayOf(),
//                         assetId = "",
//                         assetToken = null,
//                         assetDomain = null,
//                         assetEncryptionAlgorithm = null,
//                         assetWidth = null,
//                         assetHeight = null,
//                         assetDurationMs = null,
//                         assetNormalizedLoudness = null
//                     ),
//                     conversationId = conversation.id,
//                     senderUserId = user1.id,
//                 )
//             )
//
//             messageDAO.insertMessages(messages)
//             // when
//             val result = messageDAO.getConversationMessagesByContentType(conversation.id, MessageEntity.ContentType.ASSET)
//
//             // then
//             assertEquals(result.size, messages.size)
//         }

    @Test
    fun givenConversation_whenUpdatingProposalTimer_thenItIsUpdated() = runTest {
        // given
        conversationDAO.insertConversation(conversationEntity2)
        insertSelfMember(conversationEntity2.id)

        // when
        conversationDAO.setProposalTimer(proposalTimer2)

        // then
        assertEquals(listOf(proposalTimer2), conversationDAO.getProposalTimers().first())
    }

    @Test
    fun givenConversationWithExistingProposalTimer_whenUpdatingProposalTimer_thenItIsNotUpdated() = runTest {
        // given
        val initialFiringDate = Instant.DISTANT_FUTURE
        val updatedFiringDate = Instant.DISTANT_PAST
        val groupID = (conversationEntity2.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId
        conversationDAO.insertConversation(conversationEntity2)
        insertSelfMember(conversationEntity2.id)
        conversationDAO.setProposalTimer(ProposalTimerEntity(groupID, initialFiringDate))

        // when
        conversationDAO.setProposalTimer(ProposalTimerEntity(groupID, updatedFiringDate))

        // then
        assertEquals(initialFiringDate, conversationDAO.getProposalTimers().first()[0].firingDate)
    }

    @Test
    fun givenConversationWithExistingProposalTimer_whenClearingProposalTimer_thenItIsUpdated() = runTest {
        // given
        conversationDAO.insertConversation(conversationEntity2)
        insertSelfMember(conversationEntity2.id)
        conversationDAO.setProposalTimer(proposalTimer2)

        // when
        conversationDAO.clearProposalTimer(proposalTimer2.groupID)

        // then
        assertEquals(emptyList(), conversationDAO.getProposalTimers().first())
    }

    @Test
    fun givenConversationsWithExistingProposalTimer_whenGettingProposalTimers_thenAllTimersAreReturned() = runTest {
        // given
        conversationDAO.insertConversation(conversationEntity1)
        conversationDAO.insertConversation(conversationEntity2)
        conversationDAO.insertConversation(conversationEntity3)
        insertSelfMember(conversationEntity2.id)
        insertSelfMember(conversationEntity3.id)
        conversationDAO.setProposalTimer(proposalTimer2)
        conversationDAO.setProposalTimer(proposalTimer3)

        // then
        assertEquals(listOf(proposalTimer2, proposalTimer3), conversationDAO.getProposalTimers().first())
    }

    @Test
    fun givenConversationWithProposalTimerButSelfUserIsNotMember_whenGettingProposalTimers_thenItIsNotReturned() = runTest {
        // given
        conversationDAO.insertConversation(conversationEntity2)
        conversationDAO.setProposalTimer(proposalTimer2)

        // then
        assertEquals(emptyList(), conversationDAO.getProposalTimers().first())
    }

    @Test
    fun givenDeletedConversationWithProposalTimerAndSelfUserIsMember_whenGettingProposalTimers_thenItIsNotReturned() = runTest {
        // given
        conversationDAO.insertConversation(conversationEntity2)
        insertSelfMember(conversationEntity2.id)
        conversationDAO.setProposalTimer(proposalTimer2)
        conversationDAO.setConversationDeletedLocally(conversationEntity2.id, true)

        // then
        assertEquals(emptyList(), conversationDAO.getProposalTimers().first())
    }

    @Test
    fun givenSeveralRemoveMemberMessages_whenCallingWhoRemovedMe_itReturnsTheCorrectValue() = runTest {
        // Given
        val mySelfMember = member2
        val mySelfId = member2.user
        conversationDAO.insertConversation(conversationEntity1)
        memberDAO.insertMember(member1, conversationEntity1.id)
        memberDAO.insertMember(member3, conversationEntity1.id)
        memberDAO.insertMember(mySelfMember, conversationEntity1.id)
        memberDAO.deleteMemberByQualifiedID(mySelfId, conversationEntity1.id)

        val firstRemovalDate = DateTimeUtil.currentInstant()
        val secondRemovalDate = firstRemovalDate.plus(1.seconds)

        val message1 = newSystemMessageEntity(
            id = "1",
            senderUserId = member1.user,
            content = MessageEntityContent.MemberChange(
                listOf(mySelfId),
                MessageEntity.MemberChangeType.REMOVED
            ),
            date = firstRemovalDate,
            conversationId = conversationEntity1.id
        )
        val message2 = newSystemMessageEntity(
            id = "2",
            senderUserId = member3.user,
            content = MessageEntityContent.MemberChange(
                listOf(mySelfId),
                MessageEntity.MemberChangeType.REMOVED
            ),
            date = secondRemovalDate,
            conversationId = conversationEntity1.id
        )
        userDAO.upsertUser(user1)
        userDAO.upsertUser(user2)
        userDAO.upsertUser(user3)
        messageDAO.insertOrIgnoreMessage(message1)
        messageDAO.insertOrIgnoreMessage(message2)

        // When
        val whoDeletedMe = conversationDAO.whoDeletedMeInConversation(
            conversationEntity1.id, "${mySelfId.value}@${mySelfId.domain}"
        )

        // Then
        assertEquals(whoDeletedMe?.value, member3.user.value)
    }

    @Test
    fun givenAGroupThatImStillAMemberOf_whenCallingWhoRemovedMe_itReturnsANullValue() = runTest {
        // Given
        val mySelfMember = member2
        val mySelfId = member2.user
        conversationDAO.insertConversation(conversationEntity1)
        memberDAO.insertMember(member1, conversationEntity1.id)
        memberDAO.insertMember(member3, conversationEntity1.id)
        memberDAO.insertMember(mySelfMember, conversationEntity1.id)
        userDAO.upsertUser(user1)
        userDAO.upsertUser(user2)
        userDAO.upsertUser(user3)

        memberDAO.deleteMemberByQualifiedID(member3.user, conversationEntity1.id)
        val removalMessage = newSystemMessageEntity(
            senderUserId = member1.user,
            content = MessageEntityContent.MemberChange(
                listOf(member3.user),
                MessageEntity.MemberChangeType.REMOVED
            ),
            date = Clock.System.now(),
            conversationId = conversationEntity1.id
        )
        messageDAO.insertOrIgnoreMessage(removalMessage)
        // When
        val whoDeletedMe = conversationDAO.whoDeletedMeInConversation(
            conversationEntity1.id, "${mySelfId.value}@${mySelfId.domain}"
        )

        // Then
        assertNull(whoDeletedMe)
    }

    @Test
    fun givenAConversation_whenChangingTheName_itReturnsTheUpdatedName() = runTest(dispatcher) {
        // given
        conversationDAO.insertConversation(conversationEntity3)
        insertTeamUserAndMember(team, user1, conversationEntity3.id)

        // when
        conversationDAO.updateConversationName(
            conversationEntity3.id,
            "NEW-NAME",
            Instant.parse("2023-11-22T15:36:00.000Z")
        )
        val updatedConversation = conversationDAO.getConversationDetailsById(conversationEntity3.id)

        // then
        assertEquals("NEW-NAME", updatedConversation!!.name)
    }

    @Test
    fun givenAnUserId_whenFetchingConversationIds_itReturnsOnlyConversationWhichUserBelongsTo() = runTest {
        // given
        conversationDAO.insertConversation(conversationEntity1)
        conversationDAO.insertConversation(conversationEntity2)
        memberDAO.insertMember(member1, conversationEntity1.id)
        memberDAO.insertMember(member2, conversationEntity1.id)
        memberDAO.insertMember(member2, conversationEntity2.id)

        // when
        val conversationIds = conversationDAO.getConversationsByUserId(member1.user)

        // then
        assertContentEquals(listOf(conversationEntity1), conversationIds)
    }

    @Test
    fun givenAConversation_whenUpdatingReceiptMode_itReturnsTheUpdatedValue() = runTest(dispatcher) {
        // given
        conversationDAO.insertConversation(conversationEntity3.copy(receiptMode = ConversationEntity.ReceiptMode.ENABLED))

        // when
        conversationDAO.updateConversationReceiptMode(conversationEntity3.id, ConversationEntity.ReceiptMode.DISABLED)

        // then
        val conversation = conversationDAO.getConversationDetailsById(conversationEntity3.id)
        assertEquals(ConversationEntity.ReceiptMode.DISABLED, conversation?.receiptMode)
    }

    @Test
    fun givenSelfUserIsNotMemberOfConversation_whenGettingConversationDetails_itReturnsCorrectDetails() = runTest(dispatcher) {
        // given
        conversationDAO.insertConversation(conversationEntity3)
        teamDAO.insertTeam(team)
        userDAO.upsertUser(user2)
        memberDAO.insertMember(MemberEntity(user2.id, MemberEntity.Role.Member), conversationEntity3.id)

        // when
        val result = conversationDAO.getConversationDetailsById(conversationEntity3.id)

        // then
        assertEquals(false, result?.isMember)
    }

    @Test
    fun givenConversation_whenUpdatingMessageTimer_itReturnsCorrectTimer() = runTest(dispatcher) {
        // given
        conversationDAO.insertConversation(conversationEntity3)
        val messageTimer = 60000L
        conversationDAO.updateMessageTimer(conversationEntity3.id, messageTimer)

        // when
        val result = conversationDAO.getConversationDetailsById(conversationEntity3.id)

        // then
        assertEquals(messageTimer, result?.messageTimer)
    }

    @Test
    fun givenMixedConversation_whenGettingConversationProtocolInfo_itReturnsCorrectInfo() = runTest {
        // given
        conversationDAO.insertConversation(conversationEntity6)

        // when
        val result = conversationDAO.getConversationProtocolInfo(conversationEntity6.id)

        // then
        assertEquals(conversationEntity6.protocolInfo, result)
    }

    @Test
    fun givenMLSConversation_whenGettingConversationProtocolInfo_itReturnsCorrectInfo() = runTest {
        // given
        conversationDAO.insertConversation(conversationEntity2)

        // when
        val result = conversationDAO.getConversationProtocolInfo(conversationEntity2.id)

        // then
        assertEquals(conversationEntity2.protocolInfo, result)
    }

    @Test
    fun givenProteusConversation_whenGettingConversationProtocolInfo_itReturnsCorrectInfo() = runTest {
        // given
        conversationDAO.insertConversation(conversationEntity1)

        // when
        val result = conversationDAO.getConversationProtocolInfo(conversationEntity1.id)

        // then
        assertEquals(conversationEntity1.protocolInfo, result)
    }

    @Test
    fun givenConversations_whenUpdatingAllNotificationDates_thenAllConversationsAreUpdatedWithTheDateOfTheNewestMessage() = runTest {

        conversationDAO.insertConversation(
            conversationEntity1.copy(
                lastNotificationDate = Instant.DISTANT_FUTURE,
                lastModifiedDate = Instant.fromEpochSeconds(0)
            )
        )
        conversationDAO.insertConversation(
            conversationEntity2.copy(
                lastNotificationDate = null,
                lastModifiedDate = Instant.DISTANT_FUTURE
            )
        )

        val instant = Clock.System.now()

        userDAO.upsertUser(user1)

        newRegularMessageEntity(
            id = Random.nextBytes(10).decodeToString(),
            conversationId = conversationEntity1.id,
            senderUserId = user1.id,
            date = instant
        ).also { messageDAO.insertOrIgnoreMessage(it) }

        // TODO: insert another message from self user to check if it is not ignored
        userDAO.upsertUser(user1)

        newRegularMessageEntity(
            id = Random.nextBytes(10).decodeToString(),
            conversationId = conversationEntity1.id,
            senderUserId = user1.id,
            date = instant
        ).also { messageDAO.insertOrIgnoreMessage(it) }


        conversationDAO.updateAllConversationsNotificationDate()

        conversationDAO.getAllConversations().first().forEach {
            assertEquals(instant.toEpochMilliseconds(), it.lastNotificationDate!!.toEpochMilliseconds())
        }
    }

    @Test
    fun givenOneOnOneConversationWithOtherUserAndSelfMember_whenGettingAllWithOtherUserName_thenReturnsNameAndMembership() = runTest {
        val conversation = conversationEntity1.copy(name = null)
        conversationDAO.insertConversation(conversation)
        userDAO.upsertUser(user1.copy(name = "Other User", activeOneOnOneConversationId = conversation.id))
        memberDAO.insertMember(MemberEntity(user1.id, MemberEntity.Role.Member), conversation.id)
        insertSelfMember(conversation.id)

        val result = conversationDAO.getAllConversationsWithOtherUserName(selfUserId).first()

        assertEquals(1, result.size)
        assertEquals(conversation.id, result.first().conversation.id)
        assertEquals("Other User", result.first().otherUserName)
        assertEquals(true, result.first().selfIsMember)
    }

    @Test
    fun givenConversationWithoutSelfMember_whenGettingAllWithOtherUserName_thenReturnsFalseMembership() = runTest {
        conversationDAO.insertConversation(conversationEntity4)

        val result = conversationDAO.getAllConversationsWithOtherUserName(selfUserId).first()

        assertEquals(1, result.size)
        assertEquals(conversationEntity4.id, result.first().conversation.id)
        assertEquals(false, result.first().selfIsMember)
    }

    @Test
    fun givenConnectionRequestAndUserWithName_whenSelectingAllConversationDetails_thenShouldReturnConnectionRequest() = runTest {
        val fromArchive = false
        val conversationId = QualifiedIDEntity("connection-conversationId", "domain")
        val conversation = conversationEntity1.copy(id = conversationId, type = ConversationEntity.Type.CONNECTION_PENDING)
        val connectionEntity = ConnectionEntity(
            conversationId = conversationId.value,
            from = selfUserId.value,
            lastUpdateDate = Instant.DISTANT_PAST,
            qualifiedConversationId = conversationId,
            qualifiedToId = user1.id,
            status = ConnectionEntity.State.PENDING,
            toId = user1.id.value,
        )

        userDAO.upsertUser(user1)
        conversationDAO.insertConversation(conversation)
        connectionDAO.insertConnection(connectionEntity)

        conversationDAO.getAllConversationDetails(fromArchive, ConversationFilterEntity.ALL).first().let {
            assertEquals(1, it.size)
            val result = it.first()

            assertEquals(conversationId, result.id)
            assertEquals(ConversationEntity.Type.CONNECTION_PENDING, result.type)
        }
        conversationListWithEvents(fromArchive).let {
            assertEquals(1, it.size)
            val result = it.first()

            assertEquals(conversationId, result.conversationViewEntity.id)
            assertEquals(ConversationEntity.Type.CONNECTION_PENDING, result.conversationViewEntity.type)
        }
    }

    @Test
    fun givenConnectionRequestAndUserWithoutName_whenSelectingAllConversationDetails_thenShouldReturnConnectionRequest() = runTest {
        val fromArchive = false
        val conversationId = QualifiedIDEntity("connection-conversationId", "domain")
        val conversation = conversationEntity1.copy(id = conversationId, type = ConversationEntity.Type.CONNECTION_PENDING)
        val connectionEntity = ConnectionEntity(
            conversationId = conversationId.value,
            from = selfUserId.value,
            lastUpdateDate = Instant.DISTANT_PAST,
            qualifiedConversationId = conversationId,
            qualifiedToId = user1.id,
            status = ConnectionEntity.State.PENDING,
            toId = user1.id.value,
        )

        userDAO.upsertUser(user1.copy(name = null))
        conversationDAO.insertConversation(conversation)
        connectionDAO.insertConnection(connectionEntity)

        conversationDAO.getAllConversationDetails(fromArchive, ConversationFilterEntity.ALL).first().let {
            assertEquals(1, it.size)
        }
        conversationListWithEvents(fromArchive).let {
            assertEquals(1, it.size)
        }
    }

    @Test
    fun givenLocalConversations_whenGettingAllConversations_thenShouldReturnsOnlyConversationsWithMetadata() = runTest {
        val fromArchive = false
        conversationDAO.insertConversation(conversationEntity1)
        conversationDAO.insertConversation(conversationEntity2)

        userDAO.upsertUser(user1.copy(activeOneOnOneConversationId = conversationEntity1.id)) // user with metadata
        userDAO.upsertUser(user2.copy(activeOneOnOneConversationId = conversationEntity2.id, name = null)) // user without metadata

        memberDAO.insertMember(member1, conversationEntity1.id)
        memberDAO.insertMember(member2, conversationEntity1.id)

        conversationDAO.getAllConversationDetails(fromArchive, ConversationFilterEntity.ALL).first().let {
            assertEquals(1, it.size)
            assertEquals(conversationEntity1.id, it.first().id)
        }
        conversationListWithEvents(fromArchive).let {
            assertEquals(1, it.size)
            assertEquals(conversationEntity1.id, it.first().conversationViewEntity.id)
        }
    }

    @Test
    fun givenLocalConversations_whenGettingArchivedConversations_thenShouldReturnOnlyArchived() = runTest {
        val fromArchive = true
        conversationDAO.insertConversation(conversationEntity1.copy(archived = true))
        conversationDAO.insertConversation(conversationEntity2.copy(archived = true))
        conversationDAO.insertConversation(conversationEntity3.copy(archived = false))

        userDAO.upsertUser(user1.copy(activeOneOnOneConversationId = conversationEntity1.id))
        userDAO.upsertUser(user2.copy(activeOneOnOneConversationId = conversationEntity2.id))

        memberDAO.insertMember(member1, conversationEntity1.id)
        memberDAO.insertMember(member2, conversationEntity2.id)

        conversationDAO.getAllConversationDetails(fromArchive, ConversationFilterEntity.ALL).first().let {
            assertEquals(2, it.size)
        }
        conversationListWithEvents(fromArchive).let {
            assertEquals(2, it.size)
        }
    }

    @Test
    fun givenLocalConversations_whenGettingNotArchivedConversations_thenShouldReturnOnlyNotArchived() = runTest {
        val fromArchive = false
        conversationDAO.insertConversation(conversationEntity1.copy(archived = true))
        conversationDAO.insertConversation(conversationEntity1.copy(archived = false))
        conversationDAO.insertConversation(conversationEntity2.copy(archived = false))

        userDAO.upsertUser(user1.copy(activeOneOnOneConversationId = conversationEntity1.id))
        userDAO.upsertUser(user2.copy(activeOneOnOneConversationId = conversationEntity2.id))

        memberDAO.insertMember(member1, conversationEntity1.id)
        memberDAO.insertMember(member2, conversationEntity2.id)

        conversationDAO.getAllConversationDetails(fromArchive, ConversationFilterEntity.ALL).first().let {
            assertEquals(2, it.size)
        }
        conversationListWithEvents(fromArchive).let {
            assertEquals(2, it.size)
        }
    }

    @Test
    fun givenObserveConversationList_whenAConversationHaveNullAsName_thenItIsIncluded() = runTest {
        // given
        val fromArchive = false
        val conversation = conversationEntity1.copy(name = null, type = ConversationEntity.Type.GROUP, hasIncompleteMetadata = false)
        conversationDAO.insertConversation(conversation)
        insertTeamUserAndMember(team, user1, conversation.id)

        // when
        val result = conversationDAO.getAllConversationDetails(fromArchive, ConversationFilterEntity.ALL).first()
        val resultWithEvents = conversationListWithEvents(fromArchive)

        // then
        val expected = conversation.toViewEntity(user1).copy(accentId = 0)
        assertEquals(expected, result.firstOrNull { it.id == conversation.id })
        assertEquals(expected, resultWithEvents.firstOrNull { it.conversationViewEntity.id == conversation.id }?.conversationViewEntity)
    }

    @Test
    fun givenIncompleteConversation_whenReadingCanonicalState_thenPlaceholderFlagIsPreserved() = runTest {
        val conversation = conversationEntity1.copy(hasIncompleteMetadata = true)
        conversationDAO.insertConversation(conversation)

        assertEquals(true, conversationDAO.getConversationById(conversation.id)?.hasIncompleteMetadata)
        assertEquals(true, conversationDAO.observeConversationById(conversation.id).first()?.hasIncompleteMetadata)
        assertEquals(true, conversationDAO.getNonDeletedConversationById(conversation.id)?.hasIncompleteMetadata)
        assertEquals(true, conversationDAO.getConversationsByIds(listOf(conversation.id)).single().hasIncompleteMetadata)
    }

    @Test
    fun givenObserveConversationList_whenAConversationHaveIncompleteMetadata_thenItIsNotIncluded() = runTest {
        // given
        val fromArchive = false
        val conversation = conversationEntity1.copy(hasIncompleteMetadata = true)
        conversationDAO.insertConversation(conversation)

        // incomplete metadata for 1:1 conversation means empty other user so insert only self as a member
        memberDAO.insertMembersWithQualifiedId(listOf(MemberEntity(selfUserId, MemberEntity.Role.Member)), conversationEntity1.id)

        // when
        val result = conversationDAO.getAllConversationDetails(fromArchive, ConversationFilterEntity.ALL).first()
        val resultWithEvents = conversationListWithEvents(fromArchive)

        // then
        assertEquals(null, result.firstOrNull { it.id == conversation.id })
        assertEquals(null, resultWithEvents.firstOrNull { it.conversationViewEntity.id == conversation.id })
    }

    @Test
    fun givenConversations_whenObservingTheFullList_thenConvWithNullNameAreLast() = runTest {
        // given
        val fromArchive = false
        val conversation1 = conversationEntity1.copy(
            id = ConversationIDEntity("convNullName", "domain"),
            name = null,
            type = ConversationEntity.Type.GROUP,
            hasIncompleteMetadata = false,
            lastModifiedDate = Instant.parse("2021-03-30T15:36:00.000Z"),
        )

        val conversation2 = conversationEntity2.copy(
            id = ConversationIDEntity("convWithName", "domain"),
            name = "name",
            type = ConversationEntity.Type.GROUP,
            hasIncompleteMetadata = false,
            lastModifiedDate = Instant.parse("2021-03-30T15:36:00.000Z"),
        )
        conversationDAO.insertConversation(conversation1)
        conversationDAO.insertConversation(conversation2)
        insertTeamUserAndMember(team, user1, conversation1.id)
        insertTeamUserAndMember(team, user1, conversation2.id)

        // when
        val result = conversationDAO.getAllConversationDetails(fromArchive, ConversationFilterEntity.ALL).first()
        val resultWithEvents = conversationListWithEvents(fromArchive)

        // then
        assertEquals(conversation2.id, result[0].id)
        assertEquals(conversation2.id, resultWithEvents[0].conversationViewEntity.id)
        assertEquals(conversation1.id, result[1].id)
        assertEquals(conversation1.id, resultWithEvents[1].conversationViewEntity.id)
    }

    @Test
    fun givenArchivedConversations_whenObservingTheFullListWithNoArchived_thenReturnedConversationsShouldNotBeArchived() = runTest {
        // given
        val fromArchive = false
        val conversation1 = conversationEntity1.copy(
            id = ConversationIDEntity("convNullName", "domain"),
            name = null,
            type = ConversationEntity.Type.GROUP,
            hasIncompleteMetadata = false,
            lastModifiedDate = Instant.parse("2021-03-30T15:36:00.000Z"),
            archived = true
        )

        val conversation2 = conversationEntity2.copy(
            id = ConversationIDEntity("convWithName", "domain"),
            name = "name",
            type = ConversationEntity.Type.GROUP,
            hasIncompleteMetadata = false,
            lastModifiedDate = Instant.parse("2021-03-30T15:36:00.000Z"),
            archived = false
        )
        conversationDAO.insertConversation(conversation1)
        conversationDAO.insertConversation(conversation2)
        insertTeamUserAndMember(team, user1, conversation1.id)
        insertTeamUserAndMember(team, user1, conversation2.id)

        // when
        val result = conversationDAO.getAllConversationDetails(fromArchive, ConversationFilterEntity.ALL).first()
        val resultWithEvents = conversationListWithEvents(fromArchive)

        // then
        assertTrue(result.size == 1)
        assertTrue(resultWithEvents.size == 1)
        assertTrue(!result[0].archived)
        assertTrue(!resultWithEvents[0].conversationViewEntity.archived)
        assertEquals(conversation2.id, result[0].id)
        assertEquals(conversation2.id, resultWithEvents[0].conversationViewEntity.id)
    }

    @Test
    fun givenArchivedConversations_whenObservingUnreadConversationCount_thenReturnedCorrectCount() = runTest {
        // given
        val conversation1 = conversationEntity1.copy(
            id = ConversationIDEntity("convNullName", "domain"),
            name = null,
            type = ConversationEntity.Type.GROUP,
            hasIncompleteMetadata = false,
            lastModifiedDate = Instant.parse("2021-03-30T15:36:00.000Z"),
            lastReadDate = Instant.parse("2021-03-30T15:36:00.000Z"),
            archived = true
        )

        val conversation2 = conversationEntity2.copy(
            id = ConversationIDEntity("convWithName", "domain"),
            name = "name",
            type = ConversationEntity.Type.GROUP,
            hasIncompleteMetadata = false,
            lastModifiedDate = Instant.parse("2021-03-30T15:36:00.000Z"),
            lastReadDate = Instant.parse("2021-03-30T15:36:00.000Z"),
            archived = false
        )

        val instant = Clock.System.now()

        conversationDAO.insertConversation(conversation1)
        conversationDAO.insertConversation(conversation2)
        insertTeamUserAndMember(team, user1, conversation1.id)
        insertTeamUserAndMember(team, user1, conversation2.id)

        repeat(5) {
            newRegularMessageEntity(
                id = Random.nextBytes(10).decodeToString(),
                conversationId = conversation1.id,
                senderUserId = user1.id,
                date = instant
            ).also { messageDAO.insertOrIgnoreMessage(it) }

            newRegularMessageEntity(
                id = Random.nextBytes(10).decodeToString(),
                conversationId = conversation2.id,
                senderUserId = user1.id,
                date = instant
            ).also { messageDAO.insertOrIgnoreMessage(it) }
        }

        // when
        val result = conversationDAO.observeUnreadArchivedConversationsCount().first()

        // then
        assertTrue(result == 1L)
    }

    @Test
    fun givenOneOnOneConversations_whenGettingAllConversations_thenShouldReturnsOnlyActiveConversations() = runTest {
        conversationDAO.insertConversation(conversationEntity1)
        conversationDAO.insertConversation(conversationEntity2)

        userDAO.upsertUser(user1.copy(activeOneOnOneConversationId = conversationEntity1.id)) // user active one-on-one
        userDAO.upsertUser(user2.copy(activeOneOnOneConversationId = null)) // user without active one-on-one

        memberDAO.insertMembersWithQualifiedId(listOf(member1, member2), conversationEntity1.id)
        memberDAO.insertMembersWithQualifiedId(listOf(member1, member2), conversationEntity2.id)

        conversationDAO.getAllConversationDetails(
            fromArchive = false,
            filter = ConversationFilterEntity.ALL
        ).first().let {
            assertEquals(1, it.size)
            assertEquals(conversationEntity1.id, it.first().id)
        }
        conversationListWithEvents(fromArchive = false).let {
            assertEquals(1, it.size)
            assertEquals(conversationEntity1.id, it.first().conversationViewEntity.id)
        }
    }

    @Test
    fun givenConversationWithUnreadMessageAndDraft_whenGettingAllConversationsWithEvents_thenShouldReturnCorrectValues() = runTest {
        val conversationEntity = conversationEntity1.copy(lastReadDate = Instant.fromEpochMilliseconds(0))
        conversationDAO.insertConversation(conversationEntity)

        userDAO.upsertUser(user1.copy(activeOneOnOneConversationId = conversationEntity.id))

        memberDAO.insertMember(member1, conversationEntity.id)
        memberDAO.insertMember(member2, conversationEntity.id)

        val messageEntity = newRegularMessageEntity(
            id = "unread_message_id",
            conversationId = conversationEntity.id,
            senderUserId = user1.id,
            date = conversationEntity.lastReadDate.plus(1.seconds) // message received after last read date so it should be unread
        )
        messageDAO.insertOrIgnoreMessage(messageEntity)

        val draftMessageEntity = newDraftMessageEntity(conversationId = conversationEntity.id)
        messageDraftDAO.upsertMessageDraft(draftMessageEntity)

        conversationListWithEvents(fromArchive = false).let {
            assertEquals(conversationEntity.id, it.first().conversationViewEntity.id)
            assertEquals(1, it.first().unreadEvents.unreadEvents[UnreadEventTypeEntity.MESSAGE])
            assertEquals(draftMessageEntity.text, it.first().messageDraft?.text)
            assertEquals(messageEntity.id, it.first().lastMessage?.id)
        }
    }

    @Test
    fun givenConversationWithoutEvents_whenGettingAllConversationsWithEvents_thenShouldReturnCorrectValues() = runTest {
        val conversationEntity = conversationEntity1.copy(lastReadDate = Instant.fromEpochMilliseconds(0))
        conversationDAO.insertConversation(conversationEntity)

        userDAO.upsertUser(user1.copy(activeOneOnOneConversationId = conversationEntity.id))

        memberDAO.insertMember(member1, conversationEntity.id)
        memberDAO.insertMember(member2, conversationEntity.id)

        conversationListWithEvents(fromArchive = false).let {
            assertEquals(conversationEntity.id, it.first().conversationViewEntity.id)
            assertEquals(0, it.first().unreadEvents.unreadEvents.size)
            assertEquals(null, it.first().messageDraft)
            assertEquals(null, it.first().lastMessage)
        }
    }

    @Test
    fun givenArchiveConversationWithUnreadMessageAndDraft_whenGettingAllConversationsWithEvents_thenShouldReturnCorrectValues() = runTest {
        val conversationEntity = conversationEntity1.copy(
            archived = true,
            lastReadDate = Instant.fromEpochMilliseconds(0L)
        )
        conversationDAO.insertConversation(conversationEntity)

        userDAO.upsertUser(user1.copy(activeOneOnOneConversationId = conversationEntity.id))

        memberDAO.insertMember(member1, conversationEntity.id)
        memberDAO.insertMember(member2, conversationEntity.id)

        val messageEntity = newRegularMessageEntity(
            id = "unread_message_id",
            conversationId = conversationEntity.id,
            senderUserId = user1.id,
            date = conversationEntity.lastReadDate.plus(1.seconds) // message received after last read date so it should be unread
        )
        messageDAO.insertOrIgnoreMessage(messageEntity)

        val draftMessageEntity = newDraftMessageEntity(conversationId = conversationEntity.id)
        messageDraftDAO.upsertMessageDraft(draftMessageEntity)

        conversationListWithEvents(fromArchive = true).let {
            assertEquals(conversationEntity.id, it.first().conversationViewEntity.id)
            assertEquals(1, it.first().unreadEvents.unreadEvents[UnreadEventTypeEntity.MESSAGE])
            assertEquals(null, it.first().messageDraft) // do not return draft for archived conversation
            assertEquals(null, it.first().lastMessage) // do not return last message for archived conversation
        }
    }

    @Test
    fun givenConversationWithOngoingCallInMemory_whenGettingAllConversationsWithEventsAndNewActivitiesOnTop_thenReturnRightOrder() =
        runTest {
            val conversationEntity1 = conversationEntity1.copy(
                id = ConversationIDEntity("conversation1", "domain"),
                type = ConversationEntity.Type.GROUP,
                mutedStatus = ConversationEntity.MutedStatus.ALL_ALLOWED,
                lastModifiedDate = Instant.fromEpochMilliseconds(2) // conversation 1 is more recent than conversation 2
            )
            val conversationEntity2 = conversationEntity1.copy(
                id = ConversationIDEntity("conversation2", "domain"),
                type = ConversationEntity.Type.GROUP,
                mutedStatus = ConversationEntity.MutedStatus.ALL_ALLOWED,
                lastModifiedDate = Instant.fromEpochMilliseconds(1) // conversation 2 is less recent than conversation 1
            )
            conversationDAO.insertConversation(conversationEntity1)
            conversationDAO.insertConversation(conversationEntity2)
            userDAO.upsertUser(user1)

            conversationListWithEvents(
                newActivitiesOnTop = true,
                ongoingCallConversationIds = listOf(conversationEntity2.id)
            ).let {
                assertEquals(conversationEntity2.id, it[0].conversationViewEntity.id) // first is the one with ongoing call
                assertEquals(conversationEntity1.id, it[1].conversationViewEntity.id) // second is the other one even if it is more recent
            }
        }

    @Test
    fun givenOneOnOneWithOngoingCall_whenGettingAllConversationsWithEventsAndNewActivitiesOnTop_thenReturnRightOrder() = runTest {
        val newerConversation = conversationEntity1.copy(
            lastModifiedDate = Instant.fromEpochMilliseconds(2)
        )
        val olderConversationWithCall = conversationEntity2.copy(
            lastModifiedDate = Instant.fromEpochMilliseconds(1)
        )
        conversationDAO.insertConversation(newerConversation)
        conversationDAO.insertConversation(olderConversationWithCall)
        userDAO.upsertUser(user1)
        userDAO.upsertUser(user2)
        memberDAO.insertMembersWithQualifiedId(
            listOf(member1, MemberEntity(selfUserId, MemberEntity.Role.Member)),
            newerConversation.id
        )
        memberDAO.insertMembersWithQualifiedId(
            listOf(member2, MemberEntity(selfUserId, MemberEntity.Role.Member)),
            olderConversationWithCall.id
        )

        conversationListWithEvents(
            newActivitiesOnTop = true,
            ongoingCallConversationIds = listOf(olderConversationWithCall.id)
        ).let {
            assertEquals(olderConversationWithCall.id, it[0].conversationViewEntity.id)
            assertEquals(newerConversation.id, it[1].conversationViewEntity.id)
        }
    }

    @Test
    fun givenConversationWithUnreadEvents_whenGettingAllConversationsWithEventsAndNewActivitiesOnTop_thenReturnRightOrder() = runTest {
        val conversationEntity1 = conversationEntity1.copy(
            id = ConversationIDEntity("conversation1", "domain"),
            type = ConversationEntity.Type.GROUP,
            lastModifiedDate = Instant.fromEpochMilliseconds(2), // conversation 1 is more recent than conversation 2
            lastReadDate = Instant.fromEpochMilliseconds(2) // but it's also already read
        )
        val conversationEntity2 = conversationEntity1.copy(
            id = ConversationIDEntity("conversation2", "domain"),
            type = ConversationEntity.Type.GROUP,
            lastModifiedDate = Instant.fromEpochMilliseconds(0), // conversation 2 is less recent than conversation 1
            lastReadDate = Instant.fromEpochMilliseconds(0) // but it's still unread
        )
        conversationDAO.insertConversation(conversationEntity1)
        conversationDAO.insertConversation(conversationEntity2)
        userDAO.upsertUser(user1)
        val messageEntity = newRegularMessageEntity(
            id = "unread_message_id",
            conversationId = conversationEntity2.id,
            senderUserId = user1.id,
            date = Instant.fromEpochMilliseconds(1) // message received after last read date so it should be unread
        )
        messageDAO.insertOrIgnoreMessage(messageEntity)
        conversationListWithEvents(newActivitiesOnTop = true).let {
            assertEquals(conversationEntity2.id, it[0].conversationViewEntity.id) // first is the one with unread event
            assertEquals(conversationEntity1.id, it[1].conversationViewEntity.id) // second is the other one even if it is more recent
        }
    }

    @Test
    fun givenConversationWithUnreadEventsButMuted_whenGettingAllConversationsWithEventsAndNewActivitiesOnTop_thenReturnRightOrder() =
        runTest {
            val conversationEntity1 = conversationEntity1.copy(
                id = ConversationIDEntity("conversation1", "domain"),
                type = ConversationEntity.Type.GROUP,
                lastModifiedDate = Instant.fromEpochMilliseconds(2), // conversation 1 is more recent than conversation 2
                lastReadDate = Instant.fromEpochMilliseconds(0),
                mutedStatus = ConversationEntity.MutedStatus.ONLY_MENTIONS_AND_REPLIES_ALLOWED, // but new messages are muted
            )
            val conversationEntity2 = conversationEntity1.copy(
                id = ConversationIDEntity("conversation2", "domain"),
                type = ConversationEntity.Type.GROUP,
                lastModifiedDate = Instant.fromEpochMilliseconds(1), // conversation 2 is less recent than conversation 1
                lastReadDate = Instant.fromEpochMilliseconds(0),
                mutedStatus = ConversationEntity.MutedStatus.ALL_ALLOWED, // but new messages are not muted
            )
            conversationDAO.insertConversation(conversationEntity1)
            conversationDAO.insertConversation(conversationEntity2)
            userDAO.upsertUser(user1)
            val messageEntity1 = newRegularMessageEntity(
                id = "unread_message_id_1",
                conversationId = conversationEntity1.id,
                senderUserId = user1.id,
                date = Instant.fromEpochMilliseconds(1) // message received after last read date so it should be unread
            )
            val messageEntity2 = newRegularMessageEntity(
                id = "unread_message_id_2",
                conversationId = conversationEntity2.id,
                senderUserId = user1.id,
                date = Instant.fromEpochMilliseconds(1) // message received after last read date so it should be unread
            )
            messageDAO.insertOrIgnoreMessage(messageEntity1)
            messageDAO.insertOrIgnoreMessage(messageEntity2)
            conversationListWithEvents(newActivitiesOnTop = true).let {
                assertEquals(conversationEntity2.id, it[0].conversationViewEntity.id) // first is the one with not muted new message
                assertEquals(conversationEntity1.id, it[1].conversationViewEntity.id) // second is the other one even if it is more recent
            }
        }

    @Test
    fun givenConversationWithUnreadEvents_whenGettingAllConversationsWithEventsAndNotNewActivitiesOnTop_thenReturnRightOrder() = runTest {
        val conversationEntity1 = conversationEntity1.copy(
            id = ConversationIDEntity("conversation1", "domain"),
            type = ConversationEntity.Type.GROUP,
            lastModifiedDate = Instant.fromEpochMilliseconds(2), // conversation 1 is more recent than conversation 2
            lastReadDate = Instant.fromEpochMilliseconds(2) // but it's also already read
        )
        val conversationEntity2 = conversationEntity1.copy(
            id = ConversationIDEntity("conversation2", "domain"),
            type = ConversationEntity.Type.GROUP,
            lastModifiedDate = Instant.fromEpochMilliseconds(0), // conversation 2 is less recent than conversation 1
            lastReadDate = Instant.fromEpochMilliseconds(0) // but it's still unread
        )
        conversationDAO.insertConversation(conversationEntity1)
        conversationDAO.insertConversation(conversationEntity2)
        userDAO.upsertUser(user1)
        val messageEntity = newRegularMessageEntity(
            id = "unread_message_id",
            conversationId = conversationEntity2.id,
            senderUserId = user1.id,
            date = Instant.fromEpochMilliseconds(1) // message received after last read date so it should be unread
        )
        messageDAO.insertOrIgnoreMessage(messageEntity)
        conversationListWithEvents(newActivitiesOnTop = false).let {
            assertEquals(conversationEntity1.id, it[0].conversationViewEntity.id) // first is the more recent one even if it's already read
            assertEquals(conversationEntity2.id, it[1].conversationViewEntity.id) // second is the other one even if it has unread events
        }
    }

    @Test
    fun givenReceivedConnectionRequest_whenGettingAllConversationsWithEventsAndNewActivitiesOnTop_thenReturnRightOrder() = runTest {
        val conversationEntity1 = conversationEntity1.copy(
            id = ConversationIDEntity("conversation1", "domain"),
            type = ConversationEntity.Type.GROUP,
            lastModifiedDate = Instant.fromEpochMilliseconds(2), // conversation 1 is more recent than conversation 2
        )
        val conversationEntity2 = conversationEntity1.copy(
            id = ConversationIDEntity("conversation2", "domain"),
            type = ConversationEntity.Type.CONNECTION_PENDING,
            lastModifiedDate = Instant.fromEpochMilliseconds(1), // conversation 1 is more recent than conversation 2
        )
        val userEntity = user1.copy(connectionStatus = ConnectionEntity.State.PENDING)
        val connectionEntity = ConnectionEntity(
            conversationId = conversationEntity2.id.value,
            from = userEntity.id.value,
            lastUpdateDate = Instant.fromEpochMilliseconds(1),
            qualifiedConversationId = conversationEntity2.id,
            qualifiedToId = userEntity.id,
            status = ConnectionEntity.State.PENDING,
            toId = userEntity.id.value,
        )
        conversationDAO.insertConversation(conversationEntity1)
        conversationDAO.insertConversation(conversationEntity2)
        connectionDAO.insertConnection(connectionEntity)
        userDAO.upsertUser(userEntity)
        conversationListWithEvents(newActivitiesOnTop = true).let {
            assertEquals(conversationEntity2.id, it[0].conversationViewEntity.id) // first is the one with received connection request
            assertEquals(conversationEntity1.id, it[1].conversationViewEntity.id) // second is the other one even if it is more recent
        }
    }

    @Test
    fun givenConnectionRequest_whenGettingAllConversationsWithEventsAndOnlyEnabledInteractions_thenDoNotReturnIt() = runTest {
        val conversationEntity1 = conversationEntity1.copy(
            id = ConversationIDEntity("conversation1", "domain"),
            type = ConversationEntity.Type.CONNECTION_PENDING,
            lastModifiedDate = Instant.fromEpochMilliseconds(2), // conversation 1 is more recent than conversation 2
        )
        val userEntity = user1.copy(connectionStatus = ConnectionEntity.State.PENDING)
        val connectionEntity = ConnectionEntity(
            conversationId = conversationEntity1.id.value,
            from = userEntity.id.value,
            lastUpdateDate = Instant.fromEpochMilliseconds(1),
            qualifiedConversationId = conversationEntity1.id,
            qualifiedToId = userEntity.id,
            status = ConnectionEntity.State.PENDING,
            toId = userEntity.id.value,
        )
        conversationDAO.insertConversation(conversationEntity1)
        connectionDAO.insertConnection(connectionEntity)
        userDAO.upsertUser(userEntity)
        conversationListWithEvents(onlyInteractionEnabled = true).let {
            assertEquals(0, it.size)
        }
    }

    @Test
    fun givenAGroupConvWhichSelfUserLeft_whenGettingAllConversationsWithEventsAndOnlyEnabledInteractions_thenDoNotReturnIt() = runTest {
        val conversationEntity1 = conversationEntity1.copy(
            id = ConversationIDEntity("conversation1", "domain"),
            type = ConversationEntity.Type.GROUP,
        )
        val conversationEntity2 = conversationEntity1.copy(id = ConversationIDEntity("conversation2", "domain"))
        conversationDAO.insertConversation(conversationEntity1)
        conversationDAO.insertConversation(conversationEntity2)
        userDAO.upsertUser(user1)
        memberDAO.insertMember(MemberEntity(selfUserId, MemberEntity.Role.Member), conversationEntity1.id)
        conversationListWithEvents(onlyInteractionEnabled = true).let {
            assertEquals(1, it.size) // self user is a member of only conversation1
            assertEquals(conversationEntity1.id, it.first().conversationViewEntity.id)
        }
    }

    @Test
    fun givenAOneOneConvWithDeletedUser_whenGettingAllConversationsWithEventsAndOnlyEnabledInteractions_thenDoNotReturnIt() = runTest {
        val conversationEntity1 = conversationEntity1.copy(
            id = ConversationIDEntity("conversation1", "domain"),
            type = ConversationEntity.Type.ONE_ON_ONE,
        )
        val conversationEntity2 = conversationEntity1.copy(id = ConversationIDEntity("conversation2", "domain"))
        conversationDAO.insertConversation(conversationEntity1)
        conversationDAO.insertConversation(conversationEntity2)
        userDAO.upsertUser(user1.copy(deleted = true))
        memberDAO.insertMember(MemberEntity(selfUserId, MemberEntity.Role.Member), conversationEntity1.id)
        memberDAO.insertMember(MemberEntity(user1.id, MemberEntity.Role.Member), conversationEntity1.id)
        conversationListWithEvents(onlyInteractionEnabled = true).let {
            assertEquals(0, it.size)
        }
    }

    @Test
    fun givenOneOnOneConversationNotExisting_whenGettingOneOnOneConversationId_thenShouldReturnEmptyList() = runTest {
        // given
        userDAO.upsertUser(user1.copy(activeOneOnOneConversationId = conversationEntity1.id))

        // then
        assertTrue(
            conversationDAO.getOneOnOneConversationIdsWithOtherUser(user1.id, protocol = ConversationEntity.Protocol.PROTEUS).isEmpty()
        )
    }

    @Test
    fun givenOneOnOneConversationExisting_whenGettingOneOnOneConversationId_thenShouldRespectProtocol() = runTest {
        // given
        userDAO.upsertUser(user1)
        conversationDAO.insertConversation(conversationEntity1)
        conversationDAO.insertConversation(conversationEntity2)
        memberDAO.insertMember(member1, conversationEntity1.id)
        memberDAO.insertMember(member1, conversationEntity2.id)

        // then
        assertEquals(
            listOf(conversationEntity1.id),
            conversationDAO.getOneOnOneConversationIdsWithOtherUser(user1.id, protocol = ConversationEntity.Protocol.PROTEUS)
        )
        assertEquals(
            listOf(conversationEntity2.id),
            conversationDAO.getOneOnOneConversationIdsWithOtherUser(user1.id, protocol = ConversationEntity.Protocol.MLS)
        )
    }

    @Test
    fun givenNoMLSConversationExistsForGivenClients_whenGettingE2EIClientInfoByClientId_thenReturnsNull() = runTest {
        // given

        // insert userA data
        val userA = user1
        val clientCA1 = "clientA1"
        val clientCA2 = "clientA2"
        userDAO.upsertUser(userA)
        clientDao.insertClients(listOf(insertedClient.copy(userA.id, id = clientCA1), insertedClient.copy(userA.id, id = clientCA2)))

        // insert userB data
        val userB = user1.copy(id = user1.id.copy("b", "b.com"))
        val clientCB1 = "clientB1"
        val clientCB2 = "clientB2"
        userDAO.upsertUser(userB)
        clientDao.insertClients(listOf(insertedClient.copy(userB.id, id = clientCB1), insertedClient.copy(userB.id, id = clientCB2)))

        // then
        assertNull(conversationDAO.getE2EIConversationClientInfoByClientId(clientCA1))
        assertNull(conversationDAO.getE2EIConversationClientInfoByClientId(clientCA2))
        assertNull(conversationDAO.getE2EIConversationClientInfoByClientId(clientCB1))
        assertNull(conversationDAO.getE2EIConversationClientInfoByClientId(clientCB2))
    }

    @Test
    fun givenMLSGroupConversationExistsForGivenClients_whenGettingE2EIClientInfoByClientId_thenReturnsE2EIConversationClientInfo() =
        runTest {
            // given

            // insert userA data
            val userA = user1
            val clientCA1 = "clientA1"
            val clientCA2 = "clientA2"
            userDAO.upsertUser(userA)
            clientDao.insertClients(listOf(insertedClient.copy(userA.id, id = clientCA1), insertedClient.copy(userA.id, id = clientCA2)))
            conversationDAO.insertConversation(conversationEntity1.copy(id = userA.id, type = ConversationEntity.Type.SELF))

            // insert userB data
            val userB = user1.copy(id = user1.id.copy("b", "b.com"))
            val clientCB1 = "clientB1"
            val clientCB2 = "clientB2"
            userDAO.upsertUser(userB)
            clientDao.insertClients(listOf(insertedClient.copy(userB.id, id = clientCB1), insertedClient.copy(userB.id, id = clientCB2)))

            // insert 1:1 proteus between userA and userB
            conversationDAO.insertConversation(conversationEntity1.copy(id = userA.id, type = ConversationEntity.Type.ONE_ON_ONE))

            // insert a group proteus between userA and userB
            conversationDAO.insertConversation(conversationEntity4)
            memberDAO.insertMembersWithQualifiedId(
                listOf(
                    MemberEntity(userA.id, MemberEntity.Role.Member),
                    MemberEntity(userB.id, MemberEntity.Role.Member) // adding SelfUser as a member too
                ),
                conversationEntity4.id
            )

            val expectedUserA = E2EIConversationClientInfoEntity(
                userId = userA.id,
                mlsGroupId = (conversationEntity4.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId,
                clientId = clientCA1
            )
            val expectedUserB = E2EIConversationClientInfoEntity(
                userId = userB.id,
                mlsGroupId = conversationEntity4.protocolInfo.groupId,
                clientId = clientCA1
            )

            // then
            assertEquals(
                expectedUserA.copy(clientId = clientCA1), conversationDAO.getE2EIConversationClientInfoByClientId(clientCA1)
            )
            assertEquals(
                expectedUserA.copy(clientId = clientCA2), conversationDAO.getE2EIConversationClientInfoByClientId(clientCA2)
            )
            assertEquals(
                expectedUserB.copy(clientId = clientCB1), conversationDAO.getE2EIConversationClientInfoByClientId(clientCB1)
            )
            assertEquals(
                expectedUserB.copy(clientId = clientCB2), conversationDAO.getE2EIConversationClientInfoByClientId(clientCB2)
            )
        }

    @Test
    fun givenAllTypeOfConversationsForGivenClients_whenGettingE2EIClientInfoByClientId_thenReturnsSelfE2EIInfoFirst() = runTest {
        // given

        // insert userA data
        val userA = user1
        val clientCA1 = "clientA1"
        val clientCA2 = "clientA2"
        userDAO.upsertUser(userA)
        clientDao.insertClients(
            listOf(
                insertedClient.copy(userId = userA.id, id = clientCA1),
                insertedClient.copy(userId = userA.id, id = clientCA2)
            )
        )
        conversationDAO.insertConversation(conversationEntity1.copy(id = userA.id, type = ConversationEntity.Type.SELF))
        conversationDAO.insertConversation(conversationEntity2.copy(id = userA.id, type = ConversationEntity.Type.SELF))

        // insert userB data
        val userB = user1.copy(id = user1.id.copy(value = "b", domain = "b.com"))
        val clientCB1 = "clientB1"
        val clientCB2 = "clientB2"
        userDAO.upsertUser(userB)
        clientDao.insertClients(
            listOf(
                insertedClient.copy(userId = userB.id, id = clientCB1),
                insertedClient.copy(userId = userB.id, id = clientCB2)
            )
        )

        // insert 1:1 proteus between userA and userB
        conversationDAO.insertConversation(conversationEntity1.copy(id = userB.id, type = ConversationEntity.Type.ONE_ON_ONE))

        // insert 1:1 mls between userA and userB
        val protocolInfo = (conversationEntity2.protocolInfo as ConversationEntity.ProtocolInfo.MLS).copy(groupId = "groupAB")
        conversationDAO.insertConversation(
            conversationEntity2.copy(
                id = userB.id,
                type = ConversationEntity.Type.ONE_ON_ONE,
                protocolInfo = protocolInfo
            )
        )

        // insert an MLSGroup between userA and userB
        conversationDAO.insertConversation(conversationEntity4)
        memberDAO.insertMembersWithQualifiedId(
            listOf(
                MemberEntity(userA.id, MemberEntity.Role.Member),
                MemberEntity(userB.id, MemberEntity.Role.Member) // adding SelfUser as a member too
            ),
            conversationEntity4.id
        )

        // insert a proteus group between userA and userB
        conversationDAO.insertConversation(conversationEntity5)
        memberDAO.insertMembersWithQualifiedId(
            listOf(
                MemberEntity(userA.id, MemberEntity.Role.Member),
                MemberEntity(userB.id, MemberEntity.Role.Member) // adding SelfUser as a member too
            ),
            conversationEntity5.id
        )

        val expectedUserA = E2EIConversationClientInfoEntity(
            userId = userA.id,
            mlsGroupId = conversationEntity2.protocolInfo.groupId,
            clientId = clientCA1
        )

        // then
        assertEquals(
            expectedUserA.copy(clientId = clientCA1), conversationDAO.getE2EIConversationClientInfoByClientId(clientCA1)
        )
        assertEquals(
            expectedUserA.copy(clientId = clientCA2), conversationDAO.getE2EIConversationClientInfoByClientId(clientCA2)
        )
    }

    @Test
    fun givenAllTypeOfConversationsForGivenClientsExceptSelf_whenGettingE2EIClientInfoByClientId_thenReturnsE2EIInfo() = runTest {
        // given

        // insert userA data
        val userA = user1
        val clientCA1 = "clientA1"
        val clientCA2 = "clientA2"
        userDAO.upsertUser(userA)
        clientDao.insertClients(listOf(insertedClient.copy(userA.id, id = clientCA1), insertedClient.copy(userA.id, id = clientCA2)))

        // insert userB data
        val userB = user1.copy(id = user1.id.copy(value = "b", domain = "b.com"))
        val clientCB1 = "clientB1"
        val clientCB2 = "clientB2"
        userDAO.upsertUser(userB)
        clientDao.insertClients(
            listOf(
                insertedClient.copy(userId = userB.id, id = clientCB1),
                insertedClient.copy(userId = userB.id, id = clientCB2)
            )
        )

        // insert 1:1 proteus between userA and userB
        conversationDAO.insertConversation(conversationEntity1.copy(id = userB.id, type = ConversationEntity.Type.ONE_ON_ONE))

        // insert 1:1 mls between userA and userB
        val protocolInfo = (conversationEntity2.protocolInfo as ConversationEntity.ProtocolInfo.MLS).copy(groupId = "groupAB")
        conversationDAO.insertConversation(
            conversationEntity2.copy(
                id = userB.id,
                type = ConversationEntity.Type.ONE_ON_ONE,
                protocolInfo = protocolInfo
            )
        )

        // insert an MLSGroup between userA and userB
        conversationDAO.insertConversation(conversationEntity4)
        memberDAO.insertMembersWithQualifiedId(
            listOf(
                MemberEntity(userA.id, MemberEntity.Role.Member),
                MemberEntity(userB.id, MemberEntity.Role.Member) // adding SelfUser as a member too
            ),
            conversationEntity4.id
        )

        // insert a proteus group between userA and userB
        conversationDAO.insertConversation(conversationEntity5)
        memberDAO.insertMembersWithQualifiedId(
            listOf(
                MemberEntity(userA.id, MemberEntity.Role.Member),
                MemberEntity(userB.id, MemberEntity.Role.Member) // adding SelfUser as a member too
            ),
            conversationEntity5.id
        )

        val expectedUserA = E2EIConversationClientInfoEntity(
            userId = userA.id,
            mlsGroupId = (conversationEntity4.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId,
            clientId = clientCA1
        )

        // then
        assertEquals(
            expectedUserA.copy(clientId = clientCA1), conversationDAO.getE2EIConversationClientInfoByClientId(clientCA1)
        )
        assertEquals(
            expectedUserA.copy(clientId = clientCA2), conversationDAO.getE2EIConversationClientInfoByClientId(clientCA2)
        )
    }

    @Test
    fun givenMLSGroupsAndProteusGroupsForGivenClients_whenGettingE2EIClientInfoByClientId_thenReturnsE2EIConversationClientInfo() =
        runTest {
            // given

            // insert userA data
            val userA = user1
            val clientCA1 = "clientA1"
            val clientCA2 = "clientA2"
            userDAO.upsertUser(userA)
            clientDao.insertClients(
                listOf(
                    insertedClient.copy(userId = userA.id, id = clientCA1),
                    insertedClient.copy(userId = userA.id, id = clientCA2)
                )
            )
            conversationDAO.insertConversation(conversationEntity1.copy(id = userA.id, type = ConversationEntity.Type.SELF))

            // insert userB data
            val userB = user1.copy(id = user1.id.copy(value = "b", domain = "b.com"))
            val clientCB1 = "clientB1"
            val clientCB2 = "clientB2"
            userDAO.upsertUser(userB)
            clientDao.insertClients(
                listOf(
                    insertedClient.copy(userId = userB.id, id = clientCB1),
                    insertedClient.copy(userId = userB.id, id = clientCB2)
                )
            )

            // insert 1:1 proteus between userA and userB
            conversationDAO.insertConversation(conversationEntity1.copy(id = userA.id, type = ConversationEntity.Type.ONE_ON_ONE))

            // insert an MLSGroup between userA and userB
            conversationDAO.insertConversation(conversationEntity4)
            memberDAO.insertMembersWithQualifiedId(
                listOf(
                    MemberEntity(userA.id, MemberEntity.Role.Member),
                    MemberEntity(userB.id, MemberEntity.Role.Member) // adding SelfUser as a member too
                ),
                conversationEntity4.id
            )

            // insert a proteus group between userA and userB
            conversationDAO.insertConversation(conversationEntity5)
            memberDAO.insertMembersWithQualifiedId(
                listOf(
                    MemberEntity(userA.id, MemberEntity.Role.Member),
                    MemberEntity(userB.id, MemberEntity.Role.Member) // adding SelfUser as a member too
                ),
                conversationEntity5.id
            )

            val expectedUserA = E2EIConversationClientInfoEntity(
                userId = userA.id,
                mlsGroupId = (conversationEntity4.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId,
                clientId = clientCA1
            )
            val expectedUserB = E2EIConversationClientInfoEntity(
                userId = userB.id,
                mlsGroupId = conversationEntity4.protocolInfo.groupId,
                clientId = clientCA1
            )

            // then
            assertEquals(
                expectedUserA.copy(clientId = clientCA1), conversationDAO.getE2EIConversationClientInfoByClientId(clientCA1)
            )
            assertEquals(
                expectedUserA.copy(clientId = clientCA2), conversationDAO.getE2EIConversationClientInfoByClientId(clientCA2)
            )
            assertEquals(
                expectedUserB.copy(clientId = clientCB1), conversationDAO.getE2EIConversationClientInfoByClientId(clientCB1)
            )
            assertEquals(
                expectedUserB.copy(clientId = clientCB2), conversationDAO.getE2EIConversationClientInfoByClientId(clientCB2)
            )
        }

    @Test
    fun givenOnlyProteusConversationExistsForGivenClients_whenGettingE2EIClientInfoByClientId_thenReturnsNull() = runTest {
        // given

        // insert userA data
        val userA = user1
        val clientCA1 = "clientA1"
        val clientCA2 = "clientA2"
        userDAO.upsertUser(userA)
        clientDao.insertClients(
            listOf(
                insertedClient.copy(userId = userA.id, id = clientCA1),
                insertedClient.copy(userId = userA.id, id = clientCA2)
            )
        )
        conversationDAO.insertConversation(conversationEntity1.copy(id = userA.id, type = ConversationEntity.Type.SELF))

        // insert userB data
        val userB = user1.copy(id = user1.id.copy(value = "b", domain = "b.com"))
        val clientCB1 = "clientB1"
        val clientCB2 = "clientB2"
        userDAO.upsertUser(userB)
        clientDao.insertClients(
            listOf(
                insertedClient.copy(userId = userB.id, id = clientCB1),
                insertedClient.copy(userId = userB.id, id = clientCB2)
            )
        )

        // insert 1:1 proteus between userA and userB
        conversationDAO.insertConversation(conversationEntity1.copy(id = userA.id, type = ConversationEntity.Type.ONE_ON_ONE))

        // insert a group proteus between userA and userB
        conversationDAO.insertConversation(conversationEntity5)
        memberDAO.insertMembersWithQualifiedId(
            listOf(
                MemberEntity(userA.id, MemberEntity.Role.Member),
                MemberEntity(userB.id, MemberEntity.Role.Member) // adding SelfUser as a member too
            ),
            conversationEntity5.id
        )

        // then
        assertNull(conversationDAO.getE2EIConversationClientInfoByClientId(clientCA1))
        assertNull(conversationDAO.getE2EIConversationClientInfoByClientId(clientCA2))
        assertNull(conversationDAO.getE2EIConversationClientInfoByClientId(clientCB1))
        assertNull(conversationDAO.getE2EIConversationClientInfoByClientId(clientCB2))
    }

    @Test
    fun givenMLSSelfConversationExists_whenGettingE2EIClientInfoByClientId_thenReturnsMLSGroupId() = runTest {
        // given
        val clientId = "id0"
        val expected = E2EIConversationClientInfoEntity(
            userId = user1.id,
            mlsGroupId = (conversationEntity2.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId,
            clientId = clientId
        )
        userDAO.upsertUser(user1)
        clientDao.insertClients(
            listOf(
                insertedClient.copy(userId = user1.id, id = clientId),
                insertedClient.copy(userId = user1.id, id = "id1")
            )
        )
        userDAO.upsertUser(user1)
        conversationDAO.insertConversation(conversationEntity1.copy(id = user1.id, type = ConversationEntity.Type.SELF))
        conversationDAO.insertConversation(conversationEntity2.copy(id = user1.id, type = ConversationEntity.Type.SELF))

        // then
        assertEquals(
            expected,
            conversationDAO.getE2EIConversationClientInfoByClientId(clientId)
        )
    }

    @Test
    fun givenNotEstablishedMLSConversationExists_whenGettingE2EIClientInfoByClientId_thenReturnsNull() = runTest {
        // given
        val clientId = "id0"
        userDAO.upsertUser(user1)

        clientDao.insertClients(
            listOf(
                insertedClient.copy(userId = user1.id, id = clientId), insertedClient.copy(
                    userId = user1.id,
                    id = "id1"
                )
            )
        )

        conversationDAO.insertConversation(conversationEntity1.copy(id = user1.id, type = ConversationEntity.Type.SELF))
        conversationDAO.insertConversation(conversationEntity3)
        memberDAO.insertMembersWithQualifiedId(
            listOf(
                MemberEntity(user1.id, MemberEntity.Role.Admin),
            ),
            conversationEntity3.id
        )
        // then
        assertNull(conversationDAO.getE2EIConversationClientInfoByClientId(clientId))
    }

    @Test
    fun givenNotEstablishedMLSConversationExists_whenGettingMLSGroupIdByUserId_thenReturnsNull() = runTest {
        // given
        val clientId = "id0"
        userDAO.upsertUser(user1)
        userDAO.upsertUser(user2)

        conversationDAO.insertConversation(conversationEntity1.copy(id = user1.id, type = ConversationEntity.Type.SELF))
        conversationDAO.insertConversation(conversationEntity3)
        memberDAO.insertMembersWithQualifiedId(
            listOf(
                MemberEntity(user1.id, MemberEntity.Role.Admin),
                MemberEntity(user2.id, MemberEntity.Role.Admin),
            ),
            conversationEntity3.id
        )
        // then
        assertNull(conversationDAO.getMLSGroupIdByUserId(user1.id))
    }

    @Test
    fun givenEstablishedMLSConversationExists_whenGettingMLSGroupIdByUserId_thenReturnsMLSGroupId() = runTest {
        // given
        val expected = (conversationEntity4.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId

        conversationDAO.insertConversation(conversationEntity1.copy(id = user1.id, type = ConversationEntity.Type.SELF))
        conversationDAO.insertConversation(conversationEntity4)
        memberDAO.insertMembersWithQualifiedId(
            listOf(
                MemberEntity(user1.id, MemberEntity.Role.Admin),
                MemberEntity(user2.id, MemberEntity.Role.Admin),
                MemberEntity(selfUserId, MemberEntity.Role.Admin),
            ),
            conversationEntity4.id
        )
        // then
        assertEquals(expected, conversationDAO.getMLSGroupIdByUserId(user1.id))
    }

    @Test
    fun givenEstablishedMLSConversationExistsButSelfUserIsNotMember_whenGettingMLSGroupIdByUserId_thenNull() = runTest {
        // given
        conversationDAO.insertConversation(conversationEntity1.copy(id = user1.id, type = ConversationEntity.Type.SELF))
        conversationDAO.insertConversation(conversationEntity4)
        memberDAO.insertMembersWithQualifiedId(
            listOf(
                MemberEntity(user1.id, MemberEntity.Role.Admin),
                MemberEntity(user2.id, MemberEntity.Role.Admin),
            ),
            conversationEntity4.id
        )
        // then
        assertEquals(null, conversationDAO.getMLSGroupIdByUserId(user1.id))
    }

    @Test
    fun givenMLSSelfConversationDoesNotExists_whenGettingE2EIClientInfoByClientId_thenShouldReturnNull() = runTest {
        // given
        val clientId = "id0"
        userDAO.upsertUser(user1)
        clientDao.insertClients(
            listOf(
                insertedClient.copy(userId = user1.id, id = clientId),
                insertedClient.copy(userId = user1.id, id = "id1")
            )
        )
        userDAO.upsertUser(user1)
        conversationDAO.insertConversation(conversationEntity1.copy(id = user1.id, type = ConversationEntity.Type.SELF))

        // then
        assertNull(conversationDAO.getE2EIConversationClientInfoByClientId(clientId))
    }

    private suspend fun insertTeamUserAndMember(team: TeamEntity, user: UserEntity, conversationId: QualifiedIDEntity) {
        teamDAO.insertTeam(team)
        userDAO.upsertUser(user)
        // should be inserted AFTER inserting the conversation!!!
        memberDAO.insertMembersWithQualifiedId(
            listOf(
                MemberEntity(user.id, MemberEntity.Role.Member),
                MemberEntity(selfUserId, MemberEntity.Role.Member) // adding SelfUser as a member too
            ),
            conversationId
        )
    }

    private suspend fun insertSelfMember(conversationId: QualifiedIDEntity) {
        memberDAO.insertMember(MemberEntity(selfUserId, MemberEntity.Role.Member), conversationId)
    }

    @Test
    fun givenNewLegalHoldStatus_whenUpdating_thenShouldReturnTrue() = runTest {
        // given
        val conversationId = QualifiedIDEntity("conversationId", "domain")
        conversationDAO.insertConversation(conversationEntity1.copy(conversationId))
        conversationDAO.updateLegalHoldStatus(conversationId, ConversationEntity.LegalHoldStatus.DISABLED)
        // when
        val result = conversationDAO.updateLegalHoldStatus(conversationId, ConversationEntity.LegalHoldStatus.ENABLED)
        // then
        assertEquals(true, result)
    }

    @Test
    fun givenTheSameLegalHoldStatus_whenUpdating_thenShouldReturnFalse() = runTest {
        // given
        val conversationId = QualifiedIDEntity("conversationId", "domain")
        conversationDAO.insertConversation(conversationEntity1.copy(conversationId))
        conversationDAO.updateLegalHoldStatus(conversationId, ConversationEntity.LegalHoldStatus.DISABLED)
        // when
        val result = conversationDAO.updateLegalHoldStatus(conversationId, ConversationEntity.LegalHoldStatus.DISABLED)
        // then
        assertEquals(false, result)
    }

    @Test
    fun givenNewLegalHoldStatusChangeNotifiedFlag_whenUpdating_thenShouldReturnTrue() = runTest {
        // given
        val conversationId = QualifiedIDEntity("conversationId", "domain")
        conversationDAO.insertConversation(conversationEntity1.copy(conversationId))
        conversationDAO.updateLegalHoldStatusChangeNotified(conversationId, true)
        // when
        val result = conversationDAO.updateLegalHoldStatusChangeNotified(conversationId, false)
        // then
        assertEquals(true, result)
    }

    @Test
    fun givenTheSameLegalHoldStatusChangeNotifiedFlag_whenUpdating_thenShouldReturnFalse() = runTest {
        // given
        val conversationId = QualifiedIDEntity("conversationId", "domain")
        conversationDAO.insertConversation(conversationEntity1.copy(conversationId))
        conversationDAO.updateLegalHoldStatusChangeNotified(conversationId, true)
        // when
        val result = conversationDAO.updateLegalHoldStatusChangeNotified(conversationId, true)
        // then
        assertEquals(false, result)
    }

    @Test
    fun givenLegalHoldStatus_whenObserving_thenShouldReturnCorrectValue() = runTest {
        // given
        val conversationId = QualifiedIDEntity("conversationId", "domain")
        conversationDAO.insertConversation(conversationEntity1.copy(id = conversationId))
        conversationDAO.updateLegalHoldStatus(conversationId, ConversationEntity.LegalHoldStatus.ENABLED)
        // when
        val result = conversationDAO.observeLegalHoldStatus(conversationId).first()
        // then
        assertEquals(ConversationEntity.LegalHoldStatus.ENABLED, result)
    }

    @Test
    fun givenLegalHoldStatusChangeNotified_whenObserving_thenShouldReturnCorrectValue() = runTest {
        // given
        val conversationId = QualifiedIDEntity("conversationId", "domain")
        conversationDAO.insertConversation(conversationEntity1.copy(conversationId))
        conversationDAO.updateLegalHoldStatusChangeNotified(conversationId, false)
        // when
        val result = conversationDAO.observeLegalHoldStatusChangeNotified(conversationId).first()
        // then
        assertEquals(false, result)
    }

    @Test
    fun givenOnlyProteusConversation_whenGettingMLSGroupIdByConversationId_thenShouldReturnNull() = runTest {
        // given
        val conversationId = QualifiedIDEntity("conversationId", "domain")
        conversationDAO.insertConversation(conversationEntity1.copy(id = conversationId))

        // when
        val result = conversationDAO.getMLSGroupIdByConversationId(conversationId)

        // then
        assertNull(result)
    }

    @Test
    fun givenNotEstablishedMLSConversation_whenGettingMLSGroupIdByConversationId_thenShouldReturnNull() = runTest {
        // given
        val conversationId = QualifiedIDEntity("conversationId", "domain")
        conversationDAO.insertConversation(conversationEntity3.copy(conversationId))

        // when
        val result = conversationDAO.getMLSGroupIdByConversationId(conversationId)

        // then
        assertNull(result)
    }

    @Test
    fun givenEstablishedMLSConversation_whenGettingMLSGroupIdByConversationId_thenShouldReturnMLSGroupId() = runTest {
        // given
        val expected = (conversationEntity4.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId
        val conversationId = QualifiedIDEntity("conversationId", "domain")
        conversationDAO.insertConversation(conversationEntity4.copy(conversationId))

        // when
        val result = conversationDAO.getMLSGroupIdByConversationId(conversationId)

        // then
        assertEquals(expected, result)
    }

    @Test
    fun givenEstablishedMLSConversation_whenGettingMLSGroupIdByUserId_thenShouldReturnMLSGroupId() = runTest {
        // given
        val expected = (conversationEntity4.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId
        val conversationId = QualifiedIDEntity("conversationId", "domain")
        conversationDAO.insertConversation(conversationEntity4.copy(conversationId))

        // when
        val result = conversationDAO.getMLSGroupIdByConversationId(conversationId)

        // then
        assertEquals(expected, result)
    }

    @Test
    fun givenEstablishedSelfMLSConversation_whenGettingEstablishedSelfMLSGroupId_thenShouldReturnEstablishedSelfMLSGroupId() = runTest {
        // given
        val expected = (conversationEntity4.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId
        conversationDAO.insertConversation(
            conversationEntity4.copy(
                type = ConversationEntity.Type.SELF
            )
        )

        // when
        val result = conversationDAO.getEstablishedSelfMLSGroupId()

        // then
        assertEquals(
            expected,
            result
        )
    }

    @Test
    fun givenConversationWithGuestLink_whenCallingDelete_thenTheLinkIsDeleted() = runTest {
        val conversationId = QualifiedIDEntity("conversationId", "domain")
        conversationDAO.insertConversation(conversationEntity1.copy(conversationId))
        conversationDAO.updateGuestRoomLink(conversationId, "link", true)

        conversationDAO.observeGuestRoomLinkByConversationId(conversationId).first().let {
            assertEquals(ConversationGuestLinkEntity("link", true), it)
        }

        conversationDAO.deleteGuestRoomLink(conversationId)

        conversationDAO.observeGuestRoomLinkByConversationId(conversationId).first().let {
            assertEquals(null, it)
        }
    }

    @Test
    fun givenInsertedConversations_whenGettingConversationByInexistingGroupId_thenReturnNull() = runTest {
        // given
        val expected = null
        conversationDAO.insertConversation(conversationEntity4)

        // when
        val result = conversationDAO.getConversationByGroupID("call_subconversation_groupid")

        // then
        assertEquals(
            expected,
            result
        )
    }

    @Test
    fun givenConversationMembers_whenCallingSelectGroupStatusMembersNamesAndHandles_thenReturn() = runTest {
        // given
        val conversationId = QualifiedIDEntity("conversationId", "domain")
        val groupId = "groupId"

        val mlsConversation = conversationEntity1.copy(
            id = conversationId,
            protocolInfo = ConversationEntity.ProtocolInfo.MLS(
                groupId = groupId,
                groupState = ConversationEntity.GroupState.ESTABLISHED,
                keyingMaterialLastUpdate = Instant.fromEpochMilliseconds(0),
                cipherSuite = ConversationEntity.CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519,
                epoch = 0UL
            )
        )

        val users = listOf(user1, user2, user3)
        val members = listOf(
            MemberEntity(user1.id, MemberEntity.Role.Admin),
            MemberEntity(user2.id, MemberEntity.Role.Member),
            MemberEntity(user3.id, MemberEntity.Role.Member)
        )

        val expected = EpochChangesDataEntity(
            conversationId,
            mlsVerificationStatus = mlsConversation.mlsVerificationStatus,
            members = mapOf(
                user1.id to NameAndHandleEntity(user1.name, user1.handle),
                user2.id to NameAndHandleEntity(user2.name, user2.handle),
                user3.id to NameAndHandleEntity(user3.name, user3.handle)
            )
        )

        conversationDAO.insertConversation(mlsConversation)
        userDAO.insertOrIgnoreUsers(users)
        memberDAO.insertMembersWithQualifiedId(members, conversationId)

        // when
        val result = conversationDAO.selectGroupStatusMembersNamesAndHandles(groupId)

        // then
        assertEquals(expected, result)
    }

    @Test
    fun givenConversations_whenGettingConversationByIdAndUpdated_thenGetNewEmittedState() = runTest(dispatcher) {
        conversationDAO.insertConversation(conversationEntity1)
        insertTeamUserAndMember(team, user1, conversationEntity1.id)
        conversationDAO.observeConversationDetailsById(conversationEntity1.id).test {
            val result = awaitItem()
            assertEquals(conversationEntity1.toViewEntity(user1), result)

            conversationDAO.updateConversationMutedStatus(
                conversationEntity1.id,
                ConversationEntity.MutedStatus.MENTIONS_MUTED,
                Clock.System.now()
            )
            val result2 = awaitItem()
            assertEquals(ConversationEntity.MutedStatus.MENTIONS_MUTED, result2?.mutedStatus)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenChannelInserted_whenGettingConversationById_thenItShouldBeChannel() = runTest(dispatcher) {
        val conversation = conversationEntity1.copy(type = ConversationEntity.Type.CHANNEL)
        conversationDAO.insertConversation(conversation)
        val result = conversationDAO.observeConversationById(conversation.id).first()!!
        assertEquals(ConversationEntity.Type.CHANNEL, result.type)
    }

    @Test
    fun givenChannelInserted_whenGettingConversationDetailsById_thenItShouldBeChannel() = runTest(dispatcher) {
        val conversation = conversationEntity1.copy(type = ConversationEntity.Type.CHANNEL)
        conversationDAO.insertConversation(conversation)
        val result = conversationDAO.getConversationDetailsById(conversation.id)!!
        assertEquals(ConversationEntity.Type.CHANNEL, result.type)
    }

    @Test
    fun givenChannelInserted_whenGettingAllFilteringByChannels_thenItShouldReturnChannel() = runTest(dispatcher) {
        val conversation = conversationEntity1.copy(type = ConversationEntity.Type.CHANNEL)
        conversationDAO.insertConversation(conversation)

        val result = conversationDAO.getAllConversationDetails(false, ConversationFilterEntity.CHANNELS).first()
        val ids = result.map { it.id }

        assertContentEquals(listOf(conversation.id), ids)
    }

    @Test
    fun givenMultipleConversationsInserted_whenGettingAllFilteringByChannels_thenItShouldReturnChannels() = runTest(dispatcher) {
        val channel = conversationEntity1.copy(
            id = QualifiedIDEntity("CHANNEL", "test"),
            type = ConversationEntity.Type.CHANNEL,
        )
        val request = conversationEntity1.copy(
            id = QualifiedIDEntity("CONNECTION_PENDING", "test"),
            type = ConversationEntity.Type.CONNECTION_PENDING
        )
        val group = conversationEntity1.copy(
            id = QualifiedIDEntity("GROUP", "test"),
            type = ConversationEntity.Type.GROUP
        )
        val oneOnOne = conversationEntity1.copy(
            id = QualifiedIDEntity("ONE_ON_ONE", "test"),
            type = ConversationEntity.Type.ONE_ON_ONE
        )
        conversationDAO.insertConversations(listOf(channel, request, group, oneOnOne))

        val result = conversationDAO.getAllConversationDetails(false, ConversationFilterEntity.CHANNELS).first()
        val ids = result.map { it.id }

        assertContentEquals(listOf(channel.id), ids)
    }

    @Test
    fun givenExistingConversation_whenMarkedAsDeletedLocally_thenDoNotReturnConversationDetails() = runTest(dispatcher) {
        conversationDAO.insertConversation(conversationEntity1)
        conversationDAO.setConversationDeletedLocally(conversationEntity1.id, true)
        val getResult = try {
            conversationDAO.getConversationDetailsById(conversationEntity1.id)
        } catch (npe: NullPointerException) {
            null
        }
        assertNull(getResult)
    }

    @Test
    fun givenExistingConversation_whenLocalDeletionIsPending_thenMarkAndEnqueueTogether() = runTest(dispatcher) {
        conversationDAO.insertConversation(conversationEntity1)

        conversationDAO.markConversationDeletedLocallyPending(
            conversationEntity1.id,
            PendingActionType.PENDING_LOCAL_DELETION,
            100L,
        )

        val details = try {
            conversationDAO.getConversationDetailsById(conversationEntity1.id)
        } catch (npe: NullPointerException) {
            null
        }
        assertNull(details)
        assertEquals(
            listOf(PendingActionEntity(conversationEntity1.id, 100L)),
            pendingActionDAO.getByActionType(PendingActionType.PENDING_LOCAL_DELETION),
        )
    }

    @Test
    fun givenExistingConversation_whenMarkedAsDeletedLocally_thenConversationCanStillBeDeleted() = runTest(dispatcher) {
        conversationDAO.insertConversation(conversationEntity1)
        conversationDAO.setConversationDeletedLocally(conversationEntity1.id, true)
        val deleteResult = conversationDAO.deleteConversationByQualifiedID(conversationEntity1.id)
        assertTrue(deleteResult)
    }

    @Test
    fun givenConversationExists_whenUpdateMLSGroupIdAndState_thenAllFieldsAreUpdated() = runTest(dispatcher) {
        conversationDAO.insertConversation(conversationEntity2)

        val newGroupId = "updated_group_id"
        val newState = ConversationEntity.GroupState.ESTABLISHED
        val newEpoch = 42L

        conversationDAO.updateMLSGroupIdAndState(conversationEntity2.id, newGroupId, newEpoch, newState)

        val updatedConversation = conversationDAO.getConversationById(conversationEntity2.id)
        assertNotNull(updatedConversation)
        val protocolInfo = updatedConversation.protocolInfo as ConversationEntity.ProtocolInfo.MLS
        assertEquals(newGroupId, protocolInfo.groupId)
        assertEquals(newState, protocolInfo.groupState)
        assertEquals(newEpoch, protocolInfo.epoch.toLong())
    }

    @Test
    fun givenConversationWithExistingGroupId_whenUpdateMLSGroupIdAndState_thenGroupIdIsReplaced() = runTest(dispatcher) {
        val originalGroupId = "original_group_id"
        val originalConversation = conversationEntity1.copy(
            protocolInfo = ConversationEntity.ProtocolInfo.MLS(
                groupId = originalGroupId,
                groupState = ConversationEntity.GroupState.ESTABLISHED,
                epoch = 0UL,
                keyingMaterialLastUpdate = Instant.DISTANT_PAST,
                cipherSuite = ConversationEntity.CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
            )
        )
        conversationDAO.insertConversation(originalConversation)

        val newGroupId = "new_group_id"
        val newState = ConversationEntity.GroupState.PENDING_CREATION
        val newEpoch = 44L

        conversationDAO.updateMLSGroupIdAndState(originalConversation.id, newGroupId, newEpoch, newState)

        val updatedConversation = conversationDAO.getConversationById(originalConversation.id)
        assertNotNull(updatedConversation)
        val protocolInfo = updatedConversation.protocolInfo as ConversationEntity.ProtocolInfo.MLS
        assertEquals(newGroupId, protocolInfo.groupId)
        assertEquals(newState, protocolInfo.groupState)
        assertEquals(newEpoch, protocolInfo.epoch.toLong())
    }

    @Test
    fun givenNonExistentConversation_whenUpdateMLSGroupIdAndState_thenNoErrorOccurs() = runTest(dispatcher) {
        val nonExistentId = QualifiedIDEntity("non_existent", "domain.com")
        val newGroupId = "new_group_id"
        val newState = ConversationEntity.GroupState.ESTABLISHED
        val newEpoch = 44L

        conversationDAO.updateMLSGroupIdAndState(nonExistentId, newGroupId, newEpoch, newState)

        val conversation = conversationDAO.getConversationById(nonExistentId)
        assertNull(conversation)
    }

    @Test
    fun givenMultipleStates_whenUpdateMLSGroupIdAndState_thenCorrectStateIsSet() = runTest(dispatcher) {
        val states = listOf(
            ConversationEntity.GroupState.PENDING_CREATION,
            ConversationEntity.GroupState.PENDING_JOIN,
            ConversationEntity.GroupState.PENDING_WELCOME_MESSAGE,
            ConversationEntity.GroupState.ESTABLISHED
        )

        states.forEachIndexed { index, state ->
            val conversationId = QualifiedIDEntity("conversation_$index", "domain.com")
            val conversation = conversationEntity2.copy(id = conversationId)
            conversationDAO.insertConversation(conversation)

            val newGroupId = "group_id_$index"
            val newEpoch = index.toLong()

            conversationDAO.updateMLSGroupIdAndState(conversationId, newGroupId, newEpoch, state)

            val updatedConversation = conversationDAO.getConversationById(conversationId)
            assertNotNull(updatedConversation)
            val protocolInfo = updatedConversation.protocolInfo as ConversationEntity.ProtocolInfo.MLS
            assertEquals(newGroupId, protocolInfo.groupId)
            assertEquals(state, protocolInfo.groupState)
        }
    }

    @Test
    fun givenConnectionPendingWithOtherUserId_whenGettingAllConversationsWithEvents_thenShouldReturnIt() = runTest(dispatcher) {
        val fromArchive = false
        val conversationId = QualifiedIDEntity("connection-conversation", "domain")
        val connectionPendingConversation = conversationEntity1.copy(
            id = conversationId,
            type = ConversationEntity.Type.CONNECTION_PENDING,
            name = null
        )
        val connectionEntity = ConnectionEntity(
            conversationId = conversationId.value,
            from = selfUserId.value,
            lastUpdateDate = Instant.DISTANT_PAST,
            qualifiedConversationId = conversationId,
            qualifiedToId = user1.id,
            status = ConnectionEntity.State.PENDING,
            toId = user1.id.value,
        )

        userDAO.upsertUser(user1.copy(name = null))
        conversationDAO.insertConversation(connectionPendingConversation)
        connectionDAO.insertConnection(connectionEntity)

        conversationListWithEvents(fromArchive).let {
            assertEquals(1, it.size)
            assertEquals(connectionPendingConversation.id, it.first().conversationViewEntity.id)
            assertEquals(ConversationEntity.Type.CONNECTION_PENDING, it.first().conversationViewEntity.type)
            assertEquals(user1.id, it.first().conversationViewEntity.otherUserId)
        }
    }

    @Test
    fun givenMLSConversationWithPendingAfterReset_whenGettingWithStrictFilter_thenShouldReturnIt() = runTest(dispatcher) {
        val fromArchive = false
        val mlsConversation = conversationEntity1.copy(
            type = ConversationEntity.Type.GROUP,
            protocolInfo = ConversationEntity.ProtocolInfo.MLS(
                "mls-group-pending-reset",
                ConversationEntity.GroupState.PENDING_AFTER_RESET,
                0UL,
                Instant.parse("2021-03-30T15:36:00.000Z"),
                cipherSuite = ConversationEntity.CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
            )
        )

        conversationDAO.insertConversation(mlsConversation)
        memberDAO.insertMember(MemberEntity(selfUserId, MemberEntity.Role.Member), mlsConversation.id)

        conversationListWithEvents(
            fromArchive = fromArchive,
            strictMLSFilter = true
        ).let {
            assertEquals(1, it.size)
            assertEquals(mlsConversation.id, it.first().conversationViewEntity.id)
            assertEquals(ConversationEntity.Type.GROUP, it.first().conversationViewEntity.type)
            val protocolInfo = it.first().conversationViewEntity.protocolInfo as ConversationEntity.ProtocolInfo.MLS
            assertEquals(ConversationEntity.GroupState.PENDING_AFTER_RESET, protocolInfo.groupState)
        }
    }

    @Test
    fun givenMLSConversationWithPendingJoin_whenGettingWithStrictFilter_thenShouldNotReturnIt() = runTest(dispatcher) {
        val fromArchive = false
        val mlsConversation = conversationEntity1.copy(
            type = ConversationEntity.Type.GROUP,
            protocolInfo = ConversationEntity.ProtocolInfo.MLS(
                "mls-group-pending-join",
                ConversationEntity.GroupState.PENDING_JOIN,
                0UL,
                Instant.parse("2021-03-30T15:36:00.000Z"),
                cipherSuite = ConversationEntity.CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
            )
        )

        conversationDAO.insertConversation(mlsConversation)
        memberDAO.insertMember(MemberEntity(selfUserId, MemberEntity.Role.Member), mlsConversation.id)

        conversationListWithEvents(
            fromArchive = fromArchive,
            strictMLSFilter = true
        ).let {
            assertEquals(0, it.size)
        }
    }

    @Test
    fun givenMLSConversationWithPendingJoin_whenGettingWithNonStrictFilter_thenShouldReturnIt() = runTest(dispatcher) {
        val fromArchive = false
        val mlsConversation = conversationEntity1.copy(
            type = ConversationEntity.Type.GROUP,
            protocolInfo = ConversationEntity.ProtocolInfo.MLS(
                "mls-group-pending-join-non-strict",
                ConversationEntity.GroupState.PENDING_JOIN,
                0UL,
                Instant.parse("2021-03-30T15:36:00.000Z"),
                cipherSuite = ConversationEntity.CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
            )
        )

        conversationDAO.insertConversation(mlsConversation)
        memberDAO.insertMember(MemberEntity(selfUserId, MemberEntity.Role.Member), mlsConversation.id)

        conversationListWithEvents(
            fromArchive = fromArchive,
            strictMLSFilter = false
        ).let {
            assertEquals(1, it.size)
            assertEquals(mlsConversation.id, it.first().conversationViewEntity.id)
            assertEquals(ConversationEntity.Type.GROUP, it.first().conversationViewEntity.type)
            val protocolInfo = it.first().conversationViewEntity.protocolInfo as ConversationEntity.ProtocolInfo.MLS
            assertEquals(ConversationEntity.GroupState.PENDING_JOIN, protocolInfo.groupState)
        }
    }

    /** Reads the first page of the conversation list through the paged query the app uses. */
    private suspend fun conversationListWithEvents(
        fromArchive: Boolean = false,
        onlyInteractionEnabled: Boolean = false,
        newActivitiesOnTop: Boolean = false,
        ongoingCallConversationIds: List<QualifiedIDEntity> = emptyList(),
        strictMLSFilter: Boolean = true,
    ): List<ConversationDetailsWithEventsEntity> {
        val pagingSource = conversationDAO.platformExtensions.getPagerForConversationDetailsWithEventsSearch(
            queryConfig = ConversationExtensions.QueryConfig(
                fromArchive = fromArchive,
                onlyInteractionEnabled = onlyInteractionEnabled,
                newActivitiesOnTop = newActivitiesOnTop,
                ongoingCallConversationIds = ongoingCallConversationIds,
                strictMlsFilter = strictMLSFilter,
            ),
            pagingConfig = PagingConfig(CONVERSATION_LIST_PAGE_SIZE),
        ).pagingSource
        val page = pagingSource.load(PagingSource.LoadParams.Refresh(null, CONVERSATION_LIST_PAGE_SIZE, false))
        return assertIs<PagingSource.LoadResult.Page<Int, ConversationDetailsWithEventsEntity>>(page).data
    }

    private fun ConversationEntity.toViewEntity(userEntity: UserEntity? = null): ConversationViewEntity {
        val protocol: ConversationEntity.Protocol
        val mlsGroupId: String?
        val mlsLastKeyingMaterialUpdate: Instant
        val mlsGroupState: ConversationEntity.GroupState

        val protocolInfoTmp = protocolInfo
        if (protocolInfoTmp is ConversationEntity.ProtocolInfo.MLSCapable) {
            protocol = if (protocolInfoTmp is ConversationEntity.ProtocolInfo.MLS) {
                ConversationEntity.Protocol.MLS
            } else {
                ConversationEntity.Protocol.MIXED
            }
            mlsGroupId = protocolInfoTmp.groupId
            mlsLastKeyingMaterialUpdate = protocolInfoTmp.keyingMaterialLastUpdate
            mlsGroupState = protocolInfoTmp.groupState
        } else {
            protocol = ConversationEntity.Protocol.PROTEUS
            mlsGroupId = null
            mlsLastKeyingMaterialUpdate = Instant.fromEpochMilliseconds(MLS_DEFAULT_LAST_KEY_MATERIAL_UPDATE_MILLI)
            mlsGroupState = ConversationEntity.GroupState.ESTABLISHED
        }
        return ConversationViewEntity(
            id = id,
            name = if (type == ConversationEntity.Type.ONE_ON_ONE) userEntity?.name else name,
            type = type,
            previewAssetId = null,
            mutedStatus = mutedStatus,
            teamId = if (type == ConversationEntity.Type.ONE_ON_ONE) userEntity?.team else teamId,
            lastModifiedDate = lastModifiedDate,
            lastReadDate = lastReadDate,
            userAvailabilityStatus = if (type == ConversationEntity.Type.ONE_ON_ONE) userEntity?.availabilityStatus else null,
            userType = if (type == ConversationEntity.Type.ONE_ON_ONE) userEntity?.userType else null,
            botService = null,
            userDeleted = if (type == ConversationEntity.Type.ONE_ON_ONE) userEntity?.deleted else null,
            connectionStatus = if (type == ConversationEntity.Type.ONE_ON_ONE) userEntity?.connectionStatus else null,
            otherUserId = if (type == ConversationEntity.Type.ONE_ON_ONE) userEntity?.id else null,
            lastNotificationDate = lastNotificationDate,
            protocolInfo = protocolInfo,
            accessList = access,
            accessRoleList = accessRole,
            protocol = protocol,
            mlsCipherSuite = ConversationEntity.CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519,
            mlsEpoch = 0L,
            mlsGroupId = mlsGroupId,
            mlsLastKeyingMaterialUpdateDate = mlsLastKeyingMaterialUpdate,
            mlsGroupState = mlsGroupState,
            mlsProposalTimer = null,
            mutedTime = mutedTime,
            creatorId = creatorId,
            selfRole = MemberEntity.Role.Member,
            receiptMode = ConversationEntity.ReceiptMode.DISABLED,
            messageTimer = messageTimer,
            userMessageTimer = null,
            userDefederated = if (type == ConversationEntity.Type.ONE_ON_ONE) userEntity?.defederated else null,
            archived = false,
            archivedDateTime = null,
            mlsVerificationStatus = ConversationEntity.VerificationStatus.NOT_VERIFIED,
            proteusVerificationStatus = ConversationEntity.VerificationStatus.DEGRADED,
            userSupportedProtocols = if (type == ConversationEntity.Type.ONE_ON_ONE) userEntity?.supportedProtocols else null,
            userActiveOneOnOneConversationId =
                if (type == ConversationEntity.Type.ONE_ON_ONE) userEntity?.activeOneOnOneConversationId else null,
            legalHoldStatus = ConversationEntity.LegalHoldStatus.DISABLED,
            accentId = if (type == ConversationEntity.Type.ONE_ON_ONE) userEntity?.accentId ?: 0 else 0,
            isFavorite = false,
            folderName = null,
            folderId = null,
            channelAccess = ConversationEntity.ChannelAccess.PRIVATE,
            channelAddPermission = ConversationEntity.ChannelAddPermission.EVERYONE,
            wireCell = null,
            historySharingRetentionSeconds = historySharingRetentionSeconds,
        )
    }

    @Test
    fun givenConversationInPendingAfterReset_whenUpdatingToEstablished_thenStateIsUpdated() = runTest(dispatcher) {
        val conversation = conversationEntity3.copy(
            protocolInfo = ConversationEntity.ProtocolInfo.MLS(
                groupId = (conversationEntity3.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId,
                groupState = ConversationEntity.GroupState.PENDING_AFTER_RESET,
                epoch = 123UL,
                cipherSuite = ConversationEntity.CipherSuite.MLS_256_DHKEMP521_AES256GCM_SHA512_P521,
                keyingMaterialLastUpdate = Instant.DISTANT_PAST
            )
        )
        conversationDAO.insertConversation(conversation)

        conversationDAO.updateConversationGroupState(
            ConversationEntity.GroupState.ESTABLISHED,
            (conversation.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId
        )

        val result = conversationDAO.getConversationDetailsById(conversation.id)
        assertEquals(
            ConversationEntity.GroupState.ESTABLISHED,
            (result?.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupState
        )
    }

    @Test
    fun givenConversationInPendingAfterReset_whenUpdatingToPendingJoin_thenStateIsNotUpdated() = runTest(dispatcher) {
        val conversation = conversationEntity3.copy(
            protocolInfo = ConversationEntity.ProtocolInfo.MLS(
                groupId = (conversationEntity3.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId,
                groupState = ConversationEntity.GroupState.PENDING_AFTER_RESET,
                epoch = 123UL,
                cipherSuite = ConversationEntity.CipherSuite.MLS_256_DHKEMP521_AES256GCM_SHA512_P521,
                keyingMaterialLastUpdate = Instant.DISTANT_PAST
            )
        )
        conversationDAO.insertConversation(conversation)

        conversationDAO.updateConversationGroupState(
            ConversationEntity.GroupState.PENDING_JOIN,
            (conversation.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId
        )

        val result = conversationDAO.getConversationDetailsById(conversation.id)
        assertEquals(
            ConversationEntity.GroupState.PENDING_AFTER_RESET,
            (result?.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupState
        )
    }

    @Test
    fun givenConversationInPendingCreation_whenUpdatingToPendingAfterReset_thenStateIsUpdated() = runTest(dispatcher) {
        val conversation = conversationEntity3.copy(
            protocolInfo = ConversationEntity.ProtocolInfo.MLS(
                groupId = (conversationEntity3.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId,
                groupState = ConversationEntity.GroupState.PENDING_CREATION,
                epoch = 123UL,
                cipherSuite = ConversationEntity.CipherSuite.MLS_256_DHKEMP521_AES256GCM_SHA512_P521,
                keyingMaterialLastUpdate = Instant.DISTANT_PAST
            )
        )
        conversationDAO.insertConversation(conversation)

        conversationDAO.updateConversationGroupState(
            ConversationEntity.GroupState.PENDING_AFTER_RESET,
            (conversation.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId
        )

        val result = conversationDAO.getConversationDetailsById(conversation.id)
        assertEquals(
            ConversationEntity.GroupState.PENDING_AFTER_RESET,
            (result?.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupState
        )
    }

    @Test
    fun givenConversationInEstablished_whenUpdatingToPendingAfterReset_thenStateIsUpdated() = runTest(dispatcher) {
        val conversation = conversationEntity3.copy(
            protocolInfo = ConversationEntity.ProtocolInfo.MLS(
                groupId = (conversationEntity3.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId,
                groupState = ConversationEntity.GroupState.ESTABLISHED,
                epoch = 123UL,
                cipherSuite = ConversationEntity.CipherSuite.MLS_256_DHKEMP521_AES256GCM_SHA512_P521,
                keyingMaterialLastUpdate = Instant.DISTANT_PAST
            )
        )
        conversationDAO.insertConversation(conversation)

        conversationDAO.updateConversationGroupState(
            ConversationEntity.GroupState.PENDING_AFTER_RESET,
            (conversation.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId
        )

        val result = conversationDAO.getConversationDetailsById(conversation.id)
        assertEquals(
            ConversationEntity.GroupState.PENDING_AFTER_RESET,
            (result?.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupState
        )
    }

    @Test
    fun givenConversationInEstablished_whenUpdatingToPendingJoin_thenStateIsUpdated() = runTest(dispatcher) {
        val conversation = conversationEntity3.copy(
            protocolInfo = ConversationEntity.ProtocolInfo.MLS(
                groupId = (conversationEntity3.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId,
                groupState = ConversationEntity.GroupState.ESTABLISHED,
                epoch = 123UL,
                cipherSuite = ConversationEntity.CipherSuite.MLS_256_DHKEMP521_AES256GCM_SHA512_P521,
                keyingMaterialLastUpdate = Instant.DISTANT_PAST
            )
        )
        conversationDAO.insertConversation(conversation)

        conversationDAO.updateConversationGroupState(
            ConversationEntity.GroupState.PENDING_JOIN,
            (conversation.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId
        )

        val result = conversationDAO.getConversationDetailsById(conversation.id)
        assertEquals(
            ConversationEntity.GroupState.PENDING_JOIN,
            (result?.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupState
        )
    }

    @Test
    fun givenConversationInPendingJoin_whenUpdatingToEstablished_thenStateIsUpdated() = runTest(dispatcher) {
        val conversation = conversationEntity3.copy(
            protocolInfo = ConversationEntity.ProtocolInfo.MLS(
                groupId = (conversationEntity3.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId,
                groupState = ConversationEntity.GroupState.PENDING_JOIN,
                epoch = 123UL,
                cipherSuite = ConversationEntity.CipherSuite.MLS_256_DHKEMP521_AES256GCM_SHA512_P521,
                keyingMaterialLastUpdate = Instant.DISTANT_PAST
            )
        )
        conversationDAO.insertConversation(conversation)

        conversationDAO.updateConversationGroupState(
            ConversationEntity.GroupState.ESTABLISHED,
            (conversation.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId
        )

        val result = conversationDAO.getConversationDetailsById(conversation.id)
        assertEquals(
            ConversationEntity.GroupState.ESTABLISHED,
            (result?.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupState
        )
    }

    @Test
    fun givenUnreadMessagesAndReadDateBeforeMessages_whenUpdateReadDateAndGetHasUnreadEvents_thenReturnsTrue() = runTest(dispatcher) {
        // given
        conversationDAO.insertConversation(conversationEntity1)
        insertTeamUserAndMember(team, user1, conversationEntity1.id)
        val conversation = conversationEntity1

        val messageDate = Clock.System.now()

        val messages = buildList {
            repeat(5) {
                add(
                    newRegularMessageEntity(
                        id = it.toString(),
                        conversationId = conversation.id,
                        senderUserId = user1.id,
                        date = messageDate
                    )
                )
            }
        }

        messageDAO.insertOrIgnoreMessages(messages, withUnreadEvents = true)

        val readDate = messageDate - 1.days

        // when
        val hasUnread = conversationDAO.updateReadDateAndGetHasUnreadEvents(
            conversationID = conversation.id,
            date = readDate
        )

        // then
        assertTrue(hasUnread)
    }

    @Test
    fun givenUnreadMessagesAndReadDateAfterMessages_whenUpdateReadDateAndGetHasUnreadEvents_thenReturnsFalse() = runTest(dispatcher) {
        // given
        conversationDAO.insertConversation(conversationEntity1)
        insertTeamUserAndMember(team, user1, conversationEntity1.id)
        val conversation = conversationEntity1

        val messageDate = Clock.System.now()

        val messages = buildList {
            repeat(5) {
                add(
                    newRegularMessageEntity(
                        id = it.toString(),
                        conversationId = conversation.id,
                        senderUserId = user1.id,
                        date = messageDate
                    )
                )
            }
        }

        messageDAO.insertOrIgnoreMessages(messages, withUnreadEvents = true)
        val readDate = messageDate + 1.days

        // when
        val hasUnread = conversationDAO.updateReadDateAndGetHasUnreadEvents(
            conversationID = conversation.id,
            date = readDate
        )

        // then
        assertFalse(hasUnread)
    }

    @Test
    fun givenUnreadMessagesInTwoConversations_whenUpdateReadDatesAndGetHasUnreadEvents_thenReturnsMapForEachConversation() =
        runTest(dispatcher) {
            // given
            conversationDAO.insertConversation(conversationEntity1)
            conversationDAO.insertConversation(conversationEntity2)
            insertTeamUserAndMember(team, user1, conversationEntity1.id)
            insertTeamUserAndMember(team, user2, conversationEntity2.id)

            val messageDate = Clock.System.now()
            val messages = listOf(
                newRegularMessageEntity(
                    id = "conversation-1-message",
                    conversationId = conversationEntity1.id,
                    senderUserId = user1.id,
                    date = messageDate
                ),
                newRegularMessageEntity(
                    id = "conversation-2-message",
                    conversationId = conversationEntity2.id,
                    senderUserId = user2.id,
                    date = messageDate
                )
            )
            messageDAO.insertOrIgnoreMessages(messages, withUnreadEvents = true)

            // when
            val hasUnreadByConversation = conversationDAO.updateReadDatesAndGetHasUnreadEvents(
                mapOf(
                    conversationEntity1.id to (messageDate - 1.days),
                    conversationEntity2.id to (messageDate + 1.days),
                )
            )

            // then
            assertEquals(
                mapOf(
                    conversationEntity1.id to true,
                    conversationEntity2.id to false
                ),
                hasUnreadByConversation
            )
        }

    @Test
    fun givenExistingAndMissingConversations_whenUpdatingReadDates_thenReturnUpdatedCountForExistingOnes() = runTest(dispatcher) {
        val firstReadDate = Instant.fromEpochMilliseconds(1_648_654_560_000)
        val secondReadDate = Instant.fromEpochMilliseconds(1_648_654_561_000)
        val missingConversationId = QualifiedIDEntity("missing-conversation", "domain")

        conversationDAO.insertConversation(conversationEntity1)
        conversationDAO.insertConversation(conversationEntity2)

        val updatedCount = conversationDAO.updateConversationReadDates(
            mapOf(
                conversationEntity1.id to firstReadDate,
                conversationEntity2.id to secondReadDate,
                missingConversationId to Instant.fromEpochMilliseconds(1_648_654_562_000)
            )
        )

        assertEquals(2, updatedCount)
        assertEquals(firstReadDate, conversationDAO.getConversationDetailsById(conversationEntity1.id)?.lastReadDate)
        assertEquals(secondReadDate, conversationDAO.getConversationDetailsById(conversationEntity2.id)?.lastReadDate)
        assertEquals(null, conversationDAO.getConversationDetailsById(missingConversationId))
    }

    @Test
    fun givenConversationHasCallRows_whenFetchingConversationDetails_thenDetailsAreUnaffected() =
        runTest(dispatcher) {
            val conversationEntity1 = conversationEntity1.copy(
                id = ConversationIDEntity("conversation1", "domain"),
                type = ConversationEntity.Type.GROUP,
                mutedStatus = ConversationEntity.MutedStatus.ALL_ALLOWED,
                lastModifiedDate = Instant.fromEpochMilliseconds(1)
            )
            conversationDAO.insertConversation(conversationEntity1)
            userDAO.upsertUser(user1)
            callDAO.insertCall(callEntity1.copy(id = "1", status = CallEntity.Status.STILL_ONGOING)) // older call wrongly still ongoing
            callDAO.insertCall(callEntity1.copy(id = "2", status = CallEntity.Status.CLOSED)) // last call already closed
            conversationDAO.getConversationDetailsById(conversationEntity1.id).let {
                assertNotNull(it)
                assertEquals(conversationEntity1.id, it.id)
            }
        }

    @Test
    fun givenMeetingInserted_whenGettingConversationById_thenItShouldBeMeeting() = runTest(dispatcher) {
        val conversation = conversationEntity1.copy(type = ConversationEntity.Type.MEETING)
        conversationDAO.insertConversation(conversation)
        val result = conversationDAO.observeConversationById(conversation.id).first()!!
        assertEquals(ConversationEntity.Type.MEETING, result.type)
    }

    @Test
    fun givenMeetingInserted_whenGettingConversationDetailsById_thenItShouldBeMeeting() = runTest(dispatcher) {
        val conversation = conversationEntity1.copy(type = ConversationEntity.Type.MEETING)
        conversationDAO.insertConversation(conversation)
        val result = conversationDAO.getConversationDetailsById(conversation.id)!!
        assertEquals(ConversationEntity.Type.MEETING, result.type)
    }

    @Test
    fun givenUnknownTypeInserted_whenGettingConversationById_thenItShouldPreserveOriginalValue() = runTest(dispatcher) {
        val expectedType = ConversationEntity.Type.Unknown("future_group_type")
        val conversation = conversationEntity1.copy(type = expectedType)

        conversationDAO.insertConversation(conversation)

        val result = conversationDAO.observeConversationById(conversation.id).first()!!
        assertEquals(expectedType, result.type)
    }

//     @Test
//     fun givenMutedInvalidations_whenInsertingManyConversations_thenFlowDoesNotEmitUntilFlushAndThenEmitsOnce() =
//         runTest(dispatcher) {
//             // given
//             val db = createDatabase(
//                 userId = selfUserId,
//                 passphrase = encryptedDBSecret,
//                 enableWAL = true,
//                 dbInvalidationControlEnabled = true
//             )
//             val conversationDAO = db.conversationDAO
//             val userDAO = db.userDAO
//             userDAO.upsertUser(newUserEntity(qualifiedID = UserIDEntity("user", "domain")))
//
//             conversationDAO.getAllConversations().test {
//                 awaitItem()
//
//                 val job = launch {
//                     db.dbInvalidationController.runMuted {
//                         repeat(50) { i ->
//                             conversationDAO.insertConversation(
//                                 newConversationEntity(ConversationIDEntity("c$i", "domain"))
//                             )
//                         }
//                     }
//                 }
//
//                 yield()
//                 expectNoEvents()
//
//                 job.join()
//
//                 val afterFlush = awaitItem()
//                 assertEquals(50, afterFlush.size)
//
//                 withTimeout(200) { expectNoEvents() }
//
//                 cancelAndIgnoreRemainingEvents()
//             }
//         }

//     @OptIn(ExperimentalCoroutinesApi::class)
//     @Test
//     fun givenMutedInvalidationsDisabled_whenInsertingManyConversations_thenFlowEmitsIntermediateStates() =
//         runTest(dispatcher) {
//             val db = createDatabase(
//                 userId = selfUserId,
//                 passphrase = encryptedDBSecret,
//                 enableWAL = true,
//                 dbInvalidationControlEnabled = false
//             )
//             val conversationDAO = db.conversationDAO
//             val userDAO = db.userDAO
//             userDAO.upsertUser(newUserEntity(UserIDEntity("user", "domain")))
//
//             val sizes = mutableListOf<Int>()
//
//             val job = backgroundScope.launch {
//                 conversationDAO.getAllConversations().collect { sizes += it.size }
//             }
//
//             runCurrent()
//
//             db.dbInvalidationController.runMuted {
//                 repeat(50) { i ->
//                     conversationDAO.insertConversation(newConversationEntity(ConversationIDEntity("c$i", "domain")))
//                     runCurrent()
//                 }
//             }
//
//             runCurrent()
//             job.cancel()
//
//             assertTrue(
//                 sizes.size > 2,
//                 "Expected intermediate emissions when invalidation control is disabled. Got sizes=$sizes"
//             )
//
//             assertTrue(
//                 sizes.last() >= 45,
//                 "Expected final emission to include almost all inserts. Got ${sizes.last()}"
//             )
//         }

    private companion object {
        const val teamId = "teamId"
        const val CONVERSATION_LIST_PAGE_SIZE = 100
        val messageTimer = 5000L

        val mlsProtocolInfo1 = ConversationEntity.ProtocolInfo.MLS(
            "group2",
            ConversationEntity.GroupState.ESTABLISHED,
            0UL,
            Instant.parse("2021-03-30T15:36:00.000Z"),
            cipherSuite = ConversationEntity.CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
        )
        val mlsProtocolInfo2 = ConversationEntity.ProtocolInfo.MLS(
            "group3",
            ConversationEntity.GroupState.PENDING_JOIN,
            0UL,
            Instant.parse("2021-03-30T15:36:00.000Z"),
            cipherSuite = ConversationEntity.CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
        )

        val team = TeamEntity(teamId, "teamName", "")

        val conversationEntity1 = ConversationEntity(
            QualifiedIDEntity("1", "wire.com"),
            "conversation1",
            ConversationEntity.Type.ONE_ON_ONE,
            teamId,
            ConversationEntity.ProtocolInfo.Proteus,
            creatorId = "someValue",
            lastNotificationDate = null,
            lastModifiedDate = Instant.parse("2022-03-30T15:36:00.000Z"),
            lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
            mutedStatus = ConversationEntity.MutedStatus.ALL_ALLOWED,
            access = listOf(ConversationEntity.Access.LINK, ConversationEntity.Access.INVITE),
            accessRole = listOf(ConversationEntity.AccessRole.NON_TEAM_MEMBER, ConversationEntity.AccessRole.TEAM_MEMBER),
            receiptMode = ConversationEntity.ReceiptMode.DISABLED,
            messageTimer = messageTimer,
            userMessageTimer = null,
            archived = false,
            archivedInstant = null,
            mlsVerificationStatus = ConversationEntity.VerificationStatus.NOT_VERIFIED,
            proteusVerificationStatus = ConversationEntity.VerificationStatus.DEGRADED,
            legalHoldStatus = ConversationEntity.LegalHoldStatus.DISABLED,
            channelAccess = ConversationEntity.ChannelAccess.PRIVATE,
            channelAddPermission = ConversationEntity.ChannelAddPermission.EVERYONE,
            wireCell = null,
            historySharingRetentionSeconds = 0,
        )
        val conversationEntity2 = ConversationEntity(
            QualifiedIDEntity("2", "wire.com"),
            "conversation2",
            ConversationEntity.Type.ONE_ON_ONE,
            null,
            protocolInfo = mlsProtocolInfo1,
            creatorId = "someValue",
            lastNotificationDate = null,
            lastModifiedDate = Instant.parse("2021-03-30T15:36:00.000Z"),
            lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
            mutedStatus = ConversationEntity.MutedStatus.ALL_MUTED,
            access = listOf(ConversationEntity.Access.LINK, ConversationEntity.Access.INVITE),
            accessRole = listOf(ConversationEntity.AccessRole.NON_TEAM_MEMBER, ConversationEntity.AccessRole.TEAM_MEMBER),
            receiptMode = ConversationEntity.ReceiptMode.DISABLED,
            messageTimer = messageTimer,
            userMessageTimer = null,
            archived = false,
            archivedInstant = null,
            mlsVerificationStatus = ConversationEntity.VerificationStatus.NOT_VERIFIED,
            proteusVerificationStatus = ConversationEntity.VerificationStatus.DEGRADED,
            legalHoldStatus = ConversationEntity.LegalHoldStatus.DISABLED,
            channelAccess = ConversationEntity.ChannelAccess.PRIVATE,
            channelAddPermission = ConversationEntity.ChannelAddPermission.EVERYONE,
            wireCell = null,
            historySharingRetentionSeconds = 0,
        )

        val conversationEntity3 = ConversationEntity(
            QualifiedIDEntity("3", "wire.com"),
            "conversation3",
            ConversationEntity.Type.GROUP,
            null,
            protocolInfo = mlsProtocolInfo2,
            creatorId = "someValue",
            // This conversation was modified after the last time the user was notified about it
            lastNotificationDate = Instant.parse("2021-03-30T15:30:00.000Z"),
            lastModifiedDate = Instant.parse("2021-03-30T15:36:00.000Z"),
            lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
            // and it's status is set to be only notified if there is a mention for the user
            mutedStatus = ConversationEntity.MutedStatus.ONLY_MENTIONS_AND_REPLIES_ALLOWED,
            access = listOf(ConversationEntity.Access.LINK, ConversationEntity.Access.INVITE),
            accessRole = listOf(ConversationEntity.AccessRole.NON_TEAM_MEMBER, ConversationEntity.AccessRole.TEAM_MEMBER),
            receiptMode = ConversationEntity.ReceiptMode.DISABLED,
            messageTimer = messageTimer,
            userMessageTimer = null,
            archived = false,
            archivedInstant = null,
            mlsVerificationStatus = ConversationEntity.VerificationStatus.NOT_VERIFIED,
            proteusVerificationStatus = ConversationEntity.VerificationStatus.DEGRADED,
            legalHoldStatus = ConversationEntity.LegalHoldStatus.DISABLED,
            channelAccess = ConversationEntity.ChannelAccess.PRIVATE,
            channelAddPermission = ConversationEntity.ChannelAddPermission.EVERYONE,
            wireCell = null,
            historySharingRetentionSeconds = 0,
        )

        val conversationEntity4 = ConversationEntity(
            QualifiedIDEntity("4", "wire.com"),
            "conversation4",
            ConversationEntity.Type.GROUP,
            teamId,
            ConversationEntity.ProtocolInfo.MLS(
                "group4",
                ConversationEntity.GroupState.ESTABLISHED,
                0UL,
                Instant.parse("2021-03-30T15:36:00.000Z"),
                cipherSuite = ConversationEntity.CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
            ),
            creatorId = "someValue",
            // This conversation was modified after the last time the user was notified about it
            lastNotificationDate = Instant.parse("2021-03-30T15:30:00.000Z"),
            lastModifiedDate = Instant.parse("2021-03-30T15:36:00.000Z"),
            lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
            // and it's status is set to be only notified if there is a mention for the user
            mutedStatus = ConversationEntity.MutedStatus.ONLY_MENTIONS_AND_REPLIES_ALLOWED,
            access = listOf(ConversationEntity.Access.LINK, ConversationEntity.Access.INVITE),
            accessRole = listOf(ConversationEntity.AccessRole.NON_TEAM_MEMBER, ConversationEntity.AccessRole.TEAM_MEMBER),
            receiptMode = ConversationEntity.ReceiptMode.DISABLED,
            messageTimer = messageTimer,
            userMessageTimer = null,
            archived = false,
            archivedInstant = null,
            mlsVerificationStatus = ConversationEntity.VerificationStatus.NOT_VERIFIED,
            proteusVerificationStatus = ConversationEntity.VerificationStatus.DEGRADED,
            legalHoldStatus = ConversationEntity.LegalHoldStatus.DISABLED,
            channelAccess = ConversationEntity.ChannelAccess.PRIVATE,
            channelAddPermission = ConversationEntity.ChannelAddPermission.EVERYONE,
            wireCell = null,
            historySharingRetentionSeconds = 0,
        )
        val conversationEntity5 = ConversationEntity(
            QualifiedIDEntity("5", "wire.com"),
            "conversation5",
            ConversationEntity.Type.GROUP,
            teamId,
            ConversationEntity.ProtocolInfo.Proteus,
            creatorId = "someValue",
            lastNotificationDate = null,
            lastModifiedDate = Instant.parse("2022-03-30T15:36:00.000Z"),
            lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
            mutedStatus = ConversationEntity.MutedStatus.ALL_ALLOWED,
            access = listOf(ConversationEntity.Access.LINK, ConversationEntity.Access.INVITE),
            accessRole = listOf(ConversationEntity.AccessRole.NON_TEAM_MEMBER, ConversationEntity.AccessRole.TEAM_MEMBER),
            receiptMode = ConversationEntity.ReceiptMode.DISABLED,
            messageTimer = null,
            userMessageTimer = null,
            archived = false,
            archivedInstant = null,
            mlsVerificationStatus = ConversationEntity.VerificationStatus.NOT_VERIFIED,
            proteusVerificationStatus = ConversationEntity.VerificationStatus.DEGRADED,
            legalHoldStatus = ConversationEntity.LegalHoldStatus.DISABLED,
            channelAccess = ConversationEntity.ChannelAccess.PRIVATE,
            channelAddPermission = ConversationEntity.ChannelAddPermission.EVERYONE,
            wireCell = null,
            historySharingRetentionSeconds = 0,
        )
        val conversationEntity6 = ConversationEntity(
            QualifiedIDEntity("6", "wire.com"),
            "conversation6",
            ConversationEntity.Type.GROUP,
            teamId,
            ConversationEntity.ProtocolInfo.Mixed(
                "group6",
                ConversationEntity.GroupState.ESTABLISHED,
                0UL,
                Instant.parse("2021-03-30T15:36:00.000Z"),
                cipherSuite = ConversationEntity.CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
            ),
            creatorId = "someValue",
            // This conversation was modified after the last time the user was notified about it
            lastNotificationDate = Instant.parse("2021-03-30T15:30:00.000Z"),
            lastModifiedDate = Instant.parse("2021-03-30T15:36:00.000Z"),
            lastReadDate = Instant.parse("2000-01-01T12:00:00.000Z"),
            // and it's status is set to be only notified if there is a mention for the user
            mutedStatus = ConversationEntity.MutedStatus.ONLY_MENTIONS_AND_REPLIES_ALLOWED,
            access = listOf(ConversationEntity.Access.LINK, ConversationEntity.Access.INVITE),
            accessRole = listOf(ConversationEntity.AccessRole.NON_TEAM_MEMBER, ConversationEntity.AccessRole.TEAM_MEMBER),
            receiptMode = ConversationEntity.ReceiptMode.DISABLED,
            messageTimer = null,
            userMessageTimer = null,
            archived = false,
            archivedInstant = null,
            mlsVerificationStatus = ConversationEntity.VerificationStatus.NOT_VERIFIED,
            proteusVerificationStatus = ConversationEntity.VerificationStatus.DEGRADED,
            legalHoldStatus = ConversationEntity.LegalHoldStatus.DISABLED,
            channelAccess = ConversationEntity.ChannelAccess.PRIVATE,
            channelAddPermission = ConversationEntity.ChannelAddPermission.EVERYONE,
            wireCell = null,
            historySharingRetentionSeconds = 0,
        )

        val user1 = newUserEntity(id = "1").copy(team = teamId, activeOneOnOneConversationId = conversationEntity1.id)
        val user2 = newUserEntity(id = "2").copy(team = teamId, activeOneOnOneConversationId = conversationEntity2.id)
        val user3 = newUserEntity(id = "3").copy(team = teamId, activeOneOnOneConversationId = conversationEntity3.id)
        val insertedClient = InsertClientParam(
            userId = user1.id,
            id = "id0",
            deviceType = null,
            clientType = null,
            label = null,
            model = null,
            registrationDate = null,
            lastActive = null,
            mlsPublicKeys = null,
            isMLSCapable = false,
            isAsyncNotificationsCapable = false,
        )
        val member1 = MemberEntity(user1.id, MemberEntity.Role.Admin)
        val member2 = MemberEntity(user2.id, MemberEntity.Role.Member)
        val member3 = MemberEntity(user3.id, MemberEntity.Role.Admin)

        val proposalTimer2 = ProposalTimerEntity(
            (conversationEntity2.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId,
            Instant.DISTANT_FUTURE
        )

        val proposalTimer3 = ProposalTimerEntity(
            (conversationEntity3.protocolInfo as ConversationEntity.ProtocolInfo.MLS).groupId,
            Instant.DISTANT_FUTURE
        )

        val callEntity1 = CallEntity(
            conversationId = conversationEntity1.id,
            id = "call_id",
            status = CallEntity.Status.STILL_ONGOING,
            callerId = "callerId",
            conversationType = ConversationEntity.Type.GROUP,
            type = CallEntity.Type.CONFERENCE
        )
    }
}
