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

import com.wire.kalium.logic.cache.SelfConversationIdProvider
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.call.CallDataSource
import com.wire.kalium.logic.data.call.CallModerationActionsDataSource
import com.wire.kalium.logic.data.call.CallModerationActionsRepository
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.call.EndCallOnMLSResetUseCase
import com.wire.kalium.logic.data.call.InCallReactionsDataSource
import com.wire.kalium.logic.data.call.InCallReactionsRepository
import com.wire.kalium.logic.data.call.VideoStateChecker
import com.wire.kalium.logic.data.call.VideoStateCheckerImpl
import com.wire.kalium.logic.data.call.mapper.CallMapper
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.FederatedIdMapper
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.call.CallBackgroundManager
import com.wire.kalium.logic.feature.call.CallBackgroundManagerImpl
import com.wire.kalium.logic.feature.call.CallManager
import com.wire.kalium.logic.feature.call.FlowManagerService
import com.wire.kalium.logic.feature.call.GlobalCallManager
import com.wire.kalium.logic.feature.call.MediaManagerService
import com.wire.kalium.logic.feature.call.usecase.ConversationClientsInCallUpdater
import com.wire.kalium.logic.feature.call.usecase.ConversationClientsInCallUpdaterImpl
import com.wire.kalium.logic.feature.call.usecase.CreateAndPersistRecentlyEndedCallMetadataUseCase
import com.wire.kalium.logic.feature.call.usecase.CreateAndPersistRecentlyEndedCallMetadataUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.EndCallOnMLSResetUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.EndCallResultListener
import com.wire.kalium.logic.feature.call.usecase.EndCallResultListenerImpl
import com.wire.kalium.logic.feature.call.usecase.EpochInfoUpdater
import com.wire.kalium.logic.feature.call.usecase.EpochInfoUpdaterImpl
import com.wire.kalium.logic.feature.call.usecase.GetCallConversationTypeProvider
import com.wire.kalium.logic.feature.call.usecase.GetCallConversationTypeProviderImpl
import com.wire.kalium.logic.feature.call.usecase.UpdateConversationClientsForCurrentCallUseCase
import com.wire.kalium.logic.feature.call.usecase.UpdateConversationClientsForCurrentCallUseCaseImpl
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.sync.AvsSyncStateReporter
import com.wire.kalium.logic.sync.AvsSyncStateReporterImpl
import com.wire.kalium.logic.sync.receiving.CallSignalJournal
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.network.NetworkStateObserver
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The account's calling engine and what it needs. */
@BindingContainer
internal interface CallingBindings {
    @Binds val CallDataSource.bind: CallRepository
    @Binds val InCallReactionsDataSource.bind: InCallReactionsRepository
    @Binds val CallModerationActionsDataSource.bind: CallModerationActionsRepository
    @Binds val VideoStateCheckerImpl.bind: VideoStateChecker
    @Binds val CallBackgroundManagerImpl.bind: CallBackgroundManager
    @Binds val AvsSyncStateReporterImpl.bind: AvsSyncStateReporter
    @Binds val EpochInfoUpdaterImpl.bind: EpochInfoUpdater
    @Binds val GetCallConversationTypeProviderImpl.bind: GetCallConversationTypeProvider
    @Binds val ConversationClientsInCallUpdaterImpl.bind: ConversationClientsInCallUpdater
    @Binds val CreateAndPersistRecentlyEndedCallMetadataUseCaseImpl.bind: CreateAndPersistRecentlyEndedCallMetadataUseCase
    @Binds val EndCallOnMLSResetUseCaseImpl.bind: EndCallOnMLSResetUseCase
    @Binds val UpdateConversationClientsForCurrentCallUseCaseImpl.bind: UpdateConversationClientsForCurrentCallUseCase

    companion object {
        @Provides
        @SingleIn(AccountScope::class)
        fun callManager(
            @SelfUserId selfUserId: UserId,
            globalCallManager: GlobalCallManager,
            callRepository: CallRepository,
            currentClientIdProvider: CurrentClientIdProvider,
            conversationRepository: ConversationRepository,
            userConfigRepository: UserConfigRepository,
            selfConversationIdProvider: SelfConversationIdProvider,
            messageSender: MessageSender,
            federatedIdMapper: FederatedIdMapper,
            qualifiedIdMapper: QualifiedIdMapper,
            videoStateChecker: VideoStateChecker,
            callMapper: CallMapper,
            conversationClientsInCallUpdater: ConversationClientsInCallUpdater,
            epochInfoUpdater: EpochInfoUpdater,
            getCallConversationType: GetCallConversationTypeProvider,
            networkStateObserver: NetworkStateObserver,
            kaliumConfigs: KaliumConfigs,
            createAndPersistRecentlyEndedCallMetadata: CreateAndPersistRecentlyEndedCallMetadataUseCase,
            callSignalJournal: CallSignalJournal,
        ): CallManager = globalCallManager.getCallManagerForClient(
            userId = selfUserId,
            callRepository = callRepository,
            currentClientIdProvider = currentClientIdProvider,
            conversationRepository = conversationRepository,
            userConfigRepository = userConfigRepository,
            selfConversationIdProvider = selfConversationIdProvider,
            messageSender = messageSender,
            federatedIdMapper = federatedIdMapper,
            qualifiedIdMapper = qualifiedIdMapper,
            videoStateChecker = videoStateChecker,
            callMapper = callMapper,
            conversationClientsInCallUpdater = conversationClientsInCallUpdater,
            epochInfoUpdater = epochInfoUpdater,
            getCallConversationType = getCallConversationType,
            networkStateObserver = networkStateObserver,
            kaliumConfigs = kaliumConfigs,
            createAndPersistRecentlyEndedCallMetadata = createAndPersistRecentlyEndedCallMetadata,
        ).also { it.attachSignalJournal(callSignalJournal) }

        @Provides fun callSignalJournal(database: UserDatabaseBuilder): CallSignalJournal = CallSignalJournal(database)

        // Shared by all accounts, like the AVS runtime they belong to.
        @Provides fun flowManagerService(globalCallManager: GlobalCallManager): FlowManagerService = globalCallManager.getFlowManager()
        @Provides fun mediaManagerService(globalCallManager: GlobalCallManager): MediaManagerService = globalCallManager.getMediaManager()
        @Provides fun endCallResultListener(): EndCallResultListener = EndCallResultListenerImpl
    }
}
