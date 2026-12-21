/*
 * Wire
 * Copyright (C) 2026 Wire Swiss GmbH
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
package com.wire.kalium.persistence.conversation

import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.wire.kalium.persistence.BaseDatabaseTest
import com.wire.kalium.persistence.dao.ConnectionEntity
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.conversation.ConversationDetailsWithEventsEntity
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import com.wire.kalium.persistence.dao.conversation.ConversationExtensions
import com.wire.kalium.persistence.dao.conversation.ConversationFilterEntity
import com.wire.kalium.persistence.dao.conversation.ConversationListItemEntity
import com.wire.kalium.persistence.dao.conversation.ConversationListPagingSource
import com.wire.kalium.persistence.dao.conversation.ConversationListPositionEntity
import com.wire.kalium.persistence.dao.conversation.ConversationListQueryEntity
import com.wire.kalium.persistence.dao.conversation.ConversationViewEntity
import com.wire.kalium.persistence.dao.conversation.folder.ConversationFolderEntity
import com.wire.kalium.persistence.dao.conversation.folder.ConversationFolderTypeEntity
import com.wire.kalium.persistence.dao.member.MemberEntity
import com.wire.kalium.persistence.dao.unread.UnreadEventTypeEntity
import com.wire.kalium.persistence.db.ReadDispatcher
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import com.wire.kalium.persistence.utils.stubs.newConversationEntity
import com.wire.kalium.persistence.utils.stubs.newRegularMessageEntity
import com.wire.kalium.persistence.utils.stubs.newUserEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** A 1:1 with history stays listed on every list surface unless another 1:1 with the same person replaces it. */
class OneOnOneListingTest : BaseDatabaseTest() {
    private val self = QualifiedIDEntity("self", "wire.com")
    private lateinit var db: UserDatabaseBuilder
    private val sources = mutableListOf<PagingSource<*, *>>()
    private val conversations = mutableListOf<QualifiedIDEntity>()

    @BeforeTest
    fun setUp() {
        deleteDatabase(self)
        db = createDatabase(self, encryptedDBSecret, true)
    }

    @AfterTest
    fun tearDown() {
        sources.forEach { it.invalidate() }
        deleteDatabase(self)
    }

    @Test
    fun everyListSurfaceAgreesOnWhichOneOnOnesAreListed() = runTest(dispatcher) {
        seed()
        val listed = ids(
            "migrated-mls", "deleted", "blocked", "defederated", "removed-teammate", "restored-deleted",
            "restored-self-only", "member-no-link", "link-no-member", "ambiguous", "presync-proteus", "presync-mls",
        )
        assertEquals(listed, v2().map { it.position.conversationId }.toSet())
        assertEquals(listed, v2(ConversationListQueryEntity(source = ConversationFilterEntity.ONE_ON_ONE)).ids())
        assertEquals(listed, legacy().map { it.conversationViewEntity.id }.toSet())
        assertEquals(listed, db.conversationDAO.getAllConversationDetails(false, ConversationFilterEntity.ALL, true).first().viewIds())
        assertEquals(listed.size.toLong(), countLegacy())
        assertEquals(listed, db.conversationFolderDAO.observeConversationListFromFolder(FOLDER).first()
            .map { it.conversationViewEntity.id }.toSet())

        assertEquals(ids("archived"), v2(ConversationListQueryEntity(fromArchive = true)).ids())
        assertEquals(ids("archived"), legacy(ConversationExtensions.QueryConfig(fromArchive = true))
            .map { it.conversationViewEntity.id }.toSet())
        assertEquals(listed, v2(ConversationListQueryEntity(unreadOnly = true)).ids())

        val interactive = ids("migrated-mls", "member-no-link", "link-no-member", "presync-proteus", "presync-mls")
        assertEquals(interactive, v2(ConversationListQueryEntity(onlyInteractionEnabled = true)).ids())
        assertEquals(interactive, legacy(ConversationExtensions.QueryConfig(onlyInteractionEnabled = true))
            .map { it.conversationViewEntity.id }.toSet())

        // Archived conversations count; blocked, deleted and unknown contacts do not.
        val badge = ids("migrated-mls", "defederated", "member-no-link", "link-no-member", "presync-proteus", "presync-mls", "archived")
        assertEquals(badge.size.toLong(), db.conversationDAO.observeUnreadConversationBadgeCount().first())
    }

    @Test
    fun otherPersonComesFromMemberThenOnlyOtherSenderElseIsUnknown() = runTest(dispatcher) {
        seed()
        val rows = v2().associateBy { it.position.conversationId }
        fun other(name: String) = rows.getValue(id(name)).otherUser
        assertEquals(user("a"), other("migrated-mls")?.id)
        assertEquals(user("f"), other("restored-deleted")?.id)
        assertTrue(other("restored-deleted")?.deleted == true)
        assertEquals(user("h"), other("link-no-member")?.id)
        assertEquals(user("d"), other("defederated")?.id)
        assertNull(other("restored-self-only"))
        assertNull(other("ambiguous"))

        val unknown = db.database.conversationDetailsQueries.selectConversationDetailsByQualifiedId(id("restored-self-only")).awaitAsOne()
        assertNull(unknown.otherUserId)
        assertTrue(unknown.isListed)
        assertEquals(0L, unknown.interactionEnabled)
        val restored = db.database.conversationDetailsQueries.selectConversationDetailsByQualifiedId(id("restored-deleted")).awaitAsOne()
        assertEquals(user("f"), restored.otherUserId)
        assertEquals(true, restored.userDeleted)

        assertEquals(listOf(id("restored-deleted")), v2(ConversationListQueryEntity(searchQuery = "user f")).ids().toList())
        assertEquals(listOf(id("restored-deleted")), legacy(ConversationExtensions.QueryConfig(searchQuery = "user f"))
            .map { it.conversationViewEntity.id })
        // Search finds a 1:1 by its member's name, and never by a sender who is not the only other one.
        assertEquals(setOf(id("member-no-link")), v2(ConversationListQueryEntity(searchQuery = "user g")).ids())
        assertEquals(emptySet(), v2(ConversationListQueryEntity(searchQuery = "user l")).ids())
        assertEquals(setOf(id("migrated-mls")), v2(ConversationListQueryEntity(searchQuery = "user a")).ids())
        assertEquals(setOf(id("link-no-member")), v2(ConversationListQueryEntity(searchQuery = "user h")).ids())
    }

    @Test
    fun linkingTheMigratedOneOnOneHidesTheDuplicateAndPagingStaysConsistent() = runTest(dispatcher) {
        seed()
        db.userDAO.updateActiveOneOnOneConversation(user("m"), id("presync-mls"))
        val expected = v2().map { it.position.conversationId }
        assertFalse(id("presync-proteus") in expected)
        assertTrue(id("presync-mls") in expected)

        // Walk older pages, then newer pages back from the oldest row: both directions apply the same rules.
        val older = mutableListOf<ConversationListItemEntity>()
        var page = source().load(PagingSource.LoadParams.Refresh(null, 2, false)).page()
        older += page.data
        while (page.nextKey != null) {
            page = source().load(PagingSource.LoadParams.Append(page.nextKey!!, 2, false)).page()
            older += page.data
        }
        assertEquals(expected, older.map { it.position.conversationId })
        val newer = mutableListOf(older.last())
        var key: ConversationListPositionEntity? = older.last().position
        while (key != null) {
            page = source().load(PagingSource.LoadParams.Prepend(key, 2, false)).page()
            newer.addAll(0, page.data)
            key = page.prevKey
        }
        assertEquals(expected, newer.map { it.position.conversationId })
    }

    /** One 1:1 per edge case, in increasing activity order. Each conversation has a message unless named "-empty". */
    @Suppress("LongMethod")
    private suspend fun seed() {
        db.userDAO.upsertUser(newUserEntity(self))
        db.conversationFolderDAO.addFolder(ConversationFolderEntity(FOLDER, "Folder", ConversationFolderTypeEntity.USER))
        // MLS migration: the person's active 1:1 is the MLS one, so the old Proteus one is replaced.
        oneOnOne("migrated-proteus", peer = "a", member = true, senders = listOf("a"))
        oneOnOne("migrated-mls", peer = "a", member = true, link = true, senders = listOf("a"), mls = true)
        oneOnOne("deleted", peer = "b", member = true, link = true, senders = listOf("b"))
        db.userDAO.markAsDeleted(listOf(user("b")))
        oneOnOne("blocked", peer = "c", member = true, link = true, senders = listOf("c"))
        db.userDAO.upsertConnectionStatuses(mapOf(user("c") to ConnectionEntity.State.BLOCKED))
        oneOnOne("defederated", peer = "d", member = true, link = true, senders = listOf("d", "self"))
        db.userDAO.markUserAsDefederated(user("d"))
        db.memberDAO.deleteMemberByQualifiedID(user("d"), id("defederated"))
        oneOnOne("removed-teammate", peer = "e", member = true, link = true, senders = listOf("e"))
        db.userDAO.markUserAsDeletedAndRemoveFromGroupConv(user("e"))
        // Restored after a fresh login: sync could not recreate the member or the link.
        oneOnOne("restored-deleted", peer = "f", senders = listOf("self", "f", "self"))
        db.userDAO.markAsDeleted(listOf(user("f")))
        oneOnOne("restored-self-only", peer = null, senders = listOf("self", "self"))
        oneOnOne("member-no-link", peer = "g", member = true, senders = listOf("g"))
        oneOnOne("link-no-member", peer = "h", link = true, senders = listOf("h"))
        oneOnOne("link-no-member-empty", peer = "h2", link = true)
        oneOnOne("nameless-empty", peer = "i", member = true, link = true, peerName = null)
        oneOnOne("unlinked-empty", peer = "j", member = true)
        oneOnOne("ambiguous", peer = null, senders = listOf("k", "l"))
        // Before sync links the migrated 1:1, both 1:1s with history are listed.
        oneOnOne("presync-proteus", peer = "m", member = true, senders = listOf("m"))
        oneOnOne("presync-mls", peer = "m", member = true, senders = listOf("m"), mls = true)
        oneOnOne("archived", peer = "n", member = true, link = true, senders = listOf("n"), archived = true)
        oneOnOne("deleted-locally", peer = "o", member = true, link = true, senders = listOf("o"))
        db.conversationDAO.setConversationDeletedLocally(id("deleted-locally"), true)
    }

    @Suppress("LongParameterList")
    private suspend fun oneOnOne(
        name: String,
        peer: String?,
        member: Boolean = false,
        link: Boolean = false,
        senders: List<String> = emptyList(),
        mls: Boolean = false,
        archived: Boolean = false,
        peerName: String? = peer?.let { "user $it" },
    ) {
        val conversationId = id(name)
        conversations += conversationId
        db.conversationDAO.insertConversation(newConversationEntity(conversationId).copy(
            type = ConversationEntity.Type.ONE_ON_ONE,
            name = null,
            lastModifiedDate = Instant.fromEpochSeconds(conversations.size.toLong()),
            archived = archived,
            protocolInfo = if (!mls) ConversationEntity.ProtocolInfo.Proteus else ConversationEntity.ProtocolInfo.MLS(
                "group-$name", ConversationEntity.GroupState.ESTABLISHED, 1u, Instant.fromEpochSeconds(0),
                ConversationEntity.CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519,
            ),
        ))
        (listOfNotNull(peer) + senders).distinct().filter { it != self.value }.forEach {
            if (db.userDAO.getUserDetailsByQualifiedID(user(it)) == null) {
                db.userDAO.upsertUser(newUserEntity(user(it)).copy(name = if (it == peer) peerName else "user $it"))
            }
        }
        val selfMember = MemberEntity(self, MemberEntity.Role.Member)
        val members = if (member && peer != null) listOf(selfMember, MemberEntity(user(peer), MemberEntity.Role.Member)) else listOf(selfMember)
        db.memberDAO.insertMembersWithQualifiedId(members, conversationId)
        if (link && peer != null) db.userDAO.updateActiveOneOnOneConversation(user(peer), conversationId)
        senders.forEachIndexed { n, sender ->
            val message = newRegularMessageEntity(
                id = "m$n", conversationId = conversationId, senderUserId = user(sender),
                date = Instant.fromEpochMilliseconds(n.toLong()),
            )
            db.messageDAO.insertOrIgnoreMessage(message)
            db.database.unreadEventsQueries.insertEvent(message.id, UnreadEventTypeEntity.MESSAGE, conversationId, message.date)
        }
        db.conversationFolderDAO.addConversationToFolder(conversationId, FOLDER)
    }

    private suspend fun v2(query: ConversationListQueryEntity = ConversationListQueryEntity()) =
        source(query).load(PagingSource.LoadParams.Refresh(null, PAGE, false)).page().data

    private suspend fun legacy(
        config: ConversationExtensions.QueryConfig = ConversationExtensions.QueryConfig(),
    ): List<ConversationDetailsWithEventsEntity> {
        val source = db.conversationDAO.platformExtensions.getPagerForConversationDetailsWithEventsSearch(
            config, PagingConfig(PAGE, enablePlaceholders = false),
        ).pagingSource.also { sources += it }
        return assertIs<PagingSource.LoadResult.Page<Int, ConversationDetailsWithEventsEntity>>(
            source.load(PagingSource.LoadParams.Refresh(null, PAGE, false)),
        ).data
    }

    private suspend fun countLegacy() = db.database.conversationDetailsWithEventsQueries.countConversationDetailsWithEvents(
        fromArchive = false, conversationFilter = ConversationFilterEntity.ALL.name, strict_mls = 1, onlyInteractionsEnabled = false,
    ).awaitAsOne()

    private fun source(query: ConversationListQueryEntity = ConversationListQueryEntity()) =
        ConversationListPagingSource(db.database.conversationListQueries, query, ReadDispatcher(dispatcher)).also { sources += it }

    private fun PagingSource.LoadResult<ConversationListPositionEntity, ConversationListItemEntity>.page() =
        assertIs<PagingSource.LoadResult.Page<ConversationListPositionEntity, ConversationListItemEntity>>(this)

    private fun List<ConversationListItemEntity>.ids() = map { it.position.conversationId }.toSet()

    private fun List<ConversationViewEntity>.viewIds() = map { it.id }.toSet()

    private fun ids(vararg names: String) = names.map(::id).toSet()
    private fun id(name: String) = QualifiedIDEntity(name, "wire.com")
    private fun user(name: String) = if (name == self.value) self else QualifiedIDEntity(name, "wire.com")
}

private const val FOLDER = "folder"
private const val PAGE = 50
