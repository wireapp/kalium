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

import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logic.cache.SelfConversationIdProvider
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.analytics.AnalyticsDataSource
import com.wire.kalium.logic.data.analytics.AnalyticsRepository
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.analytics.AnalyticsIdentifierManager
import com.wire.kalium.logic.feature.analytics.GetAnalyticsContactsDataUseCase
import com.wire.kalium.logic.feature.analytics.GetCurrentAnalyticsTrackingIdentifierUseCase
import com.wire.kalium.logic.feature.analytics.ObserveAnalyticsTrackingIdentifierStatusUseCase
import com.wire.kalium.logic.feature.analytics.SetNewUserTrackingIdentifierUseCase
import com.wire.kalium.logic.sync.SyncStateObserver
import com.wire.kalium.messaging.sending.MessageSender
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides
import kotlinx.coroutines.CoroutineScope

@BindingContainer
internal interface AnalyticsBindings {
    @Binds val AnalyticsDataSource.bind: AnalyticsRepository

    companion object {
        @Provides
        fun getAnalyticsContactsData(
            selfTeamIdProvider: SelfTeamIdProvider,
            analyticsRepository: AnalyticsRepository,
            userConfigRepository: UserConfigRepository,
            @AccountCoroutineScope coroutineScope: CoroutineScope,
        ): GetAnalyticsContactsDataUseCase = GetAnalyticsContactsDataUseCase(
            selfTeamIdProvider,
            analyticsRepository,
            userConfigRepository,
            coroutineScope,
        )

        @Provides
        fun observeAnalyticsTrackingIdentifierStatus(
            userConfigRepository: UserConfigRepository,
            logger: KaliumLogger,
        ): ObserveAnalyticsTrackingIdentifierStatusUseCase = ObserveAnalyticsTrackingIdentifierStatusUseCase(userConfigRepository, logger)

        @Provides
        fun setNewUserTrackingIdentifier(userConfigRepository: UserConfigRepository): SetNewUserTrackingIdentifierUseCase =
            SetNewUserTrackingIdentifierUseCase(userConfigRepository)

        @Provides
        fun getCurrentAnalyticsTrackingIdentifier(
            userConfigRepository: UserConfigRepository,
        ): GetCurrentAnalyticsTrackingIdentifierUseCase =
            GetCurrentAnalyticsTrackingIdentifierUseCase(userConfigRepository)

        @Provides
        fun analyticsIdentifierManager(
            messageSender: MessageSender,
            userConfigRepository: UserConfigRepository,
            @SelfUserId selfUserId: UserId,
            clientIdProvider: CurrentClientIdProvider,
            selfConversationIdProvider: SelfConversationIdProvider,
            syncStateObserver: SyncStateObserver,
            logger: KaliumLogger,
        ): AnalyticsIdentifierManager = AnalyticsIdentifierManager(
            messageSender,
            userConfigRepository,
            selfUserId,
            clientIdProvider,
            selfConversationIdProvider,
            syncStateObserver,
            logger,
        )
    }
}
