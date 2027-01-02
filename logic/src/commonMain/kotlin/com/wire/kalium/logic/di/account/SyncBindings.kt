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

import com.wire.kalium.logic.GlobalKaliumScope
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.client.CryptoTransactionProvider
import com.wire.kalium.logic.data.client.IsClientAsyncNotificationsCapableProvider
import com.wire.kalium.logic.data.client.IsClientAsyncNotificationsCapableProviderImpl
import com.wire.kalium.logic.data.event.EventRepository
import com.wire.kalium.logic.data.logout.LogoutReason
import com.wire.kalium.logic.data.sync.InMemoryIncrementalSyncRepository
import com.wire.kalium.logic.data.sync.IncrementalSyncRepository
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.data.sync.SlowSyncRepositoryImpl
import com.wire.kalium.logic.data.sync.SlowSyncStatus
import com.wire.kalium.logic.data.sync.SlowSyncStep
import com.wire.kalium.logic.data.team.TeamRepository
import com.wire.kalium.logic.data.user.AccountRepository
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.di.UserConfigStorageFactory
import com.wire.kalium.logic.feature.auth.LogoutUseCase
import com.wire.kalium.logic.feature.connection.SyncConnectionsUseCase
import com.wire.kalium.logic.feature.connection.SyncConnectionsUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ConversationsRecoveryManager
import com.wire.kalium.logic.feature.conversation.ConversationsRecoveryManagerImpl
import com.wire.kalium.logic.feature.conversation.SyncConversationsUseCase
import com.wire.kalium.logic.feature.conversation.SyncConversationsUseCaseImpl
import com.wire.kalium.logic.feature.debug.OptimizeDatabaseUseCase
import com.wire.kalium.logic.feature.debug.OptimizeDatabaseUseCaseImpl
import com.wire.kalium.logic.feature.featureConfig.SyncFeatureConfigsUseCase
import com.wire.kalium.logic.feature.featureConfig.SyncFeatureConfigsUseCaseImpl
import com.wire.kalium.logic.feature.legalhold.FetchLegalHoldForSelfUserFromRemoteUseCase
import com.wire.kalium.logic.feature.legalhold.FetchLegalHoldForSelfUserFromRemoteUseCaseImpl
import com.wire.kalium.logic.feature.meeting.SyncMeetingsUseCase
import com.wire.kalium.logic.feature.meeting.SyncMeetingsUseCaseImpl
import com.wire.kalium.logic.feature.message.AddSystemMessageToAllConversationsUseCase
import com.wire.kalium.logic.feature.message.AddSystemMessageToAllConversationsUseCaseImpl
import com.wire.kalium.logic.feature.proteus.ProteusPreKeyRefiller
import com.wire.kalium.logic.feature.proteus.ProteusPreKeyRefillerImpl
import com.wire.kalium.logic.feature.team.SyncSelfTeamUseCase
import com.wire.kalium.logic.feature.team.SyncSelfTeamUseCaseImpl
import com.wire.kalium.logic.feature.user.SyncContactsUseCase
import com.wire.kalium.logic.feature.user.SyncContactsUseCaseImpl
import com.wire.kalium.logic.feature.user.SyncSelfUserUseCase
import com.wire.kalium.logic.feature.user.SyncSelfUserUseCaseImpl
import com.wire.kalium.logic.feature.user.SyncUserPropertiesUseCase
import com.wire.kalium.logic.feature.user.SyncUserPropertiesUseCaseImpl
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.sync.ObserveSyncStateUseCase
import com.wire.kalium.logic.sync.ObserveSyncStateUseCaseImpl
import com.wire.kalium.logic.sync.SyncRetryController
import com.wire.kalium.logic.sync.SyncStateObserver
import com.wire.kalium.logic.sync.SyncStateObserverImpl
import com.wire.kalium.logic.sync.UserSessionWorkScheduler
import com.wire.kalium.logic.sync.incremental.EventBatchProcessor
import com.wire.kalium.logic.sync.incremental.EventBatchProcessorImpl
import com.wire.kalium.logic.sync.incremental.EventGatherer
import com.wire.kalium.logic.sync.incremental.EventGathererImpl
import com.wire.kalium.logic.sync.incremental.EventProcessor
import com.wire.kalium.logic.sync.incremental.IncrementalSyncManager
import com.wire.kalium.logic.sync.incremental.IncrementalSyncRecoveryHandler
import com.wire.kalium.logic.sync.incremental.IncrementalSyncRecoveryHandlerImpl
import com.wire.kalium.logic.sync.incremental.IncrementalSyncWorker
import com.wire.kalium.logic.sync.incremental.IncrementalSyncWorkerImpl
import com.wire.kalium.logic.sync.incremental.finishPendingConversationCleanup
import com.wire.kalium.logic.sync.local.LocalEventManager
import com.wire.kalium.logic.sync.local.LocalEventManagerImpl
import com.wire.kalium.logic.sync.periodic.MeetingOccurrencesSyncWorker
import com.wire.kalium.logic.sync.periodic.MeetingOccurrencesSyncWorkerImpl
import com.wire.kalium.logic.sync.periodic.UserConfigSyncWorker
import com.wire.kalium.logic.sync.periodic.UserConfigSyncWorkerImpl
import com.wire.kalium.logic.sync.receiver.conversation.message.MLSRejoinQueue
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldHandler
import com.wire.kalium.logic.sync.receiving.PendingAccountInvalidation
import com.wire.kalium.logic.sync.receiving.pendingAccountInvalidation
import com.wire.kalium.logic.sync.slow.MLSJoinProgressListener
import com.wire.kalium.logic.sync.slow.RestartSlowSyncProcessForRecoveryUseCase
import com.wire.kalium.logic.sync.slow.RestartSlowSyncProcessForRecoveryUseCaseImpl
import com.wire.kalium.logic.sync.slow.SlowSlowSyncCriteriaProviderImpl
import com.wire.kalium.logic.sync.slow.SlowSyncCriteriaProvider
import com.wire.kalium.logic.sync.slow.SlowSyncManager
import com.wire.kalium.logic.sync.slow.SlowSyncRecoveryHandler
import com.wire.kalium.logic.sync.slow.SlowSyncRecoveryHandlerImpl
import com.wire.kalium.logic.sync.slow.SlowSyncWorker
import com.wire.kalium.logic.sync.slow.SlowSyncWorkerImpl
import com.wire.kalium.logic.sync.slow.migration.SyncMigrationStepsProvider
import com.wire.kalium.logic.sync.slow.migration.SyncMigrationStepsProviderImpl
import com.wire.kalium.network.NetworkStateObserver
import com.wire.kalium.network.session.SessionManager
import com.wire.kalium.persistence.config.UserConfigStorage
import com.wire.kalium.persistence.dao.MetadataDAO
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import com.wire.kalium.userstorage.di.PlatformUserStorageProperties
import com.wire.kalium.util.DebugKaliumApi
import com.wire.kalium.util.DelicateKaliumApi
import com.wire.kalium.work.LongWorkScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.map
import okio.Path.Companion.toPath

@OptIn(DelicateKaliumApi::class, DebugKaliumApi::class)
@BindingContainer
internal interface SyncBindings {
    @Binds val InMemoryIncrementalSyncRepository.bind: IncrementalSyncRepository
    @Binds val SyncStateObserverImpl.bind: SyncStateObserver
    @Binds val ObserveSyncStateUseCaseImpl.bind: ObserveSyncStateUseCase
    @Binds val EventGathererImpl.bind: EventGatherer
    @Binds val SlowSyncWorkerImpl.bind: SlowSyncWorker
    @Binds val SlowSyncRecoveryHandlerImpl.bind: SlowSyncRecoveryHandler
    @Binds val SlowSlowSyncCriteriaProviderImpl.bind: SlowSyncCriteriaProvider
    @Binds val IncrementalSyncRecoveryHandlerImpl.bind: IncrementalSyncRecoveryHandler
    @Binds val LocalEventManagerImpl.bind: LocalEventManager
    @Binds val ConversationsRecoveryManagerImpl.bind: ConversationsRecoveryManager
    @Binds val SyncConversationsUseCaseImpl.bind: SyncConversationsUseCase
    @Binds val SyncConnectionsUseCaseImpl.bind: SyncConnectionsUseCase
    @Binds val SyncSelfUserUseCaseImpl.bind: SyncSelfUserUseCase
    @Binds val SyncUserPropertiesUseCaseImpl.bind: SyncUserPropertiesUseCase
    @Binds val SyncContactsUseCaseImpl.bind: SyncContactsUseCase
    @Binds val SyncMeetingsUseCaseImpl.bind: SyncMeetingsUseCase
    @Binds val SyncFeatureConfigsUseCaseImpl.bind: SyncFeatureConfigsUseCase
    @Binds val OptimizeDatabaseUseCaseImpl.bind: OptimizeDatabaseUseCase
    @Binds val FetchLegalHoldForSelfUserFromRemoteUseCaseImpl.bind: FetchLegalHoldForSelfUserFromRemoteUseCase
    @Binds val RestartSlowSyncProcessForRecoveryUseCaseImpl.bind: RestartSlowSyncProcessForRecoveryUseCase
    @Binds val AddSystemMessageToAllConversationsUseCaseImpl.bind: AddSystemMessageToAllConversationsUseCase
    @Binds val IsClientAsyncNotificationsCapableProviderImpl.bind: IsClientAsyncNotificationsCapableProvider
    @Binds val UserConfigSyncWorkerImpl.bind: UserConfigSyncWorker
    @Binds val MeetingOccurrencesSyncWorkerImpl.bind: MeetingOccurrencesSyncWorker
    @Binds val ProteusPreKeyRefillerImpl.bind: ProteusPreKeyRefiller

    companion object {
        @Provides
        @SingleIn(AccountScope::class)
        fun slowSyncRepository(metadataDAO: MetadataDAO, logger: KaliumLogger): SlowSyncRepository =
            SlowSyncRepositoryImpl(metadataDAO, logger)

        @Provides
        fun syncSelfTeam(
            userRepository: UserRepository,
            teamRepository: TeamRepository,
            kaliumConfigs: KaliumConfigs,
        ): SyncSelfTeamUseCase = SyncSelfTeamUseCaseImpl(userRepository, teamRepository, kaliumConfigs.limitTeamMembersFetchDuringSlowSync)

        @Provides
        fun mlsJoinProgressListener(slowSyncRepository: SlowSyncRepository): MLSJoinProgressListener = MLSJoinProgressListener { progress ->
            slowSyncRepository.updateSlowSyncStatus(SlowSyncStatus.Ongoing(SlowSyncStep.JOINING_MLS_CONVERSATIONS, progress))
        }

        @Provides
        fun syncMigrationStepsProvider(
            @SelfUserId selfUserId: UserId,
            accountRepository: Lazy<AccountRepository>,
            selfTeamIdProvider: SelfTeamIdProvider,
            kaliumConfigs: KaliumConfigs,
            storageProperties: PlatformUserStorageProperties,
            newUserConfigStorage: Lazy<UserConfigStorage>,
        ): SyncMigrationStepsProvider = SyncMigrationStepsProviderImpl(
            accountRepository = accountRepository,
            selfTeamIdProvider = selfTeamIdProvider,
            oldUserConfigStorage = lazy {
                UserConfigStorageFactory().create(selfUserId, kaliumConfigs.shouldEncryptData(), storageProperties)
            },
            newUserConfigStorage = newUserConfigStorage,
        )

        @Provides
        @SingleIn(AccountScope::class)
        fun slowSyncManager(
            criteriaProvider: SlowSyncCriteriaProvider,
            slowSyncRepository: SlowSyncRepository,
            worker: SlowSyncWorker,
            recoveryHandler: SlowSyncRecoveryHandler,
            networkStateObserver: NetworkStateObserver,
            migrationStepsProvider: () -> SyncMigrationStepsProvider,
            logger: KaliumLogger,
            sessionManager: SessionManager,
            retryController: SyncRetryController,
        ): SlowSyncManager = SlowSyncManager(
            slowSyncCriteriaProvider = criteriaProvider,
            slowSyncRepository = slowSyncRepository,
            slowSyncWorker = worker,
            slowSyncRecoveryHandler = recoveryHandler,
            networkStateObserver = networkStateObserver,
            syncMigrationStepsProvider = migrationStepsProvider,
            userScopedLogger = logger,
            apiVersion = sessionManager.serverConfig().metaData.commonApiVersion.version,
            retryController = retryController,
        )

        @Provides
        fun eventBatchProcessor(
            eventProcessor: EventProcessor,
            transactionProvider: CryptoTransactionProvider,
            database: UserDatabaseBuilder,
            eventRepository: EventRepository,
            logger: KaliumLogger,
        ): EventBatchProcessor = EventBatchProcessorImpl(eventProcessor, transactionProvider, database, eventRepository, logger)

        @Provides
        @SingleIn(AccountScope::class)
        fun incrementalSyncWorker(
            @SelfUserId selfUserId: UserId,
            eventGatherer: EventGatherer,
            batchProcessor: EventBatchProcessor,
            logger: KaliumLogger,
            legalHoldHandler: LegalHoldHandler,
            database: UserDatabaseBuilder,
            transactionProvider: CryptoTransactionProvider,
            fileSystem: KaliumFileSystem,
            clientRepository: ClientRepository,
            logout: Lazy<LogoutUseCase>,
            rejoinQueue: MLSRejoinQueue,
        ): IncrementalSyncWorker = IncrementalSyncWorkerImpl(
            eventGatherer = eventGatherer,
            batchProcessor = batchProcessor,
            logger = logger,
            consumePendingAccountInvalidation = {
                val clientId = clientRepository.currentClientId().getOrNull()
                val reason = clientId?.let { pendingAccountInvalidation(database, selfUserId, it.value) }?.logoutReason()
                if (reason != null) logout.value(reason, waitUntilCompletes = false)
                reason != null
            },
            consumePendingLegalHoldTransitions = legalHoldHandler::recoverPendingTransitions,
            consumePendingConversationCleanup = {
                finishPendingConversationCleanup(database, transactionProvider) { fileSystem.delete(it.toPath(), mustExist = false) }
            },
            rejoinQueue = rejoinQueue,
        )

        private fun PendingAccountInvalidation.logoutReason(): LogoutReason = when (this) {
            PendingAccountInvalidation.DELETED_ACCOUNT -> LogoutReason.DELETED_ACCOUNT
            else -> LogoutReason.REMOVED_CLIENT
        }

        @Provides
        @SingleIn(AccountScope::class)
        fun workScheduler(
            @SelfUserId selfUserId: UserId,
            @AccountCoroutineScope scope: CoroutineScope,
            userConfigSyncWorker: Lazy<UserConfigSyncWorker>,
            globalScope: GlobalKaliumScope,
        ): UserSessionWorkScheduler =
            globalScope.workSchedulerProvider.userSessionWorkScheduler(selfUserId, scope, userConfigSyncWorker)

        @Provides
        @SingleIn(AccountScope::class)
        fun longWork(@AccountCoroutineScope scope: CoroutineScope, slowSyncRepository: SlowSyncRepository): LongWorkScope = LongWorkScope(
            userScopeProvider = { scope },
            isSlowSyncOngoingFlowProvider = { slowSyncRepository.slowSyncStatus.map { it is SlowSyncStatus.Ongoing } },
        )

        @Provides
        @SingleIn(AccountScope::class)
        fun incrementalSyncManager(
            worker: IncrementalSyncWorker,
            incrementalSyncRepository: IncrementalSyncRepository,
            recoveryHandler: IncrementalSyncRecoveryHandler,
            networkStateObserver: NetworkStateObserver,
            logger: KaliumLogger,
            workScheduler: UserSessionWorkScheduler,
            retryController: SyncRetryController,
        ): IncrementalSyncManager = IncrementalSyncManager(
            incrementalSyncWorker = worker,
            incrementalSyncRepository = incrementalSyncRepository,
            incrementalSyncRecoveryHandler = recoveryHandler,
            networkStateObserver = networkStateObserver,
            userScopedLogger = logger,
            userSessionWorkScheduler = workScheduler,
            retryController = retryController,
        )
    }
}
