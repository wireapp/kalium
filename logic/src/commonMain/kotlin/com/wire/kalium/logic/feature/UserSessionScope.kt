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

package com.wire.kalium.logic.feature

import com.wire.kalium.cells.CellsScope
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.GlobalKaliumScope
import com.wire.kalium.logic.configuration.ClientConfig
import com.wire.kalium.logic.configuration.UserConfigRepository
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
import com.wire.kalium.logic.data.e2ei.E2EIRepository
import com.wire.kalium.logic.data.event.EventRepository
import com.wire.kalium.logic.data.giphy.GiphyDataSource
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.FederatedIdMapper
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.mlspublickeys.MLSPublicKeysRepository
import com.wire.kalium.logic.data.notification.PushTokenRepository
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
import com.wire.kalium.logic.feature.applock.MarkTeamAppLockStatusAsNotifiedUseCase
import com.wire.kalium.logic.feature.auth.AuthenticationScope
import com.wire.kalium.logic.feature.auth.AuthenticationScopeProvider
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
import com.wire.kalium.logic.feature.conversation.ObserveOtherUserSecurityClassificationLabelUseCase
import com.wire.kalium.logic.feature.conversation.ObserveSecurityClassificationLabelUseCase
import com.wire.kalium.logic.feature.conversation.RecoverMLSConversationsForUserUseCase
import com.wire.kalium.logic.feature.debug.DebugScope
import com.wire.kalium.logic.feature.e2ei.CheckCrlRevocationListUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.FetchConversationMLSVerificationStatusUseCase
import com.wire.kalium.logic.feature.giphy.GiphyScope
import com.wire.kalium.logic.feature.legalhold.ApproveLegalHoldRequestUseCase
import com.wire.kalium.logic.feature.legalhold.MarkLegalHoldChangeAsNotifiedForSelfUseCase
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldChangeNotifiedForSelfUseCase
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldRequestUseCase
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldStateForSelfUserUseCase
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldStateForUserUseCase
import com.wire.kalium.logic.feature.meeting.MeetingScope
import com.wire.kalium.logic.feature.meeting.SyncMeetingsUseCase
import com.wire.kalium.logic.feature.message.MessageScope
import com.wire.kalium.logic.feature.search.SearchScope
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveSelfDeletionTimerSettingsForConversationUseCase
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveTeamSettingsSelfDeletingStatusUseCase
import com.wire.kalium.logic.feature.selfDeletingMessages.PersistNewSelfDeletionTimerUseCase
import com.wire.kalium.logic.feature.server.GetTeamUrlUseCase
import com.wire.kalium.logic.feature.service.ServiceScope
import com.wire.kalium.logic.feature.session.GetProxyCredentialsUseCase
import com.wire.kalium.logic.feature.team.TeamScope
import com.wire.kalium.logic.feature.user.GetDefaultProtocolUseCase
import com.wire.kalium.logic.feature.user.IsE2EIEnabledUseCase
import com.wire.kalium.logic.feature.user.IsFileSharingEnabledUseCase
import com.wire.kalium.logic.feature.user.IsMLSEnabledUseCase
import com.wire.kalium.logic.feature.user.IsMeetingsEnabledUseCase
import com.wire.kalium.logic.feature.user.IsPreventAdminlessGroupsEnabledUseCase
import com.wire.kalium.logic.feature.user.MarkEnablingE2EIAsNotifiedUseCase
import com.wire.kalium.logic.feature.user.MarkFileSharingChangeAsNotifiedUseCase
import com.wire.kalium.logic.feature.user.MarkSelfDeletionStatusAsNotifiedUseCase
import com.wire.kalium.logic.feature.user.ObserveE2EIRequiredUseCase
import com.wire.kalium.logic.feature.user.ObserveFileSharingStatusUseCase
import com.wire.kalium.logic.feature.user.ObserveIsMeetingsEnabledUseCase
import com.wire.kalium.logic.feature.user.UserScope
import com.wire.kalium.logic.feature.user.e2ei.MarkNotifyForRevokedCertificateAsNotifiedUseCase
import com.wire.kalium.logic.feature.user.e2ei.ObserveShouldNotifyForRevokedCertificateUseCase
import com.wire.kalium.logic.feature.user.guestroomlink.MarkGuestLinkFeatureFlagAsNotChangedUseCase
import com.wire.kalium.logic.feature.user.guestroomlink.ObserveGuestRoomLinkFeatureFlagUseCase
import com.wire.kalium.logic.feature.user.migration.MigrateFromPersonalToTeamUseCase
import com.wire.kalium.logic.feature.user.screenshotCensoring.ObserveScreenshotCensoringConfigUseCase
import com.wire.kalium.logic.feature.user.screenshotCensoring.PersistScreenshotCensoringConfigUseCase
import com.wire.kalium.logic.feature.user.webSocketStatus.GetPersistentWebSocketStatus
import com.wire.kalium.logic.feature.user.webSocketStatus.PersistPersistentWebSocketConnectionStatusUseCase
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.sync.AvsSyncStateReporter
import com.wire.kalium.logic.sync.AvsSyncStateReporterImpl
import com.wire.kalium.logic.sync.ObserveSyncStateUseCase
import com.wire.kalium.logic.sync.SendPendingMessagesUseCase
import com.wire.kalium.logic.sync.SyncExecutor
import com.wire.kalium.logic.sync.SyncSuspension
import com.wire.kalium.logic.sync.SyncShutdownCoordinator
import com.wire.kalium.logic.sync.SyncStateObserver
import com.wire.kalium.logic.sync.UserSessionWorkScheduler
import com.wire.kalium.logic.sync.periodic.MeetingOccurrencesSyncWorker
import com.wire.kalium.logic.sync.periodic.UserConfigSyncWorker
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
import com.wire.kalium.util.KaliumDispatcherImpl
import com.wire.kalium.work.LongWorkScope
import dev.zacsweers.metro.createGraphFactory
import io.ktor.client.HttpClient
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
    globalDatabaseBuilder: GlobalDatabaseBuilder,
    internal val globalPreferences: GlobalPrefProvider,
    authenticationScopeProvider: AuthenticationScopeProvider,
    internal val rootPathsProvider: RootPathsProvider,
    dataStoragePaths: DataStoragePaths,
    internal val kaliumConfigs: KaliumConfigs,
    userSessionScopeProvider: UserSessionScopeProvider,
    userStorageProvider: UserStorageProvider,
    userAuthenticatedNetworkProvider: UserAuthenticatedNetworkProvider,
    clientConfig: ClientConfig,
    platformUserStorageProperties: PlatformUserStorageProperties,
    networkStateObserver: NetworkStateObserver,
    logoutCallback: LogoutCallback,
    syncShutdownCoordinator: SyncShutdownCoordinator,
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
            userSessionScopeProvider = userSessionScopeProvider,
            logoutCallback = logoutCallback,
            resourceAccess = resourceAccess,
            coreCryptoCentralFactory = CoreCryptoCentralFactory(coreCryptoCentralFactory),
        ),
        object : UnmigratedAccountParts {
            override val callManager get() = this@UserSessionScope.callManager.value
            override val workScheduler get() = userSessionWorkScheduler
            override val cells get() = this@UserSessionScope.cells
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

    internal val pushTokenRepository: PushTokenRepository get() = graph.pushTokenRepository

    public val fetchConversationUseCase: FetchConversationUseCase get() = graph.fetchConversationUseCase

    public val multiPlatformBackup: MultiPlatformBackupScope
        get() = MultiPlatformBackupScope(
            selfUserId = userId,
            backupRepository = backupRepository,
            userRepository = graph.userRepository,
            kaliumFileSystem = kaliumFileSystem,
            refreshConversationsWithoutMetadata = graph.refreshConversationsWithoutMetadata,
            userSessionScope = this,
            waitUntilSyncLive = syncStateObserver.value::waitUntilLive,
        )

    internal val clientRepository: ClientRepository get() = graph.clientRepository
    internal val clientIdProvider: CurrentClientIdProvider get() = graph.clientIdProvider
    internal val userRepository: UserRepository get() = graph.userRepository

    @Deprecated("Use syncStateObserver instead", ReplaceWith("syncStateObserver"))
    public val syncManager: SyncStateObserver
        get() = syncStateObserver.value

    internal val syncStateObserver: Lazy<SyncStateObserver> get() = graph.syncStateObserver

    public val syncExecutor: SyncExecutor get() = graph.syncExecutor

    public fun setIncrementalSyncUnprocessedEventsBatchLimit(limit: Int?) {
        eventRepository.setUnprocessedEventsBatchLimit(limit)
    }

    public val recoverMLSConversationsForUser: RecoverMLSConversationsForUserUseCase get() = graph.recoverMLSConversationsForUser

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
        get() = graph.observeAnalyticsTrackingIdentifierStatus

    public val setNewUserTrackingIdentifier: SetNewUserTrackingIdentifierUseCase get() = graph.setNewUserTrackingIdentifier

    public val getCurrentAnalyticsTrackingIdentifier: GetCurrentAnalyticsTrackingIdentifierUseCase
        get() = graph.getCurrentAnalyticsTrackingIdentifier

    public val analyticsIdentifierManager: AnalyticsIdentifierManager get() = graph.analyticsIdentifierManager

    public suspend fun observeIfE2EIRequiredDuringLogin(): Flow<Boolean?> = clientRepository.observeIsClientRegistrationBlockedByE2EI()

    public val observeLegalHoldForSelfUser: ObserveLegalHoldStateForSelfUserUseCase get() = graph.observeLegalHoldForSelfUser

    public val observeLegalHoldChangeNotifiedForSelf: ObserveLegalHoldChangeNotifiedForSelfUseCase
        get() = graph.observeLegalHoldChangeNotifiedForSelf

    public val markLegalHoldChangeAsNotifiedForSelf: MarkLegalHoldChangeAsNotifiedForSelfUseCase
        get() = graph.markLegalHoldChangeAsNotifiedForSelf

    public val observeLegalHoldRequest: ObserveLegalHoldRequestUseCase get() = graph.observeLegalHoldRequest

    public val approveLegalHoldRequest: ApproveLegalHoldRequestUseCase get() = graph.approveLegalHoldRequest

    internal val userConfigSyncWorker: UserConfigSyncWorker get() = graph.userConfigSyncWorker

    public val sendPendingMessages: SendPendingMessagesUseCase get() = graph.sendPendingMessages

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

    public val client: ClientScope = ClientScope(graph)

    public val conversations: ConversationScope = ConversationScope(graph)

    public val channels: ChannelsScope = ChannelsScope(graph)

    @DebugKaliumApi("Debug-only scope for developer tooling, QA, and profiling APIs.")
    public val debug: DebugScope = DebugScope(graph)

    public val messages: MessageScope = MessageScope(graph)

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

    public val users: UserScope = UserScope(graph)

    public val search: SearchScope = SearchScope(graph)

    public val logout: LogoutUseCase get() = graph.logout
    public val persistPersistentWebSocketConnectionStatus: PersistPersistentWebSocketConnectionStatusUseCase
        get() = graph.persistPersistentWebSocketConnectionStatus

    public val getPersistentWebSocketStatus: GetPersistentWebSocketStatus get() = graph.getPersistentWebSocketStatus

    public val isFileSharingEnabled: IsFileSharingEnabledUseCase get() = graph.isFileSharingEnabled

    public val isPreventAdminlessGroupsEnabled: IsPreventAdminlessGroupsEnabledUseCase get() = graph.isPreventAdminlessGroupsEnabled

    public val isMeetingsEnabled: IsMeetingsEnabledUseCase get() = graph.isMeetingsEnabled

    public val observeIsMeetingsEnabled: ObserveIsMeetingsEnabledUseCase get() = graph.observeIsMeetingsEnabled

    public val observeFileSharingStatus: ObserveFileSharingStatusUseCase get() = graph.observeFileSharingStatus

    public val observeShouldNotifyForRevokedCertificate: ObserveShouldNotifyForRevokedCertificateUseCase
        get() = graph.observeShouldNotifyForRevokedCertificate

    public val markNotifyForRevokedCertificateAsNotified: MarkNotifyForRevokedCertificateAsNotifiedUseCase
        get() = graph.markNotifyForRevokedCertificateAsNotified

    public val markGuestLinkFeatureFlagAsNotChanged: MarkGuestLinkFeatureFlagAsNotChangedUseCase
        get() = graph.markGuestLinkFeatureFlagAsNotChanged

    public val appLockTeamFeatureConfigObserver: AppLockTeamFeatureConfigObserver get() = graph.appLockTeamFeatureConfigObserver

    public val markTeamAppLockStatusAsNotified: MarkTeamAppLockStatusAsNotifiedUseCase get() = graph.markTeamAppLockStatusAsNotified

    public val markSelfDeletingMessagesAsNotified: MarkSelfDeletionStatusAsNotifiedUseCase get() = graph.markSelfDeletingMessagesAsNotified

    public val observeSelfDeletingMessages: ObserveSelfDeletionTimerSettingsForConversationUseCase
        get() = graph.observeSelfDeletingMessages

    public val observeTeamSettingsSelfDeletionStatus: ObserveTeamSettingsSelfDeletingStatusUseCase
        get() = graph.observeTeamSettingsSelfDeletionStatus

    public val persistNewSelfDeletionStatus: PersistNewSelfDeletionTimerUseCase get() = graph.persistNewSelfDeletionStatus

    public val observeGuestRoomLinkFeatureFlag: ObserveGuestRoomLinkFeatureFlagUseCase get() = graph.observeGuestRoomLinkFeatureFlag

    public val markFileSharingStatusAsNotified: MarkFileSharingChangeAsNotifiedUseCase get() = graph.markFileSharingStatusAsNotified

    public val isMLSEnabled: IsMLSEnabledUseCase get() = graph.isMLSEnabled

    public val isE2EIEnabled: IsE2EIEnabledUseCase get() = graph.isE2EIEnabled

    public val getDefaultProtocol: GetDefaultProtocolUseCase get() = graph.getDefaultProtocol

    public val observeE2EIRequired: ObserveE2EIRequiredUseCase get() = graph.observeE2EIRequired
    public val markE2EIRequiredAsNotified: MarkEnablingE2EIAsNotifiedUseCase get() = graph.markE2EIRequiredAsNotified

    public val team: TeamScope = TeamScope(graph)

    public val service: ServiceScope = ServiceScope(graph)

    public val apps: AppScope = AppScope(graph)

    /** Resume NSE-committed signaling using this session's existing full calling engine. */
    public suspend fun resumePendingCallSignals(): Unit = callManager.value.replayPendingSignals()

    /** Prioritize the exact delivered Apple call, preserving all signaling in its conversation. */
    public suspend fun resumeIncomingCallSignals(callId: String): Unit = callManager.value.replayIncomingCallSignals(callId)

    /** Apple alert claims using this session's existing account owner; the host must retain the session. */
    public val notificationAlerts: UnnotifiedMessageAlerts get() = graph.notificationAlerts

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
        get() = graph.observeSecurityClassificationLabel

    public val getOtherUserSecurityClassificationLabel: ObserveOtherUserSecurityClassificationLabelUseCase
        get() = graph.getOtherUserSecurityClassificationLabel

    public val persistScreenshotCensoringConfig: PersistScreenshotCensoringConfigUseCase get() = graph.persistScreenshotCensoringConfig

    public val observeScreenshotCensoringConfig: ObserveScreenshotCensoringConfigUseCase get() = graph.observeScreenshotCensoringConfig

    public val fetchConversationMLSVerificationStatus: FetchConversationMLSVerificationStatusUseCase
        get() = graph.fetchConversationMLSVerificationStatus

    public val kaliumFileSystem: KaliumFileSystem get() = graph.kaliumFileSystem

    public val checkCrlRevocationList: CheckCrlRevocationListUseCase get() = graph.checkCrlRevocationList

    private val createAndPersistRecentlyEndedCallMetadata: CreateAndPersistRecentlyEndedCallMetadataUseCase
        get() = CreateAndPersistRecentlyEndedCallMetadataUseCaseImpl(
            callRepository = graph.callRepository,
            conversationRepository = graph.conversationRepository,
            selfTeamIdProvider = graph.selfTeamIdProvider
        )

    public val migrateFromPersonalToTeam: MigrateFromPersonalToTeamUseCase get() = graph.migrateFromPersonalToTeam

    internal val getProxyCredentials: GetProxyCredentialsUseCase get() = graph.getProxyCredentials

    public val getTeamUrlUseCase: GetTeamUrlUseCase get() = graph.getTeamUrlUseCase

    public val getAnalyticsContactsData: GetAnalyticsContactsDataUseCase get() = graph.getAnalyticsContactsData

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

    public val migrateConversationToMLS: MigrateConversationToMLSUseCase get() = graph.migrateConversationToMLS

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
            refreshUsersWithoutMetadata = graph.refreshUsersWithoutMetadata,
            joinExistingMLSConversation = graph.joinExistingMLSConversationUseCase,
            leaveConversation = graph.leaveConversation,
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
                graph.apiMigrationManager.performMigrations()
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
            graph.pushTokenUpdater.monitorTokenChanges()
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
            graph.observeE2EIConversationsVerificationStatuses()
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
