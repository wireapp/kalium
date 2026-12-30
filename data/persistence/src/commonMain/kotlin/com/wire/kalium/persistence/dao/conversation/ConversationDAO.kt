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

package com.wire.kalium.persistence.dao.conversation

import androidx.paging.PagingConfig
import androidx.paging.PagingData
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.UserIDEntity
import com.wire.kalium.persistence.dao.pendingaction.PendingActionType
import kotlinx.coroutines.flow.Flow
import kotlin.time.Instant
import kotlin.time.Duration

data class ProposalTimerEntity(
    val groupID: String,
    val firingDate: Instant
)

@Suppress("TooManyFunctions")
interface ConversationDAO {
    val platformExtensions: ConversationExtensions
    fun observeConversationListItems(
        pagingConfig: PagingConfig,
        query: ConversationListQueryEntity,
        initialPosition: ConversationListPositionEntity? = null,
    ): Flow<PagingData<ConversationListItemEntity>>

    // region Get/Observe by ID

    suspend fun observeConversationById(qualifiedID: QualifiedIDEntity): Flow<ConversationEntity?>
    suspend fun getConversationById(qualifiedID: QualifiedIDEntity): ConversationEntity?
    suspend fun getConversationsByIds(qualifiedIDs: List<QualifiedIDEntity>): List<ConversationEntity>
    suspend fun getConversationLastReadDate(qualifiedID: QualifiedIDEntity): Instant?
    suspend fun getNonDeletedConversationById(qualifiedID: QualifiedIDEntity): ConversationEntity?
    suspend fun getConversationDetailsById(qualifiedID: QualifiedIDEntity): ConversationViewEntity?
    suspend fun observeConversationDetailsById(conversationId: QualifiedIDEntity): Flow<ConversationViewEntity?>
    // endregion

    suspend fun getSelfConversationId(protocol: ConversationEntity.Protocol): QualifiedIDEntity?
    suspend fun getE2EIConversationClientInfoByClientId(clientId: String): E2EIConversationClientInfoEntity?
    suspend fun insertConversation(conversationEntity: ConversationEntity)
    suspend fun insertConversations(conversationEntities: List<ConversationEntity>)
    suspend fun insertIncompleteConversationsOrBumpLastModified(datesByConversation: Map<QualifiedIDEntity, Instant>)
    suspend fun insertOrUpdateLastModified(conversationEntities: List<ConversationEntity>)

    /** The other participant of each 1:1: its member other than [selfId], or the user whose active 1:1 it is. */
    suspend fun getOneOnOnePeers(selfId: UserIDEntity): Map<QualifiedIDEntity, UserIDEntity>

    /** Adds each peer as a member of its 1:1, unless the conversation is not a 1:1 or already has another participant. */
    suspend fun insertOneOnOnePeers(peers: Map<QualifiedIDEntity, UserIDEntity>, selfId: UserIDEntity)
    suspend fun updateConversation(conversationEntity: ConversationEntity)
    suspend fun updateConversationGroupState(groupState: ConversationEntity.GroupState, groupId: String)
    suspend fun updateConversationGroupStateByConversationId(
        groupState: ConversationEntity.GroupState,
        conversationId: QualifiedIDEntity
    )
    suspend fun updateMlsGroupStateAndCipherSuite(
        groupState: ConversationEntity.GroupState,
        cipherSuite: ConversationEntity.CipherSuite,
        groupId: String
    )

    suspend fun updateConversationModifiedDate(qualifiedID: QualifiedIDEntity, date: Instant)
    suspend fun updateConversationModifiedDateToMaxOfSources(
        targetId: QualifiedIDEntity,
        sourceIds: Collection<QualifiedIDEntity>
    )
    suspend fun updateConversationNotificationDate(qualifiedID: QualifiedIDEntity, date: Instant? = null)
    suspend fun updateConversationReadDate(conversationID: QualifiedIDEntity, date: Instant)
    suspend fun updateConversationReadDates(conversationDates: Map<QualifiedIDEntity, Instant>): Int
    suspend fun updateConversationReadAndModifiedDates(
        readDates: Map<QualifiedIDEntity, Instant>,
        modifiedDates: Map<QualifiedIDEntity, Instant>,
    )
    suspend fun updateAllConversationsNotificationDate()
    fun getAllConversations(): Flow<List<ConversationEntity>>
    fun getAllConversationsWithOtherUserName(selfUserId: QualifiedIDEntity): Flow<List<ConversationWithOtherUserNameEntity>>
    fun getAllConversationDetails(
        fromArchive: Boolean,
        filter: ConversationFilterEntity,
        strictMLSFilter: Boolean = true,
    ): Flow<List<ConversationViewEntity>>

    suspend fun getConversationIds(
        type: ConversationEntity.Type,
        protocol: ConversationEntity.Protocol,
        teamId: String? = null
    ): List<QualifiedIDEntity>

    suspend fun getTeamConversationIdsReadyToCompleteMigration(teamId: String): List<QualifiedIDEntity>
    suspend fun getOneOnOneConversationIdsWithOtherUser(
        userId: UserIDEntity,
        protocol: ConversationEntity.Protocol
    ): List<QualifiedIDEntity>

    fun observeOneOnOneConversationWithOtherUser(userId: UserIDEntity): Flow<ConversationEntity?>
    suspend fun getConversationProtocolInfo(qualifiedID: QualifiedIDEntity): ConversationEntity.ProtocolInfo?

    /** MLS columns survive a protocol update, including while the visible protocol is Proteus. */
    suspend fun getConversationMLSInfo(qualifiedID: QualifiedIDEntity): ConversationEntity.ProtocolInfo.MLS?

    suspend fun getConversationIdByGroupID(groupID: String): QualifiedIDEntity?
    suspend fun getConversationsByGroupState(groupState: ConversationEntity.GroupState): List<ConversationEntity>
    suspend fun deleteConversationByQualifiedID(qualifiedID: QualifiedIDEntity): Boolean
    suspend fun insertAdminlessGroupDelete(conversationId: QualifiedIDEntity, deletionTimestamp: Instant)
    suspend fun setConversationDeletedLocally(qualifiedID: QualifiedIDEntity, deletedLocally: Boolean)
    suspend fun markConversationDeletedLocallyPending(
        qualifiedID: QualifiedIDEntity,
        actionType: PendingActionType,
        createdAt: Long,
    )

    suspend fun updateConversationMutedStatus(
        conversationId: QualifiedIDEntity,
        mutedStatus: ConversationEntity.MutedStatus,
        mutedStatusTimestamp: Instant
    )

    suspend fun updateConversationArchivedStatus(
        conversationId: QualifiedIDEntity,
        isArchived: Boolean,
        archivedStatusTimestamp: Instant
    )

    suspend fun updateAccess(
        conversationID: QualifiedIDEntity,
        accessList: List<ConversationEntity.Access>,
        accessRoleList: List<ConversationEntity.AccessRole>
    )

    suspend fun updateKeyingMaterial(groupId: String, timestamp: Instant)
    suspend fun getConversationsByKeyingMaterialUpdate(threshold: Duration): List<String>
    suspend fun setProposalTimer(proposalTimer: ProposalTimerEntity)
    suspend fun clearProposalTimer(groupID: String)
    fun getProposalTimers(): Flow<List<ProposalTimerEntity>>
    suspend fun whoDeletedMeInConversation(conversationId: QualifiedIDEntity, selfUserIdString: String): UserIDEntity?
    suspend fun updateConversationName(conversationId: QualifiedIDEntity, conversationName: String, dateTime: Instant)
    suspend fun updateConversationType(conversationID: QualifiedIDEntity, type: ConversationEntity.Type)
    suspend fun updateConversationProtocolAndCipherSuite(
        conversationId: QualifiedIDEntity,
        groupID: String?,
        protocol: ConversationEntity.Protocol,
        cipherSuite: ConversationEntity.CipherSuite
    ): Boolean

    suspend fun getConversationsByUserId(userId: UserIDEntity): List<ConversationEntity>
    suspend fun updateConversationReceiptMode(conversationID: QualifiedIDEntity, receiptMode: ConversationEntity.ReceiptMode)
    suspend fun updateGuestRoomLink(
        conversationId: QualifiedIDEntity,
        link: String,
        isPasswordProtected: Boolean
    )

    suspend fun updateChannelAddPermission(
        conversationId: QualifiedIDEntity,
        channelAddPermission: ConversationEntity.ChannelAddPermission
    )

    suspend fun deleteGuestRoomLink(conversationId: QualifiedIDEntity)

    fun observeGuestRoomLinkByConversationId(conversationId: QualifiedIDEntity): Flow<ConversationGuestLinkEntity?>
    suspend fun updateMessageTimer(conversationId: QualifiedIDEntity, messageTimer: Long?)
    suspend fun updateUserMessageTimer(conversationId: QualifiedIDEntity, messageTimer: Long?)
    suspend fun getConversationsWithoutMetadata(): List<QualifiedIDEntity>
    suspend fun clearContent(conversationId: QualifiedIDEntity)
    suspend fun updateMlsVerificationStatus(verificationStatus: ConversationEntity.VerificationStatus, conversationId: QualifiedIDEntity)
    suspend fun getConversationByGroupID(groupID: String): ConversationEntity?

    /** Unread conversations eligible under their mute settings, including the archive. */
    fun observeUnreadConversationBadgeCount(): Flow<Long>

    fun observeUnreadArchivedConversationsCount(): Flow<Long>
    fun observeDegradedConversationNotified(conversationId: QualifiedIDEntity): Flow<Boolean>
    suspend fun updateDegradedConversationNotifiedFlag(conversationId: QualifiedIDEntity, updateFlag: Boolean)
    suspend fun updateLegalHoldStatus(conversationId: QualifiedIDEntity, legalHoldStatus: ConversationEntity.LegalHoldStatus): Boolean
    suspend fun updateLegalHoldStatusChangeNotified(conversationId: QualifiedIDEntity, notified: Boolean): Boolean
    fun observeLegalHoldStatus(conversationId: QualifiedIDEntity): Flow<ConversationEntity.LegalHoldStatus>
    fun observeLegalHoldStatusChangeNotified(conversationId: QualifiedIDEntity): Flow<Boolean>
    suspend fun getMLSGroupIdByUserId(userId: UserIDEntity): String?
    suspend fun getMLSGroupIdByConversationId(conversationId: QualifiedIDEntity): String?
    suspend fun updateMLSGroupIdAndState(
        conversationId: QualifiedIDEntity,
        newGroupId: String,
        newEpoch: Long,
        groupState: ConversationEntity.GroupState
    )

    suspend fun getEstablishedSelfMLSGroupId(): String?

    suspend fun selectGroupStatusMembersNamesAndHandles(groupID: String): EpochChangesDataEntity?
    fun observeOneOnOneConversationDetailsWithOtherUser(userId: UserIDEntity): Flow<ConversationViewEntity?>

    suspend fun getCellName(conversationId: QualifiedIDEntity): String?
    suspend fun hasConversationWithCell(): Boolean
    suspend fun observeHasConversationWithCell(): Flow<Boolean>
    suspend fun updateReadDateAndGetHasUnreadEvents(conversationID: QualifiedIDEntity, date: Instant): Boolean
    suspend fun updateReadDatesAndGetHasUnreadEvents(conversationDates: Map<QualifiedIDEntity, Instant>): Map<QualifiedIDEntity, Boolean>
    suspend fun getMLSConversationsByDomain(domain: String): List<ConversationEntity>
    suspend fun getCellGroupConversations(): List<ConversationEntity>
    suspend fun getCellGroupConversationsPaged(limit: Int, offset: Int, query: String = ""): List<ConversationEntity>
}

data class NameAndHandleEntity(
    val name: String?,
    val handle: String?
)

data class ConversationWithOtherUserNameEntity(
    val conversation: ConversationEntity,
    val otherUserName: String?,
    val selfIsMember: Boolean,
)

data class EpochChangesDataEntity(
    val conversationId: QualifiedIDEntity,
    val mlsVerificationStatus: ConversationEntity.VerificationStatus,
    val members: Map<UserIDEntity, NameAndHandleEntity>
)
