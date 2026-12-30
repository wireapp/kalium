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

package com.wire.kalium.logic.data.publicuser

import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.id.toModel
import com.wire.kalium.logic.data.publicuser.model.UserSearchDetails
import com.wire.kalium.logic.data.publicuser.model.UserSearchResult
import com.wire.kalium.logic.data.user.ConnectionState
import com.wire.kalium.logic.data.user.ContactStatus
import com.wire.kalium.logic.data.user.type.UserType
import com.wire.kalium.logic.data.user.type.UserTypeInfo
import com.wire.kalium.logic.di.MapperProvider
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.framework.TestUser.USER_PROFILE_DTO
import com.wire.kalium.logic.test_util.TestNetworkResponseError
import com.wire.kalium.logic.util.arrangement.provider.SelfTeamIdProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.SelfTeamIdProviderArrangementImpl
import com.wire.kalium.logic.util.shouldSucceed
import com.wire.kalium.network.api.authenticated.search.ContactDTO
import com.wire.kalium.network.api.authenticated.search.SearchPolicyDTO
import com.wire.kalium.network.api.authenticated.search.UserSearchResponse
import com.wire.kalium.network.api.authenticated.userDetails.ListUserRequest
import com.wire.kalium.network.api.authenticated.userDetails.ListUsersDTO
import com.wire.kalium.network.api.authenticated.userDetails.qualifiedIds
import com.wire.kalium.network.api.base.authenticated.userDetails.UserDetailsApi
import com.wire.kalium.network.api.model.ContactStatusDTO
import com.wire.kalium.network.api.model.UserProfileDTO
import com.wire.kalium.network.utils.NetworkResponse
import com.wire.kalium.persistence.dao.AppDAO
import com.wire.kalium.persistence.dao.ConnectionEntity
import com.wire.kalium.persistence.dao.ConversationIDEntity
import com.wire.kalium.persistence.dao.PartialUserEntity
import com.wire.kalium.persistence.dao.SearchDAO
import com.wire.kalium.persistence.dao.UserDAO
import com.wire.kalium.persistence.dao.UserDetailsEntity
import com.wire.kalium.persistence.dao.UserIDEntity
import com.wire.kalium.persistence.dao.UserSearchEntity
import com.wire.kalium.persistence.dao.UserTypeEntity
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.answering.sequentiallyReturns
import dev.mokkery.answering.throws
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.matcher.matches
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import com.wire.kalium.network.api.model.UserId as UserIdDTO

class SearchUserRepositoryTest {

    @Test
    fun singleUserStatusLookupUsesOnlyBulkEndpointAndDoesNotPersist() = runTest {
        for ((wireStatus, expected) in listOf(
            "non-contactable" to ContactStatus.NON_CONTACTABLE,
            "contactable" to ContactStatus.CONTACTABLE,
            "future-state" to null,
            null to null,
        )) {
            val profile = USER_PROFILE_DTO.copy(contactStatus = wireStatus?.let { ContactStatusDTO(it) })
            val (arrangement, repository) = Arrangement().arrange {
                withGetMultipleUsersResult(NetworkResponse.Success(ListUsersDTO(emptyList(), listOf(profile)), mapOf(), 200))
            }
            val userId = profile.id.toModel()
            assertEquals(mapOf(userId to expected), repository.fetchContactStatuses(setOf(userId)))
            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.userDetailsApi.getMultipleUsers(ListUserRequest.qualifiedIds(listOf(profile.id)))
            }
            verifySuspend(VerifyMode.not) { arrangement.userDetailsApi.getUserInfo(any()) }
            verifySuspend(VerifyMode.not) { arrangement.userDAO.updateUser(any<List<PartialUserEntity>>()) }
            verifySuspend(VerifyMode.not) { arrangement.userDAO.upsertUsers(any()) }
        }
    }

    @Test
    fun omittedUserAndFailedStatusLookupReturnNoStatus() = runTest {
        val (arrangement, repository) = Arrangement().arrange()
        val userId = USER_PROFILE_DTO.id.toModel()
        everySuspend { arrangement.userDetailsApi.getMultipleUsers(any()) } sequentiallyReturns listOf(
            NetworkResponse.Success(ListUsersDTO(emptyList(), emptyList()), mapOf(), 200),
            TestNetworkResponseError.genericResponseError(),
        )
        repeat(2) { assertEquals(emptyMap(), repository.fetchContactStatuses(setOf(userId))) }
        verifySuspend(VerifyMode.exactly(2)) { arrangement.userDetailsApi.getMultipleUsers(any()) }
        verifySuspend(VerifyMode.not) { arrangement.userDetailsApi.getUserInfo(any()) }
        verifySuspend(VerifyMode.not) { arrangement.userDAO.upsertUsers(any()) }
    }

    @Test
    fun contactStatusBatchesKeepSuccessesAfterFailureAndDoNotWriteUsers() = runTest {
        val (arrangement, repository) = Arrangement().arrange()
        val profile = USER_PROFILE_DTO.copy(contactStatus = ContactStatusDTO("non-contactable"))
        val ids = (0 until 500).map { com.wire.kalium.logic.data.user.UserId("user-$it", profile.id.domain) }.toSet() +
            profile.id.toModel()
        everySuspend { arrangement.userDetailsApi.getMultipleUsers(any()) } sequentiallyReturns listOf(
            TestNetworkResponseError.genericResponseError(),
            NetworkResponse.Success(ListUsersDTO(emptyList(), listOf(profile)), mapOf(), 200)
        )
        assertEquals(mapOf(profile.id.toModel() to ContactStatus.NON_CONTACTABLE), repository.fetchContactStatuses(ids))
        verifySuspend(VerifyMode.exactly(2)) { arrangement.userDetailsApi.getMultipleUsers(any()) }
        verifySuspend(VerifyMode.not) { arrangement.userDAO.updateUser(any<List<PartialUserEntity>>()) }
        verifySuspend(VerifyMode.not) { arrangement.userDAO.upsertUsers(any()) }
    }

    @Test
    fun noStatusRequestIsMadeForAnEmptyList() = runTest {
        val (arrangement, repository) = Arrangement().arrange()
        assertEquals(emptyMap(), repository.fetchContactStatuses(emptySet()))
        verifySuspend(VerifyMode.not) { arrangement.userDetailsApi.getMultipleUsers(any()) }
    }

    @Test
    fun remoteContactStatusNeverFallsBackToStorage() = runTest {
        for ((wireState, expected) in listOf(
            null to null,
            "future-state" to null,
            "non-contactable" to ContactStatus.NON_CONTACTABLE,
            "contactable" to ContactStatus.CONTACTABLE
        )) {
            val remoteUser = USER_PROFILE_DTO.copy(
                contactStatus = wireState?.let { ContactStatusDTO(it) }
            )
            val localUser = TestUser.DETAILS_ENTITY
            val (_, repository) = Arrangement().arrange {
                withTeamId(Either.Right(TestUser.SELF.teamId))
                withSearchResult(Either.Right(CONTACT_SEARCH_RESPONSE))
                withGetMultipleUsersResult(NetworkResponse.Success(ListUsersDTO(emptyList(), listOf(remoteUser)), mapOf(), 200))
                withGetUsersDetailsByQualifiedIdListResult(listOf(localUser))
            }
            repository.searchUserRemoteDirectory(TEST_QUERY, TEST_DOMAIN, null, SearchUsersOptions.Default).shouldSucceed { result ->
                assertEquals(expected, result.result.single().contactStatus)
            }
        }
    }

    @Test
    fun givenContactSearchApiFailure_whenSearchPublicContact_thenResultIsFailureAndUserDetailsApiIsNotInvoked() = runTest {
        // given
        val (arrangement, searchUserRepository) = Arrangement()
            .arrange {
                withSearchResult(Either.Left(TestNetworkResponseError.noNetworkConnection()))
                withTeamId(Either.Right(TestUser.SELF.teamId))
            }

        // when
        val actual = searchUserRepository.searchUserRemoteDirectory(TEST_QUERY, TEST_DOMAIN, null, SearchUsersOptions.Default)

        // then
        assertIs<Either.Left<NetworkFailure>>(actual)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userSearchApiWrapper.search(any(), any(), any(), any(), any())
        }
        verifySuspend(VerifyMode.not) {
            arrangement.userDetailsApi.getMultipleUsers(any())
        }
    }

    @Test
    fun givenContactSearchApiSuccessButUserDetailsApiFailure_whenSearchPublicContact_thenResultIsFailureAndBothApisAreInvoked() = runTest {
        // given
        val (arrangement, searchUserRepository) = Arrangement()
            .arrange {
                withTeamId(Either.Right(TestUser.SELF.teamId))
                withSearchResult(Either.Right(CONTACT_SEARCH_RESPONSE))
                withGetMultipleUsersResult(TestNetworkResponseError.genericResponseError())
            }

        // when
        val actual = searchUserRepository.searchUserRemoteDirectory(TEST_QUERY, TEST_DOMAIN, null, SearchUsersOptions.Default)

        // then
        assertIs<Either.Left<NetworkFailure>>(actual)
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userSearchApiWrapper.search(any(), any(), any(), any(), any())
        }
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userDetailsApi.getMultipleUsers(any())
        }
    }

    @Test
    fun givenRemoteUserWithSentOrPendingConnectionRequest_whenSearchingPublicContacts_thenStateIsPreserved() = runTest {
        listOf(
            ConnectionEntity.State.SENT to ConnectionState.SENT,
            ConnectionEntity.State.PENDING to ConnectionState.PENDING
        ).forEach { (storedStatus, expected) ->
            val localUser = TestUser.DETAILS_ENTITY.copy(team = "otherTeamId", connectionStatus = storedStatus)
            assertConnectionStatusAfterSearch(expected, remoteUser = USER_PROFILE_DTO.copy(teamId = "otherTeamId")) {
                withGetUsersDetailsByQualifiedIdListResult(listOf(localUser))
            }
        }
    }

    @Test
    fun givenRemoteUserWithoutLocalRecord_whenSearchingPublicContacts_thenUserRemainsNotConnected() = runTest {
        assertConnectionStatusAfterSearch(ConnectionState.NOT_CONNECTED, remoteUser = USER_PROFILE_DTO.copy(teamId = "otherTeamId")) {
            withGetUsersDetailsByQualifiedIdListResult(emptyList())
        }
    }

    @Test
    fun givenRemoteTeamMemberWithoutLocalRecord_whenSearchingPublicContacts_thenUserRemainsAccepted() = runTest {
        assertConnectionStatusAfterSearch(ConnectionState.ACCEPTED, remoteUser = USER_PROFILE_DTO) {
            withGetUsersDetailsByQualifiedIdListResult(emptyList())
        }
    }

    @Test
    fun givenLocalConnectionLookupFails_whenSearchingPublicContacts_thenRemoteResultsAreStillReturned() = runTest {
        assertConnectionStatusAfterSearch(ConnectionState.NOT_CONNECTED, remoteUser = USER_PROFILE_DTO.copy(teamId = "otherTeamId")) {
            withGetUsersDetailsByQualifiedIdListFailure(IllegalStateException("database failure"))
        }
    }

    private suspend fun assertConnectionStatusAfterSearch(
        expected: ConnectionState,
        remoteUser: UserProfileDTO,
        stubLocalUsers: Arrangement.() -> Unit
    ) {
        val (_, searchUserRepository) = Arrangement()
            .arrange {
                withTeamId(Either.Right(TestUser.SELF.teamId))
                withSearchResult(Either.Right(CONTACT_SEARCH_RESPONSE))
                withGetMultipleUsersResult(
                    NetworkResponse.Success(ListUsersDTO(emptyList(), listOf(remoteUser)), mapOf(), 200)
                )
                stubLocalUsers()
            }

        searchUserRepository.searchUserRemoteDirectory(
            TEST_QUERY,
            TEST_DOMAIN,
            null,
            SearchUsersOptions.Default
        ).shouldSucceed { result ->
            assertEquals(expected, result.result.single().connectionStatus)
        }
    }

    @Test
    fun givenUsersWithSameIdInDifferentDomains_whenSearchingPublicContacts_thenOnlyMatchingConnectionStateIsUsed() = runTest {
        val remoteUser = USER_PROFILE_DTO.copy(teamId = "otherTeamId", name = "updated name")
        val federatedUser = remoteUser.copy(id = remoteUser.id.copy(domain = "otherDomain"))
        val localUser = TestUser.DETAILS_ENTITY.copy(
            id = UserIDEntity(remoteUser.id.value, remoteUser.id.domain),
            name = "old name",
            team = "otherTeamId",
            connectionStatus = ConnectionEntity.State.SENT
        )
        val (arrangement, searchUserRepository) = Arrangement()
            .arrange {
                withTeamId(Either.Right(TestUser.SELF.teamId))
                withSearchResult(Either.Right(CONTACT_SEARCH_RESPONSE))
                withGetMultipleUsersResult(
                    NetworkResponse.Success(ListUsersDTO(emptyList(), listOf(remoteUser, federatedUser)), mapOf(), 200)
                )
                withGetUsersDetailsByQualifiedIdListResult(listOf(localUser))
            }
        val userMapper = MapperProvider.userMapper()

        searchUserRepository.searchUserRemoteDirectory(
            TEST_QUERY,
            TEST_DOMAIN,
            null,
            SearchUsersOptions.Default
        ).shouldSucceed { result ->
            assertEquals(
                listOf(
                    userMapper.fromUserProfileDtoToOtherUser(remoteUser, TestUser.SELF.id, TestUser.SELF.teamId)
                        .copy(connectionStatus = ConnectionState.SENT),
                    userMapper.fromUserProfileDtoToOtherUser(federatedUser, TestUser.SELF.id, TestUser.SELF.teamId)
                ),
                result.result
            )
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userDAO.getUsersDetailsByQualifiedIDList(
                listOf(localUser.id, UserIDEntity(federatedUser.id.value, federatedUser.id.domain))
            )
        }
    }

    @Test
    fun givenLocalConnectionLookupCancelled_whenSearchingPublicContacts_thenCancellationPropagates() = runTest {
        val (_, searchUserRepository) = Arrangement()
            .arrange {
                withTeamId(Either.Right(TestUser.SELF.teamId))
                withSearchResult(Either.Right(CONTACT_SEARCH_RESPONSE))
                withGetMultipleUsersResult(NetworkResponse.Success(USER_RESPONSE, mapOf(), 200))
                withGetUsersDetailsByQualifiedIdListFailure(CancellationException("cancelled lookup"))
            }

        assertFailsWith<CancellationException> {
            searchUserRepository.searchUserRemoteDirectory(TEST_QUERY, TEST_DOMAIN, null, SearchUsersOptions.Default)
        }
    }

    @Test
    fun givenAValidUserSearchWithEmptyResults_WhenSearchingSomeText_ThenResultIsAnEmptyList() =
        runTest {
            // given
            val (_, searchUserRepository) = Arrangement()
                .arrange {
                    withTeamId(Either.Right(TestUser.SELF.teamId))
                    withSearchResult(Either.Right(CONTACT_SEARCH_RESPONSE))
                    withGetMultipleUsersResult(NetworkResponse.Success(USER_RESPONSE.copy(usersFound = emptyList()), mapOf(), 200))
                }

            val expectedResult = UserSearchResult(
                result = emptyList()
            )
            // when
            val actual = searchUserRepository.searchUserRemoteDirectory(TEST_QUERY, TEST_DOMAIN, null, SearchUsersOptions.Default)

            assertIs<Either.Right<UserSearchResult>>(actual)
            assertEquals(expectedResult, actual.value)
        }

    @Test
    fun givenContactSearchApiSuccessButListIsEmpty_whenSearchPublicContact_thenReturnEmptyListWithoutCallingUserDetailsApi() = runTest {
        // given
        val (arrangement, searchUserRepository) = Arrangement()
            .arrange {
                withTeamId(Either.Right(TestUser.SELF.teamId))
                withSearchResult(Either.Right(CONTACT_SEARCH_RESPONSE_EMPTY))
            }

        // when
        val actual = searchUserRepository.searchUserRemoteDirectory(TEST_QUERY, TEST_DOMAIN, null, SearchUsersOptions.Default)

        // then
        assertIs<Either.Right<UserSearchResult>>(actual)
        assertTrue { actual.value.result.isEmpty() }

        verifySuspend(VerifyMode.exactly(0)) {
            arrangement.userDetailsApi.getMultipleUsers(any())
        }
    }

    @Test
    fun givenContactSearchApiReturnsTeamMembers_whenSearchPublicContact_thenStoreThemLocally() = runTest {
        // given
        val selfUser = TestUser.SELF

        val userListResponse = ListUsersDTO(
            usersFailed = emptyList(),
            usersFound = listOf(
                USER_PROFILE_DTO.copy(id = UserIdDTO("teamUser", selfUser.id.domain), teamId = selfUser.teamId?.value),
            )
        )
        val userSearchResponse = userListResponse.usersFound.map {
            ContactDTO(
                accentId = 1,
                handle = it.handle,
                name = it.name,
                qualifiedID = it.id,
                team = it.teamId
            )
        }.let {
            UserSearchResponse(
                documents = it,
                found = 1,
                returned = 1,
                searchPolicy = SearchPolicyDTO.FULL_SEARCH,
                took = 100,
            )
        }

        val userMapper = MapperProvider.userMapper()

        val expected: UserSearchResult = userListResponse.usersFound.map { searchEntity ->
            userMapper.fromUserProfileDtoToOtherUser(searchEntity, selfUser.id, selfUser.teamId)
        }.let {
            UserSearchResult(it)
        }

        val (arrangement, searchUserRepository) = Arrangement()
            .arrange {
                withTeamId(Either.Right(selfUser.teamId))
                withSearchResult(Either.Right(userSearchResponse))
                withGetMultipleUsersResult(NetworkResponse.Success(userListResponse, mapOf(), 200))
            }

        // when
        val actual = searchUserRepository.searchUserRemoteDirectory(TEST_QUERY, selfUser.id.domain, null, SearchUsersOptions.Default)

        // then
        assertIs<Either.Right<UserSearchResult>>(actual)
        assertEquals(expected, actual.value)

        verifySuspend(VerifyMode.atLeast(1)) {
            arrangement.userDAO.updateUser(any<List<PartialUserEntity>>())
        }
    }

    @Test
    fun givenNotExcludedConversation_whenCallingGetKnownContacts_thenTheCorrectDAOFunctionIsCalled() = runTest {
        // given
        val (arrangement, searchUserRepository) = Arrangement()
            .arrange {
                withTeamId(Either.Left(StorageFailure.DataNotFound))
                withGetKnownContacts(LOCAL_SEARCH_RESULT)
            }

        // when
        searchUserRepository.getKnownContacts(SearchUsersOptions.Default).shouldSucceed {
            assertEquals(EXPECTED_LOCAL_SEARCH_RESULT, it)
        }

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.searchDAO.getKnownContacts()
        }
        verifySuspend(VerifyMode.not) { arrangement.selfTeamIdProvider.invoke() }
    }

    @Test
    fun givenExcludedConversationAndRestrictedSearch_whenCallingGetKnownContacts_thenTheCorrectDAOFunctionIsCalled() = runTest {
        // given
        val conversationId = ConversationId("conversationId", "domain")
        val (arrangement, searchUserRepository) = Arrangement()
            .arrange {
                withTeamId(Either.Right(TestUser.SELF.teamId))
                withGetKnownContacts(result = LOCAL_SEARCH_RESULT, excludeConversationId = { it == conversationId.toDao() })
            }

        // when
        searchUserRepository.getKnownContacts(
            SearchUsersOptions(conversationMembersExcluded = conversationId, onlySelfTeamAndDomain = true)
        ).shouldSucceed {
            assertEquals(EXPECTED_LOCAL_SEARCH_RESULT, it)
        }

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.searchDAO.getKnownContacts(
                onlyTeamId = TestUser.SELF.teamId!!.value,
                onlyDomain = TestUser.SELF.id.domain,
                excludeConversationId = conversationId.toDao()
            )
        }
    }

    //     -------
    @Test
    fun givenNotExcludedConversation_whenCallingSearchLocalByName_thenTheCorrectDAOFunctionIsCalled() = runTest {
        // given
        val (arrangement, searchUserRepository) = Arrangement()
            .arrange {
                withTeamId(Either.Left(StorageFailure.DataNotFound))
                withSearchByName(LOCAL_SEARCH_RESULT)
            }

        // when
        searchUserRepository.searchLocalByName("name", SearchUsersOptions.Default).shouldSucceed {
            assertEquals(EXPECTED_LOCAL_SEARCH_RESULT, it)
        }

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.searchDAO.searchByName(searchQuery = "name")
        }
        verifySuspend(VerifyMode.not) { arrangement.selfTeamIdProvider.invoke() }
    }

    @Test
    fun givenExcludedConversationAndRestrictedSearch_whenCallingSearchLocalByName_thenTheCorrectDAOFunctionIsCalled() = runTest {
        // given
        val conversationId = ConversationId("conversationId", "domain")
        val (arrangement, searchUserRepository) = Arrangement()
            .arrange {
                withTeamId(Either.Right(TestUser.SELF.teamId))
                withSearchByName(result = LOCAL_SEARCH_RESULT, excludeConversationId = { it == conversationId.toDao() })
            }

        // when
        searchUserRepository.searchLocalByName(
            "name",
            SearchUsersOptions(conversationMembersExcluded = conversationId, onlySelfTeamAndDomain = true)
        ).shouldSucceed {
            assertEquals(EXPECTED_LOCAL_SEARCH_RESULT, it)
        }

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.searchDAO.searchByName(
                onlyTeamId = TestUser.SELF.teamId!!.value,
                onlyDomain = TestUser.SELF.id.domain,
                searchQuery = "name",
                excludeConversationId = conversationId.toDao()
            )
        }
    }

    @Test
    fun givenSearchQueryAndNullForConversation_thenSearchingByHandle_thenCorrectDaoFunctionIsCalled() = runTest {
        val (arrangement, searchUserRepository) = Arrangement()
            .arrange {
                withSearchByHandle(emptyList())
                withTeamId(Either.Left(StorageFailure.DataNotFound))
            }

        searchUserRepository.searchLocalByHandle("handle", SearchUsersOptions.Default).shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.searchDAO.searchByHandle(searchQuery = "handle")
        }
        verifySuspend(VerifyMode.not) { arrangement.selfTeamIdProvider.invoke() }
    }

    @Test
    fun givenSearchQueryAndConversationAndRestrictedSearch_thenSearchingByHandle_thenCorrectDaoFunctionIsCalled() = runTest {
        val conversationId = ConversationId("conversationId", "domain")
        val (arrangement, searchUserRepository) = Arrangement()
            .arrange {
                withSearchByHandle(result = emptyList(), excludeConversationId = { it == conversationId.toDao() })
                withTeamId(Either.Right(TestUser.SELF.teamId))
            }

        searchUserRepository.searchLocalByHandle(
            "handle",
            SearchUsersOptions(conversationMembersExcluded = conversationId, onlySelfTeamAndDomain = true)
        ).shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.searchDAO.searchByHandle(
                onlyTeamId = TestUser.SELF.teamId!!.value,
                onlyDomain = TestUser.SELF.id.domain,
                searchQuery = "handle",
                excludeConversationId = conversationId.toDao()
            )
        }
    }

    @Test
    fun givenNoSelfTeam_whenSearchingLocallyWithinSelfTeam_thenEveryQueryReturnsNoCandidates() = runTest {
        val (arrangement, repository) = Arrangement().arrange { withTeamId(Either.Right(null)) }
        val options = SearchUsersOptions(onlySelfTeamAndDomain = true)
        repository.getKnownContacts(options).shouldSucceed { assertEquals(emptyList(), it) }
        repository.searchLocalByName("name", options).shouldSucceed { assertEquals(emptyList(), it) }
        repository.searchLocalByHandle("handle", options).shouldSucceed { assertEquals(emptyList(), it) }
        verifySuspend(VerifyMode.not) {
            arrangement.searchDAO.getKnownContacts(any(), any(), any())
            arrangement.searchDAO.searchByName(any(), any(), any(), any())
            arrangement.searchDAO.searchByHandle(any(), any(), any(), any())
        }
    }

    internal class Arrangement :
        SelfTeamIdProviderArrangement by SelfTeamIdProviderArrangementImpl() {
        internal val searchDAO: SearchDAO = mock<SearchDAO>(mode = MockMode.autoUnit)
        internal val appDAO: AppDAO = mock<AppDAO>(mode = MockMode.autoUnit)
        internal val userDetailsApi: UserDetailsApi = mock<UserDetailsApi>(mode = MockMode.autoUnit)
        internal val userSearchApiWrapper: UserSearchApiWrapper = mock<UserSearchApiWrapper>(mode = MockMode.autoUnit)
        internal val userDAO: UserDAO = mock<UserDAO>(mode = MockMode.autoUnit)

        private val searchUserRepository: SearchUserRepository by lazy {
            SearchUserRepositoryImpl(
                userDAO,
                searchDAO,
                appDAO,
                userDetailsApi,
                userSearchApiWrapper,
                selfUserId = TestUser.SELF.id,
                selfTeamIdProvider,
            )
        }

        inline fun arrange(block: Arrangement.() -> Unit = { }) = apply(block).run {
            this to searchUserRepository
        }

        fun withGetKnownContacts(
            result: List<UserSearchEntity>,
            excludeConversationId: (ConversationIDEntity?) -> Boolean = { true },
        ) = apply {
            everySuspend {
                searchDAO.getKnownContacts(matches { excludeConversationId(it) }, any(), any())
            }.returns(result)
        }

        fun withSearchByName(
            result: List<UserSearchEntity>,
            excludeConversationId: (ConversationIDEntity?) -> Boolean = { true },
        ) = apply {
            everySuspend {
                searchDAO.searchByName(any(), matches { excludeConversationId(it) }, any(), any())
            }.returns(result)
        }

        fun withSearchByHandle(
            result: List<UserSearchEntity>,
            excludeConversationId: (ConversationIDEntity?) -> Boolean = { true },
        ) = apply {
            everySuspend {
                searchDAO.searchByHandle(any(), matches { excludeConversationId(it) }, any(), any())
            }.returns(result)
        }

        fun withSearchResult(result: Either<NetworkFailure, UserSearchResponse>) = apply {
            everySuspend {
                userSearchApiWrapper.search(any(), any(), any(), any(), any())
            }.returns(result)
        }

        fun withGetMultipleUsersResult(result: NetworkResponse<ListUsersDTO>) = apply {
            everySuspend {
                userDetailsApi.getMultipleUsers(any())
            }.returns(result)
        }

        fun withGetUsersDetailsByQualifiedIdListResult(result: List<UserDetailsEntity>) = apply {
            everySuspend {
                userDAO.getUsersDetailsByQualifiedIDList(any())
            }.returns(result)
        }

        fun withGetUsersDetailsByQualifiedIdListFailure(exception: Exception) = apply {
            everySuspend {
                userDAO.getUsersDetailsByQualifiedIDList(any())
            }.throws(exception)
        }
    }

    private companion object {
        const val TEST_QUERY = "testQuery"
        const val TEST_DOMAIN = "testDomain"
        val CONTACTS = buildList {
            for (i in 1..5) {
                add(
                    ContactDTO(
                        accentId = i,
                        handle = "handle$i",
                        name = "name$i",
                        qualifiedID = UserIdDTO(
                            value = "value$i",
                            domain = "domain$i"
                        ),
                        team = "team$i"
                    )
                )
            }
        }

        val CONTACT_SEARCH_RESPONSE = UserSearchResponse(
            documents = CONTACTS,
            found = CONTACTS.size,
            returned = 5,
            searchPolicy = SearchPolicyDTO.FULL_SEARCH,
            took = 100,
        )

        val CONTACT_SEARCH_RESPONSE_EMPTY = UserSearchResponse(
            documents = emptyList(),
            found = 0,
            returned = 0,
            searchPolicy = SearchPolicyDTO.FULL_SEARCH,
            took = 0,
        )

        val USER_RESPONSE = ListUsersDTO(usersFailed = emptyList(), usersFound = listOf(USER_PROFILE_DTO))

        val LOCAL_SEARCH_RESULT = listOf(
            UserSearchEntity(
                id = UserIDEntity("id", "domain"),
                name = "name",
                completeAssetId = null,
                previewAssetId = null,
                connectionStatus = ConnectionEntity.State.ACCEPTED,
                type = UserTypeEntity.STANDARD,
                handle = "handle"
            )
        )

        val EXPECTED_LOCAL_SEARCH_RESULT = LOCAL_SEARCH_RESULT.map {
            UserSearchDetails(
                id = it.id.toModel(),
                name = it.name,
                completeAssetId = it.completeAssetId?.toModel(),
                previewAssetId = it.previewAssetId?.toModel(),
                type = UserTypeInfo.Regular(UserType.INTERNAL),
                connectionStatus = ConnectionState.ACCEPTED,
                handle = "handle"
            )
        }
    }

}
