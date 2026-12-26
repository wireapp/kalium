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

package com.wire.kalium.logic.feature.message

import com.wire.kalium.logic.feature.asset.GetPaginatedFlowOfAssetMessageByConversationIdUseCase
import com.wire.kalium.logic.feature.asset.ObservePaginatedMediaMessages
import com.wire.kalium.logic.feature.asset.ObservePaginatedAssetImageMessages

public val MessageScope.getPaginatedFlowOfMessagesByConversation: GetPaginatedFlowOfMessagesByConversationUseCase
    get() = account.getPaginatedFlowOfMessagesByConversation

public val MessageScope.getPaginatedFlowOfMessagesBySearchQueryAndConversation:
        GetPaginatedFlowOfMessagesBySearchQueryAndConversationIdUseCase
    get() = account.getPaginatedFlowOfMessagesBySearchQueryAndConversation

public val MessageScope.getPaginatedFlowOfAssetMessageByConversationId: GetPaginatedFlowOfAssetMessageByConversationIdUseCase
    get() = account.getPaginatedFlowOfAssetMessageByConversationId

public val MessageScope.observePaginatedImageAssetMessageByConversationId: ObservePaginatedAssetImageMessages
    get() = account.observePaginatedImageAssetMessageByConversationId

public val MessageScope.observePaginatedMediaMessages: ObservePaginatedMediaMessages
    get() = account.observePaginatedMediaMessages
