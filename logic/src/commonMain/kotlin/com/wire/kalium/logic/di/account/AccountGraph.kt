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

import com.wire.kalium.cells.CellsScope
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logic.cache.CachedSelfTeamIdProvider
import com.wire.kalium.logic.cache.SelfConversationIdProvider
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.asset.AssetRepository
import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.call.mapper.CallMapper
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.client.IsClientAsyncNotificationsCapableProvider
import com.wire.kalium.logic.data.client.MLSClientProvider
import com.wire.kalium.logic.data.client.ProteusClientProvider
import com.wire.kalium.logic.data.client.X509CredentialAcquisitionConfigProvider
import com.wire.kalium.logic.data.conversation.ConversationMetaDataRepository
import com.wire.kalium.logic.data.conversation.EpochChangesObserver
import com.wire.kalium.logic.data.conversation.FetchConversationUseCase
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.conversation.TypingIndicatorIncomingRepository
import com.wire.kalium.logic.data.conversation.folders.ConversationFolderRepository
import com.wire.kalium.logic.data.conversation.resetMLSConversation.ResetMLSConversationUseCase
import com.wire.kalium.logic.data.e2ei.E2EIRepository
import com.wire.kalium.logic.data.event.EventRepository
import com.wire.kalium.logic.data.id.FederatedIdMapper
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.meeting.MeetingRepository
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.data.mlspublickeys.MLSPublicKeysRepository
import com.wire.kalium.logic.data.notification.NotificationEventsManager
import com.wire.kalium.logic.data.notification.PushTokenRepository
import com.wire.kalium.logic.data.sync.IncrementalSyncRepository
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.PlatformScopes
import com.wire.kalium.logic.feature.analytics.AnalyticsIdentifierManager
import com.wire.kalium.logic.feature.analytics.GetAnalyticsContactsDataUseCase
import com.wire.kalium.logic.feature.analytics.GetCurrentAnalyticsTrackingIdentifierUseCase
import com.wire.kalium.logic.feature.analytics.ObserveAnalyticsTrackingIdentifierStatusUseCase
import com.wire.kalium.logic.feature.analytics.SetNewUserTrackingIdentifierUseCase
import com.wire.kalium.logic.feature.app.AppAccessors
import com.wire.kalium.logic.feature.applock.AppLockTeamFeatureConfigObserver
import com.wire.kalium.logic.feature.applock.MarkTeamAppLockStatusAsNotifiedUseCase
import com.wire.kalium.logic.feature.asset.ValidateAssetFileTypeUseCase
import com.wire.kalium.logic.feature.auth.AuthenticationScope
import com.wire.kalium.logic.feature.auth.LogoutUseCase
import com.wire.kalium.logic.feature.backup.MultiPlatformBackupAccessors
import com.wire.kalium.logic.feature.call.CallBackgroundManager
import com.wire.kalium.logic.feature.call.CallManager
import com.wire.kalium.logic.feature.call.CallsAccessors
import com.wire.kalium.logic.feature.channels.ChannelsAccessors
import com.wire.kalium.logic.feature.client.ClientAccessors
import com.wire.kalium.logic.feature.connection.ConnectionAccessors
import com.wire.kalium.logic.feature.conversation.ConversationAccessors
import com.wire.kalium.logic.feature.conversation.ConversationsRecoveryManager
import com.wire.kalium.logic.feature.conversation.JoinPendingMLSConversationsManager
import com.wire.kalium.logic.feature.conversation.MLSConversationsRecoveryManager
import com.wire.kalium.logic.feature.conversation.MLSFaultyKeysConversationsRepairUseCase
import com.wire.kalium.logic.feature.conversation.MigrateConversationToMLSUseCase
import com.wire.kalium.logic.feature.conversation.ObserveOtherUserSecurityClassificationLabelUseCase
import com.wire.kalium.logic.feature.conversation.ObserveSecurityClassificationLabelUseCase
import com.wire.kalium.logic.feature.conversation.RecoverMLSConversationsForUserUseCase
import com.wire.kalium.logic.feature.conversation.TypingIndicatorSyncManager
import com.wire.kalium.logic.feature.conversation.delete.DeleteConversationUseCase
import com.wire.kalium.logic.feature.conversation.mls.PendingOneOnOneResolutionRunner
import com.wire.kalium.logic.feature.debug.DebugAccessors
import com.wire.kalium.logic.feature.e2ei.CheckCrlRevocationListUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.FetchConversationMLSVerificationStatusUseCase
import com.wire.kalium.logic.feature.e2ei.usecase.ObserveE2EIConversationsVerificationStatusesUseCase
import com.wire.kalium.logic.feature.giphy.GiphyAccessors
import com.wire.kalium.logic.feature.keypackage.KeyPackageManager
import com.wire.kalium.logic.feature.legalhold.ApproveLegalHoldRequestUseCase
import com.wire.kalium.logic.feature.legalhold.MarkLegalHoldChangeAsNotifiedForSelfUseCase
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldChangeNotifiedForSelfUseCase
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldRequestUseCase
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldStateForSelfUserUseCase
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldStateForUserUseCase
import com.wire.kalium.logic.feature.meeting.MeetingAccessors
import com.wire.kalium.logic.feature.meeting.SyncMeetingsUseCase
import com.wire.kalium.logic.feature.message.MessageAccessors
import com.wire.kalium.logic.feature.message.PendingProposalScheduler
import com.wire.kalium.logic.feature.message.confirmation.ConfirmationDeliveryHandler
import com.wire.kalium.logic.feature.message.ephemeral.EphemeralMessageDeletionHandler
import com.wire.kalium.logic.feature.notificationToken.PushTokenUpdater
import com.wire.kalium.logic.feature.search.SearchAccessors
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveSelfDeletionTimerSettingsForConversationUseCase
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveTeamSettingsSelfDeletingStatusUseCase
import com.wire.kalium.logic.feature.selfDeletingMessages.PersistNewSelfDeletionTimerUseCase
import com.wire.kalium.logic.feature.server.GetTeamUrlUseCase
import com.wire.kalium.logic.feature.service.ServiceAccessors
import com.wire.kalium.logic.feature.session.GetProxyCredentialsUseCase
import com.wire.kalium.logic.feature.team.TeamAccessors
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
import com.wire.kalium.logic.feature.user.UserAccessors
import com.wire.kalium.logic.feature.user.e2ei.MarkNotifyForRevokedCertificateAsNotifiedUseCase
import com.wire.kalium.logic.feature.user.e2ei.ObserveShouldNotifyForRevokedCertificateUseCase
import com.wire.kalium.logic.feature.user.guestroomlink.MarkGuestLinkFeatureFlagAsNotChangedUseCase
import com.wire.kalium.logic.feature.user.guestroomlink.ObserveGuestRoomLinkFeatureFlagUseCase
import com.wire.kalium.logic.feature.user.migration.MigrateFromPersonalToTeamUseCase
import com.wire.kalium.logic.feature.user.screenshotCensoring.ObserveScreenshotCensoringConfigUseCase
import com.wire.kalium.logic.feature.user.screenshotCensoring.PersistScreenshotCensoringConfigUseCase
import com.wire.kalium.logic.feature.user.webSocketStatus.GetPersistentWebSocketStatus
import com.wire.kalium.logic.feature.user.webSocketStatus.PersistPersistentWebSocketConnectionStatusUseCase
import com.wire.kalium.logic.network.ApiMigrationManager
import com.wire.kalium.logic.sync.AvsSyncStateReporter
import com.wire.kalium.logic.sync.ObserveSyncStateUseCase
import com.wire.kalium.logic.sync.SendPendingMessagesUseCase
import com.wire.kalium.logic.sync.SyncExecutorImpl
import com.wire.kalium.logic.sync.SyncStateObserver
import com.wire.kalium.logic.sync.SyncStateObserverImpl
import com.wire.kalium.logic.sync.UserSessionWorkScheduler
import com.wire.kalium.logic.sync.deferred.MainAppPendingDeliveryWorker
import com.wire.kalium.logic.sync.incremental.EventProcessor
import com.wire.kalium.logic.sync.local.LocalEventManager
import com.wire.kalium.logic.sync.periodic.MeetingOccurrencesSyncWorker
import com.wire.kalium.logic.sync.periodic.UserConfigSyncWorker
import com.wire.kalium.logic.sync.receiver.asset.AudioNormalizedLoudnessWorkerImpl
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldHandler
import com.wire.kalium.logic.sync.receiving.CallSignalJournal
import com.wire.kalium.logic.sync.receiving.UnnotifiedMessageAlerts
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.network.networkContainer.AuthenticatedNetworkContainer
import com.wire.kalium.network.session.SessionManager
import com.wire.kalium.userstorage.di.UserStorage
import com.wire.kalium.util.DelicateKaliumApi
import com.wire.kalium.util.InternalKaliumApi
import com.wire.kalium.work.LongWorkScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Includes

/**
 * Builds the objects of one account. Objects are created on first use, so creating the graph starts nothing.
 */
@OptIn(DelicateKaliumApi::class, InternalKaliumApi::class)
@DependencyGraph(
    AccountScope::class,
    bindingContainers = [
        IdentityBindings::class,
        MapperBindings::class,
        StorageBindings::class,
        NetworkBindings::class,
        CryptoBindings::class,
        UserBindings::class,
        LegalHoldBindings::class,
        ConversationBindings::class,
        MessageBindings::class,
        IncomingMessageBindings::class,
        EventBindings::class,
        FeatureConfigBindings::class,
        MlsBindings::class,
        SyncBindings::class,
        CallingBindings::class,
        CallUseCaseBindings::class,
        MeetingBindings::class,
        GiphyBindings::class,
        BackupBindings::class,
        CellsBindings::class,
        ConnectionBindings::class,
        ConversationUseCaseBindings::class,
        ConversationFolderBindings::class,
        MessageUseCaseBindings::class,
        AssetMessageBindings::class,
        UserUseCaseBindings::class,
        E2EIBindings::class,
        ClientBindings::class,
        TeamBindings::class,
        SearchBindings::class,
        FeatureFlagBindings::class,
        AnalyticsBindings::class,
        SessionBindings::class,
        PagingBindings::class,
        DebugBindings::class,
    ],
)
internal interface AccountGraph :
    ConnectionAccessors,
    ConversationAccessors,
    ChannelsAccessors,
    MessageAccessors,
    UserAccessors,
    ClientAccessors,
    TeamAccessors,
    ServiceAccessors,
    AppAccessors,
    SearchAccessors,
    CallsAccessors,
    MeetingAccessors,
    GiphyAccessors,
    MultiPlatformBackupAccessors,
    DebugAccessors {
    val userStorage: UserStorage
    val sessionManager: SessionManager
    val authenticatedNetworkContainer: AuthenticatedNetworkContainer
    val authenticationScope: AuthenticationScope
    val kaliumFileSystem: KaliumFileSystem
    val logger: KaliumLogger

    val selfTeamIdProvider: CachedSelfTeamIdProvider
    val selfConversationIdProvider: SelfConversationIdProvider
    val qualifiedIdMapper: QualifiedIdMapper
    val federatedIdMapper: FederatedIdMapper
    val callMapper: CallMapper

    val proteusClientProvider: ProteusClientProvider
    val mlsClientProvider: MLSClientProvider
    val epochChangesObserver: EpochChangesObserver
    val mlsPublicKeysRepository: MLSPublicKeysRepository
    val x509CredentialAcquisitionConfigProvider: X509CredentialAcquisitionConfigProvider
    val e2eiRepository: E2EIRepository
    val isMLSEnabled: IsMLSEnabledUseCase
    val isE2EIEnabled: IsE2EIEnabledUseCase
    val keyPackageManager: KeyPackageManager
    val pendingProposalScheduler: PendingProposalScheduler
    val mlsConversationsRecoveryManager: MLSConversationsRecoveryManager
    val joinPendingMLSConversationsManager: JoinPendingMLSConversationsManager
    val repairFaultyKeysConversations: MLSFaultyKeysConversationsRepairUseCase
    val pendingOneOnOneResolutions: PendingOneOnOneResolutionRunner

    val userRepository: UserRepository
    val userConfigRepository: UserConfigRepository
    val clientRepository: ClientRepository
    val legalHoldHandler: LegalHoldHandler
    val observeLegalHoldStateForUser: ObserveLegalHoldStateForUserUseCase

    val conversationMetaDataRepository: ConversationMetaDataRepository
    val conversationFolderRepository: ConversationFolderRepository
    val mlsConversationRepository: MLSConversationRepository
    val fetchConversationUseCase: FetchConversationUseCase
    val joinExistingMLSConversationUseCase: JoinExistingMLSConversationUseCase
    val resetMlsConversation: ResetMLSConversationUseCase
    val deleteConversationUseCase: DeleteConversationUseCase
    val typingIndicatorIncomingRepository: TypingIndicatorIncomingRepository
    val typingIndicatorSyncManager: TypingIndicatorSyncManager
    val meetingRepository: MeetingRepository
    val isMeetingsEnabled: IsMeetingsEnabledUseCase

    val messageRepository: MessageRepository
    val notificationEventsManager: NotificationEventsManager
    val messageSender: MessageSender
    val ephemeralMessageDeletionHandler: EphemeralMessageDeletionHandler
    val confirmationDeliveryHandler: ConfirmationDeliveryHandler
    val pendingDeliveryWorker: MainAppPendingDeliveryWorker
    val observeSelfDeletingMessages: ObserveSelfDeletionTimerSettingsForConversationUseCase
    val validateAssetFileType: ValidateAssetFileTypeUseCase
    val assetRepository: AssetRepository

    val slowSyncRepository: SlowSyncRepository
    val incrementalSyncRepository: IncrementalSyncRepository
    val syncStateObserver: Lazy<SyncStateObserver>
    val syncStateObserverWork: SyncStateObserverImpl
    val observeSyncState: ObserveSyncStateUseCase
    val syncExecutor: SyncExecutorImpl
    val eventRepository: EventRepository
    val eventProcessor: EventProcessor
    val localEventManager: LocalEventManager
    val isClientAsyncNotificationsCapableProvider: IsClientAsyncNotificationsCapableProvider
    val conversationsRecoveryManager: ConversationsRecoveryManager
    val syncMeetings: SyncMeetingsUseCase
    val userConfigSyncWorker: UserConfigSyncWorker
    val meetingOccurrencesSyncWorker: MeetingOccurrencesSyncWorker

    val workScheduler: UserSessionWorkScheduler
    val longWork: LongWorkScope
    val cells: Lazy<CellsScope>
    val audioNormalizedLoudnessWorkerFactory: AudioNormalizedLoudnessWorkerImpl.Factory
    val platformScopes: PlatformScopes

    val callRepository: CallRepository
    val callManager: Lazy<CallManager>
    val callSignalJournal: CallSignalJournal
    val callBackgroundManager: CallBackgroundManager
    val avsSyncStateReporter: AvsSyncStateReporter

    val recoverMLSConversationsForUser: RecoverMLSConversationsForUserUseCase
    val observeAnalyticsTrackingIdentifierStatus: ObserveAnalyticsTrackingIdentifierStatusUseCase
    val setNewUserTrackingIdentifier: SetNewUserTrackingIdentifierUseCase
    val getCurrentAnalyticsTrackingIdentifier: GetCurrentAnalyticsTrackingIdentifierUseCase
    val analyticsIdentifierManager: AnalyticsIdentifierManager
    val observeLegalHoldForSelfUser: ObserveLegalHoldStateForSelfUserUseCase
    val observeLegalHoldChangeNotifiedForSelf: ObserveLegalHoldChangeNotifiedForSelfUseCase
    val markLegalHoldChangeAsNotifiedForSelf: MarkLegalHoldChangeAsNotifiedForSelfUseCase
    val observeLegalHoldRequest: ObserveLegalHoldRequestUseCase
    val approveLegalHoldRequest: ApproveLegalHoldRequestUseCase
    val sendPendingMessages: SendPendingMessagesUseCase
    val logout: LogoutUseCase
    val persistPersistentWebSocketConnectionStatus: PersistPersistentWebSocketConnectionStatusUseCase
    val getPersistentWebSocketStatus: GetPersistentWebSocketStatus
    val isFileSharingEnabled: IsFileSharingEnabledUseCase
    val isPreventAdminlessGroupsEnabled: IsPreventAdminlessGroupsEnabledUseCase
    val observeIsMeetingsEnabled: ObserveIsMeetingsEnabledUseCase
    val observeFileSharingStatus: ObserveFileSharingStatusUseCase
    val observeShouldNotifyForRevokedCertificate: ObserveShouldNotifyForRevokedCertificateUseCase
    val markNotifyForRevokedCertificateAsNotified: MarkNotifyForRevokedCertificateAsNotifiedUseCase
    val markGuestLinkFeatureFlagAsNotChanged: MarkGuestLinkFeatureFlagAsNotChangedUseCase
    val appLockTeamFeatureConfigObserver: AppLockTeamFeatureConfigObserver
    val markTeamAppLockStatusAsNotified: MarkTeamAppLockStatusAsNotifiedUseCase
    val markSelfDeletingMessagesAsNotified: MarkSelfDeletionStatusAsNotifiedUseCase
    val observeTeamSettingsSelfDeletionStatus: ObserveTeamSettingsSelfDeletingStatusUseCase
    val persistNewSelfDeletionStatus: PersistNewSelfDeletionTimerUseCase
    val observeGuestRoomLinkFeatureFlag: ObserveGuestRoomLinkFeatureFlagUseCase
    val markFileSharingStatusAsNotified: MarkFileSharingChangeAsNotifiedUseCase
    val getDefaultProtocol: GetDefaultProtocolUseCase
    val observeE2EIRequired: ObserveE2EIRequiredUseCase
    val markE2EIRequiredAsNotified: MarkEnablingE2EIAsNotifiedUseCase
    val observeSecurityClassificationLabel: ObserveSecurityClassificationLabelUseCase
    val getOtherUserSecurityClassificationLabel: ObserveOtherUserSecurityClassificationLabelUseCase
    val persistScreenshotCensoringConfig: PersistScreenshotCensoringConfigUseCase
    val observeScreenshotCensoringConfig: ObserveScreenshotCensoringConfigUseCase
    val fetchConversationMLSVerificationStatus: FetchConversationMLSVerificationStatusUseCase
    val checkCrlRevocationList: CheckCrlRevocationListUseCase
    val migrateFromPersonalToTeam: MigrateFromPersonalToTeamUseCase
    val getProxyCredentials: GetProxyCredentialsUseCase
    val getTeamUrlUseCase: GetTeamUrlUseCase
    val getAnalyticsContactsData: GetAnalyticsContactsDataUseCase
    val notificationAlerts: UnnotifiedMessageAlerts
    val pushTokenRepository: PushTokenRepository
    val migrateConversationToMLS: MigrateConversationToMLSUseCase
    val pushTokenUpdater: PushTokenUpdater
    val apiMigrationManager: ApiMigrationManager
    val observeE2EIConversationsVerificationStatuses: ObserveE2EIConversationsVerificationStatusesUseCase

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(@Includes inputs: AccountInputs): AccountGraph
    }
}
