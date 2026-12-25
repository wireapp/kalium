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

import com.wire.kalium.logic.data.mlspublickeys.MLSPublicKeysRepository
import com.wire.kalium.logic.data.publicuser.SearchUserRepository
import com.wire.kalium.logic.data.publicuser.SearchUserRepositoryImpl
import com.wire.kalium.logic.data.publicuser.UserSearchApiWrapper
import com.wire.kalium.logic.data.publicuser.UserSearchApiWrapperImpl
import com.wire.kalium.logic.data.session.SessionRepository
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.conversation.GetConversationProtocolInfoUseCase
import com.wire.kalium.logic.feature.search.FederatedSearchParser
import com.wire.kalium.logic.feature.search.IsFederationSearchAllowedUseCase
import com.wire.kalium.logic.feature.search.RefreshContactStatusesUseCase
import com.wire.kalium.logic.feature.search.RefreshContactStatusesUseCaseImpl
import com.wire.kalium.logic.feature.search.SearchUsersByHandleUseCase
import com.wire.kalium.logic.feature.search.SearchUsersByHandleUseCaseImpl
import com.wire.kalium.logic.feature.search.SearchUsersByNameUseCase
import com.wire.kalium.logic.feature.search.SearchUsersByNameUseCaseImpl
import com.wire.kalium.logic.feature.user.GetDefaultProtocolUseCase
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides

@BindingContainer
internal interface SearchBindings {
    @Binds val UserSearchApiWrapperImpl.bind: UserSearchApiWrapper
    @Binds val SearchUserRepositoryImpl.bind: SearchUserRepository
    @Binds val RefreshContactStatusesUseCaseImpl.bind: RefreshContactStatusesUseCase

    companion object {
        // Not scoped: it caches whether the backend federates, and nothing refreshes that.
        @Provides
        fun federatedSearchParser(sessionRepository: SessionRepository, @SelfUserId selfUserId: UserId): FederatedSearchParser =
            FederatedSearchParser(sessionRepository, selfUserId)

        @Provides
        fun searchUsersByName(
            repository: SearchUserRepository,
            @SelfUserId selfUserId: UserId,
            kaliumConfigs: KaliumConfigs,
        ): SearchUsersByNameUseCase = SearchUsersByNameUseCaseImpl(repository, selfUserId, kaliumConfigs.maxRemoteSearchResultCount)

        @Provides
        fun searchUsersByHandle(
            repository: SearchUserRepository,
            @SelfUserId selfUserId: UserId,
            kaliumConfigs: KaliumConfigs,
        ): SearchUsersByHandleUseCase = SearchUsersByHandleUseCaseImpl(repository, selfUserId, kaliumConfigs.maxRemoteSearchResultCount)

        @Provides
        fun isFederationSearchAllowed(
            mlsPublicKeysRepository: MLSPublicKeysRepository,
            getDefaultProtocol: GetDefaultProtocolUseCase,
            getConversationProtocolInfo: GetConversationProtocolInfoUseCase,
        ): IsFederationSearchAllowedUseCase =
            IsFederationSearchAllowedUseCase(mlsPublicKeysRepository, getDefaultProtocol, getConversationProtocolInfo)
    }
}
