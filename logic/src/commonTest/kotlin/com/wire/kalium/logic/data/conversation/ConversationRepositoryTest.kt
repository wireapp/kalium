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

package com.wire.kalium.logic.data.conversation

import app.cash.turbine.test
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.isLeft
import com.wire.kalium.common.functional.isRight
import com.wire.kalium.common.functional.right
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.GroupID
import com.wire.kalium.logic.data.id.PersistenceQualifiedId
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.logic.data.id.toApi
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.id.toModel
import com.wire.kalium.logic.data.message.UnreadEventType
import com.wire.kalium.logic.data.user.OtherUser
import com.wire.kalium.logic.data.user.SelfUser
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.di.MapperProvider
import com.wire.kalium.logic.framework.TestTeam
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.feature.conversation.ObserveUnreadConversationBadgeCountUseCaseImpl
import com.wire.kalium.logic.test_util.TestNetworkException
import com.wire.kalium.logic.util.arrangement.dao.MemberDAOArrangement
import com.wire.kalium.logic.util.arrangement.dao.MemberDAOArrangementImpl
import com.wire.kalium.logic.util.shouldFail
import com.wire.kalium.logic.util.shouldSucceed
import com.wire.kalium.network.api.authenticated.conversation.ChannelAddPermissionTypeDTO
import com.wire.kalium.network.api.authenticated.conversation.ConvProtocol
import com.wire.kalium.network.api.authenticated.conversation.ConversationMemberDTO
import com.wire.kalium.network.api.authenticated.conversation.ConversationMembersResponse
import com.wire.kalium.network.api.authenticated.conversation.ConversationNameUpdateEvent
import com.wire.kalium.network.api.authenticated.conversation.ConversationPagingResponse
import com.wire.kalium.network.api.authenticated.conversation.ConversationRenameResponse
import com.wire.kalium.network.api.authenticated.conversation.ConversationResponse
import com.wire.kalium.network.api.authenticated.conversation.ConversationResponseDTO
import com.wire.kalium.network.api.authenticated.conversation.ReceiptMode
import com.wire.kalium.network.api.authenticated.conversation.UpdateChannelAddPermissionResponse
import com.wire.kalium.network.api.authenticated.conversation.UpdateConversationAccessRequest
import com.wire.kalium.network.api.authenticated.conversation.UpdateConversationAccessResponse
import com.wire.kalium.network.api.authenticated.conversation.UpdateConversationProtocolResponse
import com.wire.kalium.network.api.authenticated.conversation.UpdateConversationReceiptModeResponse
import com.wire.kalium.network.api.authenticated.conversation.channel.ChannelAddPermissionDTO
import com.wire.kalium.network.api.authenticated.conversation.model.ConversationAccessInfoDTO
import com.wire.kalium.network.api.authenticated.conversation.model.ConversationMemberRoleDTO
import com.wire.kalium.network.api.authenticated.conversation.model.ConversationProtocolDTO
import com.wire.kalium.network.api.authenticated.conversation.model.ConversationReceiptModeDTO
import com.wire.kalium.network.api.authenticated.notification.EventContentDTO
import com.wire.kalium.network.api.base.authenticated.client.ClientApi
import com.wire.kalium.network.api.base.authenticated.conversation.ConversationApi
import com.wire.kalium.network.api.model.ConversationAccessDTO
import com.wire.kalium.network.api.model.ConversationAccessRoleDTO
import com.wire.kalium.network.api.model.ConversationId as APIConversationId
import com.wire.kalium.network.exceptions.KaliumException
import com.wire.kalium.network.utils.NetworkResponse
import com.wire.kalium.persistence.dao.ConversationIDEntity
import com.wire.kalium.persistence.dao.MetadataDAO
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.UserIDEntity
import com.wire.kalium.persistence.dao.client.Client as ClientEntity
import com.wire.kalium.persistence.dao.client.ClientDAO
import com.wire.kalium.persistence.dao.client.ClientTypeEntity
import com.wire.kalium.persistence.dao.client.DeviceTypeEntity
import com.wire.kalium.persistence.dao.conversation.ConversationDAO
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import com.wire.kalium.persistence.dao.conversation.ConversationMetaDataDAO
import com.wire.kalium.persistence.dao.conversation.ConversationViewEntity
import com.wire.kalium.persistence.dao.member.MemberEntity
import com.wire.kalium.persistence.dao.message.MessageDAO
import com.wire.kalium.persistence.dao.message.MessageEntity
import com.wire.kalium.persistence.dao.message.MessagePreviewEntity
import com.wire.kalium.persistence.dao.message.MessagePreviewEntityContent
import com.wire.kalium.persistence.dao.message.draft.MessageDraftDAO
import com.wire.kalium.persistence.dao.message.draft.MessageDraftEntity
import com.wire.kalium.persistence.dao.unread.ConversationUnreadEventEntity
import com.wire.kalium.persistence.dao.unread.UnreadEventTypeEntity
import com.wire.kalium.util.DateTimeUtil
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.answering.throws
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.matcher.matches
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import io.ktor.http.HttpStatusCode
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.time.Clock
import kotlin.time.Instant

@Suppress("LargeClass")
class ConversationRepositoryTest {

    @Test
    fun givenConversationDaoReturnsAGroupConversation_whenGettingConversationDetailsById_thenReturnAGroupConversationDetails() =
        runTest {
            val conversationEntity = MockConversation.VIEW_ENTITY.copy(type = ConversationEntity.Type.GROUP)

            val (_, conversationRepository) = Arrangement()
                .withExpectedObservableConversationDetails(conversationEntity)
                .arrange()

            conversationRepository.observeConversationDetailsById(MockConversation.ID).test {
                assertIs<Either.Right<ConversationDetails.Group>>(awaitItem())
                awaitComplete()
            }
        }

    @Test
    fun givenConversationDaoReturnsASelfConversation_whenGettingConversationDetailsById_thenReturnASelfConversationDetails() =
        runTest {
            val conversationEntity = MockConversation.VIEW_ENTITY.copy(type = ConversationEntity.Type.SELF)

            val (_, conversationRepository) = Arrangement()
                .withExpectedObservableConversationDetails(conversationEntity)
                .arrange()

            conversationRepository.observeConversationDetailsById(MockConversation.ID).test {
                assertIs<Either.Right<ConversationDetails.Self>>(awaitItem())
                awaitComplete()
            }
        }

    @Test
    fun givenConversationDaoReturnsAOneOneConversation_whenGettingConversationDetailsById_thenReturnAOneOneConversationDetails() =
        runTest {
            val conversationId = MockConversation.ENTITY_ID
            val conversationEntity = MockConversation.VIEW_ENTITY.copy(
                id = conversationId,
                type = ConversationEntity.Type.ONE_ON_ONE,
                otherUserId = QualifiedIDEntity("otherUser", "domain")
            )

            val (_, conversationRepository) = Arrangement()
                .withExpectedObservableConversationDetails(conversationEntity)
                .arrange()

            conversationRepository.observeConversationDetailsById(MockConversation.ID).test {
                assertIs<Either.Right<ConversationDetails.OneOne>>(awaitItem())
                awaitComplete()
            }
        }

    @Test
    fun givenUserHasKnownContactAndConversation_WhenGettingConversationByExistingConversation_ReturnTheCorrectConversation() =
        runTest {
            // given
            val (_, conversationRepository) = Arrangement()
                .withSelfUserFlow(flowOf(TestUser.SELF))
                .withExpectedConversationWithOtherUser(MockConversation.entity())
                .withExpectedOtherKnownUser(TestUser.OTHER)
                .arrange()

            // when
            conversationRepository.observeOneToOneConversationWithOtherUser(OTHER_USER_ID).test {
                val result = awaitItem()
                // then
                assertIs<Either.Right<ConversationDetails.OneOne>>(result)
                awaitComplete()
            }
        }

    @Test
    fun givenUserHasKnownContactAndConversation_WhenGettingConversationDetailsByExistingConversation_ReturnTheCorrectConversationDetails() =
        runTest {
            // given
            val (_, conversationRepository) = Arrangement()
                .withSelfUserFlow(flowOf(TestUser.SELF))
                .withExpectedConversationDetailsWithOtherUser(MockConversation.VIEW_ONE_ON_ONE.copy(otherUserId = OTHER_USER_ID.toDao()))
                .withExpectedOtherKnownUser(TestUser.OTHER)
                .arrange()

            // when
            conversationRepository.observeOneToOneConversationDetailsWithOtherUser(OTHER_USER_ID).test {
                val result = awaitItem()
                // then
                assertIs<Either.Right<ConversationDetails.OneOne>>(result)
                awaitComplete()
            }
        }

    @Test
    fun whenCallingUpdateMutedStatusRemotely_thenShouldDelegateCallToConversationApi() = runTest {
        val (arrangement, conversationRepository) = Arrangement()
            .withUpdateConversationMemberStateResult(NetworkResponse.Success(Unit, mapOf(), HttpStatusCode.OK.value))
            .arrange()

        conversationRepository.updateMutedStatusRemotely(
            MockConversation.ID,
            MutedConversationStatus.AllMuted,
            DateTimeUtil.currentInstant()
        )

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationApi.updateConversationMemberState(any(), any())
        }

        verifySuspend(VerifyMode.exactly(0)) {
            arrangement.conversationDAO.updateConversationMutedStatus(any(), any(), any())
        }
    }

    @Test
    fun whenCallingUpdateArchivedStatusRemotely_thenShouldDelegateCallToConversationApi() = runTest {
        val isArchived = false
        val (arrangement, conversationRepository) = Arrangement()
            .withUpdateConversationMemberStateResult(NetworkResponse.Success(Unit, mapOf(), HttpStatusCode.OK.value))
            .arrange()

        conversationRepository.updateArchivedStatusRemotely(
            MockConversation.ID,
            isArchived,
            DateTimeUtil.currentInstant()
        )

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationApi.updateConversationMemberState(any(), any())
        }

        verifySuspend(VerifyMode.exactly(0)) {
            arrangement.conversationDAO.updateConversationArchivedStatus(any(), any(), any())
        }
    }

    @Test
    fun whenCallingUpdateMutedStatusLocally_thenShouldUpdateTheDatabase() = runTest {
        val (arrangement, conversationRepository) = Arrangement()
            .withUpdateConversationMemberStateResult(NetworkResponse.Success(Unit, mapOf(), HttpStatusCode.OK.value))
            .arrange()

        conversationRepository.updateMutedStatusLocally(
            MockConversation.ID,
            MutedConversationStatus.AllMuted,
            DateTimeUtil.currentInstant()
        )

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationDAO.updateConversationMutedStatus(any(), any(), any())
        }

        verifySuspend(VerifyMode.exactly(0)) {
            arrangement.conversationApi.updateConversationMemberState(any(), any())
        }
    }

    @Suppress("LongMethod")
    @Test
    fun givenUpdateAccessRoleSuccess_whenUpdatingConversationAccessInfo_thenTheNewAccessSettingsAreUpdatedLocally() =
        runTest {

            val conversationIdDTO = APIConversationId("conv_id", "conv_domain")
            val newAccessInfoDTO = ConversationAccessInfoDTO(
                accessRole = setOf(
                    ConversationAccessRoleDTO.TEAM_MEMBER,
                    ConversationAccessRoleDTO.NON_TEAM_MEMBER,
                    ConversationAccessRoleDTO.SERVICE,
                    ConversationAccessRoleDTO.GUEST,
                ),
                access = setOf(
                    ConversationAccessDTO.INVITE,
                    ConversationAccessDTO.CODE,
                    ConversationAccessDTO.PRIVATE,
                    ConversationAccessDTO.LINK
                )
            )
            val newAccess = UpdateConversationAccessResponse.AccessUpdated(
                EventContentDTO.Conversation.AccessUpdate(
                    conversationIdDTO,
                    data = newAccessInfoDTO,
                    qualifiedFrom = com.wire.kalium.network.api.model.UserId(
                        "from_id",
                        "from_domain"
                    )
                )
            )

            val (arrange, conversationRepository) = Arrangement()
                .withApiUpdateAccessRoleReturns(NetworkResponse.Success(newAccess, mapOf(), 200))
                .arrange()

            conversationRepository.updateAccessInfo(
                conversationID = ConversationId(conversationIdDTO.value, conversationIdDTO.domain),
                access = setOf(
                    Conversation.Access.INVITE,
                    Conversation.Access.CODE,
                    Conversation.Access.PRIVATE,
                    Conversation.Access.LINK
                ),
                accessRole = setOf(
                    Conversation.AccessRole.TEAM_MEMBER,
                    Conversation.AccessRole.NON_TEAM_MEMBER,
                    Conversation.AccessRole.SERVICE,
                    Conversation.AccessRole.GUEST
                )
            ).shouldSucceed()

            with(arrange) {
                verifySuspend(VerifyMode.exactly(1)) {
                    conversationApi.updateAccess(
                        conversationIdDTO,
                        UpdateConversationAccessRequest(
                            newAccessInfoDTO.access,
                            newAccessInfoDTO.accessRole
                        )
                    )
                }

                verifySuspend(VerifyMode.exactly(1)) {
                    conversationDAO.updateAccess(
                        ConversationIDEntity(conversationIdDTO.value, conversationIdDTO.domain),
                        accessList = listOf(
                            ConversationEntity.Access.INVITE,
                            ConversationEntity.Access.CODE,
                            ConversationEntity.Access.PRIVATE,
                            ConversationEntity.Access.LINK
                        ),
                        accessRoleList = listOf(
                            ConversationEntity.AccessRole.TEAM_MEMBER,
                            ConversationEntity.AccessRole.NON_TEAM_MEMBER,
                            ConversationEntity.AccessRole.SERVICE,
                            ConversationEntity.AccessRole.GUEST
                        )
                    )
                }
            }
        }

    @Test
    fun givenUpdateConversationMemberRoleSuccess_whenUpdatingConversationMemberRole_thenTheNewRoleIsUpdatedLocally() =
        runTest {
            val (arrange, conversationRepository) = Arrangement()
                .withApiUpdateConversationMemberRoleReturns(NetworkResponse.Success(Unit, mapOf(), 200))
                .withDaoUpdateConversationMemberRoleSuccess()
                .arrange()
            val conversationId = ConversationId("conv_id", "conv_domain")
            val userId: UserId = UserId("user_id", "user_domain")
            val newRole = Conversation.Member.Role.Admin

            conversationRepository.updateConversationMemberRole(conversationId, userId, newRole).shouldSucceed()

            with(arrange) {
                verifySuspend(VerifyMode.exactly(1)) {
                    conversationApi.updateConversationMemberRole(
                        conversationId.toApi(),
                        userId.toApi(),
                        ConversationMemberRoleDTO(MapperProvider.conversationRoleMapper().toApi(newRole))
                    )
                }

                verifySuspend(VerifyMode.exactly(1)) {
                    memberDAO.updateConversationMemberRole(
                        conversationId.toDao(),
                        userId.toDao(),
                        MapperProvider.conversationRoleMapper().toDAO(newRole)
                    )
                }
            }
        }

    @Test
    fun givenConversationMemberRoleExists_whenGettingConversationMemberRole_thenReturnsMappedRole() = runTest {
        val conversationId = ConversationId("conv_id", "conv_domain")
        val userId = UserId("user_id", "user_domain")
        val role = Conversation.Member.Role.Admin

        val (arrange, conversationRepository) = Arrangement()
            .withDaoGetMemberRoleReturns(MapperProvider.conversationRoleMapper().toDAO(role))
            .arrange()

        conversationRepository.getConversationMemberRole(conversationId, userId) shouldSucceed {
            assertEquals(role, it)
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrange.memberDAO.getMemberRole(userId.toDao(), conversationId.toDao())
        }
    }

    @Test
    fun givenConversationMemberRoleIsMissing_whenGettingConversationMemberRole_thenReturnsNull() = runTest {
        val conversationId = ConversationId("conv_id", "conv_domain")
        val userId = UserId("user_id", "user_domain")

        val (arrange, conversationRepository) = Arrangement()
            .withDaoGetMemberRoleReturns(null)
            .arrange()

        conversationRepository.getConversationMemberRole(conversationId, userId) shouldSucceed {
            assertNull(it)
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrange.memberDAO.getMemberRole(userId.toDao(), conversationId.toDao())
        }
    }

    @Test
    fun givenProteusConversation_WhenDeletingTheConversationLocally_ThenShouldCallProperUseCaseAndSucceed() = runTest {
        val (arrangement, conversationRepository) = Arrangement()
            .withGetConversationProtocolInfoReturns(PROTEUS_PROTOCOL_INFO)
            .withSuccessfulConversationDeletion()
            .arrange()
        val conversationId = ConversationId("conv_id", "conv_domain")

        conversationRepository.deleteConversationLocally(conversationId).shouldSucceed()

        with(arrangement) {
            verifySuspend(VerifyMode.exactly(1)) {
                conversationDAO.deleteConversationByQualifiedID(conversationId.toDao())
            }
        }
    }

    @Test
    fun givenProteusConversation_WhenMarkingAsDeletedLocally_ThenShouldCallProperUseCaseAndSucceed() = runTest {
        val (arrangement, conversationRepository) = Arrangement()
            .withGetConversationProtocolInfoReturns(PROTEUS_PROTOCOL_INFO)
            .withSuccessfulSetConversationDeletedLocally()
            .arrange()
        val conversationId = ConversationId("conv_id", "conv_domain")

        conversationRepository.setConversationDeletedLocally(conversationId, true).shouldSucceed()

        with(arrangement) {
            verifySuspend(VerifyMode.exactly(1)) {
                conversationDAO.setConversationDeletedLocally(conversationId.toDao(), true)
            }
        }
    }

    @Test
    fun givenAGroupConversationHasNewMessages_whenGettingConversationDetails_ThenCorrectlyGetUnreadMessageCountAndLastMessage() = runTest {
        // given
        val conversationIdEntity = ConversationIDEntity("some_value", "some_domain")
        val conversationId = QualifiedID("some_value", "some_domain")
        val shouldFetchFromArchivedConversations = false
        val messagePreviewEntity = MESSAGE_PREVIEW_ENTITY.copy(conversationId = conversationIdEntity)

        val conversationEntity = MockConversation.VIEW_ENTITY.copy(
            id = conversationIdEntity,
            type = ConversationEntity.Type.GROUP,
        )

        val unreadMessagesCount = 5
        val conversationUnreadEventEntity = ConversationUnreadEventEntity(
            conversationIdEntity,
            mapOf(UnreadEventTypeEntity.MESSAGE to unreadMessagesCount)
        )

        val (_, conversationRepository) = Arrangement()
            .withConversations(listOf(conversationEntity))
            .withLastMessages(listOf(messagePreviewEntity))
            .withConversationUnreadEvents(listOf(conversationUnreadEventEntity))
            .withMessageDrafts(listOf())
            .arrange()

        // when
        conversationRepository.observeConversationListDetailsWithEvents(shouldFetchFromArchivedConversations).test {
            val result = awaitItem()

            assertContains(result.map { it.conversationDetails.conversation.id }, conversationId)
            val conversation = result.first { it.conversationDetails.conversation.id == conversationId }

            assertEquals(conversation.unreadEventCount[UnreadEventType.MESSAGE], unreadMessagesCount)
            assertEquals(
                MapperProvider.messageMapper(TestUser.SELF.id).fromEntityToMessagePreview(messagePreviewEntity),
                conversation.lastMessage
            )

            awaitComplete()
        }
    }

    @Test
    fun givenArchivedConversationHasNewMessages_whenGettingConversationDetails_ThenCorrectlyGetUnreadMessageCountAndNullLastMessage() =
        runTest {
            // given
            val conversationIdEntity = ConversationIDEntity("some_value", "some_domain")
            val conversationId = QualifiedID("some_value", "some_domain")
            val shouldFetchFromArchivedConversations = true

            val conversationEntity = MockConversation.VIEW_ENTITY.copy(
                id = conversationIdEntity,
                type = ConversationEntity.Type.GROUP,
            )

            val unreadMessagesCount = 5
            val conversationUnreadEventEntity = ConversationUnreadEventEntity(
                conversationIdEntity,
                mapOf(UnreadEventTypeEntity.MESSAGE to unreadMessagesCount)
            )

            val (_, conversationRepository) = Arrangement()
                .withConversations(listOf(conversationEntity))
                .withLastMessages(listOf(MESSAGE_PREVIEW_ENTITY.copy(conversationId = conversationIdEntity)))
                .withMessageDrafts(listOf())
                .withConversationUnreadEvents(listOf(conversationUnreadEventEntity))
                .arrange()

            // when
            conversationRepository.observeConversationListDetailsWithEvents(shouldFetchFromArchivedConversations).test {
                val result = awaitItem()

                assertContains(result.map { it.conversationDetails.conversation.id }, conversationId)
                val conversation = result.first { it.conversationDetails.conversation.id == conversationId }

                assertEquals(conversation.unreadEventCount[UnreadEventType.MESSAGE], unreadMessagesCount)
                assertEquals(null, conversation.lastMessage)

                awaitComplete()
            }
        }

    // TODO: bring back once pagination is implemented
    @Ignore
    @Test
    fun givenAGroupConversationHasNotNewMessages_whenGettingConversationDetails_ThenReturnZeroUnreadMessageCount() = runTest {
        // given
        val conversationEntity = MockConversation.VIEW_ENTITY.copy(
            type = ConversationEntity.Type.GROUP,
        )
        val (_, conversationRepository) = Arrangement()
            .withExpectedObservableConversationDetails(conversationEntity)
            .arrange()

        // when
        conversationRepository.observeConversationDetailsById(conversationEntity.id.toModel()).test {
            // then
            val conversationDetail = awaitItem()

            assertIs<ConversationDetails.Group>(conversationDetail)
//             assertTrue { conversationDetail.lastMessage == null }

            awaitComplete()
        }
    }

    // TODO: bring back once pagination is implemented
//     @Test
//     fun givenAOneToOneConversationHasNotNewMessages_whenGettingConversationDetails_ThenReturnZeroUnreadMessageCount() =
//         runTest {
//             // given
//             val conversationIdEntity = ConversationIDEntity("some_value", "some_domain")
//             val conversationId = QualifiedID("some_value", "some_domain")
//             val shouldFetchFromArchivedConversations = false
//             val conversationEntity = MockConversation.VIEW_ENTITY.copy(
//                 id = conversationIdEntity,
//                 type = ConversationEntity.Type.ONE_ON_ONE,
//                 otherUserId = QualifiedIDEntity("otherUser", "domain"),
//             )
//             val conversationDetailsWithEventsEntity = ConversationDetailsWithEventsEntity(conversationViewEntity = conversationEntity)
//
//             val (_, conversationRepository) = Arrangement()
//                 .withConversationDetailsWithEvents(listOf(conversationDetailsWithEventsEntity))
//                 .arrange()
//
//             // when
//             conversationRepository.observeConversationListDetailsWithEvents(shouldFetchFromArchivedConversations).test {
//                 // then
//                 val conversation = awaitItem().first { it.conversationDetails.conversation.id == conversationId }
//
//                 assertIs<ConversationDetails.OneOne>(conversation.conversationDetails)
//                 assertTrue { conversation.lastMessage == null }
//
//                 awaitComplete()
//             }
//         }

    @Test
    fun givenAGroupConversationHasNewMessages_whenObservingConversationListDetails_ThenCorrectlyGetUnreadMessageCount() = runTest {
        // given
        val conversationIdEntity = ConversationIDEntity("some_value", "some_domain")
        val conversationId = QualifiedID("some_value", "some_domain")
        val shouldFetchFromArchivedConversations = false

        val conversationEntity = MockConversation.VIEW_ENTITY.copy(
            id = conversationIdEntity, type = ConversationEntity.Type.ONE_ON_ONE,
            otherUserId = QualifiedIDEntity("otherUser", "domain")
        )

        val unreadMessagesCount = 5
        val conversationUnreadEventEntity = ConversationUnreadEventEntity(
            conversationIdEntity,
            mapOf(UnreadEventTypeEntity.MESSAGE to unreadMessagesCount)
        )

        val (_, conversationRepository) = Arrangement()
            .withConversations(listOf(conversationEntity))
            .withLastMessages(listOf())
            .withMessageDrafts(listOf())
            .withConversationUnreadEvents(listOf(conversationUnreadEventEntity))
            .arrange()

        // when
        conversationRepository.observeConversationListDetailsWithEvents(shouldFetchFromArchivedConversations).test {
            val result = awaitItem()

            assertContains(result.map { it.conversationDetails.conversation.id }, conversationId)
            val conversation = result.first { it.conversationDetails.conversation.id == conversationId }

            assertEquals(conversation.unreadEventCount[UnreadEventType.MESSAGE], unreadMessagesCount)

            awaitComplete()
        }
    }

    @Test
    fun givenAConversationDaoFailed_whenUpdatingTheConversationReadDate_thenShouldNotSucceed() = runTest {
        // given
        val (arrangement, conversationRepository) = Arrangement()
            .withUpdateConversationReadDateException(IllegalStateException("Some illegal state"))
            .arrange()

        // when
        val result = conversationRepository.updateConversationReadDate(
            MockConversation.ID,
            Instant.fromEpochMilliseconds(1648654560000)
        )

        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.conversationDAO.updateConversationReadDate(any(), any())
        }
        assertIs<Either.Left<StorageFailure>>(result)
    }

    @Test
    fun givenAMemberInAConversation_WhenCheckingIfItIsMember_ThenShouldSucceed() = runTest {
        val isMember = true

        // given
        val (arrangement, conversationRepository) = Arrangement()
            .withExpectedIsUserMemberFlow(flowOf(isMember))
            .arrange()

        // when
        conversationRepository.observeIsUserMember(CONVERSATION_ID, USER_ID).test {
            // then
            val isMemberResponse = awaitItem()

            assertIs<Either.Right<Boolean>>(isMemberResponse)
            assertEquals(isMemberResponse.value, isMember)

            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.memberDAO.observeIsUserMember(CONVERSATION_ENTITY_ID, USER_ENTITY_ID)
            }

            awaitComplete()
        }

    }

    @Test
    fun givenAMemberIsNotInAConversation_WhenCheckingIfItIsMember_ThenShouldSucceed() = runTest {
        val isMember = false
        val (arrangement, conversationRepository) = Arrangement()
            .withExpectedIsUserMemberFlow(flowOf(isMember))
            .arrange()

        // when
        conversationRepository.observeIsUserMember(CONVERSATION_ID, USER_ID).test {
            // then
            val isMemberResponse = awaitItem()

            assertIs<Either.Right<Boolean>>(isMemberResponse)
            assertEquals(isMemberResponse.value, isMember)

            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.memberDAO.observeIsUserMember(CONVERSATION_ENTITY_ID, USER_ENTITY_ID)
            }

            awaitComplete()
        }
    }

    @Test
    fun givenADeletedMember_WhenInvokingWhoDeletedMe_ThenDaoCallShouldSucceed() = runTest {
        val whoDeletedMe = UserId("deletion-author", "deletion-author-domain")
        val conversationId = ConversationId("conv_id", "conv_domain")
        val selfUserFlow = flowOf(TestUser.SELF)
        val (arrange, conversationRepository) = Arrangement().withSelfUserFlow(selfUserFlow)
            .withWhoDeletedMe(whoDeletedMe).arrange()

        val result = conversationRepository.whoDeletedMe(conversationId)

        with(arrange) {
            result.shouldSucceed {}
            verifySuspend(VerifyMode.exactly(1)) {
                conversationDAO.whoDeletedMeInConversation(any(), any())
            }
        }
    }

    @Test
    fun givenAConversationId_whenTheConversationDoesNotExists_thenShouldReturnDataNotFound() = runTest {
        val conversationId = ConversationId("conv_id", "conv_domain")
        val (_, conversationRepository) = Arrangement()
            .withExpectedConversationBase(null)
            .arrange()

        conversationRepository.getConversationById(conversationId)
            .shouldFail {
                assertIs<StorageFailure.DataNotFound>(it)
            }
    }

    @Test
    fun givenAConversationId_WhenTheConversationExists_ShouldReturnAConversationInstance() = runTest {
        val conversationId = ConversationId("conv_id", "conv_domain")
        val (_, conversationRepository) = Arrangement()
            .withExpectedObservableConversation(MockConversation.entity())
            .arrange()

        val result = conversationRepository.getConversationById(conversationId)
        assertNotNull(result)
    }

    @Test
    fun givenAnUserId_WhenGettingConversationIds_ShouldReturnSuccess() = runTest {
        val userId = UserId("user_id", "user_domain")
        val (arrange, conversationRepository) = Arrangement()
            .withConversationsByUserId(listOf(MockConversation.entity()))
            .arrange()

        val result = conversationRepository.getConversationsByUserId(userId)
        with(result) {
            shouldSucceed()
            verifySuspend(VerifyMode.exactly(1)) {
                arrange.conversationDAO.getConversationsByUserId(any())
            }
        }
    }

    @Test
    fun givenAConversation_WhenChangingNameConversation_ShouldReturnSuccess() = runTest {
        val newConversationName = "new_name"
        val (arrange, conversationRepository) = Arrangement()
            .withConversationRenameApiCall(newConversationName)
            .withConversationRenameCall(newConversationName)
            .arrange()

        val result = conversationRepository.changeConversationName(CONVERSATION_ID, newConversationName)
        result.shouldSucceed()
    }

    @Test
    fun whenGettingConversationRecipients_thenDAOFunctionIscalled() = runTest {
        val (arrange, conversationRepository) = Arrangement()
            .withConversationRecipients(CONVERSATION_ENTITY_ID, emptyMap())
            .arrange()

        val result = conversationRepository.getConversationRecipients(CONVERSATION_ID)
        with(result) {
            shouldSucceed()
            verifySuspend(VerifyMode.exactly(1)) {
                arrange.clientDao.conversationRecipient(any())
            }
        }
    }

    @Test
    fun givenAConversationReceiptMode_whenUpdatingConversationReceiptMode_thenShouldUpdateLocally() = runTest {
        // given
        val apiReceiptMode = ReceiptMode.ENABLED
        val receiptMode = Conversation.ReceiptMode.ENABLED

        val (arrange, conversationRepository) = Arrangement()
            .withUpdateReceiptModeSuccess(apiReceiptMode)
            .arrange()

        // when
        val result = conversationRepository.updateReceiptMode(CONVERSATION_ID, receiptMode)

        // then
        with(result) {
            shouldSucceed()
            verifySuspend(VerifyMode.exactly(1)) {
                arrange.conversationDAO.updateConversationReceiptMode(any(), any())
            }
        }
    }

    @Test
    fun givenSuccess_whenGettingDeleteMessageRecipients_thenSuccessIsPropagated() = runTest {
        val user = QualifiedIDEntity("userId", "domain.com")
        val conversationId = QualifiedIDEntity("conversationId", "domain.com")
        val clients = listOf(
            ClientEntity(
                user,
                "clientId",
                DeviceTypeEntity.Desktop,
                ClientTypeEntity.Permanent,
                true,
                true,
                null,
                null,
                null,
                null,
                null,
                false,
                false
            )
        )

        val expected = Recipient(
            user.toModel(),
            clients.map { ClientId(it.id) }
        )

        val (arrangement, repo) = Arrangement()
            .withConversationRecipientByUserSuccess(mapOf(user to clients))
            .arrange()

        repo.getRecipientById(conversationId.toModel(), listOf(user.toModel())).shouldSucceed {
            assertEquals(listOf(expected), it)
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.clientDao.recipientsIfTheyArePartOfConversation(conversationId, setOf(user))
        }
    }

    @Test
    fun givenDomains_whenGettingConversationsWithMembersWithBothDomains_thenShouldReturnConversationsWithMembers() = runTest {
        // Given
        val federatedDomain = "federated.com"
        val selfDomain = "selfdomain.com"
        val federatedUserId = QualifiedIDEntity("fed_user", federatedDomain)
        val federatedUserIdList = List(5) {
            QualifiedIDEntity("fed_user_$it", federatedDomain)
        }
        val selfUserIdList = List(5) {
            QualifiedIDEntity("self_user_$it", selfDomain)
        }

        val userIdList = federatedUserIdList + selfUserIdList
        val groupConversationId = QualifiedIDEntity("conversation_group", selfDomain)
        val oneOnOneConversationId = QualifiedIDEntity("conversation_one_on_one", selfDomain)

        val (arrangement, conversationRepository) = Arrangement()
            .withGetGroupConversationWithUserIdsWithBothDomains(
                mapOf(groupConversationId to userIdList),
                selfDomain,
                federatedDomain
            )
            .withGetOneOnOneConversationWithFederatedUserId(
                mapOf(oneOnOneConversationId to federatedUserId),
                federatedDomain
            )
            .arrange()

        // When
        val groupConversationResult = conversationRepository.getGroupConversationsWithMembersWithBothDomains(selfDomain, federatedDomain)
        val oneOnOneConversationResult = conversationRepository.getOneOnOneConversationsWithFederatedMembers(federatedDomain)

        // Then
        groupConversationResult.shouldSucceed {
            assertEquals(userIdList.map { idEntity -> idEntity.toModel() }, it[groupConversationId.toModel()])
        }

        oneOnOneConversationResult.shouldSucceed {
            assertEquals(federatedUserId.toModel(), it[oneOnOneConversationId.toModel()])
        }

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.memberDAO.getGroupConversationWithUserIdsWithBothDomains(any(), any())
        }
    }

    @Test
    fun givenUnreadArchivedConversationsCount_WhenObserving_ThenShouldReturnSuccess() = runTest {
        val unreadCount = 10L
        val (arrange, conversationRepository) = Arrangement()
            .withUnreadArchivedConversationsCount(unreadCount)
            .arrange()

        val result = conversationRepository.observeUnreadArchivedConversationsCount().first()
        assertEquals(unreadCount, result)
    }

    @Test
    fun givenBadgeCountChanges_whenObservingThroughUseCase_thenUpdatesReachTheConsumer() = runTest {
        val counts = MutableStateFlow(3L)
        val (_, conversationRepository) = Arrangement()
            .withUnreadConversationBadgeCounts(counts)
            .arrange()
        val observeBadgeCount = ObserveUnreadConversationBadgeCountUseCaseImpl(conversationRepository)

        observeBadgeCount().test {
            assertEquals(3L, awaitItem())
            counts.value = 0L
            assertEquals(0L, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenBadgeStorageFailure_whenObservingThroughUseCase_thenTheCountFallsBackToZero() = runTest {
        val counts = flow {
            emit(5L)
            error("Badge count storage unavailable")
        }
        val (_, conversationRepository) = Arrangement()
            .withUnreadConversationBadgeCounts(counts)
            .arrange()
        val observeBadgeCount = ObserveUnreadConversationBadgeCountUseCaseImpl(conversationRepository)

        observeBadgeCount().test {
            assertEquals(5L, awaitItem())
            assertEquals(0L, awaitItem())
            awaitComplete()
        }
    }

    @Test
    fun givenNoChange_whenUpdatingProtocolToMls_thenShouldUpdateLocally() = runTest {
        // given
        val protocol = Conversation.Protocol.MLS
        val conversationResponse = NetworkResponse.Success(
            MockConversation.CONVERSATION_RESPONSE,
            emptyMap(),
            HttpStatusCode.OK.value
        )
        val (arrange, conversationRepository) = Arrangement()
            .withDaoUpdateProtocolSuccess()
            .withUpdateProtocolResponse(UPDATE_PROTOCOL_UNCHANGED)
            .withFetchConversationsDetails(conversationResponse)
            .arrange()

        // when
        val result = conversationRepository.updateProtocolRemotely(CONVERSATION_ID, protocol)

        // then
        with(result) {
            shouldSucceed()
            verifySuspend(VerifyMode.exactly(1)) {
                arrange.conversationDAO.updateConversationProtocolAndCipherSuite(
                    CONVERSATION_ID.toDao(),
                    conversationResponse.value.groupId,
                    protocol.toDao(),
                    ConversationEntity.CipherSuite.fromTag(conversationResponse.value.mlsCipherSuiteTag)
                )
            }
        }
    }

    @Test
    fun givenChange_whenUpdatingProtocol_thenShouldFetchConversationDetails() = runTest {
        // given
        val protocol = Conversation.Protocol.MIXED
        val conversationResponse = NetworkResponse.Success(
            MockConversation.CONVERSATION_RESPONSE,
            emptyMap(),
            HttpStatusCode.OK.value
        )

        val (arrangement, conversationRepository) = Arrangement()
            .withUpdateProtocolResponse(UPDATE_PROTOCOL_SUCCESS)
            .withFetchConversationsDetails(conversationResponse)
            .withDaoUpdateProtocolSuccess()
            .arrange()

        // when
        val result = conversationRepository.updateProtocolRemotely(CONVERSATION_ID, protocol)

        // then
        with(result) {
            shouldSucceed()
            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.conversationApi.fetchConversationDetails(CONVERSATION_ID.toApi())
            }
        }
    }

    @Test
    fun givenChange_whenUpdatingProtocol_thenShouldUpdateLocally() = runTest {
        // given
        val protocol = Conversation.Protocol.MLS
        val conversationResponse = NetworkResponse.Success(
            MockConversation.CONVERSATION_RESPONSE,
            emptyMap(),
            HttpStatusCode.OK.value
        )

        val (arrange, conversationRepository) = Arrangement()
            .withUpdateProtocolResponse(UPDATE_PROTOCOL_SUCCESS)
            .withFetchConversationsDetails(conversationResponse)
            .withDaoUpdateProtocolSuccess()
            .arrange()

        // when
        val result = conversationRepository.updateProtocolRemotely(CONVERSATION_ID, protocol)

        // then
        with(result) {
            shouldSucceed()
            verifySuspend(VerifyMode.exactly(1)) {
                arrange.conversationDAO.updateConversationProtocolAndCipherSuite(
                    CONVERSATION_ID.toDao(),
                    conversationResponse.value.groupId,
                    protocol.toDao(),
                    ConversationEntity.CipherSuite.fromTag(conversationResponse.value.mlsCipherSuiteTag)
                )
            }
        }
    }

    @Test
    fun givenSuccessFetchingConversationDetails_whenUpdatingProtocolLocally_thenShouldUpdateLocally() = runTest {
        // given
        val protocol = Conversation.Protocol.MLS
        val conversationResponse = NetworkResponse.Success(
            MockConversation.CONVERSATION_RESPONSE,
            emptyMap(),
            HttpStatusCode.OK.value
        )

        val (arrange, conversationRepository) = Arrangement()
            .withFetchConversationsDetails(conversationResponse)
            .withDaoUpdateProtocolSuccess()
            .arrange()

        // when
        val result = conversationRepository.updateProtocolLocally(CONVERSATION_ID, protocol)

        // then
        with(result) {
            shouldSucceed()
            verifySuspend(VerifyMode.exactly(1)) {
                arrange.conversationDAO.updateConversationProtocolAndCipherSuite(
                    CONVERSATION_ID.toDao(),
                    conversationResponse.value.groupId,
                    protocol.toDao(),
                    ConversationEntity.CipherSuite.fromTag(conversationResponse.value.mlsCipherSuiteTag)
                )
            }
        }
    }

    @Test
    fun givenFailureFetchingConversationDetails_whenUpdatingProtocolLocally_thenShouldNotUpdateLocally() = runTest {
        // given
        val protocol = Conversation.Protocol.MLS
        val (arrange, conversationRepository) = Arrangement()
            .withFetchConversationsDetails(NetworkResponse.Error(KaliumException.NoNetwork()))
            .withDaoUpdateProtocolSuccess()
            .arrange()

        // when
        val result = conversationRepository.updateProtocolLocally(CONVERSATION_ID, protocol)

        // then
        with(result) {
            shouldFail()
            verifySuspend(VerifyMode.exactly(0)) { arrange.conversationDAO.updateConversationProtocolAndCipherSuite(any(), any(), any(), any()) }
        }
    }

    @Test
    fun givenLegalHoldStatus_whenUpdateIsCalled_thenInvokeUpdateLegalHoldStatusOnce() = runTest {
        // given
        val (arrange, conversationRepository) = Arrangement()
            .withUpdateLegalHoldStatus(true)
            .withUpdateLegalHoldStatusChangeNotified(true)
            .arrange()
        // when
        conversationRepository.updateLegalHoldStatus(CONVERSATION_ID, Conversation.LegalHoldStatus.ENABLED)
        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrange.conversationDAO.updateLegalHoldStatus(CONVERSATION_ID.toDao(), any())
        }
    }

    @Test
    fun givenLegalHoldStatusUpdated_whenUpdateChangeNotifiedIsCalled_thenInvokeUpdateLegalHoldStatusChangeNotifiedOnce() = runTest {
        // given
        val (arrange, conversationRepository) = Arrangement()
            .withUpdateLegalHoldStatus(true)
            .withUpdateLegalHoldStatusChangeNotified(true)
            .arrange()
        // when
        conversationRepository.updateLegalHoldStatus(CONVERSATION_ID, Conversation.LegalHoldStatus.ENABLED)
        // then
        verifySuspend(VerifyMode.exactly(1)) {
            arrange.conversationDAO.updateLegalHoldStatusChangeNotified(CONVERSATION_ID.toDao(), any())
        }
    }

    @Test
    fun givenLegalHoldStatusNotUpdated_whenUpdateChangeNotifiedIsCalled_thenDoNotInvokeUpdateLegalHoldStatusChangeNotified() = runTest {
        // given
        val (arrange, conversationRepository) = Arrangement()
            .withUpdateLegalHoldStatus(false)
            .withUpdateLegalHoldStatusChangeNotified(false)
            .arrange()
        // when
        conversationRepository.updateLegalHoldStatus(CONVERSATION_ID, Conversation.LegalHoldStatus.ENABLED)
        // then
        verifySuspend(VerifyMode.exactly(0)) {
            arrange.conversationDAO.updateLegalHoldStatusChangeNotified(CONVERSATION_ID.toDao(), any())
        }
    }

    @Test
    fun givenLegalHoldEnabled_whenReadingStatus_thenReturnEnabled() = runTest {
        val (arrangement, repository) = Arrangement().arrange()
        everySuspend { arrangement.conversationDAO.getLegalHoldStatus(CONVERSATION_ID.toDao()) } returns
            ConversationEntity.LegalHoldStatus.ENABLED

        assertEquals(Either.Right(Conversation.LegalHoldStatus.ENABLED), repository.getLegalHoldStatus(CONVERSATION_ID))
    }

    @Test
    fun givenStorageFailure_whenReadingLegalHoldStatus_thenReturnFailure() = runTest {
        val (arrangement, repository) = Arrangement().arrange()
        everySuspend { arrangement.conversationDAO.getLegalHoldStatus(any()) } throws IllegalStateException("read failed")

        assertIs<Either.Left<StorageFailure>>(repository.getLegalHoldStatus(CONVERSATION_ID))
    }

    @Test
    fun givenCancelledRead_whenReadingLegalHoldStatus_thenPropagateCancellation() = runTest {
        val (arrangement, repository) = Arrangement().arrange()
        everySuspend { arrangement.conversationDAO.getLegalHoldStatus(any()) } throws CancellationException("cancelled")

        assertFailsWith<CancellationException> { repository.getLegalHoldStatus(CONVERSATION_ID) }
    }

    @Test
    fun givenConversationId_whenObservingLegalHoldStatus_thenInvokeObserveLegalHoldStatusOnce() = runTest {
        val (arrange, conversationRepository) = Arrangement()
            .withObserveLegalHoldStatus()
            .arrange()

        conversationRepository.observeLegalHoldStatus(CONVERSATION_ID)

        verifySuspend(VerifyMode.exactly(1)) {
            arrange.conversationDAO.observeLegalHoldStatus(CONVERSATION_ID.toDao())
        }
    }

    @Test
    fun givenConversationId_whenObservingLegalHoldStatusChangeNotified_thenInvokeObserveLegalHoldStatusChangeNotifiedOnce() = runTest {
        val (arrange, conversationRepository) = Arrangement()
            .withObserveLegalHoldStatusChangeNotified()
            .arrange()

        conversationRepository.observeLegalHoldStatusChangeNotified(CONVERSATION_ID)

        verifySuspend(VerifyMode.exactly(1)) {
            arrange.conversationDAO.observeLegalHoldStatusChangeNotified(CONVERSATION_ID.toDao())
        }
    }

    @Test
    fun givenAPIError_whenUpdateChannelAddPermissionIsCalled_thenDoNothing() = runTest {
        val error = NetworkResponse.Error(TestNetworkException.generic)

        val (arrange, conversationRepository) = Arrangement()
            .withUpdateChannelAddPermissionRemotelyReturning(error)
            .arrange()

        val result = conversationRepository.updateChannelAddPermission(
            CONVERSATION_ID,
            ConversationDetails.Group.Channel.ChannelAddPermission.ADMINS
        )

        verifySuspend(VerifyMode.exactly(0)) {
            arrange.conversationDAO.updateChannelAddPermission(any(), any())
        }
        assertTrue { result.isLeft() }
    }

    @Test
    fun givenPermissionUnchanged_whenUpdateChannelAddPermissionIsCalled_thenDoNothing() = runTest {
        val permissionUnchanged =
            NetworkResponse.Success(value = UpdateChannelAddPermissionResponse.PermissionUnchanged, mapOf(), HttpStatusCode.OK.value)

        val (arrange, conversationRepository) = Arrangement()
            .withUpdateChannelAddPermissionRemotelyReturning(permissionUnchanged)
            .arrange()

        val result = conversationRepository.updateChannelAddPermission(
            CONVERSATION_ID,
            ConversationDetails.Group.Channel.ChannelAddPermission.ADMINS
        )

        verifySuspend(VerifyMode.exactly(0)) {
            arrange.conversationDAO.updateChannelAddPermission(any(), any())
        }
        assertTrue { result.isRight() }
    }

    @Test
    fun givenPermissionChanged_whenUpdateChannelAddPermissionIsCalled_thenUpdateStateLocally() = runTest {
        val permissionUpdated = NetworkResponse.Success(
            value = UpdateChannelAddPermissionResponse.PermissionUpdated(
                EventContentDTO.Conversation.ChannelAddPermissionUpdate(
                    "conversationId",
                    com.wire.kalium.network.api.model.ConversationId("conversationId", "domain"),
                    ChannelAddPermissionDTO(ChannelAddPermissionTypeDTO.ADMINS),
                    from = "userId",
                    qualifiedFrom = com.wire.kalium.network.api.model.UserId("from_id", "from_domain"),
                    time = Clock.System.now()
                )
            ), mapOf(), HttpStatusCode.OK.value
        )

        val (arrange, conversationRepository) = Arrangement()
            .withUpdateChannelAddPermissionRemotelyReturning(permissionUpdated)
            .arrange()

        val result = conversationRepository.updateChannelAddPermission(
            CONVERSATION_ID,
            ConversationDetails.Group.Channel.ChannelAddPermission.ADMINS
        )

        verifySuspend(VerifyMode.exactly(1)) {
            arrange.conversationDAO.updateChannelAddPermission(any(), any())
        }
        assertTrue { result.isRight() }
    }

    @Test
    fun givenConversationNotStored_whenObservingConversationById_thenDataNotFoundIsEmitted() = runTest {
        val (_, conversationRepository) = Arrangement()
            .withExpectedObservableConversation()
            .arrange()

        val result = conversationRepository.observeConversationById(MockConversation.ID).first()

        assertEquals(Either.Left(StorageFailure.DataNotFound), result)
    }

    private class Arrangement : MemberDAOArrangement by MemberDAOArrangementImpl() {

        val userRepository: UserRepository = mock<UserRepository>(mode = MockMode.autoUnit)
        val selfTeamIdProvider: SelfTeamIdProvider = mock<SelfTeamIdProvider>(mode = MockMode.autoUnit)
        val conversationDAO: ConversationDAO = mock<ConversationDAO>(mode = MockMode.autoUnit)
        val conversationApi: ConversationApi = mock<ConversationApi>(mode = MockMode.autoUnit)
        val clientDao: ClientDAO = mock<ClientDAO>(mode = MockMode.autoUnit)
        private val clientApi = mock<ClientApi>(mode = MockMode.autoUnit)
        private val messageDAO = mock<MessageDAO>(mode = MockMode.autoUnit)
        private val messageDraftDAO = mock<MessageDraftDAO>(mode = MockMode.autoUnit)
        val conversationMetaDataDAO: ConversationMetaDataDAO = mock<ConversationMetaDataDAO>(mode = MockMode.autoUnit)
        val metadataDAO: MetadataDAO = mock<MetadataDAO>(mode = MockMode.autoUnit)

        val conversationRepository =
            ConversationDataSource(
                TestUser.USER_ID,
                conversationDAO,
                memberDAO,
                conversationApi,
                messageDAO,
                messageDraftDAO,
                clientDao,
                clientApi,
                conversationMetaDataDAO,
            )

        suspend fun withSelfUserFlow(selfUserFlow: Flow<SelfUser>) = apply {
            everySuspend {
                userRepository.observeSelfUser()
            }.returns(selfUserFlow)
        }

        suspend fun withExpectedOtherKnownUser(user: OtherUser) = apply {
            everySuspend {
                userRepository.getKnownUser(any())
            }.returns(flowOf(user))
        }

        suspend fun withSelfUser(selfUser: SelfUser) = apply {
            everySuspend {
                userRepository.getSelfUser()
            }.returns(selfUser.right())
        }

        suspend fun withFetchConversationsDetails(response: NetworkResponse<ConversationResponse>) = apply {
            everySuspend {
                conversationApi.fetchConversationDetails(any())
            }.returns(response)
        }

        suspend fun withFetchConversationsIds(response: NetworkResponse<ConversationPagingResponse>) = apply {
            everySuspend {
                conversationApi.fetchConversationsIds(null)
            }.returns(response)
        }

        suspend fun withFetchConversationsListDetails(
            predicate: (List<APIConversationId>) -> Boolean,
            response: NetworkResponse<ConversationResponseDTO>
        ) = apply {
            everySuspend {
                conversationApi.fetchConversationsListDetails(matches { predicate(it) })
            }.returns(response)
        }

        suspend fun withExpectedConversationWithOtherUser(conversation: ConversationEntity?) = apply {
            everySuspend {
                conversationDAO.observeOneOnOneConversationWithOtherUser(any())
            }.returns(flowOf(conversation))
        }

        suspend fun withExpectedConversationDetailsWithOtherUser(conversation: ConversationViewEntity?) = apply {
            everySuspend {
                conversationDAO.observeOneOnOneConversationDetailsWithOtherUser(any())
            }.returns(flowOf(conversation))
        }

        suspend fun withUpdateConversationMemberStateResult(response: NetworkResponse<Unit>) = apply {
            everySuspend {
                conversationApi.updateConversationMemberState(any(), any())
            }.returns(response)
        }

        suspend fun withConversationUnreadEvents(unreadEvents: List<ConversationUnreadEventEntity>) = apply {
            everySuspend {
                messageDAO.observeConversationsUnreadEvents()
            }.returns(flowOf(unreadEvents))
        }

        suspend fun withUnreadArchivedConversationsCount(unreadCount: Long) = apply {
            everySuspend {
                conversationDAO.observeUnreadArchivedConversationsCount()
            }.returns(flowOf(unreadCount))
        }

        suspend fun withUnreadConversationBadgeCounts(counts: Flow<Long>) = apply {
            everySuspend {
                conversationDAO.observeUnreadConversationBadgeCount()
            }.returns(counts)
        }

        suspend fun withUnreadMessageCounter(unreadCounter: Map<ConversationIDEntity, Int>) = apply {
            everySuspend {
                messageDAO.observeUnreadMessageCounter()
            }.returns(flowOf(unreadCounter))
        }

        suspend fun withConversations(conversations: List<ConversationViewEntity>) = apply {
            everySuspend {
                conversationDAO.getAllConversationDetails(any(), any(), any())
            }.returns(flowOf(conversations))
        }

        suspend fun withLastMessages(messages: List<MessagePreviewEntity>) = apply {
            everySuspend {
                messageDAO.observeLastMessages()
            }.returns(flowOf(messages))
        }

        suspend fun withMessageDrafts(messageDrafts: List<MessageDraftEntity>) = apply {
            everySuspend {
                messageDraftDAO.observeMessageDrafts()
            }.returns(flowOf(messageDrafts))
        }

        suspend fun withUpdateConversationReadDateException(exception: Throwable) = apply {
            everySuspend { conversationDAO.updateConversationReadDate(any(), any()) }
                .throws(exception)
        }

        suspend fun withApiUpdateAccessRoleReturns(response: NetworkResponse<UpdateConversationAccessResponse>) = apply {
            everySuspend {
                conversationApi.updateAccess(any(), any())
            }.returns(response)
        }

        suspend fun withDaoUpdateProtocolSuccess() = apply {
            everySuspend { conversationDAO.updateConversationProtocolAndCipherSuite(any(), any(), any(), any()) }
                .returns(true)
        }

        suspend fun withGetConversationProtocolInfoReturns(result: ConversationEntity.ProtocolInfo) = apply {
            everySuspend {
                conversationDAO.getConversationProtocolInfo(any())
            }.returns(result)
        }

        suspend fun withApiUpdateConversationMemberRoleReturns(response: NetworkResponse<Unit>) = apply {
            everySuspend {
                conversationApi.updateConversationMemberRole(any(), any(), any())
            }.returns(response)
        }

        suspend fun withDaoUpdateConversationMemberRoleSuccess() = apply {
            withUpdateMemberRoleSuccess()
        }

        suspend fun withDaoGetMemberRoleReturns(result: MemberEntity.Role?) = apply {
            withGetMemberRole(result)
        }

        suspend fun withSuccessfulConversationDeletion() = apply {
            everySuspend {
                conversationDAO.deleteConversationByQualifiedID(any())
            }.returns(true)
        }

        suspend fun withSuccessfulSetConversationDeletedLocally() = apply {
            everySuspend {
                conversationDAO.setConversationDeletedLocally(any(), any())
            }.returns(Unit)
        }

        suspend fun withExpectedIsUserMemberFlow(expectedIsUserMember: Flow<Boolean>) = apply {
            withObserveIsUserMember(expectedIsUserMember)
        }

        suspend fun withExpectedObservableConversationDetails(conversationEntity: ConversationViewEntity? = null) = apply {
            everySuspend {
                conversationDAO.observeConversationDetailsById(any())
            }.returns(flowOf(conversationEntity))
        }

        suspend fun withExpectedObservableConversation(conversationEntity: ConversationEntity? = null) = apply {
            everySuspend {
                conversationDAO.observeConversationById(any())
            }.returns(flowOf(conversationEntity))
        }

        suspend fun withConversationRecipientByUserSuccess(result: Map<UserIDEntity, List<ClientEntity>>) = apply {
            everySuspend {
                clientDao.recipientsIfTheyArePartOfConversation(any(), any())
            }.returns(result)
        }

        suspend fun withExpectedConversation(conversationEntity: ConversationViewEntity?) = apply {
            everySuspend {
                conversationDAO.getConversationDetailsById(any())
            }.returns(conversationEntity)
        }

        suspend fun withExpectedConversationView(conversationEntity: ConversationViewEntity?) = apply {
            everySuspend {
                conversationDAO.observeConversationDetailsById(any())
            }.returns(flowOf(conversationEntity))
        }

        suspend fun withExpectedConversationBase(conversationEntity: ConversationEntity?) = apply {
            everySuspend {
                conversationDAO.getConversationById(any())
            }.returns(conversationEntity)
        }

        suspend fun withFetchConversationDetailsResult(
            response: NetworkResponse<ConversationResponse>,
            idMatcher: (APIConversationId) -> Boolean = { true }
        ) = apply {
            everySuspend {
                conversationApi.fetchConversationDetails(matches { idMatcher(it) })
            }.returns(response)
        }

        suspend fun withWhoDeletedMe(deletionAuthor: UserId?) = apply {
            val author = deletionAuthor?.let { it.toDao() }
            everySuspend {
                conversationDAO.whoDeletedMeInConversation(any(), any())
            }.returns(author)
        }

        suspend fun withConversationsByUserId(conversations: List<ConversationEntity>) = apply {
            everySuspend {
                conversationDAO.getConversationsByUserId(any())
            }.returns(conversations)
        }

        suspend fun withConversationRenameCall(newName: String = "newName") = apply {
            everySuspend {
                conversationDAO.updateConversationName(any(), newName, any())
            }.returns(Unit)
        }

        suspend fun withConversationRenameApiCall(newName: String = "newName") = apply {
            everySuspend {
                conversationApi.updateConversationName(any(), newName)
            }.returns(NetworkResponse.Success(CONVERSATION_RENAME_RESPONSE, emptyMap(), HttpStatusCode.OK.value))
        }

        suspend fun withConversationRecipients(
            conversationIDEntity: ConversationIDEntity,
            result: Map<QualifiedIDEntity, List<ClientEntity>>
        ) =
            apply {
                everySuspend {
                    clientDao.conversationRecipient(conversationIDEntity)
                }.returns(result)
            }

        suspend fun withUpdateReceiptModeSuccess(receiptMode: ReceiptMode) = apply {
            everySuspend {
                conversationApi.updateReceiptMode(any(), ConversationReceiptModeDTO(receiptMode))
            }.returns(
                NetworkResponse.Success(
                    UpdateConversationReceiptModeResponse.ReceiptModeUpdated(
                        event = EventContentDTO.Conversation.ReceiptModeUpdate(
                            qualifiedConversation = CONVERSATION_ID.toApi(),
                            data = ConversationReceiptModeDTO(receiptMode = ReceiptMode.ENABLED),
                            qualifiedFrom = USER_ID.toApi()
                        )
                    ),
                    emptyMap(),
                    HttpStatusCode.OK.value
                )
            )
        }

        suspend fun withConversationsWithoutMetadataId(result: List<QualifiedIDEntity>) = apply {
            everySuspend {
                conversationDAO.getConversationsWithoutMetadata()
            }.returns(result)
        }

        suspend fun withGetGroupConversationWithUserIdsWithBothDomains(
            result: Map<ConversationIDEntity, List<UserIDEntity>>,
            firstDomain: String,
            secondDomain: String
        ) = apply {
            everySuspend {
                memberDAO.getGroupConversationWithUserIdsWithBothDomains(
                    firstDomain,
                    secondDomain
                )
            }.returns(result)
        }

        suspend fun withGetOneOnOneConversationWithFederatedUserId(
            result: Map<ConversationIDEntity, UserIDEntity>,
            domain: String
        ) = apply {
            everySuspend {
                memberDAO.getOneOneConversationWithFederatedMembers(domain)
            }.returns(result)
        }

        suspend fun withUpdateProtocolResponse(response: NetworkResponse<UpdateConversationProtocolResponse>) = apply {
            everySuspend {
                conversationApi.updateProtocol(any(), any())
            }.returns(response)
        }

        suspend fun withObserveLegalHoldStatus() = apply {
            everySuspend {
                conversationDAO.observeLegalHoldStatus(any())
            }.returns(flowOf(ConversationEntity.LegalHoldStatus.ENABLED))
        }

        suspend fun withObserveLegalHoldStatusChangeNotified() = apply {
            everySuspend {
                conversationDAO.observeLegalHoldStatusChangeNotified(any())
            }.returns(flowOf(true))
        }

        suspend fun withUpdateChannelAddPermissionRemotelyReturning(result: NetworkResponse<UpdateChannelAddPermissionResponse>) = apply {
            everySuspend {
                conversationApi.updateChannelAddPermission(any(), any())
            }.returns(result)
        }

        suspend fun withUpdateLegalHoldStatus(updated: Boolean) = apply {
            everySuspend {
                conversationDAO.updateLegalHoldStatus(any(), any())
            }.returns(updated)
        }

        suspend fun withUpdateLegalHoldStatusChangeNotified(updated: Boolean) = apply {
            everySuspend {
                conversationDAO.updateLegalHoldStatusChangeNotified(any(), any())
            }.returns(updated)
        }

        suspend fun arrange() = this to conversationRepository.also {
            everySuspend { conversationDAO.insertConversations(any()) }
                .returns(Unit)

            withInsertMemberWithConversationIdSuccess()

            everySuspend {
                conversationDAO.updateConversationMutedStatus(any(), any(), any())
            }.returns(Unit)

            everySuspend {
                selfTeamIdProvider.invoke()
            }.returns(Either.Right(TestTeam.TEAM_ID))
        }
    }

    companion object {
        private const val RAW_GROUP_ID = "mlsGroupId"
        val GROUP_ID = GroupID(RAW_GROUP_ID)
        const val GROUP_NAME = "Group Name"

        val CONVERSATION_ID = MockConversation.ID
        val USER_ID = TestUser.USER_ID

        val CONVERSATION_ENTITY_ID = QualifiedIDEntity(CONVERSATION_ID.value, CONVERSATION_ID.domain)
        val USER_ENTITY_ID = QualifiedIDEntity(USER_ID.value, USER_ID.domain)

        val CONVERSATION_IDS_DTO_ONE =
            APIConversationId("someValue1", "someDomain1")

        val CONVERSATION_IDS_DTO_TWO =
            APIConversationId("someValue2", "someDomain2")

        val CONVERSATION_RESPONSE = ConversationResponse(
            "creator",
            ConversationMembersResponse(
                ConversationMemberDTO.Self(TestUser.SELF.id.toApi(), "wire_member"),
                emptyList()
            ),
            GROUP_NAME,
            MockConversation.NETWORK_ID,
            null,
            0UL,
            ConversationResponse.Type.GROUP,
            0,
            null,
            ConvProtocol.PROTEUS,
            lastEventTime = "2022-03-30T15:36:00.000Z",
            access = setOf(ConversationAccessDTO.INVITE, ConversationAccessDTO.CODE),
            accessRole = setOf(
                ConversationAccessRoleDTO.GUEST,
                ConversationAccessRoleDTO.TEAM_MEMBER,
                ConversationAccessRoleDTO.NON_TEAM_MEMBER
            ),
            mlsCipherSuiteTag = null,
            receiptMode = ReceiptMode.DISABLED
        )

        val CONVERSATION_RESPONSE_DTO = ConversationResponseDTO(
            conversationsFound = listOf(CONVERSATION_RESPONSE),
            conversationsFailed = listOf(APIConversationId("failedId", "someDomain")),
            conversationsNotFound = emptyList()
        )

        val MESSAGE_PREVIEW_ENTITY = MessagePreviewEntity(
            id = "some_id",
            conversationId = CONVERSATION_ENTITY_ID,
            content = MessagePreviewEntityContent.Text("sender", "Hey"),
            visibility = MessageEntity.Visibility.VISIBLE,
            isSelfMessage = false,
            senderUserId = USER_ENTITY_ID
        )

        private val TEST_QUALIFIED_ID_ENTITY = PersistenceQualifiedId("value", "domain")
        val OTHER_USER_ID = UserId("otherValue", "domain")

        val PROTEUS_PROTOCOL_INFO = ConversationEntity.ProtocolInfo.Proteus
        val MLS_PROTOCOL_INFO = ConversationEntity.ProtocolInfo.MLS(
            RAW_GROUP_ID,
            ConversationEntity.GroupState.ESTABLISHED,
            0UL,
            Clock.System.now(),
            ConversationEntity.CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
        )

        private val CONVERSATION_RENAME_RESPONSE = ConversationRenameResponse.Changed(
            EventContentDTO.Conversation.ConversationRenameDTO(
                CONVERSATION_ID.toApi(),
                USER_ID.toApi(),
                Clock.System.now(),
                ConversationNameUpdateEvent("newName")
            )
        )

        val UPDATE_PROTOCOL_SUCCESS = NetworkResponse.Success(
            UpdateConversationProtocolResponse.ProtocolUpdated(
                EventContentDTO.Conversation.ProtocolUpdate(
                    MockConversation.NETWORK_ID,
                    ConversationProtocolDTO(ConvProtocol.MIXED),
                    TestUser.NETWORK_ID
                )
            ), emptyMap(), 200
        )
        val UPDATE_PROTOCOL_UNCHANGED = NetworkResponse.Success(
            UpdateConversationProtocolResponse.ProtocolUnchanged,
            emptyMap(), 204
        )
    }
}
