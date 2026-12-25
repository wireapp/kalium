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

package com.wire.kalium.logic.di.account

import com.wire.kalium.logic.data.app.AppMapper
import com.wire.kalium.logic.data.asset.AssetMapper
import com.wire.kalium.logic.data.call.mapper.CallMapper
import com.wire.kalium.logic.data.client.ClientMapper
import com.wire.kalium.logic.data.connection.ConnectionMapper
import com.wire.kalium.logic.data.connection.ConnectionStatusMapper
import com.wire.kalium.logic.data.conversation.ConversationMapper
import com.wire.kalium.logic.data.conversation.ConversationRoleMapper
import com.wire.kalium.logic.data.conversation.ConversationStatusMapper
import com.wire.kalium.logic.data.conversation.LegalHoldStatusMapper
import com.wire.kalium.logic.data.conversation.MLSCommitBundleMapper
import com.wire.kalium.logic.data.conversation.MemberMapper
import com.wire.kalium.logic.data.conversation.ProtocolInfoMapper
import com.wire.kalium.logic.data.conversation.ReceiptModeMapper
import com.wire.kalium.logic.data.event.EventMapper
import com.wire.kalium.logic.data.featureConfig.FeatureConfigMapper
import com.wire.kalium.logic.data.id.FederatedIdMapper
import com.wire.kalium.logic.data.id.IdMapper
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.meeting.MeetingMapper
import com.wire.kalium.logic.data.message.MessageMapper
import com.wire.kalium.logic.data.message.ProtoContentMapper
import com.wire.kalium.logic.data.message.SendMessageFailureMapper
import com.wire.kalium.logic.data.message.SendMessagePartialFailureMapper
import com.wire.kalium.logic.data.message.linkpreview.LinkPreviewMapper
import com.wire.kalium.logic.data.message.mention.MessageMentionMapper
import com.wire.kalium.logic.data.message.reaction.ReactionsMapper
import com.wire.kalium.logic.data.message.receipt.ReceiptsMapper
import com.wire.kalium.logic.data.mlspublickeys.MLSPublicKeysMapper
import com.wire.kalium.logic.data.notification.LocalNotificationMessageMapper
import com.wire.kalium.logic.data.prekey.PreKeyListMapper
import com.wire.kalium.logic.data.prekey.PreKeyMapper
import com.wire.kalium.logic.data.service.ServiceMapper
import com.wire.kalium.logic.data.session.SessionRepository
import com.wire.kalium.logic.data.team.TeamMapper
import com.wire.kalium.logic.data.user.AvailabilityStatusMapper
import com.wire.kalium.logic.data.user.ConnectionStateMapper
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserMapper
import com.wire.kalium.logic.data.user.type.DomainUserTypeMapper
import com.wire.kalium.logic.data.user.type.UserEntityTypeMapper
import com.wire.kalium.logic.di.MapperProvider
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@BindingContainer
internal object MapperBindings {
    @Provides @SingleIn(AccountScope::class) fun idMapper(): IdMapper = MapperProvider.idMapper()
    @Provides @SingleIn(AccountScope::class) fun availabilityStatusMapper(): AvailabilityStatusMapper =
        MapperProvider.availabilityStatusMapper()
    @Provides @SingleIn(AccountScope::class) fun connectionStateMapper(): ConnectionStateMapper = MapperProvider.connectionStateMapper()
    @Provides @SingleIn(AccountScope::class) fun userMapper(): UserMapper = MapperProvider.userMapper()
    @Provides @SingleIn(AccountScope::class) fun userTypeMapper(): DomainUserTypeMapper = MapperProvider.userTypeMapper()
    @Provides @SingleIn(AccountScope::class) fun teamMapper(): TeamMapper = MapperProvider.teamMapper()
    @Provides @SingleIn(AccountScope::class) fun messageMapper(@SelfUserId selfUserId: UserId): MessageMapper =
        MapperProvider.messageMapper(selfUserId)
    @Provides @SingleIn(AccountScope::class) fun memberMapper(): MemberMapper = MapperProvider.memberMapper()
    @Provides @SingleIn(AccountScope::class) fun appMapper(): AppMapper = MapperProvider.appMapper()
    @Provides @SingleIn(AccountScope::class) fun conversationMapper(@SelfUserId selfUserId: UserId): ConversationMapper =
        MapperProvider.conversationMapper(selfUserId)
    @Provides @SingleIn(AccountScope::class) fun conversationRoleMapper(): ConversationRoleMapper = MapperProvider.conversationRoleMapper()
    @Provides @SingleIn(AccountScope::class) fun eventMapper(@SelfUserId selfUserId: UserId): EventMapper =
        MapperProvider.eventMapper(selfUserId)
    @Provides @SingleIn(AccountScope::class) fun clientMapper(): ClientMapper = MapperProvider.clientMapper()
    @Provides @SingleIn(AccountScope::class) fun conversationStatusMapper(): ConversationStatusMapper =
        MapperProvider.conversationStatusMapper()
    @Provides @SingleIn(AccountScope::class) fun qualifiedIdMapper(@SelfUserId selfUserId: UserId): QualifiedIdMapper =
        MapperProvider.qualifiedIdMapper(selfUserId)
    @Provides @SingleIn(AccountScope::class) fun connectionStatusMapper(): ConnectionStatusMapper = MapperProvider.connectionStatusMapper()
    @Provides @SingleIn(AccountScope::class) fun featureConfigMapper(): FeatureConfigMapper = MapperProvider.featureConfigMapper()
    @Provides @SingleIn(AccountScope::class) fun connectionMapper(): ConnectionMapper = MapperProvider.connectionMapper()
    @Provides @SingleIn(AccountScope::class) fun userTypeEntityMapper(): UserEntityTypeMapper = MapperProvider.userTypeEntityMapper()
    @Provides @SingleIn(AccountScope::class) fun mlsPublicKeyMapper(): MLSPublicKeysMapper = MapperProvider.mlsPublicKeyMapper()
    @Provides @SingleIn(AccountScope::class) fun mlsCommitBundleMapper(): MLSCommitBundleMapper = MapperProvider.mlsCommitBundleMapper()
    @Provides @SingleIn(AccountScope::class) fun protocolInfoMapper(): ProtocolInfoMapper = MapperProvider.protocolInfoMapper()
    @Provides @SingleIn(AccountScope::class) fun receiptModeMapper(): ReceiptModeMapper = MapperProvider.receiptModeMapper()
    @Provides @SingleIn(AccountScope::class) fun serviceMapper(): ServiceMapper = MapperProvider.serviceMapper()
    @Provides @SingleIn(AccountScope::class) fun legalHoldStatusMapper(): LegalHoldStatusMapper = MapperProvider.legalHoldStatusMapper()
    @Provides @SingleIn(AccountScope::class) fun meetingMapper(): MeetingMapper = MapperProvider.meetingMapper()
    @Provides @SingleIn(AccountScope::class) fun sendMessageFailureMapper(): SendMessageFailureMapper =
        MapperProvider.sendMessageFailureMapper()
    @Provides @SingleIn(AccountScope::class) fun linkPreviewMapper(): LinkPreviewMapper = MapperProvider.linkPreviewMapper()
    @Provides @SingleIn(AccountScope::class) fun messageMentionMapper(@SelfUserId selfUserId: UserId): MessageMentionMapper =
        MapperProvider.messageMentionMapper(selfUserId)
    @Provides @SingleIn(AccountScope::class) fun sendMessagePartialFailureMapper(): SendMessagePartialFailureMapper =
        MapperProvider.sendMessagePartialFailureMapper()
    @Provides @SingleIn(AccountScope::class) fun localNotificationMessageMapper(): LocalNotificationMessageMapper =
        MapperProvider.localNotificationMessageMapper()
    @Provides @SingleIn(AccountScope::class) fun preyKeyMapper(): PreKeyMapper = MapperProvider.preyKeyMapper()
    @Provides @SingleIn(AccountScope::class) fun preKeyListMapper(): PreKeyListMapper = MapperProvider.preKeyListMapper()
    @Provides @SingleIn(AccountScope::class) fun assetMapper(): AssetMapper = MapperProvider.assetMapper()
    @Provides @SingleIn(AccountScope::class) fun callMapper(@SelfUserId selfUserId: UserId): CallMapper =
        MapperProvider.callMapper(selfUserId)
    @Provides @SingleIn(AccountScope::class) fun protoContentMapper(@SelfUserId selfUserId: UserId): ProtoContentMapper =
        MapperProvider.protoContentMapper(selfUserId)
    @Provides @SingleIn(AccountScope::class) fun reactionsMapper(): ReactionsMapper = MapperProvider.reactionsMapper()
    @Provides @SingleIn(AccountScope::class) fun receiptsMapper(): ReceiptsMapper = MapperProvider.receiptsMapper()

    @Provides
    @SingleIn(AccountScope::class)
    fun federatedIdMapper(
        @SelfUserId selfUserId: UserId,
        qualifiedIdMapper: QualifiedIdMapper,
        sessionRepository: SessionRepository,
    ): FederatedIdMapper = MapperProvider.federatedIdMapper(selfUserId, qualifiedIdMapper, sessionRepository)
}
