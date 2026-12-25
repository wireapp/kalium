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
import com.wire.kalium.logic.cache.CachedSelfTeamIdProvider
import com.wire.kalium.logic.cache.SelfConversationIdProvider
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.asset.AssetRepository
import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.call.CallModerationActionsRepository
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.call.InCallReactionsRepository
import com.wire.kalium.logic.data.call.mapper.CallMapper
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.client.CryptoTransactionProvider
import com.wire.kalium.logic.data.client.IsClientAsyncNotificationsCapableProvider
import com.wire.kalium.logic.data.client.MLSClientProvider
import com.wire.kalium.logic.data.client.ProteusClientProvider
import com.wire.kalium.logic.data.client.X509CredentialAcquisitionConfigProvider
import com.wire.kalium.logic.data.client.remote.ClientRemoteRepository
import com.wire.kalium.logic.data.connection.ConnectionRepository
import com.wire.kalium.logic.data.conversation.ConversationGroupRepository
import com.wire.kalium.logic.data.conversation.ConversationMetaDataRepository
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.EpochChangesObserver
import com.wire.kalium.logic.data.conversation.FetchConversationUseCase
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationsUseCase
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.conversation.NewGroupConversationSystemMessagesCreator
import com.wire.kalium.logic.data.conversation.PersistConversationsUseCase
import com.wire.kalium.logic.data.conversation.TypingIndicatorIncomingRepository
import com.wire.kalium.logic.data.conversation.folders.ConversationFolderRepository
import com.wire.kalium.logic.data.conversation.mls.PendingActionsRepository
import com.wire.kalium.logic.data.conversation.resetMLSConversation.ResetMLSConversationUseCase
import com.wire.kalium.logic.data.e2ei.E2EIRepository
import com.wire.kalium.logic.data.event.EventRepository
import com.wire.kalium.logic.data.featureConfig.FeatureConfigRepository
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.FederatedIdMapper
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.keypackage.KeyPackageLimitsProvider
import com.wire.kalium.logic.data.keypackage.KeyPackageRepository
import com.wire.kalium.logic.data.logout.LogoutRepository
import com.wire.kalium.logic.data.meeting.MeetingRepository
import com.wire.kalium.logic.data.message.CompositeMessageRepository
import com.wire.kalium.logic.data.message.MessageMetadataRepository
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.data.message.PollMessageRepository
import com.wire.kalium.logic.data.message.SystemMessageInserter
import com.wire.kalium.logic.data.message.reaction.ReactionRepository
import com.wire.kalium.logic.data.message.receipt.ReceiptRepository
import com.wire.kalium.logic.data.mls.MLSMissingUsersMessageRejectionHandler
import com.wire.kalium.logic.data.mlspublickeys.MLSPublicKeysRepository
import com.wire.kalium.logic.data.notification.NotificationEventsManager
import com.wire.kalium.logic.data.prekey.PreKeyRepository
import com.wire.kalium.logic.data.properties.UserPropertyRepository
import com.wire.kalium.logic.data.sync.IncrementalSyncRepository
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.data.team.TeamRepository
import com.wire.kalium.logic.data.user.AccountRepository
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.CachedClientIdClearer
import com.wire.kalium.logic.feature.asset.ValidateAssetFileTypeUseCase
import com.wire.kalium.logic.feature.auth.AuthenticationScope
import com.wire.kalium.logic.feature.call.usecase.ConversationClientsInCallUpdater
import com.wire.kalium.logic.feature.client.IsAllowedToRegisterMLSClientUseCase
import com.wire.kalium.logic.feature.client.MLSClientManager
import com.wire.kalium.logic.feature.client.RegisterMLSClientUseCase
import com.wire.kalium.logic.feature.connection.ConnectionAccessors
import com.wire.kalium.logic.feature.conversation.ConversationsRecoveryManager
import com.wire.kalium.logic.feature.conversation.JoinPendingMLSConversationsManager
import com.wire.kalium.logic.feature.conversation.MLSConversationsRecoveryManager
import com.wire.kalium.logic.feature.conversation.MLSFaultyKeysConversationsRepairUseCase
import com.wire.kalium.logic.feature.conversation.RecoverMLSConversationsUseCase
import com.wire.kalium.logic.feature.conversation.TypingIndicatorSyncManager
import com.wire.kalium.logic.feature.conversation.delete.DeleteConversationUseCase
import com.wire.kalium.logic.feature.conversation.keyingmaterials.KeyingMaterialsManager
import com.wire.kalium.logic.feature.conversation.mls.OneOnOneResolver
import com.wire.kalium.logic.feature.conversation.mls.PendingOneOnOneResolutionRunner
import com.wire.kalium.logic.feature.conversation.mls.RecoverPendingMLSGroupJoinsUseCase
import com.wire.kalium.logic.feature.featureConfig.SyncFeatureConfigsUseCase
import com.wire.kalium.logic.feature.keypackage.KeyPackageManager
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldStateForUserUseCase
import com.wire.kalium.logic.feature.meeting.SyncMeetingsUseCase
import com.wire.kalium.logic.feature.message.PendingProposalScheduler
import com.wire.kalium.logic.feature.message.StaleEpochVerifier
import com.wire.kalium.logic.feature.message.confirmation.ConfirmationDeliveryHandler
import com.wire.kalium.logic.feature.message.ephemeral.EphemeralMessageDeletionHandler
import com.wire.kalium.logic.feature.mlsmigration.MLSMigrationManager
import com.wire.kalium.logic.feature.mlsmigration.MLSMigrator
import com.wire.kalium.logic.feature.selfDeletingMessages.ObserveSelfDeletionTimerSettingsForConversationUseCase
import com.wire.kalium.logic.feature.session.token.AccessTokenRefresher
import com.wire.kalium.logic.feature.user.IsE2EIEnabledUseCase
import com.wire.kalium.logic.feature.user.IsMLSEnabledUseCase
import com.wire.kalium.logic.feature.user.IsMeetingsEnabledUseCase
import com.wire.kalium.logic.feature.user.SyncContactsUseCase
import com.wire.kalium.logic.feature.user.UpdateSelfUserSupportedProtocolsUseCase
import com.wire.kalium.logic.feature.user.UpdateSupportedProtocolsAndResolveOneOnOnesUseCase
import com.wire.kalium.logic.featureFlags.FeatureSupport
import com.wire.kalium.logic.sync.ObserveSyncStateUseCase
import com.wire.kalium.logic.sync.SyncExecutorImpl
import com.wire.kalium.logic.sync.SyncStateObserver
import com.wire.kalium.logic.sync.SyncStateObserverImpl
import com.wire.kalium.logic.sync.deferred.MainAppPendingDeliveryWorker
import com.wire.kalium.logic.sync.incremental.EventProcessor
import com.wire.kalium.logic.sync.local.LocalEventManager
import com.wire.kalium.logic.sync.periodic.MeetingOccurrencesSyncWorker
import com.wire.kalium.logic.sync.periodic.UserConfigSyncWorker
import com.wire.kalium.logic.sync.receiver.conversation.MemberJoinEventHandler
import com.wire.kalium.logic.sync.receiver.conversation.RenamedConversationEventHandler
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldHandler
import com.wire.kalium.messaging.sending.MessageSendFailureHandler
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.network.networkContainer.AuthenticatedNetworkContainer
import com.wire.kalium.network.session.SessionManager
import com.wire.kalium.userstorage.di.UserStorage
import com.wire.kalium.util.DelicateKaliumApi
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Includes

/**
 * Builds the objects of one account. Objects are created on first use, so creating the graph starts nothing.
 */
@OptIn(DelicateKaliumApi::class)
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
        ConnectionBindings::class,
    ],
)
internal interface AccountGraph : ConnectionAccessors {
    val userStorage: UserStorage
    val sessionManager: SessionManager
    val authenticatedNetworkContainer: AuthenticatedNetworkContainer
    val accessTokenRefresher: AccessTokenRefresher
    val featureSupport: FeatureSupport
    val authenticationScope: AuthenticationScope
    val kaliumFileSystem: KaliumFileSystem
    val logger: KaliumLogger

    val clientIdProvider: CurrentClientIdProvider
    val cachedClientIdClearer: CachedClientIdClearer
    val selfTeamIdProvider: CachedSelfTeamIdProvider
    val selfConversationIdProvider: SelfConversationIdProvider
    val qualifiedIdMapper: QualifiedIdMapper
    val federatedIdMapper: FederatedIdMapper
    val callMapper: CallMapper

    val proteusClientProvider: ProteusClientProvider
    val mlsClientProvider: MLSClientProvider
    val cryptoTransactionProvider: CryptoTransactionProvider
    val epochChangesObserver: EpochChangesObserver
    val mlsPublicKeysRepository: MLSPublicKeysRepository
    val keyPackageRepository: KeyPackageRepository
    val keyPackageLimitsProvider: KeyPackageLimitsProvider
    val x509CredentialAcquisitionConfigProvider: X509CredentialAcquisitionConfigProvider
    val e2eiRepository: E2EIRepository
    val preKeyRepository: PreKeyRepository
    val isMLSEnabled: IsMLSEnabledUseCase
    val isE2EIEnabled: IsE2EIEnabledUseCase
    val isAllowedToRegisterMLSClient: IsAllowedToRegisterMLSClientUseCase
    val registerMLSClient: RegisterMLSClientUseCase
    val keyPackageManager: KeyPackageManager
    val keyingMaterialsManager: KeyingMaterialsManager
    val mlsClientManager: MLSClientManager
    val mlsMigrationManager: MLSMigrationManager
    val mlsMigrator: MLSMigrator
    val pendingProposalScheduler: PendingProposalScheduler
    val staleEpochVerifier: StaleEpochVerifier
    val mlsMissingUsersRejectionHandler: MLSMissingUsersMessageRejectionHandler
    val recoverMLSConversations: RecoverMLSConversationsUseCase
    val recoverPendingMLSGroupJoins: RecoverPendingMLSGroupJoinsUseCase
    val joinExistingMLSConversations: JoinExistingMLSConversationsUseCase
    val mlsConversationsRecoveryManager: MLSConversationsRecoveryManager
    val joinPendingMLSConversationsManager: JoinPendingMLSConversationsManager
    val repairFaultyKeysConversations: MLSFaultyKeysConversationsRepairUseCase
    val pendingOneOnOneResolutions: PendingOneOnOneResolutionRunner

    val userRepository: UserRepository
    val teamRepository: TeamRepository
    val userConfigRepository: UserConfigRepository
    val userPropertyRepository: UserPropertyRepository
    val accountRepository: AccountRepository
    val logoutRepository: LogoutRepository
    val syncContacts: SyncContactsUseCase
    val featureConfigRepository: FeatureConfigRepository
    val clientRepository: ClientRepository
    val clientRemoteRepository: ClientRemoteRepository
    val updateSupportedProtocols: UpdateSelfUserSupportedProtocolsUseCase
    val legalHoldHandler: LegalHoldHandler
    val observeLegalHoldStateForUser: ObserveLegalHoldStateForUserUseCase

    val conversationRepository: ConversationRepository
    val conversationMetaDataRepository: ConversationMetaDataRepository
    val conversationFolderRepository: ConversationFolderRepository
    val conversationGroupRepository: ConversationGroupRepository
    val mlsConversationRepository: MLSConversationRepository
    val pendingActionsRepository: PendingActionsRepository
    val persistConversationsUseCase: PersistConversationsUseCase
    val fetchConversationUseCase: FetchConversationUseCase
    val joinExistingMLSConversationUseCase: JoinExistingMLSConversationUseCase
    val resetMlsConversation: ResetMLSConversationUseCase
    val deleteConversationUseCase: DeleteConversationUseCase
    val oneOnOneResolver: OneOnOneResolver
    val updateSupportedProtocolsAndResolveOneOnOnes: UpdateSupportedProtocolsAndResolveOneOnOnesUseCase
    val newGroupConversationSystemMessagesCreator: NewGroupConversationSystemMessagesCreator
    val memberJoinEventHandler: MemberJoinEventHandler
    val renamedConversationEventHandler: RenamedConversationEventHandler
    val typingIndicatorIncomingRepository: TypingIndicatorIncomingRepository
    val typingIndicatorSyncManager: TypingIndicatorSyncManager
    val meetingRepository: MeetingRepository
    val isMeetingsEnabled: IsMeetingsEnabledUseCase

    val messageRepository: MessageRepository
    val persistMessage: PersistMessageUseCase
    val systemMessageInserter: SystemMessageInserter
    val notificationEventsManager: NotificationEventsManager
    val messageSender: MessageSender
    val messageSendFailureHandler: MessageSendFailureHandler
    val ephemeralMessageDeletionHandler: EphemeralMessageDeletionHandler
    val confirmationDeliveryHandler: ConfirmationDeliveryHandler
    val pendingDeliveryWorker: MainAppPendingDeliveryWorker
    val observeSelfDeletingMessages: ObserveSelfDeletionTimerSettingsForConversationUseCase
    val validateAssetFileType: ValidateAssetFileTypeUseCase
    val assetRepository: AssetRepository
    val messageMetadataRepository: MessageMetadataRepository
    val compositeMessageRepository: CompositeMessageRepository
    val pollMessageRepository: PollMessageRepository
    val reactionRepository: ReactionRepository
    val receiptRepository: ReceiptRepository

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
    val syncFeatureConfigs: SyncFeatureConfigsUseCase
    val syncMeetings: SyncMeetingsUseCase
    val userConfigSyncWorker: UserConfigSyncWorker
    val meetingOccurrencesSyncWorker: MeetingOccurrencesSyncWorker

    val connectionRepository: ConnectionRepository

    val callRepository: CallRepository
    val conversationClientsInCallUpdater: ConversationClientsInCallUpdater
    val inCallReactionsRepository: InCallReactionsRepository
    val callModerationActionsRepository: CallModerationActionsRepository

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(@Includes inputs: AccountInputs, @Includes unmigratedParts: UnmigratedAccountParts): AccountGraph
    }
}
