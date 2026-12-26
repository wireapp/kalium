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

import com.wire.kalium.logic.data.client.CryptoTransactionProvider
import com.wire.kalium.logic.data.conversation.HandleWrongExternalSenderUseCase
import com.wire.kalium.logic.data.conversation.HandleWrongExternalSenderUseCaseImpl
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationsUseCase
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationsUseCaseImpl
import com.wire.kalium.logic.data.conversation.JoinSubconversationUseCase
import com.wire.kalium.logic.data.conversation.JoinSubconversationUseCaseImpl
import com.wire.kalium.logic.data.conversation.LeaveSubconversationUseCase
import com.wire.kalium.logic.data.conversation.LeaveSubconversationUseCaseImpl
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.conversation.SubconversationRepository
import com.wire.kalium.logic.data.message.PendingSubconversationProposals
import com.wire.kalium.logic.data.message.PendingSubconversationProposalsImpl
import com.wire.kalium.logic.data.mls.ConversationProtocolGetter
import com.wire.kalium.logic.data.mls.ConversationProtocolGetterImpl
import com.wire.kalium.logic.data.mls.MLSMemberAdder
import com.wire.kalium.logic.data.mls.MLSMissingUsersMessageRejectionHandler
import com.wire.kalium.logic.data.mls.MLSMissingUsersMessageRejectionHandlerImpl
import com.wire.kalium.logic.data.sync.IncrementalSyncRepository
import com.wire.kalium.logic.feature.client.IsAllowedToRegisterMLSClientUseCase
import com.wire.kalium.logic.feature.client.IsAllowedToRegisterMLSClientUseCaseImpl
import com.wire.kalium.logic.feature.client.MLSClientManager
import com.wire.kalium.logic.feature.client.MLSClientManagerImpl
import com.wire.kalium.logic.feature.client.RegisterMLSClientUseCase
import com.wire.kalium.logic.feature.client.RegisterMLSClientUseCaseImpl
import com.wire.kalium.logic.feature.conversation.JoinPendingMLSConversationsManager
import com.wire.kalium.logic.feature.conversation.JoinPendingMLSConversationsManagerImpl
import com.wire.kalium.logic.feature.conversation.MLSConversationsRecoveryManager
import com.wire.kalium.logic.feature.conversation.MLSConversationsRecoveryManagerImpl
import com.wire.kalium.logic.feature.conversation.MLSFaultyKeysConversationsRepairUseCase
import com.wire.kalium.logic.feature.conversation.MLSFaultyKeysConversationsRepairUseCaseImpl
import com.wire.kalium.logic.feature.conversation.RecoverMLSConversationsUseCase
import com.wire.kalium.logic.feature.conversation.RecoverMLSConversationsUseCaseImpl
import com.wire.kalium.logic.feature.conversation.keyingmaterials.KeyingMaterialsManager
import com.wire.kalium.logic.feature.conversation.keyingmaterials.KeyingMaterialsManagerImpl
import com.wire.kalium.logic.feature.conversation.keyingmaterials.UpdateKeyingMaterialsUseCase
import com.wire.kalium.logic.feature.conversation.keyingmaterials.UpdateKeyingMaterialsUseCaseImpl
import com.wire.kalium.logic.feature.conversation.mls.PendingOneOnOneResolutionRunner
import com.wire.kalium.logic.feature.conversation.mls.RecoverPendingMLSGroupJoinsUseCase
import com.wire.kalium.logic.feature.conversation.mls.RecoverPendingMLSGroupJoinsUseCaseImpl
import com.wire.kalium.logic.feature.conversation.mls.RecoverPendingOneOnOneResolutionsUseCase
import com.wire.kalium.logic.feature.conversation.mls.RecoverPendingOneOnOneResolutionsUseCaseImpl
import com.wire.kalium.logic.feature.conversation.mls.RequestPendingOneOnOneResolutions
import com.wire.kalium.logic.feature.debug.RepairFaultyRemovalKeysUseCase
import com.wire.kalium.logic.feature.debug.RepairFaultyRemovalKeysUseCaseImpl
import com.wire.kalium.logic.feature.e2ei.ACMECertificatesSyncUseCase
import com.wire.kalium.logic.feature.e2ei.ACMECertificatesSyncUseCaseImpl
import com.wire.kalium.logic.feature.keypackage.KeyPackageManager
import com.wire.kalium.logic.feature.keypackage.KeyPackageManagerImpl
import com.wire.kalium.logic.feature.keypackage.MLSKeyPackageCountUseCase
import com.wire.kalium.logic.feature.keypackage.MLSKeyPackageCountUseCaseImpl
import com.wire.kalium.logic.feature.keypackage.RefillKeyPackagesUseCase
import com.wire.kalium.logic.feature.keypackage.RefillKeyPackagesUseCaseImpl
import com.wire.kalium.logic.feature.message.PendingProposalScheduler
import com.wire.kalium.logic.feature.message.PendingProposalSchedulerImpl
import com.wire.kalium.logic.feature.message.StaleEpochVerifier
import com.wire.kalium.logic.feature.message.StaleEpochVerifierImpl
import com.wire.kalium.logic.feature.mlsmigration.MLSMigrationManager
import com.wire.kalium.logic.feature.mlsmigration.MLSMigrationManagerImpl
import com.wire.kalium.logic.feature.mlsmigration.MLSMigrationWorker
import com.wire.kalium.logic.feature.mlsmigration.MLSMigrationWorkerImpl
import com.wire.kalium.logic.feature.mlsmigration.MLSMigrator
import com.wire.kalium.logic.feature.mlsmigration.MLSMigratorImpl
import com.wire.kalium.logic.feature.user.IsE2EIEnabledUseCase
import com.wire.kalium.logic.feature.user.IsE2EIEnabledUseCaseImpl
import com.wire.kalium.logic.feature.user.IsMLSEnabledUseCase
import com.wire.kalium.logic.feature.user.IsMLSEnabledUseCaseImpl
import com.wire.kalium.logic.sync.receiver.conversation.message.MLSRejoinQueue
import com.wire.kalium.logic.sync.receiver.conversation.message.MLSRejoinQueueImpl
import com.wire.kalium.util.DebugKaliumApi
import com.wire.kalium.util.DelicateKaliumApi
import com.wire.kalium.util.KaliumDispatcher
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope

/** MLS groups of the account: joining, recovery, key packages, proposals and migration. */
@OptIn(DelicateKaliumApi::class, DebugKaliumApi::class)
@BindingContainer
internal interface MlsBindings {
    @Binds val StaleEpochVerifierImpl.bind: StaleEpochVerifier
    @Binds val MLSRejoinQueueImpl.bind: MLSRejoinQueue
    @Binds val HandleWrongExternalSenderUseCaseImpl.bind: HandleWrongExternalSenderUseCase
    @Binds val PendingSubconversationProposalsImpl.bind: PendingSubconversationProposals
    @Binds val MLSConversationsRecoveryManagerImpl.bind: MLSConversationsRecoveryManager
    @Binds val JoinPendingMLSConversationsManagerImpl.bind: JoinPendingMLSConversationsManager
    @Binds val RepairFaultyRemovalKeysUseCaseImpl.bind: RepairFaultyRemovalKeysUseCase
    @Binds val RecoverPendingOneOnOneResolutionsUseCaseImpl.bind: RecoverPendingOneOnOneResolutionsUseCase
    @Binds val RecoverPendingMLSGroupJoinsUseCaseImpl.bind: RecoverPendingMLSGroupJoinsUseCase
    @Binds val RegisterMLSClientUseCaseImpl.bind: RegisterMLSClientUseCase
    @Binds val RecoverMLSConversationsUseCaseImpl.bind: RecoverMLSConversationsUseCase
    @Binds val JoinExistingMLSConversationsUseCaseImpl.bind: JoinExistingMLSConversationsUseCase
    @Binds val JoinSubconversationUseCaseImpl.bind: JoinSubconversationUseCase
    @Binds val LeaveSubconversationUseCaseImpl.bind: LeaveSubconversationUseCase
    @Binds val KeyPackageManagerImpl.bind: KeyPackageManager
    @Binds val KeyingMaterialsManagerImpl.bind: KeyingMaterialsManager
    @Binds val MLSClientManagerImpl.bind: MLSClientManager
    @Binds val MLSMigrationManagerImpl.bind: MLSMigrationManager
    @Binds val MLSMigrationWorkerImpl.bind: MLSMigrationWorker
    @Binds val MLSMigratorImpl.bind: MLSMigrator
    @Binds val RefillKeyPackagesUseCaseImpl.bind: RefillKeyPackagesUseCase
    @Binds val MLSKeyPackageCountUseCaseImpl.bind: MLSKeyPackageCountUseCase
    @Binds val UpdateKeyingMaterialsUseCaseImpl.bind: UpdateKeyingMaterialsUseCase
    @Binds val MLSMissingUsersMessageRejectionHandlerImpl.bind: MLSMissingUsersMessageRejectionHandler
    @Binds val ConversationProtocolGetterImpl.bind: ConversationProtocolGetter
    @Binds val IsAllowedToRegisterMLSClientUseCaseImpl.bind: IsAllowedToRegisterMLSClientUseCase
    @Binds val IsMLSEnabledUseCaseImpl.bind: IsMLSEnabledUseCase
    @Binds val IsE2EIEnabledUseCaseImpl.bind: IsE2EIEnabledUseCase
    @Binds val ACMECertificatesSyncUseCaseImpl.bind: ACMECertificatesSyncUseCase
    @Binds val MLSFaultyKeysConversationsRepairUseCaseImpl.bind: MLSFaultyKeysConversationsRepairUseCase
    @Binds val PendingOneOnOneResolutionRunner.bind: RequestPendingOneOnOneResolutions
    @Binds val MLSConversationRepository.bind: MLSMemberAdder

    companion object {
        @Provides
        @SingleIn(AccountScope::class)
        fun pendingProposalScheduler(
            incrementalSyncRepository: IncrementalSyncRepository,
            mlsConversationRepository: Lazy<MLSConversationRepository>,
            subconversationRepository: Lazy<SubconversationRepository>,
            transactionProvider: CryptoTransactionProvider,
            subgroupProposals: PendingSubconversationProposals,
            kaliumDispatcher: KaliumDispatcher,
            @AccountCoroutineScope coroutineScope: CoroutineScope,
        ): PendingProposalScheduler = PendingProposalSchedulerImpl(
            incrementalSyncRepository,
            mlsConversationRepository,
            subconversationRepository,
            transactionProvider,
            subgroupProposals,
            kaliumDispatcher,
            coroutineScope.coroutineContext,
        )
    }
}
