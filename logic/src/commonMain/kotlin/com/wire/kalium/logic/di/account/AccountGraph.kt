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
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.client.CryptoTransactionProvider
import com.wire.kalium.logic.data.client.MLSClientProvider
import com.wire.kalium.logic.data.client.ProteusClientProvider
import com.wire.kalium.logic.data.client.X509CredentialAcquisitionConfigProvider
import com.wire.kalium.logic.data.client.remote.ClientRemoteRepository
import com.wire.kalium.logic.data.connection.ConnectionRepository
import com.wire.kalium.logic.data.conversation.ConversationGroupRepository
import com.wire.kalium.logic.data.conversation.ConversationMetaDataRepository
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.EpochChangesObserver
import com.wire.kalium.logic.data.conversation.FetchConversationIfUnknownUseCase
import com.wire.kalium.logic.data.conversation.FetchConversationUseCase
import com.wire.kalium.logic.data.conversation.FetchConversationsUseCase
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.conversation.NewGroupConversationSystemMessagesCreator
import com.wire.kalium.logic.data.conversation.PersistConversationUseCase
import com.wire.kalium.logic.data.conversation.PersistConversationsUseCase
import com.wire.kalium.logic.data.conversation.SubconversationRepository
import com.wire.kalium.logic.data.conversation.folders.ConversationFolderRepository
import com.wire.kalium.logic.data.conversation.mls.PendingActionsRepository
import com.wire.kalium.logic.data.conversation.resetMLSConversation.ResetMLSConversationUseCase
import com.wire.kalium.logic.data.e2ei.E2EIRepository
import com.wire.kalium.logic.data.featureConfig.FeatureConfigRepository
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.FederatedIdMapper
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.data.keypackage.KeyPackageLimitsProvider
import com.wire.kalium.logic.data.keypackage.KeyPackageRepository
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.data.message.SystemMessageInserter
import com.wire.kalium.logic.data.mlspublickeys.MLSPublicKeysRepository
import com.wire.kalium.logic.data.notification.NotificationEventsManager
import com.wire.kalium.logic.data.sync.IncrementalSyncRepository
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.data.team.TeamRepository
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.CachedClientIdClearer
import com.wire.kalium.logic.feature.connection.ConnectionAccessors
import com.wire.kalium.logic.feature.conversation.delete.DeleteConversationUseCase
import com.wire.kalium.logic.feature.conversation.mls.OneOnOneResolver
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldStateForUserUseCase
import com.wire.kalium.logic.feature.session.token.AccessTokenRefresher
import com.wire.kalium.logic.feature.user.UpdateSelfUserSupportedProtocolsUseCase
import com.wire.kalium.logic.feature.user.UpdateSupportedProtocolsAndResolveOneOnOnesUseCase
import com.wire.kalium.logic.featureFlags.FeatureSupport
import com.wire.kalium.logic.sync.ObserveSyncStateUseCase
import com.wire.kalium.logic.sync.SyncStateObserver
import com.wire.kalium.logic.sync.SyncStateObserverImpl
import com.wire.kalium.logic.sync.local.LocalEventRepository
import com.wire.kalium.logic.sync.receiver.conversation.ConversationMessageTimerEventHandler
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldHandler
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldRequestHandler
import com.wire.kalium.network.networkContainer.AuthenticatedNetworkContainer
import com.wire.kalium.network.session.SessionManager
import com.wire.kalium.persistence.client.ClientRegistrationStorage
import com.wire.kalium.userstorage.di.UserStorage
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Includes

/**
 * Builds the objects of one account. Objects are created on first use, so creating the graph starts nothing.
 */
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
        SyncBindings::class,
        ConnectionBindings::class,
    ],
)
internal interface AccountGraph : ConnectionAccessors {
    val userStorage: UserStorage
    val sessionManager: SessionManager
    val authenticatedNetworkContainer: AuthenticatedNetworkContainer
    val accessTokenRefresher: AccessTokenRefresher
    val featureSupport: FeatureSupport
    val logger: KaliumLogger

    val clientIdProvider: CurrentClientIdProvider
    val cachedClientIdClearer: CachedClientIdClearer
    val selfTeamIdProvider: CachedSelfTeamIdProvider
    val selfConversationIdProvider: SelfConversationIdProvider
    val qualifiedIdMapper: QualifiedIdMapper
    val federatedIdMapper: FederatedIdMapper

    val proteusClientProvider: ProteusClientProvider
    val mlsClientProvider: MLSClientProvider
    val cryptoTransactionProvider: CryptoTransactionProvider
    val epochChangesObserver: EpochChangesObserver
    val localEventRepository: LocalEventRepository
    val mlsPublicKeysRepository: MLSPublicKeysRepository
    val keyPackageRepository: KeyPackageRepository
    val keyPackageLimitsProvider: KeyPackageLimitsProvider
    val x509CredentialAcquisitionConfigProvider: X509CredentialAcquisitionConfigProvider
    val e2eiRepository: E2EIRepository

    val userRepository: UserRepository
    val teamRepository: TeamRepository
    val userConfigRepository: UserConfigRepository
    val featureConfigRepository: FeatureConfigRepository
    val clientRepository: ClientRepository
    val clientRemoteRepository: ClientRemoteRepository
    val clientRegistrationStorage: ClientRegistrationStorage
    val updateSupportedProtocols: UpdateSelfUserSupportedProtocolsUseCase
    val legalHoldHandler: LegalHoldHandler
    val legalHoldRequestHandler: LegalHoldRequestHandler
    val observeLegalHoldStateForUser: ObserveLegalHoldStateForUserUseCase

    val conversationRepository: ConversationRepository
    val conversationMetaDataRepository: ConversationMetaDataRepository
    val conversationFolderRepository: ConversationFolderRepository
    val conversationGroupRepository: ConversationGroupRepository
    val mlsConversationRepository: MLSConversationRepository
    val subconversationRepository: SubconversationRepository
    val pendingActionsRepository: PendingActionsRepository
    val persistConversationsUseCase: PersistConversationsUseCase
    val persistConversationUseCase: PersistConversationUseCase
    val fetchConversationUseCase: FetchConversationUseCase
    val fetchConversationIfUnknownUseCase: FetchConversationIfUnknownUseCase
    val fetchConversationsUseCase: FetchConversationsUseCase
    val joinExistingMLSConversationUseCase: JoinExistingMLSConversationUseCase
    val resetMlsConversation: ResetMLSConversationUseCase
    val deleteConversationUseCase: DeleteConversationUseCase
    val oneOnOneResolver: OneOnOneResolver
    val updateSupportedProtocolsAndResolveOneOnOnes: UpdateSupportedProtocolsAndResolveOneOnOnesUseCase
    val newGroupConversationSystemMessagesCreator: NewGroupConversationSystemMessagesCreator
    val conversationMessageTimerEventHandler: ConversationMessageTimerEventHandler

    val messageRepository: MessageRepository
    val persistMessage: PersistMessageUseCase
    val systemMessageInserter: SystemMessageInserter
    val notificationEventsManager: NotificationEventsManager

    val slowSyncRepository: SlowSyncRepository
    val incrementalSyncRepository: IncrementalSyncRepository
    val syncStateObserver: Lazy<SyncStateObserver>
    val syncStateObserverWork: SyncStateObserverImpl
    val observeSyncState: ObserveSyncStateUseCase

    val connectionRepository: ConnectionRepository

    @DependencyGraph.Factory
    fun interface Factory {
        fun create(@Includes inputs: AccountInputs, @Includes unmigratedParts: UnmigratedAccountParts): AccountGraph
    }
}
