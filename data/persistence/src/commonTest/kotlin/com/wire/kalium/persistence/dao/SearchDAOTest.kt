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
import com.wire.kalium.persistence.dao.conversation.ConversationDAO
import com.wire.kalium.persistence.dao.member.MemberDAO
import com.wire.kalium.persistence.dao.member.MemberEntity
import com.wire.kalium.persistence.utils.stubs.newConversationEntity
import com.wire.kalium.persistence.utils.stubs.newUserEntity
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SearchDAOTest : BaseDatabaseTest() {

    private lateinit var searchDAO: SearchDAO
    private lateinit var userDAO: UserDAO
    private lateinit var conversationDAO: ConversationDAO
    private lateinit var memberDAO: MemberDAO
    private val selfUserId = UserIDEntity("selfValue", "selfDomain")

    @BeforeTest
    fun setUp() {
        deleteDatabase(selfUserId)
        val db = createDatabase(selfUserId, encryptedDBSecret, true)
        searchDAO = db.searchDAO
        userDAO = db.userDAO
        conversationDAO = db.conversationDAO
        memberDAO = db.memberDAO
    }

    @Test
    fun givenContacts_whenGettingKnownContacts_thenAllFilterCombinationsAreApplied() = runTest(dispatcher) {
        verifyFilterCombinations { conversation, team, domain ->
            searchDAO.getKnownContacts(conversation, team, domain)
        }
    }

    @Test
    fun givenContacts_whenSearchingByName_thenAllFilterCombinationsAreApplied() = runTest(dispatcher) {
        userDAO.upsertUser(newUserEntity("matchesOnlyByHandle").copy(handle = "candidate"))
        verifyFilterCombinations { conversation, team, domain ->
            searchDAO.searchByName("candidate", conversation, team, domain)
        }
    }

    @Test
    fun givenContacts_whenSearchingByHandle_thenAllFilterCombinationsAreApplied() = runTest(dispatcher) {
        userDAO.upsertUser(newUserEntity("matchesOnlyByName").copy(name = "candidate"))
        verifyFilterCombinations { conversation, team, domain ->
            searchDAO.searchByHandle("candidate", conversation, team, domain)
        }
    }

    private suspend fun verifyFilterCombinations(
        search: suspend (ConversationIDEntity?, String?, String?) -> List<UserSearchEntity>
    ) {
        fun contact(id: String, team: String? = "selfTeam", domain: String = selfUserId.domain) =
            newUserEntity(UserIDEntity(id, domain)).copy(name = "candidate", handle = "candidate", team = team)

        val eligible = listOf(
            contact("teammate"),
            contact("excluded"),
            contact("otherConversation"),
            contact("otherTeam", team = "otherTeam"),
            contact("foreign", domain = "foreign.example"),
            contact("noTeam", team = null),
            contact("suffix", domain = "not${selfUserId.domain}"),
            contact("case", domain = selfUserId.domain.uppercase())
        )
        val ineligible = listOf(
            contact(selfUserId.value).copy(id = selfUserId),
            contact("app").copy(userType = UserTypeEntity.APP),
            contact("deleted").copy(deleted = true)
        ) + ConnectionEntity.State.entries.filter { it != ConnectionEntity.State.ACCEPTED }.map {
            contact(it.name).copy(connectionStatus = it)
        }
        userDAO.insertOrIgnoreUsers(eligible + ineligible)
        val excludedConversation = newConversationEntity("excludedConversation")
        val otherConversation = newConversationEntity("otherConversation")
        conversationDAO.insertConversation(excludedConversation)
        conversationDAO.insertConversation(otherConversation)
        memberDAO.insertMember(MemberEntity(eligible[1].id, MemberEntity.Role.Member), excludedConversation.id)
        memberDAO.insertMember(MemberEntity(eligible[2].id, MemberEntity.Role.Member), otherConversation.id)

        val expectedByFilters = listOf(
            Triple(null, null, eligible.map { it.id.value }.toSet()),
            Triple("selfTeam", null, setOf("teammate", "excluded", "otherConversation", "foreign", "suffix", "case")),
            Triple(null, selfUserId.domain, setOf("teammate", "excluded", "otherConversation", "otherTeam", "noTeam")),
            Triple("selfTeam", selfUserId.domain, setOf("teammate", "excluded", "otherConversation"))
        )
        for ((team, domain, expected) in expectedByFilters) {
            for (exclude in listOf(null, excludedConversation.id)) {
                assertEquals(
                    if (exclude == null) expected else expected - "excluded",
                    search(exclude, team, domain).map { it.id.value }.toSet(),
                    "team=$team domain=$domain exclude=$exclude"
                )
            }
        }
    }

}
