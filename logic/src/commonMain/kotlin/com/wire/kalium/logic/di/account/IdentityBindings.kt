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

import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logic.cache.CachedCurrentClientIdProvider
import com.wire.kalium.logic.cache.CachedSelfTeamIdProvider
import com.wire.kalium.logic.cache.MLSSelfConversationIdProvider
import com.wire.kalium.logic.cache.MLSSelfConversationIdProviderImpl
import com.wire.kalium.logic.cache.ProteusSelfConversationIdProvider
import com.wire.kalium.logic.cache.ProteusSelfConversationIdProviderImpl
import com.wire.kalium.logic.cache.SelfConversationIdProvider
import com.wire.kalium.logic.cache.SelfConversationIdProviderImpl
import com.wire.kalium.logic.data.conversation.MemberMapper
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.FederatedIdMapper
import com.wire.kalium.logic.data.id.IdMapper
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.logic.data.session.SessionRepository
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.di.MapperProvider
import com.wire.kalium.logic.feature.CachedClientIdClearer
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@BindingContainer
internal interface IdentityBindings {
    @Binds val CachedCurrentClientIdProvider.bind: CurrentClientIdProvider
    @Binds val CachedSelfTeamIdProvider.bind: SelfTeamIdProvider
    @Binds val MLSSelfConversationIdProviderImpl.bind: MLSSelfConversationIdProvider
    @Binds val ProteusSelfConversationIdProviderImpl.bind: ProteusSelfConversationIdProvider
    @Binds val SelfConversationIdProviderImpl.bind: SelfConversationIdProvider

    companion object {
        @Provides
        fun cachedClientIdClearer(clientIdProvider: CachedCurrentClientIdProvider): CachedClientIdClearer =
            CachedClientIdClearer(clientIdProvider::clear)

        @Provides
        @SingleIn(AccountScope::class)
        fun logger(@SelfUserId selfUserId: UserId, clientIdProvider: CachedCurrentClientIdProvider): KaliumLogger =
            kaliumLogger.withUserDeviceData {
                KaliumLogger.UserClientData(selfUserId.toLogString(), clientIdProvider.cachedClientId?.toLogString().orEmpty())
            }

        @Provides
        @SingleIn(AccountScope::class)
        fun idMapper(): IdMapper = MapperProvider.idMapper()

        @Provides
        @SingleIn(AccountScope::class)
        fun memberMapper(): MemberMapper = MapperProvider.memberMapper()

        @Provides
        @SingleIn(AccountScope::class)
        fun qualifiedIdMapper(@SelfUserId selfUserId: UserId): QualifiedIdMapper = MapperProvider.qualifiedIdMapper(selfUserId)

        @Provides
        @SingleIn(AccountScope::class)
        fun federatedIdMapper(
            @SelfUserId selfUserId: UserId,
            qualifiedIdMapper: QualifiedIdMapper,
            sessionRepository: SessionRepository,
        ): FederatedIdMapper = MapperProvider.federatedIdMapper(selfUserId, qualifiedIdMapper, sessionRepository)
    }
}
