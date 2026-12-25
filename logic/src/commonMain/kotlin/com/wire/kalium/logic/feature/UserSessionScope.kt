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
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.client.MLSClientProvider
import com.wire.kalium.logic.data.client.ProteusClientProvider
import com.wire.kalium.logic.data.conversation.FetchConversationUseCase
import com.wire.kalium.logic.data.conversation.resetMLSConversation.ResetMLSConversationUseCase
import com.wire.kalium.logic.data.e2ei.E2EIRepository
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.FederatedIdMapper
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.mlspublickeys.MLSPublicKeysRepository
import com.wire.kalium.logic.data.notification.PushTokenRepository
import com.wire.kalium.logic.data.sync.SlowSyncStatus
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.di.RootPathsProvider
import com.wire.kalium.logic.di.account.AccountGraph
import com.wire.kalium.logic.di.account.AccountInputs
import com.wire.kalium.logic.di.account.PlatformScopes
import com.wire.kalium.logic.feature.analytics.AnalyticsIdentifierManager
import com.wire.kalium.logic.feature.analytics.GetAnalyticsContactsDataUseCase
import com.wire.kalium.logic.feature.analytics.GetCurrentAnalyticsTrackingIdentifierUseCase
import com.wire.kalium.logic.feature.analytics.ObserveAnalyticsTrackingIdentifierStatusUseCase
import com.wire.kalium.logic.feature.analytics.SetNewUserTrackingIdentifierUseCase
import com.wire.kalium.logic.feature.app.AppScope
import com.wire.kalium.logic.feature.applock.AppLockTeamFeatureConfigObserver
import com.wire.kalium.logic.feature.applock.MarkTeamAppLockStatusAsNotifiedUseCase
import com.wire.kalium.logic.feature.auth.AuthenticationScope
import com.wire.kalium.logic.feature.auth.LogoutUseCase
import com.wire.kalium.logic.feature.backup.MultiPlatformBackupScope
import com.wire.kalium.logic.feature.call.CallsScope
import com.wire.kalium.logic.feature.call.GlobalCallManager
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
import com.wire.kalium.logic.runtime.AccountRuntime
import com.wire.kalium.logic.sync.ObserveSyncStateUseCase
import com.wire.kalium.logic.sync.SendPendingMessagesUseCase
import com.wire.kalium.logic.sync.SyncExecutor
import com.wire.kalium.logic.sync.SyncStateObserver
import com.wire.kalium.logic.sync.periodic.MeetingOccurrencesSyncWorker
import com.wire.kalium.logic.sync.periodic.UserConfigSyncWorker
import com.wire.kalium.logic.sync.receiver.asset.AudioNormalizedLoudnessWorkerImpl
import com.wire.kalium.logic.sync.receiving.CallPresentationRecord
import com.wire.kalium.logic.sync.receiving.UnnotifiedMessageAlerts
import com.wire.kalium.persistence.dao.message.NotificationMessageKey
import com.wire.kalium.userstorage.di.UserStorage
import com.wire.kalium.util.DebugKaliumApi
import com.wire.kalium.work.LongWorkScope
import dev.zacsweers.metro.createGraphFactory
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlin.coroutines.CoroutineContext

/** One logged in account: what the app can do with it. The objects behind it come from [AccountGraph]. */
public class UserSessionScope internal constructor(inputs: AccountInputs) : CoroutineScope {
    override val coroutineContext: CoroutineContext = SupervisorJob()

    private val graph: AccountGraph = createGraphFactory<AccountGraph.Factory>().create(inputs, coroutineScope = this)

    internal val userId: UserId = inputs.userId
    internal val kaliumConfigs: KaliumConfigs = inputs.kaliumConfigs
    internal val rootPathsProvider: RootPathsProvider = inputs.rootPathsProvider
    internal val globalCallManager: GlobalCallManager = inputs.globalCallManager

    /** Starts, stops and closes this account, for the session provider. */
    internal val runtime: AccountRuntime get() = graph.runtime

    /** Opened first: an account that cannot start fails with only its database open. */
    internal val userStorage: UserStorage = graph.userStorage

    public val qualifiedIdMapper: QualifiedIdMapper get() = graph.qualifiedIdMapper

    public val federatedIdMapper: FederatedIdMapper get() = graph.federatedIdMapper

    internal val cellsClient: HttpClient
        get() = graph.authenticatedNetworkContainer.cellsHttpClient

    public val authenticationScope: AuthenticationScope get() = graph.authenticationScope

    internal val userConfigRepository: UserConfigRepository get() = graph.userConfigRepository

    internal val proteusClientProvider: ProteusClientProvider get() = graph.proteusClientProvider

    internal val mlsClientProvider: MLSClientProvider get() = graph.mlsClientProvider

    internal val mlsPublicKeysRepository: MLSPublicKeysRepository get() = graph.mlsPublicKeysRepository

    internal val e2eiRepository: E2EIRepository get() = graph.e2eiRepository

    public val fetchConversationUseCase: FetchConversationUseCase get() = graph.fetchConversationUseCase

    public val multiPlatformBackup: MultiPlatformBackupScope = MultiPlatformBackupScope(graph)

    internal val pushTokenRepository: PushTokenRepository get() = graph.pushTokenRepository
    internal val clientRepository: ClientRepository get() = graph.clientRepository
    internal val clientIdProvider: CurrentClientIdProvider get() = graph.clientIdProvider
    internal val syncStateObserver: SyncStateObserver get() = graph.syncStateObserver

    @Deprecated("Use syncStateObserver instead", ReplaceWith("syncStateObserver"))
    public val syncManager: SyncStateObserver
        get() = syncStateObserver

    public val syncExecutor: SyncExecutor get() = graph.syncExecutor

    public fun setIncrementalSyncUnprocessedEventsBatchLimit(limit: Int?) {
        graph.eventRepository.setUnprocessedEventsBatchLimit(limit)
    }

    public val recoverMLSConversationsForUser: RecoverMLSConversationsForUserUseCase get() = graph.recoverMLSConversationsForUser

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

    internal val audioNormalizedLoudnessWorkerFactory: AudioNormalizedLoudnessWorkerImpl.Factory
        get() = graph.audioNormalizedLoudnessWorkerFactory

    internal val platformScopes: PlatformScopes get() = graph.platformScopes

    /** Read-only progress of the current slow-sync attempt. */
    public val slowSyncStatus: StateFlow<SlowSyncStatus>
        get() = graph.slowSyncRepository.slowSyncStatus

    public val observeSyncState: ObserveSyncStateUseCase get() = graph.observeSyncState

    public val client: ClientScope = ClientScope(graph)

    public val conversations: ConversationScope = ConversationScope(graph)

    public val channels: ChannelsScope = ChannelsScope(graph)

    @DebugKaliumApi("Debug-only scope for developer tooling, QA, and profiling APIs.")
    public val debug: DebugScope = DebugScope(graph)

    public val messages: MessageScope = MessageScope(graph)

    public val giphy: GiphyScope = GiphyScope(graph)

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
    public suspend fun resumePendingCallSignals(): Unit = graph.callManager.replayPendingSignals()

    /** Prioritize the exact delivered Apple call, preserving all signaling in its conversation. */
    public suspend fun resumeIncomingCallSignals(callId: String): Unit = graph.callManager.replayIncomingCallSignals(callId)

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

    public fun observeCallPresentations(): Flow<List<CallPresentationRecord>> = graph.callSignalJournal.observePresentations()

    public suspend fun callPresentations(): List<CallPresentationRecord> = graph.callSignalJournal.presentations()

    public val calls: CallsScope = CallsScope(graph)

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

    public val migrateFromPersonalToTeam: MigrateFromPersonalToTeamUseCase get() = graph.migrateFromPersonalToTeam

    internal val getProxyCredentials: GetProxyCredentialsUseCase get() = graph.getProxyCredentials

    public val getTeamUrlUseCase: GetTeamUrlUseCase get() = graph.getTeamUrlUseCase

    public val getAnalyticsContactsData: GetAnalyticsContactsDataUseCase get() = graph.getAnalyticsContactsData

    public val cells: CellsScope get() = graph.cells.value

    public val isCellsInitialized: Boolean get() = graph.cells.isInitialized()

    public val resetMlsConversation: ResetMLSConversationUseCase get() = graph.resetMlsConversation

    public val migrateConversationToMLS: MigrateConversationToMLSUseCase get() = graph.migrateConversationToMLS

    public val longWork: LongWorkScope get() = graph.longWork

    public val meetings: MeetingScope = MeetingScope(graph)

    public val syncMeetingsUseCase: SyncMeetingsUseCase get() = graph.syncMeetings

    // Last, because the work it starts may use this scope.
    init {
        runtime.start()
    }
}

internal fun interface CachedClientIdClearer {
    operator fun invoke()
}
