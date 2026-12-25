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
@file:Suppress("konsist.useCasesShouldNotAccessDaoLayerDirectly", "konsist.useCasesShouldNotAccessNetworkLayerDirectly")
@file:OptIn(InternalKaliumApi::class)

package com.wire.kalium.logic.feature

import com.wire.kalium.cells.CellsScope
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.GlobalKaliumScope
import com.wire.kalium.logic.configuration.ClientConfig
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.configuration.notification.NotificationTokenDataSource
import com.wire.kalium.logic.data.analytics.AnalyticsDataSource
import com.wire.kalium.logic.data.analytics.AnalyticsRepository
import com.wire.kalium.logic.data.app.AppDataSource
import com.wire.kalium.logic.data.app.AppRepository
import com.wire.kalium.logic.data.asset.DataStoragePaths
import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.backup.BackupDataSource
import com.wire.kalium.logic.data.backup.BackupRepository
import com.wire.kalium.logic.data.call.VideoStateChecker
import com.wire.kalium.logic.data.call.VideoStateCheckerImpl
import com.wire.kalium.logic.data.call.mapper.CallMapper
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.client.MLSClientProvider
import com.wire.kalium.logic.data.client.ProteusClientProvider
import com.wire.kalium.logic.data.conversation.FetchConversationUseCase
import com.wire.kalium.logic.data.conversation.resetMLSConversation.ResetMLSConversationUseCase
import com.wire.kalium.logic.data.e2ei.CertificateRevocationListRepository
import com.wire.kalium.logic.data.e2ei.CertificateRevocationListRepositoryDataSource
import com.wire.kalium.logic.data.e2ei.E2EIRepository
import com.wire.kalium.logic.data.event.EventRepository
import com.wire.kalium.logic.data.giphy.GiphyDataSource
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.FederatedIdMapper
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.message.draft.MessageDraftDataSource
import com.wire.kalium.logic.data.message.draft.MessageDraftRepository
import com.wire.kalium.logic.data.mlspublickeys.MLSPublicKeysRepository
import com.wire.kalium.logic.data.notification.PushTokenDataSource
import com.wire.kalium.logic.data.notification.PushTokenRepository
import com.wire.kalium.logic.data.publicuser.SearchUserRepository
import com.wire.kalium.logic.data.publicuser.SearchUserRepositoryImpl
import com.wire.kalium.logic.data.publicuser.UserSearchApiWrapper
import com.wire.kalium.logic.data.publicuser.UserSearchApiWrapperImpl
import com.wire.kalium.logic.data.service.ServiceDataSource
import com.wire.kalium.logic.data.service.ServiceRepository
import com.wire.kalium.logic.data.sync.SlowSyncStatus
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.di.RootPathsProvider
import com.wire.kalium.logic.di.account.AccountGraph
import com.wire.kalium.logic.di.account.AccountInputs
import com.wire.kalium.logic.di.account.CoreCryptoCentralFactory
import com.wire.kalium.logic.di.account.UnmigratedAccountParts
import com.wire.kalium.logic.di.account.UserAgent
import com.wire.kalium.logic.feature.analytics.AnalyticsIdentifierManager
import com.wire.kalium.logic.feature.analytics.GetAnalyticsContactsDataUseCase
import com.wire.kalium.logic.feature.analytics.GetCurrentAnalyticsTrackingIdentifierUseCase
import com.wire.kalium.logic.feature.analytics.ObserveAnalyticsTrackingIdentifierStatusUseCase
import com.wire.kalium.logic.feature.analytics.SetNewUserTrackingIdentifierUseCase
import com.wire.kalium.logic.feature.app.AppScope
import com.wire.kalium.logic.feature.applock.AppLockTeamFeatureConfigObserver
import com.wire.kalium.logic.feature.applock.AppLockTeamFeatureConfigObserverImpl
import com.wire.kalium.logic.feature.applock.MarkTeamAppLockStatusAsNotifiedUseCase
import com.wire.kalium.logic.feature.applock.MarkTeamAppLockStatusAsNotifiedUseCaseImpl
import com.wire.kalium.logic.feature.auth.AuthenticationScope
import com.wire.kalium.logic.feature.auth.AuthenticationScopeProvider
import com.wire.kalium.logic.feature.auth.ClearUserDataUseCase
import com.wire.kalium.logic.feature.auth.ClearUserDataUseCaseImpl
import com.wire.kalium.logic.feature.auth.LogoutCallback
import com.wire.kalium.logic.feature.auth.LogoutUseCase
import com.wire.kalium.logic.feature.auth.LogoutUseCaseImpl
import com.wire.kalium.logic.feature.backup.MultiPlatformBackupScope
import com.wire.kalium.logic.feature.call.CallBackgroundManager
import com.wire.kalium.logic.feature.call.CallBackgroundManagerImpl
import com.wire.kalium.logic.feature.call.CallManager
import com.wire.kalium.logic.feature.call.CallsScope
import com.wire.kalium.logic.feature.call.GlobalCallManager
import com.wire.kalium.logic.feature.call.usecase.CreateAndPersistRecentlyEndedCallMetadataUseCase
import com.wire.kalium.logic.feature.call.usecase.CreateAndPersistRecentlyEndedCallMetadataUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.EpochInfoUpdater
import com.wire.kalium.logic.feature.call.usecase.EpochInfoUpdaterImpl
import com.wire.kalium.logic.feature.call.usecase.GetCallConversationTypeProvider
import com.wire.kalium.logic.feature.call.usecase.GetCallConversationTypeProviderImpl
import com.wire.kalium.logic.feature.call.usecase.SetCallHandRaisedUseCase
import com.wire.kalium.logic.feature.channels.ChannelsScope
import com.wire.kalium.logic.feature.client.ClientScope
import com.wire.kalium.logic.feature.connection.ConnectionScope
import com.wire.kalium.logic.feature.conversation.ConversationScope
import com.wire.kalium.logic.feature.conversation.MigrateConversationToMLSUseCase
import com.wire.kalium.logic.feature.conversation.MigrateConversationToMLSUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ObserveOtherUserSecurityClassificationLabelUseCase
import com.wire.kalium.logic.feature.conversation.ObserveOtherUserSecurityClassificationLabelUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ObserveSecurityClassificationLabelUseCase
import com.wire.kalium.logic.feature.conversation.ObserveSecurityClassificationLabelUseCaseImpl
import com.wire.kalium.logic.feature.conversation.RecoverMLSConversationsForUserUseCase
import com.wire.kalium.logic.feature.conversation.RecoverMLSConversationsForUserResult
import com.wire.kalium.logic.feature.keypackage.ResetMLSKeyPackagesUseCaseImpl
import com.wire.kalium.logic.feature.conversation.RecoverMLSConversationsForUserUseCaseImpl
import com.wire.kalium.logic.feature.conversation.mls.RecoverPendingOneOnOneResolutionsUseCase
import com.wire.kalium.logic.feature.debug.DebugScope
import com.wire.kalium.logic.feature.e2ei.CheckCrlRevocationListUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.FetchConversationMLSVerificationStatusUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.FetchConversationMLSVerificationStatusUseCaseImpl
import com.wire.kalium.logic.feature.e2ei.usecase.FetchMLSVerificationStatusUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.FetchMLSVerificationStatusUseCaseImpl
import com.wire.kalium.logic.feature.e2ei.usecase.ObserveE2EIConversationsVerificationStatusesUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.ObserveE2EIConversationsVerificationStatusesUseCaseImpl
import com.wire.kalium.logic.feature.giphy.GiphyScope
import com.wire.kalium.logic.feature.legalhold.ApproveLegalHoldRequestUseCase
import com.wire.kalium.logic.feature.legalhold.ApproveLegalHoldRequestUseCaseImpl
import com.wire.kalium.logic.feature.legalhold.MarkLegalHoldChangeAsNotifiedForSelfUseCase
import com.wire.kalium.logic.feature.legalhold.MarkLegalHoldChangeAsNotifiedForSelfUseCaseImpl
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldChangeNotifiedForSelfUseCase
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldChangeNotifiedForSelfUseCaseImpl
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldRequestUseCase
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldRequestUseCaseImpl
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldStateForSelfUserUseCase
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldStateForSelfUserUseCaseImpl
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldStateForUserUseCase
import com.wire.kalium.logic.feature.meeting.MeetingScope
import com.wire.kalium.logic.feature.meeting.SyncMeetingsUseCase
import com.wire.kalium.logic.feature.message.MessageScope
import com.wire.kalium.logic.feature.message.MessageSendingScheduler
import com.wire.kalium.logic.feature.notificationToken.PushTokenUpdater
import com.wire.kalium.logic.feature.publicuser.RefreshUsersWithoutMetadataUseCase
import com.wire.kalium.logic.feature.publicuser.RefreshUsersWithoutMetadataUseCaseImpl
import com.wire.kalium.logic.feature.search.SearchScope
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveSelfDeletionTimerSettingsForConversationUseCase
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveTeamSettingsSelfDeletingStatusUseCase
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveTeamSettingsSelfDeletingStatusUseCaseImpl
import com.wire.kalium.logic.feature.selfDeletingMessages.PersistNewSelfDeletionTimerUseCase
import com.wire.kalium.logic.feature.selfDeletingMessages.PersistNewSelfDeletionTimerUseCaseImpl
import com.wire.kalium.logic.feature.server.GetTeamUrlUseCase
import com.wire.kalium.logic.feature.service.ServiceScope
import com.wire.kalium.logic.feature.session.GetProxyCredentialsUseCase
import com.wire.kalium.logic.feature.session.GetProxyCredentialsUseCaseImpl
import com.wire.kalium.logic.feature.session.UpgradeCurrentSessionUseCaseImpl
import com.wire.kalium.logic.feature.team.TeamScope
import com.wire.kalium.logic.feature.user.GetDefaultProtocolUseCase
import com.wire.kalium.logic.feature.user.GetDefaultProtocolUseCaseImpl
import com.wire.kalium.logic.feature.user.IsE2EIEnabledUseCase
import com.wire.kalium.logic.feature.user.IsFileSharingEnabledUseCase
import com.wire.kalium.logic.feature.user.IsFileSharingEnabledUseCaseImpl
import com.wire.kalium.logic.feature.user.IsMLSEnabledUseCase
import com.wire.kalium.logic.feature.user.IsMeetingsEnabledUseCase
import com.wire.kalium.logic.feature.user.IsPreventAdminlessGroupsEnabledUseCase
import com.wire.kalium.logic.feature.user.IsPreventAdminlessGroupsEnabledUseCaseImpl
import com.wire.kalium.logic.feature.user.MarkEnablingE2EIAsNotifiedUseCase
import com.wire.kalium.logic.feature.user.MarkEnablingE2EIAsNotifiedUseCaseImpl
import com.wire.kalium.logic.feature.user.MarkFileSharingChangeAsNotifiedUseCase
import com.wire.kalium.logic.feature.user.MarkSelfDeletionStatusAsNotifiedUseCase
import com.wire.kalium.logic.feature.user.MarkSelfDeletionStatusAsNotifiedUseCaseImpl
import com.wire.kalium.logic.feature.user.ObserveE2EIRequiredUseCase
import com.wire.kalium.logic.feature.user.ObserveE2EIRequiredUseCaseImpl
import com.wire.kalium.logic.feature.user.ObserveFileSharingStatusUseCase
import com.wire.kalium.logic.feature.user.ObserveFileSharingStatusUseCaseImpl
import com.wire.kalium.logic.feature.user.ObserveIsMeetingsEnabledUseCase
import com.wire.kalium.logic.feature.user.ObserveIsMeetingsEnabledUseCaseImpl
import com.wire.kalium.logic.feature.user.UserScope
import com.wire.kalium.logic.feature.user.e2ei.MarkNotifyForRevokedCertificateAsNotifiedUseCase
import com.wire.kalium.logic.feature.user.e2ei.MarkNotifyForRevokedCertificateAsNotifiedUseCaseImpl
import com.wire.kalium.logic.feature.user.e2ei.ObserveShouldNotifyForRevokedCertificateUseCase
import com.wire.kalium.logic.feature.user.e2ei.ObserveShouldNotifyForRevokedCertificateUseCaseImpl
import com.wire.kalium.logic.feature.user.guestroomlink.MarkGuestLinkFeatureFlagAsNotChangedUseCase
import com.wire.kalium.logic.feature.user.guestroomlink.MarkGuestLinkFeatureFlagAsNotChangedUseCaseImpl
import com.wire.kalium.logic.feature.user.guestroomlink.ObserveGuestRoomLinkFeatureFlagUseCase
import com.wire.kalium.logic.feature.user.guestroomlink.ObserveGuestRoomLinkFeatureFlagUseCaseImpl
import com.wire.kalium.logic.feature.user.migration.MigrateFromPersonalToTeamUseCase
import com.wire.kalium.logic.feature.user.migration.MigrateFromPersonalToTeamUseCaseImpl
import com.wire.kalium.logic.feature.user.screenshotCensoring.ObserveScreenshotCensoringConfigUseCase
import com.wire.kalium.logic.feature.user.screenshotCensoring.ObserveScreenshotCensoringConfigUseCaseImpl
import com.wire.kalium.logic.feature.user.screenshotCensoring.PersistScreenshotCensoringConfigUseCase
import com.wire.kalium.logic.feature.user.screenshotCensoring.PersistScreenshotCensoringConfigUseCaseImpl
import com.wire.kalium.logic.feature.user.webSocketStatus.GetPersistentWebSocketStatus
import com.wire.kalium.logic.feature.user.webSocketStatus.GetPersistentWebSocketStatusImpl
import com.wire.kalium.logic.feature.user.webSocketStatus.PersistPersistentWebSocketConnectionStatusUseCase
import com.wire.kalium.logic.feature.user.webSocketStatus.PersistPersistentWebSocketConnectionStatusUseCaseImpl
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.network.ApiMigrationManager
import com.wire.kalium.logic.network.ApiMigrationV3
import com.wire.kalium.logic.sync.AvsSyncStateReporter
import com.wire.kalium.logic.sync.AvsSyncStateReporterImpl
import com.wire.kalium.logic.sync.ObserveSyncStateUseCase
import com.wire.kalium.logic.sync.SendPendingMessagesUseCase
import com.wire.kalium.logic.sync.SendPendingMessagesUseCaseImpl
import com.wire.kalium.logic.sync.SyncExecutor
import com.wire.kalium.logic.sync.SyncSuspension
import com.wire.kalium.logic.sync.SyncShutdownCoordinator
import com.wire.kalium.logic.sync.SyncStateObserver
import com.wire.kalium.logic.sync.UserSessionWorkScheduler
import com.wire.kalium.logic.sync.periodic.MeetingOccurrencesSyncWorker
import com.wire.kalium.logic.sync.periodic.UserConfigSyncWorker
import com.wire.kalium.logic.sync.receiver.asset.AudioNormalizedLoudnessScheduler
import com.wire.kalium.logic.sync.receiver.asset.AudioNormalizedLoudnessWorker
import com.wire.kalium.logic.sync.receiver.asset.AudioNormalizedLoudnessWorkerImpl
import com.wire.kalium.logic.sync.receiving.CallPresentationRecord
import com.wire.kalium.logic.sync.receiving.CallSignalJournal
import com.wire.kalium.logic.sync.receiving.UnnotifiedMessageAlerts
import com.wire.kalium.network.NetworkStateObserver
import com.wire.kalium.persistence.dao.message.NotificationMessageKey
import com.wire.kalium.persistence.db.GlobalDatabaseBuilder
import com.wire.kalium.persistence.kmmSettings.GlobalPrefProvider
import com.wire.kalium.usernetwork.di.UserAuthenticatedNetworkProvider
import com.wire.kalium.userstorage.di.PlatformUserStorageProperties
import com.wire.kalium.userstorage.di.UserStorage
import com.wire.kalium.userstorage.di.UserStorageProvider
import com.wire.kalium.util.DebugKaliumApi
import com.wire.kalium.util.DelicateKaliumApi
import com.wire.kalium.util.InternalKaliumApi
import com.wire.kalium.util.KaliumDispatcherImpl
import com.wire.kalium.work.LongWorkScope
import dev.zacsweers.metro.createGraphFactory
import io.ktor.client.HttpClient
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException

@Suppress("LongParameterList", "LargeClass", "TooManyFunctions")
public class UserSessionScope internal constructor(
    userAgent: String,
    internal val userId: UserId,
    private val globalScope: GlobalKaliumScope,
    internal val globalCallManager: GlobalCallManager,
    private val globalDatabaseBuilder: GlobalDatabaseBuilder,
    internal val globalPreferences: GlobalPrefProvider,
    authenticationScopeProvider: AuthenticationScopeProvider,
    internal val rootPathsProvider: RootPathsProvider,
    private val dataStoragePaths: DataStoragePaths,
    internal val kaliumConfigs: KaliumConfigs,
    private val userSessionScopeProvider: UserSessionScopeProvider,
    userStorageProvider: UserStorageProvider,
    userAuthenticatedNetworkProvider: UserAuthenticatedNetworkProvider,
    clientConfig: ClientConfig,
    private val platformUserStorageProperties: PlatformUserStorageProperties,
    networkStateObserver: NetworkStateObserver,
    private val logoutCallback: LogoutCallback,
    private val syncShutdownCoordinator: SyncShutdownCoordinator,
    resourceAccess: com.wire.kalium.util.AccountResourceAccess? = null,
    coreCryptoCentralFactory: suspend (String, ByteArray) -> com.wire.kalium.cryptography.CoreCryptoCentral = { root, key ->
        com.wire.kalium.cryptography.coreCryptoCentral(root, key)
    },
) : CoroutineScope {
    override val coroutineContext: CoroutineContext = SupervisorJob()

    private val graph: AccountGraph = createGraphFactory<AccountGraph.Factory>().create(
        AccountInputs(
            userId = userId,
            coroutineScope = this,
            userAgent = UserAgent(userAgent),
            kaliumConfigs = kaliumConfigs,
            clientConfig = clientConfig,
            globalScope = globalScope,
            globalPreferences = globalPreferences,
            globalDatabase = globalDatabaseBuilder,
            authenticationScopeProvider = authenticationScopeProvider,
            rootPathsProvider = rootPathsProvider,
            dataStoragePaths = dataStoragePaths,
            userStorageProvider = userStorageProvider,
            platformUserStorageProperties = platformUserStorageProperties,
            networkProvider = userAuthenticatedNetworkProvider,
            networkStateObserver = networkStateObserver,
            syncShutdownCoordinator = syncShutdownCoordinator,
            resourceAccess = resourceAccess,
            coreCryptoCentralFactory = CoreCryptoCentralFactory(coreCryptoCentralFactory),
        ),
        object : UnmigratedAccountParts {
            override val logout get() = this@UserSessionScope.logout
            override val callManager get() = this@UserSessionScope.callManager.value
            override val workScheduler get() = userSessionWorkScheduler
        },
    )

    internal val userStorage: UserStorage = graph.userStorage

    internal val callMapper: CallMapper get() = graph.callMapper

    public val qualifiedIdMapper: QualifiedIdMapper get() = graph.qualifiedIdMapper

    public val federatedIdMapper: FederatedIdMapper get() = graph.federatedIdMapper

    internal val cellsClient: HttpClient
        get() = graph.authenticatedNetworkContainer.cellsHttpClient

    public val authenticationScope: AuthenticationScope get() = graph.authenticationScope

    internal val userConfigRepository: UserConfigRepository get() = graph.userConfigRepository

    internal val proteusClientProvider: ProteusClientProvider get() = graph.proteusClientProvider

    internal val mlsClientProvider: MLSClientProvider get() = graph.mlsClientProvider

    /** The host must first cancel/join public account operations and account/global observers. */
    internal suspend fun stopAccountWork() {
        // Stop request-local previews even if later resource draining reaches its deadline.
        this@UserSessionScope.coroutineContext.job.cancel()
        withTimeout(LogoutUseCaseImpl.SCOPE_DRAIN_TIMEOUT_MS) {
            if (isCellsInitialized) {
                val uploadCoordinator = cells.uploadCoordinator
                uploadCoordinator.cancelAll()
                uploadCoordinator.dismissAll()
                cells.cancel()
            }
            this@UserSessionScope.coroutineContext.job.cancelAndJoin()
            if (isCellsInitialized) cells.coroutineContext.job.join()
            if (callManager.isInitialized()) callManager.value.cancelJobs()
        }
    }

    /**
     * Stop sync and close its WebSocket client before another process may receive this account's events.
     * Legacy push skips clients the backend serves over an open WebSocket, and consumable
     * notifications need a single consumer. The native socket and the backend see the close
     * asynchronously. Sync stays stopped, even for new requests, until [resumeSync] or until
     * the returned suspension is cancelled. Failure leaves sync running.
     */
    @Suppress("TooGenericExceptionCaught")
    internal suspend fun suspendSync(): SyncSuspension {
        val suspension = graph.syncExecutor.suspendExecution()
        try {
            graph.authenticatedNetworkContainer.closeWebSockets()
        } catch (failure: Throwable) {
            suspension.cancel()
            throw failure
        }
        return suspension
    }

    /** Fail this account's HTTP requests, in flight and new, as having no network until [block] returns. */
    internal suspend fun <T> failNetworkRequests(block: suspend () -> T): T = graph.authenticatedNetworkContainer.failRequests(block)

    /** Resume after ownership returns. */
    internal fun resumeSync() {
        graph.syncExecutor.resumeExecution()
    }

    internal suspend fun closeAccountResources() {
        stopAccountWork()
        closeCryptoClients()
        graph.authenticatedNetworkContainer.close()
        userStorage.database.close()
    }

    /**
     * CoreCrypto keeps the scope that observes its epochs reachable until it is closed, so a scope that is only
     * cancelled is never freed. Call after [stopAccountWork].
     */
    internal suspend fun closeCryptoClients() {
        proteusClientProvider.close()
        mlsClientProvider.close()
    }

    internal val mlsPublicKeysRepository: MLSPublicKeysRepository get() = graph.mlsPublicKeysRepository

    internal val e2eiRepository: E2EIRepository get() = graph.e2eiRepository

    private val notificationTokenRepository get() = NotificationTokenDataSource(globalPreferences.tokenStorage)

    private val messageDraftRepository: MessageDraftRepository by lazy {
        MessageDraftDataSource(messageDraftDAO = userStorage.database.messageDraftDAO)
    }

    internal val pushTokenRepository: PushTokenRepository
        get() = PushTokenDataSource(userStorage.database.metadataDAO)

    private val serviceRepository: ServiceRepository
        get() = ServiceDataSource(
            serviceDAO = userStorage.database.serviceDAO,
        )

    private val appRepository: AppRepository
        get() = AppDataSource(
            selfUserId = userId,
            appDAO = userStorage.database.appDAO,
            teamDAO = userStorage.database.teamDAO,
            teamsApi = graph.authenticatedNetworkContainer.teamsApi,
            userDetailsApi = graph.authenticatedNetworkContainer.userDetailsApi,
        )

    public val fetchConversationUseCase: FetchConversationUseCase get() = graph.fetchConversationUseCase

    private val userSearchApiWrapper: UserSearchApiWrapper = UserSearchApiWrapperImpl(
        graph.authenticatedNetworkContainer.userSearchApi,
        userStorage.database.memberDAO,
        userId
    )

    private val searchUserRepository: SearchUserRepository
        get() = SearchUserRepositoryImpl(
            userStorage.database.userDAO,
            userStorage.database.searchDAO,
            userStorage.database.appDAO,
            graph.authenticatedNetworkContainer.userDetailsApi,
            userSearchApiWrapper,
            userId,
            graph.selfTeamIdProvider,
        )

    public val multiPlatformBackup: MultiPlatformBackupScope
        get() = MultiPlatformBackupScope(
            selfUserId = userId,
            backupRepository = backupRepository,
            userRepository = graph.userRepository,
            kaliumFileSystem = kaliumFileSystem,
            refreshConversationsWithoutMetadata = conversations.refreshConversationsWithoutMetadata,
            userSessionScope = this,
            waitUntilSyncLive = syncStateObserver.value::waitUntilLive,
        )

    internal val clientRepository: ClientRepository get() = graph.clientRepository
    internal val clientIdProvider: CurrentClientIdProvider get() = graph.clientIdProvider
    internal val userRepository: UserRepository get() = graph.userRepository

    private val messageSendingScheduler: MessageSendingScheduler
        get() = userSessionWorkScheduler

    private val audioNormalizedLoudnessScheduler: AudioNormalizedLoudnessScheduler
        get() = userSessionWorkScheduler

    @Deprecated("Use syncStateObserver instead", ReplaceWith("syncStateObserver"))
    public val syncManager: SyncStateObserver
        get() = syncStateObserver.value

    internal val syncStateObserver: Lazy<SyncStateObserver> get() = graph.syncStateObserver

    public val syncExecutor: SyncExecutor get() = graph.syncExecutor

    public fun setIncrementalSyncUnprocessedEventsBatchLimit(limit: Int?) {
        eventRepository.setUnprocessedEventsBatchLimit(limit)
    }

    public val recoverMLSConversationsForUser: RecoverMLSConversationsForUserUseCase
        get() = RecoverMLSConversationsForUserUseCaseImpl(
            recoverEstablishedMLSConversations = graph.recoverMLSConversations,
            joinPendingMLSConversations = graph.joinExistingMLSConversations,
            transactionProvider = graph.cryptoTransactionProvider,
        )

    private val upgradeCurrentSessionUseCase
        get() = UpgradeCurrentSessionUseCaseImpl(
            graph.authenticatedNetworkContainer,
            graph.accessTokenRefresher,
            graph.sessionManager
        )

    @Suppress("MagicNumber")
    private val apiMigrations = listOf(
        Pair(3, ApiMigrationV3(graph.clientIdProvider, upgradeCurrentSessionUseCase))
    )

    private val apiMigrationManager
        get() = ApiMigrationManager(
            graph.sessionManager.serverConfig().metaData.commonApiVersion.version,
            userStorage.database.metadataDAO,
            apiMigrations
        )

    internal val eventRepository: EventRepository get() = graph.eventRepository

    private val videoStateChecker: VideoStateChecker get() = VideoStateCheckerImpl()

    private val callManager: Lazy<CallManager> = lazy {
        globalCallManager.getCallManagerForClient(
            userId = userId,
            callRepository = graph.callRepository,
            currentClientIdProvider = graph.clientIdProvider,
            conversationRepository = graph.conversationRepository,
            userConfigRepository = userConfigRepository,
            selfConversationIdProvider = graph.selfConversationIdProvider,
            messageSender = graph.messageSender,
            federatedIdMapper = federatedIdMapper,
            qualifiedIdMapper = qualifiedIdMapper,
            videoStateChecker = videoStateChecker,
            callMapper = callMapper,
            conversationClientsInCallUpdater = graph.conversationClientsInCallUpdater,
            epochInfoUpdater = epochInfoUpdater,
            getCallConversationType = getCallConversationType,
            networkStateObserver = networkStateObserver,
            kaliumConfigs = kaliumConfigs,
            createAndPersistRecentlyEndedCallMetadata = createAndPersistRecentlyEndedCallMetadata
        ).also { it.attachSignalJournal(CallSignalJournal(userStorage.database)) }
    }

    internal val callBackgroundManager: CallBackgroundManager = CallBackgroundManagerImpl(
        callManager = callManager,
        syncStateObserver = syncStateObserver,
        selfUserId = userId,
        logger = graph.logger
    )

    private val flowManagerService by lazy {
        globalCallManager.getFlowManager()
    }

    private val mediaManagerService by lazy {
        globalCallManager.getMediaManager()
    }

    private val epochInfoUpdater: EpochInfoUpdater
        get() = EpochInfoUpdaterImpl(
            callManager = callManager,
            callRepository = graph.callRepository
        )

    private val getCallConversationType: GetCallConversationTypeProvider by lazy {
        GetCallConversationTypeProviderImpl(
            userConfigRepository = userConfigRepository,
            conversationMetaDataRepository = graph.conversationMetaDataRepository,
        )
    }

    public val observeLegalHoldStateForUser: ObserveLegalHoldStateForUserUseCase get() = graph.observeLegalHoldStateForUser

    public val observeAnalyticsTrackingIdentifierStatus: ObserveAnalyticsTrackingIdentifierStatusUseCase
        get() = ObserveAnalyticsTrackingIdentifierStatusUseCase(userConfigRepository, graph.logger)

    public val setNewUserTrackingIdentifier: SetNewUserTrackingIdentifierUseCase
        get() = SetNewUserTrackingIdentifierUseCase(userConfigRepository)

    public val getCurrentAnalyticsTrackingIdentifier: GetCurrentAnalyticsTrackingIdentifierUseCase
        get() = GetCurrentAnalyticsTrackingIdentifierUseCase(userConfigRepository)

    public val analyticsIdentifierManager: AnalyticsIdentifierManager
        get() = AnalyticsIdentifierManager(
            graph.messageSender,
            userConfigRepository,
            userId,
            graph.clientIdProvider,
            graph.selfConversationIdProvider,
            syncStateObserver.value,
            graph.logger
        )

    public suspend fun observeIfE2EIRequiredDuringLogin(): Flow<Boolean?> = clientRepository.observeIsClientRegistrationBlockedByE2EI()

    public val observeLegalHoldForSelfUser: ObserveLegalHoldStateForSelfUserUseCase
        get() = ObserveLegalHoldStateForSelfUserUseCaseImpl(userId, observeLegalHoldStateForUser, observeLegalHoldRequest)

    public val observeLegalHoldChangeNotifiedForSelf: ObserveLegalHoldChangeNotifiedForSelfUseCase
        get() = ObserveLegalHoldChangeNotifiedForSelfUseCaseImpl(userId, userConfigRepository, observeLegalHoldStateForUser)

    public val markLegalHoldChangeAsNotifiedForSelf: MarkLegalHoldChangeAsNotifiedForSelfUseCase
        get() = MarkLegalHoldChangeAsNotifiedForSelfUseCaseImpl(userConfigRepository)

    public val observeLegalHoldRequest: ObserveLegalHoldRequestUseCase
        get() = ObserveLegalHoldRequestUseCaseImpl(
            userConfigRepository = userConfigRepository,
            transactionProvider = graph.cryptoTransactionProvider
        )

    public val approveLegalHoldRequest: ApproveLegalHoldRequestUseCase
        get() = ApproveLegalHoldRequestUseCaseImpl(
            teamRepository = graph.teamRepository,
            selfTeamIdProvider = graph.selfTeamIdProvider,
        )

    private val certificateRevocationListRepository: CertificateRevocationListRepository
        get() = CertificateRevocationListRepositoryDataSource(
            acmeApi = globalScope.unboundNetworkContainer.acmeApi,
            metadataDAO = userStorage.database.metadataDAO,
            userConfigRepository = userConfigRepository
        )

    internal val userConfigSyncWorker: UserConfigSyncWorker get() = graph.userConfigSyncWorker

    public val sendPendingMessages: SendPendingMessagesUseCase by lazy {
        SendPendingMessagesUseCaseImpl(
            messageRepository = graph.messageRepository,
            messageSender = graph.messageSender,
            userId = userId,
            sendPendingAssetMessage = messages.sendPendingAssetMessage,
            messageSendFailureHandler = graph.messageSendFailureHandler,
        )
    }

    internal val meetingOccurrencesSyncWorker: MeetingOccurrencesSyncWorker get() = graph.meetingOccurrencesSyncWorker

    internal fun buildAudioNormalizedLoudnessWorker(
        conversationId: ConversationId,
        messageId: String
    ): AudioNormalizedLoudnessWorker = AudioNormalizedLoudnessWorkerImpl(
        conversationId = conversationId,
        messageId = messageId,
        messageScope = messages,
        audioNormalizedLoudnessBuilder = globalScope.audioNormalizedLoudnessBuilder
    )

    private val backupRepository: BackupRepository
        get() = BackupDataSource(
            selfUserId = userId,
            userDAO = userStorage.database.userDAO,
            conversationDAO = userStorage.database.conversationDAO,
            messageDAO = userStorage.database.messageDAO,
            reactionDAO = userStorage.database.reactionDAO,
        )

    /** Read-only progress of the current slow-sync attempt. */
    public val slowSyncStatus: StateFlow<SlowSyncStatus>
        get() = graph.slowSyncRepository.slowSyncStatus

    public val observeSyncState: ObserveSyncStateUseCase get() = graph.observeSyncState

    private val avsSyncStateReporter: AvsSyncStateReporter by lazy {
        AvsSyncStateReporterImpl(
            callManager = callManager,
            incrementalSyncRepository = graph.incrementalSyncRepository,
            kaliumLogger = graph.logger
        )
    }

    private val refreshUsersWithoutMetadata: RefreshUsersWithoutMetadataUseCase
        get() = RefreshUsersWithoutMetadataUseCaseImpl(
            graph.userRepository
        )

    @OptIn(DelicateKaliumApi::class)
    public val client: ClientScope by lazy {
        ClientScope(
            clientRepository,
            pushTokenRepository,
            graph.logoutRepository,
            graph.preKeyRepository,
            graph.keyPackageRepository,
            graph.keyPackageLimitsProvider,
            mlsClientProvider,
            notificationTokenRepository,
            graph.clientRemoteRepository,
            proteusClientProvider,
            globalScope.sessionRepository,
            upgradeCurrentSessionUseCase,
            userId,
            graph.isAllowedToRegisterMLSClient,
            graph.clientIdProvider,
            graph.userRepository,
            authenticationScope.secondFactorVerificationRepository,
            graph.slowSyncRepository,
            graph.cachedClientIdClearer,
            graph.updateSupportedProtocolsAndResolveOneOnOnes,
            graph.registerMLSClient,
            graph.syncFeatureConfigs,
            userConfigRepository,
            graph.cryptoTransactionProvider,
            this,
            userSessionScopeProvider,
        )
    }

    public val conversations: ConversationScope by lazy {
        ConversationScope(
            graph.conversationRepository,
            graph.callRepository,
            graph.conversationGroupRepository,
            graph.connectionRepository,
            graph.userRepository,
            graph.conversationFolderRepository,
            syncStateObserver.value,
            graph.mlsConversationRepository,
            graph.clientIdProvider,
            graph.messageSender,
            graph.teamRepository,
            graph.slowSyncRepository,
            userId,
            graph.selfConversationIdProvider,
            graph.persistMessage,
            graph.selfTeamIdProvider,
            messages.sendConfirmation,
            graph.renamedConversationEventHandler,
            authenticationScope.serverConfigRepository,
            userStorage,
            graph.userPropertyRepository,
            messages.deleteEphemeralMessageEndDate,
            graph.oneOnOneResolver,
            this,
            graph.logger,
            refreshUsersWithoutMetadata,
            graph.sessionManager.getServerConfig().links,
            graph.messageRepository,
            graph.assetRepository,
            graph.newGroupConversationSystemMessagesCreator,
            graph.deleteConversationUseCase,
            graph.persistConversationsUseCase,
            graph.cryptoTransactionProvider,
            resetMlsConversation,
            graph.systemMessageInserter,
            graph.memberJoinEventHandler,
            graph.joinExistingMLSConversationUseCase,
            graph.pendingActionsRepository,
            graph.typingIndicatorIncomingRepository,
            KaliumDispatcherImpl,
        )
    }

    public val channels: ChannelsScope by lazy {
        ChannelsScope(
            { users.getSelfUser },
            { graph.conversationRepository },
            { userStorage.database.metadataDAO },
            { graph.userRepository }
        )
    }

    @DebugKaliumApi("Debug-only scope for developer tooling, QA, and profiling APIs.")
    public val debug: DebugScope by lazy {
        DebugScope(
            graph.messageRepository,
            graph.conversationRepository,
            graph.mlsConversationRepository,
            { graph.joinExistingMLSConversationUseCase },
            clientRepository,
            graph.clientRemoteRepository,
            graph.clientIdProvider,
            graph.preKeyRepository,
            graph.userRepository,
            graph.featureConfigRepository,
            userId,
            graph.assetRepository,
            eventRepository,
            syncStateObserver.value,
            graph.slowSyncRepository,
            messageSendingScheduler,
            graph.selfConversationIdProvider,
            graph.staleEpochVerifier,
            graph.eventProcessor,
            graph.legalHoldHandler,
            notificationTokenRepository,
            this,
            userStorage,
            { graph.mlsMissingUsersRejectionHandler },
            graph.x509CredentialAcquisitionConfigProvider,
            fetchConversationUseCase,
            resetMlsConversation,
            graph.cryptoTransactionProvider,
            client.refillKeyPackages,
            certificateRevocationListRepository,
            ResetMLSKeyPackagesUseCaseImpl(
                graph.keyPackageRepository,
                graph.keyPackageLimitsProvider,
                graph.clientIdProvider,
                userConfigRepository,
                graph.cryptoTransactionProvider,
                client.refillKeyPackages,
            ),
            RecoverMLSConversationsForUserUseCase {
                syncStateObserver.value.waitUntilLiveOrFailure().fold(
                    { RecoverMLSConversationsForUserResult.Failure(it) },
                    {
                        RecoverMLSConversationsForUserUseCaseImpl(
                            graph.recoverMLSConversations,
                            graph.joinExistingMLSConversations,
                            graph.cryptoTransactionProvider,
                            includePendingWelcome = true,
                        )()
                    },
                )
            },
            kaliumConfigs.targetedAndTransientMLSMessagesEnabled,
            { kaliumFileSystem },
            graph.logger,
        )
    }

    public val messages: MessageScope by lazy {
        MessageScope(
            graph.messageSender,
            graph.messageSendFailureHandler,
            graph.ephemeralMessageDeletionHandler,
            graph.notificationEventsManager,
            graph.connectionRepository,
            messageDraftRepository,
            userId,
            graph.clientIdProvider,
            graph.selfConversationIdProvider,
            graph.messageRepository,
            graph.conversationRepository,
            lazy { cells.messageAttachmentsDraftRepository },
            graph.userRepository,
            graph.assetRepository,
            graph.reactionRepository,
            graph.receiptRepository,
            syncStateObserver.value,
            graph.slowSyncRepository,
            audioNormalizedLoudnessScheduler,
            graph.userPropertyRepository,
            graph.incrementalSyncRepository,
            kaliumFileSystem,
            observeSelfDeletingMessages,
            graph.messageMetadataRepository,
            observeFileSharingStatus,
            lazy { cells.getMessageAttachmentsUseCase },
            lazy { cells.publishAttachments },
            lazy { cells.removeAttachments },
            lazy { cells.deleteAttachmentsUseCase },
            graph.cryptoTransactionProvider,
            graph.compositeMessageRepository,
            graph.pollMessageRepository,
            globalScope.audioNormalizedLoudnessBuilder,
            kaliumConfigs.linkPreviewEnabled,
            this,
            KaliumDispatcherImpl,
            userStorage.database.messageTimelineDAO,
            graph.featureSupport,
        )
    }

    public val giphy: GiphyScope by lazy {
        GiphyScope(
            giphyRepository = GiphyDataSource(graph.authenticatedNetworkContainer.giphyApi, kaliumFileSystem),
            sendTextMessage = messages.sendTextMessage,
            sendAssetMessage = messages.sendAssetMessage,
            observeFileSharingStatus = observeFileSharingStatus,
            validateAssetFileType = graph.validateAssetFileType,
            scope = this,
        )
    }

    public val users: UserScope by lazy {
        UserScope(
            graph.userRepository,
            userConfigRepository,
            graph.accountRepository,
            syncStateObserver.value,
            graph.assetRepository,
            graph.teamRepository,
            globalScope.sessionRepository,
            authenticationScope.serverConfigRepository,
            userId,
            userStorage.database.metadataDAO,
            graph.userPropertyRepository,
            graph.messageSender,
            graph.clientIdProvider,
            graph.registerMLSClient,
            e2eiRepository,
            graph.mlsConversationRepository,
            graph.conversationRepository,
            team.isSelfATeamMember,
            graph.updateSupportedProtocols,
            clientRepository,
            refreshUsersWithoutMetadata,
            isE2EIEnabled,
            graph.incrementalSyncRepository,
            graph.slowSyncRepository,
            graph.sessionManager,
            graph.selfTeamIdProvider,
            graph.logger,
            getTeamUrlUseCase,
            isMLSEnabled,
            globalScope.updateApiVersions,
            userConfigSyncWorker,
            graph.mlsClientManager,
            graph.mlsMigrationManager,
            graph.keyingMaterialsManager,
            graph.recoverPendingMLSGroupJoins,
            RecoverPendingOneOnOneResolutionsUseCase { graph.pendingOneOnOneResolutions(Duration.ZERO) },
            graph.cryptoTransactionProvider,
            this,
        )
    }

    public val search: SearchScope by lazy {
        SearchScope(
            mlsPublicKeysRepository = mlsPublicKeysRepository,
            getDefaultProtocol = getDefaultProtocol,
            getConversationProtocolInfo = conversations.getConversationProtocolInfo,
            searchUserRepository = searchUserRepository,
            selfUserId = userId,
            sessionRepository = globalScope.sessionRepository,
            kaliumConfigs = kaliumConfigs
        )
    }

    private val clearUserData: ClearUserDataUseCase get() = ClearUserDataUseCaseImpl(userStorage, dataStoragePaths, kaliumFileSystem)

    public val logout: LogoutUseCase
        get() = LogoutUseCaseImpl(
            logoutRepository = graph.logoutRepository,
            sessionScope = this@UserSessionScope,
            sessionRepository = globalScope.sessionRepository,
            clientRepository = clientRepository,
            userConfigRepository = userConfigRepository,
            userId = userId,
            deregisterTokenUseCase = client.deregisterNativePushToken,
            clearClientDataUseCase = client.clearClientData,
            clearUserDataUseCase = clearUserData,
            userSessionScopeProvider = userSessionScopeProvider,
            pushTokenRepository = pushTokenRepository,
            globalCoroutineScope = globalScope,
            userSessionWorkScheduler = userSessionWorkScheduler,
            getEstablishedCallsUseCase = calls.establishedCall,
            endCallUseCase = calls.endCall,
            logoutCallback = logoutCallback,
            kaliumConfigs = kaliumConfigs,
        )
    public val persistPersistentWebSocketConnectionStatus: PersistPersistentWebSocketConnectionStatusUseCase
        get() = PersistPersistentWebSocketConnectionStatusUseCaseImpl(userId, globalScope.sessionRepository)

    public val getPersistentWebSocketStatus: GetPersistentWebSocketStatus
        get() = GetPersistentWebSocketStatusImpl(userId, globalScope.sessionRepository)

    public val isFileSharingEnabled: IsFileSharingEnabledUseCase get() = IsFileSharingEnabledUseCaseImpl(userConfigRepository)

    public val isPreventAdminlessGroupsEnabled: IsPreventAdminlessGroupsEnabledUseCase
        get() = IsPreventAdminlessGroupsEnabledUseCaseImpl(userConfigRepository)

    public val isMeetingsEnabled: IsMeetingsEnabledUseCase get() = graph.isMeetingsEnabled

    public val observeIsMeetingsEnabled: ObserveIsMeetingsEnabledUseCase
        get() = ObserveIsMeetingsEnabledUseCaseImpl(userConfigRepository, graph.featureSupport)

    public val observeFileSharingStatus: ObserveFileSharingStatusUseCase
        get() = ObserveFileSharingStatusUseCaseImpl(userConfigRepository)

    public val observeShouldNotifyForRevokedCertificate: ObserveShouldNotifyForRevokedCertificateUseCase
            by lazy { ObserveShouldNotifyForRevokedCertificateUseCaseImpl(userConfigRepository) }

    public val markNotifyForRevokedCertificateAsNotified: MarkNotifyForRevokedCertificateAsNotifiedUseCase
            by lazy { MarkNotifyForRevokedCertificateAsNotifiedUseCaseImpl(userConfigRepository) }

    public val markGuestLinkFeatureFlagAsNotChanged: MarkGuestLinkFeatureFlagAsNotChangedUseCase
        get() = MarkGuestLinkFeatureFlagAsNotChangedUseCaseImpl(userConfigRepository)

    public val appLockTeamFeatureConfigObserver: AppLockTeamFeatureConfigObserver
        get() = AppLockTeamFeatureConfigObserverImpl(
            userConfigRepository = userConfigRepository,
        )

    public val markTeamAppLockStatusAsNotified: MarkTeamAppLockStatusAsNotifiedUseCase
        get() = MarkTeamAppLockStatusAsNotifiedUseCaseImpl(userConfigRepository)

    public val markSelfDeletingMessagesAsNotified: MarkSelfDeletionStatusAsNotifiedUseCase
        get() = MarkSelfDeletionStatusAsNotifiedUseCaseImpl(userConfigRepository)

    public val observeSelfDeletingMessages: ObserveSelfDeletionTimerSettingsForConversationUseCase
        get() = graph.observeSelfDeletingMessages

    public val observeTeamSettingsSelfDeletionStatus: ObserveTeamSettingsSelfDeletingStatusUseCase
        get() = ObserveTeamSettingsSelfDeletingStatusUseCaseImpl(userConfigRepository)

    public val persistNewSelfDeletionStatus: PersistNewSelfDeletionTimerUseCase
        get() = PersistNewSelfDeletionTimerUseCaseImpl(graph.conversationRepository)

    public val observeGuestRoomLinkFeatureFlag: ObserveGuestRoomLinkFeatureFlagUseCase
        get() = ObserveGuestRoomLinkFeatureFlagUseCaseImpl(userConfigRepository)

    public val markFileSharingStatusAsNotified: MarkFileSharingChangeAsNotifiedUseCase
        get() = MarkFileSharingChangeAsNotifiedUseCase(userConfigRepository)

    public val isMLSEnabled: IsMLSEnabledUseCase get() = graph.isMLSEnabled

    public val isE2EIEnabled: IsE2EIEnabledUseCase get() = graph.isE2EIEnabled

    public val getDefaultProtocol: GetDefaultProtocolUseCase
        get() = GetDefaultProtocolUseCaseImpl(
            userConfigRepository = userConfigRepository
        )

    public val observeE2EIRequired: ObserveE2EIRequiredUseCase
        get() = ObserveE2EIRequiredUseCaseImpl(
            userConfigRepository,
            graph.featureSupport,
            users.getE2EICertificate,
            graph.clientIdProvider
        )
    public val markE2EIRequiredAsNotified: MarkEnablingE2EIAsNotifiedUseCase
        get() = MarkEnablingE2EIAsNotifiedUseCaseImpl(userConfigRepository)

    public val team: TeamScope
        get() = TeamScope(
            teamRepository = graph.teamRepository,
            slowSyncRepository = graph.slowSyncRepository,
            selfTeamIdProvider = graph.selfTeamIdProvider
        )

    public val service: ServiceScope
        get() = ServiceScope(
            serviceRepository,
            graph.teamRepository,
            userConfigRepository,
            graph.selfTeamIdProvider
        )

    public val apps: AppScope
        get() = AppScope(
            appRepository = appRepository,
            selfTeamIdProvider = graph.selfTeamIdProvider,
            apiVersion = graph.sessionManager.serverConfig().metaData.commonApiVersion.version
        )

    /** Resume NSE-committed signaling using this session's existing full calling engine. */
    public suspend fun resumePendingCallSignals(): Unit = callManager.value.replayPendingSignals()

    /** Prioritize the exact delivered Apple call, preserving all signaling in its conversation. */
    public suspend fun resumeIncomingCallSignals(callId: String): Unit = callManager.value.replayIncomingCallSignals(callId)

    /** Apple alert claims using this session's existing account owner; the host must retain the session. */
    public val notificationAlerts: UnnotifiedMessageAlerts by lazy {
        UnnotifiedMessageAlerts(userStorage.database, userId)
    }

    /** Register the identities of delivered Apple alerts before observing their canonical state. */
    public suspend fun rememberNotificationMessages(messages: List<NotificationMessageKey>): Unit =
        userStorage.database.messageDAO.rememberNotificationMessages(messages)

    /** Uses the existing account database owner, also observing sync performed by the app. */
    public fun observeNotificationRemovalCandidates(
        messageIds: List<String>,
    ): Flow<List<NotificationMessageKey>> =
        userStorage.database.messageDAO.observeNotificationRemovalCandidates(messageIds)

    public fun observeCallPresentations(): Flow<List<CallPresentationRecord>> = CallSignalJournal(
        userStorage.database
    ).observePresentations()

    public suspend fun callPresentations(): List<CallPresentationRecord> =
        CallSignalJournal(userStorage.database).presentations()

    private val setCallHandRaised by lazy {
        SetCallHandRaisedUseCase(
            selfUserId = userId,
            provideClientId = graph.clientIdProvider,
            messageSender = graph.messageSender,
            calls = graph.callRepository,
            scope = this
        )
    }

    public val calls: CallsScope
        get() = CallsScope(
            setHandRaised = setCallHandRaised,
            callManager = callManager,
            callBackgroundManager = callBackgroundManager,
            callRepository = graph.callRepository,
            conversationRepository = graph.conversationRepository,
            flowManagerService = flowManagerService,
            mediaManagerService = mediaManagerService,
            syncStateObserver = syncStateObserver,
            qualifiedIdMapper = qualifiedIdMapper,
            currentClientIdProvider = graph.clientIdProvider,
            userConfigRepository = userConfigRepository,
            getCallConversationType = getCallConversationType,
            conversationClientsInCallUpdater = graph.conversationClientsInCallUpdater,
            kaliumConfigs = kaliumConfigs,
            inCallReactionsRepository = graph.inCallReactionsRepository,
            callModerationActionsRepository = graph.callModerationActionsRepository,
            selfUserId = userId,
            userRepository = graph.userRepository
        )

    public val connection: ConnectionScope = ConnectionScope(graph)

    public val observeSecurityClassificationLabel: ObserveSecurityClassificationLabelUseCase
        get() = ObserveSecurityClassificationLabelUseCaseImpl(
            conversations.observeConversationMembers,
            graph.conversationRepository,
            userConfigRepository
        )

    public val getOtherUserSecurityClassificationLabel: ObserveOtherUserSecurityClassificationLabelUseCase
        get() = ObserveOtherUserSecurityClassificationLabelUseCaseImpl(userConfigRepository, userId)

    public val persistScreenshotCensoringConfig: PersistScreenshotCensoringConfigUseCase
        get() = PersistScreenshotCensoringConfigUseCaseImpl(userPropertyRepository = graph.userPropertyRepository)

    public val observeScreenshotCensoringConfig: ObserveScreenshotCensoringConfigUseCase
        get() = ObserveScreenshotCensoringConfigUseCaseImpl(userConfigRepository = userConfigRepository)

    public val fetchConversationMLSVerificationStatus: FetchConversationMLSVerificationStatusUseCase
        get() = FetchConversationMLSVerificationStatusUseCaseImpl(
            graph.conversationRepository,
            fetchMLSVerificationStatusUseCase
        )

    public val kaliumFileSystem: KaliumFileSystem get() = graph.kaliumFileSystem

    public val checkCrlRevocationList: CheckCrlRevocationListUseCase
        get() = CheckCrlRevocationListUseCase(
            e2eiRepository = e2eiRepository,
            isE2EIEnabledUseCase = isE2EIEnabled,
            kaliumLogger = graph.logger
        )

    private val createAndPersistRecentlyEndedCallMetadata: CreateAndPersistRecentlyEndedCallMetadataUseCase
        get() = CreateAndPersistRecentlyEndedCallMetadataUseCaseImpl(
            callRepository = graph.callRepository,
            conversationRepository = graph.conversationRepository,
            selfTeamIdProvider = graph.selfTeamIdProvider
        )

    public val migrateFromPersonalToTeam: MigrateFromPersonalToTeamUseCase
        get() = MigrateFromPersonalToTeamUseCaseImpl(userId, graph.userRepository, graph.syncContacts, graph.selfTeamIdProvider::clear)

    internal val getProxyCredentials: GetProxyCredentialsUseCase
        get() = GetProxyCredentialsUseCaseImpl(graph.sessionManager)

    private fun createPushTokenUpdater() = PushTokenUpdater(
        clientRepository,
        notificationTokenRepository,
        pushTokenRepository,
        globalScope.sessionRepository,
        userId
    )

    private val fetchMLSVerificationStatusUseCase: FetchMLSVerificationStatusUseCase by lazy {
        FetchMLSVerificationStatusUseCaseImpl(
            mlsClientProvider,
            graph.conversationRepository,
            graph.persistMessage,
            graph.mlsConversationRepository,
            userId,
            graph.userRepository,
            graph.logger,
        )
    }

    private val observeE2EIConversationsVerificationStatuses: ObserveE2EIConversationsVerificationStatusesUseCase by lazy {
        ObserveE2EIConversationsVerificationStatusesUseCaseImpl(
            fetchMLSVerificationStatus = fetchMLSVerificationStatusUseCase,
            epochChangesObserver = graph.epochChangesObserver,
            kaliumLogger = graph.logger
        )
    }

    private val analyticsRepository: AnalyticsRepository
        get() = AnalyticsDataSource(
            userDAO = userStorage.database.userDAO,
            selfUserId = userId,
            metadataDAO = userStorage.database.metadataDAO
        )

    public val getTeamUrlUseCase: GetTeamUrlUseCase
        get() = GetTeamUrlUseCase(
            userId,
            authenticationScope.serverConfigRepository,
        )

    public val getAnalyticsContactsData: GetAnalyticsContactsDataUseCase
        get() = GetAnalyticsContactsDataUseCase(
            selfTeamIdProvider = graph.selfTeamIdProvider,
            analyticsRepository = analyticsRepository,
            userConfigRepository = userConfigRepository,
            coroutineScope = this,
        )

    private val cellsLazy = lazy {
        CellsScope(
            cellsClient = cellsClient,
            dao = with(userStorage.database) {
                CellsScope.CellScopeDao(
                    attachmentDraftDao = messageAttachmentDraftDao,
                    conversationsDao = conversationDAO,
                    attachmentsDao = messageAttachments,
                    cellFileDao = cellFileDao,
                    userDao = userDAO,
                    memberDao = memberDAO,
                    publicLinkDao = publicLinks,
                    userConfigDAO = userConfigDAO,
                )
            },
            sessionManager = graph.sessionManager,
            accessTokenApi = graph.authenticatedNetworkContainer.accessTokenApi,
            userId = userId,
            networkStateObserver = networkStateObserver,
        )
    }
    public val cells: CellsScope by cellsLazy

    public val isCellsInitialized: Boolean get() = cellsLazy.isInitialized()

    internal val userSessionWorkScheduler: UserSessionWorkScheduler = globalScope.workSchedulerProvider.userSessionWorkScheduler(this)

    public val resetMlsConversation: ResetMLSConversationUseCase get() = graph.resetMlsConversation

    public val migrateConversationToMLS: MigrateConversationToMLSUseCase
        get() = MigrateConversationToMLSUseCaseImpl(
            mlsMigrator = graph.mlsMigrator,
            conversationRepository = graph.conversationRepository,
            coreCryptoTransactionProvider = graph.cryptoTransactionProvider
        )

    public val longWork: LongWorkScope = LongWorkScope(
        { this },
        { graph.slowSyncRepository.slowSyncStatus.map { it is SlowSyncStatus.Ongoing } }
    )

    public val meetings: MeetingScope by lazy {
        MeetingScope(
            dispatcher = KaliumDispatcherImpl,
            meetingRepository = graph.meetingRepository,
            conversationRepository = graph.conversationRepository,
            userRepository = graph.userRepository,
            resetMLSConversation = resetMlsConversation,
            refreshUsersWithoutMetadata = refreshUsersWithoutMetadata,
            joinExistingMLSConversation = graph.joinExistingMLSConversationUseCase,
            leaveConversation = conversations.leaveConversation,
            deleteConversation = graph.deleteConversationUseCase,
            transactionProvider = graph.cryptoTransactionProvider
        )
    }

    public val syncMeetingsUseCase: SyncMeetingsUseCase get() = graph.syncMeetings

    /**
     * This will start subscribers of observable work per user session, as long as the user is logged in.
     * When the user logs out, this work will be canceled.
     */
    init {
        graph.keyPackageManager.start()
        graph.pendingProposalScheduler.start()
        graph.syncStateObserverWork.start()
        graph.legalHoldHandler.start()
        graph.isClientAsyncNotificationsCapableProvider.start()

        launch {
            @Suppress("TooGenericExceptionCaught")
            try {
                apiMigrationManager.performMigrations()
                graph.messageRepository.resetAssetTransferStatus()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                graph.logger.e("Unable to run startup migrations and reset tasks", exception)
            } finally {
                graph.callRepository.setStaleOpenCallsCleanupFinished()
            }
        }

        launch {
            graph.pendingOneOnOneResolutions.run()
        }

        launch {
            val pushTokenUpdater = createPushTokenUpdater()
            pushTokenUpdater.monitorTokenChanges()
        }

        launch {
            graph.mlsConversationsRecoveryManager.invoke()
        }

        launch {
            graph.joinPendingMLSConversationsManager.invoke()
        }

        launch {
            graph.conversationsRecoveryManager.invoke()
        }

        launch {
            graph.ephemeralMessageDeletionHandler.enqueuePendingSelfDeletionMessages()
        }

        launch {
            observeE2EIConversationsVerificationStatuses.invoke()
        }

        launch {
            graph.typingIndicatorSyncManager.execute()
        }

        launch {
            graph.repairFaultyKeysConversations.invoke()
        }

        launch {
            clientRepository.observeCurrentClientId().filterNotNull().first()
            avsSyncStateReporter.execute()
        }

        launch {
            graph.confirmationDeliveryHandler.sendPendingConfirmations()
        }

        launch {
            graph.pendingDeliveryWorker.run()
        }

        syncExecutor.startAndStopSyncAsNeeded()

        launch {
            graph.localEventManager.startProcessing()
        }

        userSessionWorkScheduler.schedulePeriodicUserConfigSync()
        userSessionWorkScheduler.schedulePeriodicMeetingOccurrencesSync()

        launch {
            clientRepository.observeCurrentClientId().filterNotNull().first()
            callBackgroundManager.startProcessing()
        }
    }
}

internal fun interface CachedClientIdClearer {
    operator fun invoke()
}
