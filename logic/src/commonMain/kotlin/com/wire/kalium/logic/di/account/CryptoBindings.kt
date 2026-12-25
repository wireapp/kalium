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
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.client.CryptoTransactionProvider
import com.wire.kalium.logic.data.client.CryptoTransactionProviderImpl
import com.wire.kalium.logic.data.client.MLSClientProvider
import com.wire.kalium.logic.data.client.MLSClientProviderImpl
import com.wire.kalium.logic.data.client.MLSTransportProvider
import com.wire.kalium.logic.data.client.MLSTransportProviderImpl
import com.wire.kalium.logic.data.client.ProteusClientProvider
import com.wire.kalium.logic.data.client.ProteusClientProviderImpl
import com.wire.kalium.logic.data.client.ProteusMigrationRecoveryHandler
import com.wire.kalium.logic.data.client.X509CredentialAcquisitionConfigProvider
import com.wire.kalium.logic.data.client.X509CredentialAcquisitionConfigProviderImpl
import com.wire.kalium.logic.data.client.guardedBy
import com.wire.kalium.logic.data.conversation.EpochChangesObserver
import com.wire.kalium.logic.data.conversation.EpochChangesObserverImpl
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.data.e2ei.E2EIRepository
import com.wire.kalium.logic.data.e2ei.E2EIRepositoryImpl
import com.wire.kalium.logic.data.featureConfig.FeatureConfigRepository
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.keypackage.KeyPackageDataSource
import com.wire.kalium.logic.data.keypackage.KeyPackageLimitsProvider
import com.wire.kalium.logic.data.keypackage.KeyPackageLimitsProviderImpl
import com.wire.kalium.logic.data.keypackage.KeyPackageRepository
import com.wire.kalium.logic.data.mlspublickeys.MLSPublicKeysRepository
import com.wire.kalium.logic.data.mlspublickeys.MLSPublicKeysRepositoryImpl
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.di.RootPathsProvider
import com.wire.kalium.logic.feature.client.ProteusMigrationRecoveryHandlerImpl
import com.wire.kalium.logic.sync.local.LocalEventRepository
import com.wire.kalium.logic.sync.local.LocalEventRepositoryImpl
import com.wire.kalium.network.networkContainer.AuthenticatedNetworkContainer
import com.wire.kalium.persistence.kmmSettings.GlobalPrefProvider
import com.wire.kalium.util.AccountResourceAccess
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope

@BindingContainer
internal interface CryptoBindings {
    @Binds val ProteusMigrationRecoveryHandlerImpl.bind: ProteusMigrationRecoveryHandler
    @Binds val EpochChangesObserverImpl.bind: EpochChangesObserver
    @Binds val LocalEventRepositoryImpl.bind: LocalEventRepository
    @Binds val MLSTransportProviderImpl.bind: MLSTransportProvider
    @Binds val CryptoTransactionProviderImpl.bind: CryptoTransactionProvider
    @Binds val MLSPublicKeysRepositoryImpl.bind: MLSPublicKeysRepository
    @Binds val KeyPackageDataSource.bind: KeyPackageRepository
    @Binds val KeyPackageLimitsProviderImpl.bind: KeyPackageLimitsProvider
    @Binds val X509CredentialAcquisitionConfigProviderImpl.bind: X509CredentialAcquisitionConfigProvider

    companion object {
        @Provides
        @SingleIn(AccountScope::class)
        fun proteusClientProvider(
            @SelfUserId selfUserId: UserId,
            rootPathsProvider: RootPathsProvider,
            globalPreferences: GlobalPrefProvider,
            proteusMigrationRecoveryHandler: ProteusMigrationRecoveryHandler,
            coreCryptoCentralFactory: CoreCryptoCentralFactory,
            resourceAccess: AccountResourceAccess?,
        ): ProteusClientProvider = ProteusClientProviderImpl(
            rootProteusPath = rootPathsProvider.rootProteusPath(selfUserId),
            userId = selfUserId,
            passphraseStorage = globalPreferences.passphraseStorage,
            proteusMigrationRecoveryHandler = proteusMigrationRecoveryHandler,
            coreCryptoCentralFactory = coreCryptoCentralFactory::open,
        ).guardedBy(resourceAccess)

        @Provides
        @SingleIn(AccountScope::class)
        fun mlsClientProvider(
            @SelfUserId selfUserId: UserId,
            rootPathsProvider: RootPathsProvider,
            currentClientIdProvider: CurrentClientIdProvider,
            globalPreferences: GlobalPrefProvider,
            userConfigRepository: UserConfigRepository,
            featureConfigRepository: FeatureConfigRepository,
            mlsTransportProvider: MLSTransportProvider,
            epochChangesObserver: EpochChangesObserver,
            @AccountCoroutineScope coroutineScope: CoroutineScope,
            coreCryptoCentralFactory: CoreCryptoCentralFactory,
            resourceAccess: AccountResourceAccess?,
        ): MLSClientProvider = MLSClientProviderImpl(
            rootKeyStorePath = rootPathsProvider.rootMLSPath(selfUserId),
            userId = selfUserId,
            currentClientIdProvider = currentClientIdProvider,
            passphraseStorage = globalPreferences.passphraseStorage,
            userConfigRepository = userConfigRepository,
            featureConfigRepository = featureConfigRepository,
            mlsTransportProvider = mlsTransportProvider,
            epochObserver = epochChangesObserver,
            processingScope = coroutineScope,
            coreCryptoCentralFactory = coreCryptoCentralFactory::open,
        ).guardedBy(resourceAccess)

        // One per account: its lock keeps a certificate refresh from replacing the PKI hooks of a credential acquisition.
        @Provides
        @SingleIn(AccountScope::class)
        fun e2eiRepository(
            networkContainer: AuthenticatedNetworkContainer,
            globalScope: GlobalKaliumScope,
            x509CredentialAcquisitionConfigProvider: X509CredentialAcquisitionConfigProvider,
            mlsClientProvider: MLSClientProvider,
            currentClientIdProvider: CurrentClientIdProvider,
            mlsConversationRepository: MLSConversationRepository,
            userConfigRepository: UserConfigRepository,
        ): E2EIRepository = E2EIRepositoryImpl(
            e2EIApi = networkContainer.e2eiApi,
            acmeApi = globalScope.network.unboundContainer.acmeApi,
            pkiHttpClient = globalScope.network.unboundContainer.cellsClient,
            x509CredentialAcquisitionConfigProvider = x509CredentialAcquisitionConfigProvider,
            mlsClientProvider = mlsClientProvider,
            currentClientIdProvider = currentClientIdProvider,
            mlsConversationRepository = mlsConversationRepository,
            userConfigRepository = userConfigRepository,
        )
    }
}
