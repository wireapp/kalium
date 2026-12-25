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

import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.asset.GetPaginatedFlowOfAssetMessageByConversationIdUseCase
import com.wire.kalium.logic.feature.asset.ObservePaginatedAssetImageMessages
import com.wire.kalium.logic.feature.asset.ObservePaginatedMediaMessages
import com.wire.kalium.logic.feature.conversation.GetPaginatedFlowOfConversationDetailsWithEventsBySearchQueryUseCase
import com.wire.kalium.logic.feature.conversation.GetPaginatedFlowOfConversationDetailsWithMembersBySearchQueryUseCase
import com.wire.kalium.logic.feature.conversation.ObserveConversationListItemsUseCase
import com.wire.kalium.logic.feature.conversation.ObserveConversationListItemsUseCaseImpl
import com.wire.kalium.logic.feature.message.GetPaginatedFlowOfMessagesByConversationUseCase
import com.wire.kalium.logic.feature.message.GetPaginatedFlowOfMessagesBySearchQueryAndConversationIdUseCase
import com.wire.kalium.util.KaliumDispatcher
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides

/** The paged queries that the scopes offer as extensions. */
@BindingContainer
internal interface PagingBindings {
    @Binds val ObserveConversationListItemsUseCaseImpl.bind: ObserveConversationListItemsUseCase

    companion object {
        @Provides
        fun getPaginatedFlowOfConversationDetailsWithEventsBySearchQuery(
            dispatcher: KaliumDispatcher,
            conversationRepository: ConversationRepository,
            callRepository: CallRepository,
        ): GetPaginatedFlowOfConversationDetailsWithEventsBySearchQueryUseCase =
            GetPaginatedFlowOfConversationDetailsWithEventsBySearchQueryUseCase(dispatcher, conversationRepository, callRepository)

        @Provides
        fun getPaginatedFlowOfConversationDetailsWithMembersBySearchQuery(
            dispatcher: KaliumDispatcher,
            conversationRepository: ConversationRepository,
            selfTeamIdProvider: SelfTeamIdProvider,
            @SelfUserId selfUserId: UserId,
        ): GetPaginatedFlowOfConversationDetailsWithMembersBySearchQueryUseCase =
            GetPaginatedFlowOfConversationDetailsWithMembersBySearchQueryUseCase(
                dispatcher,
                conversationRepository,
                selfTeamIdProvider,
                selfUserId,
            )

        @Provides
        fun getPaginatedFlowOfMessagesByConversation(
            dispatcher: KaliumDispatcher,
            messageRepository: MessageRepository,
        ): GetPaginatedFlowOfMessagesByConversationUseCase =
            GetPaginatedFlowOfMessagesByConversationUseCase(dispatcher, messageRepository)

        @Provides
        fun getPaginatedFlowOfMessagesBySearchQueryAndConversation(
            dispatcher: KaliumDispatcher,
            messageRepository: MessageRepository,
        ): GetPaginatedFlowOfMessagesBySearchQueryAndConversationIdUseCase =
            GetPaginatedFlowOfMessagesBySearchQueryAndConversationIdUseCase(dispatcher, messageRepository)

        @Provides
        fun getPaginatedFlowOfAssetMessageByConversationId(
            dispatcher: KaliumDispatcher,
            messageRepository: MessageRepository,
        ): GetPaginatedFlowOfAssetMessageByConversationIdUseCase =
            GetPaginatedFlowOfAssetMessageByConversationIdUseCase(dispatcher, messageRepository)

        @Provides
        fun observePaginatedImageAssetMessageByConversationId(
            dispatcher: KaliumDispatcher,
            messageRepository: MessageRepository,
        ): ObservePaginatedAssetImageMessages =
            ObservePaginatedAssetImageMessages(dispatcher, messageRepository)

        @Provides
        fun observePaginatedMediaMessages(
            dispatcher: KaliumDispatcher,
            messageRepository: MessageRepository,
        ): ObservePaginatedMediaMessages =
            ObservePaginatedMediaMessages(dispatcher, messageRepository)
    }
}
