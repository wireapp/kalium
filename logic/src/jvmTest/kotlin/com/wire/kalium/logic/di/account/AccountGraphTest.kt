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
import com.wire.kalium.common.functional.getOrFail
import com.wire.kalium.logic.CoreLogic
import com.wire.kalium.logic.configuration.ClientConfigImpl
import com.wire.kalium.logic.data.asset.AssetsStorageFolder
import com.wire.kalium.logic.data.asset.CacheFolder
import com.wire.kalium.logic.data.asset.DBFolder
import com.wire.kalium.logic.data.asset.DataStoragePaths
import com.wire.kalium.logic.data.auth.AccountTokens
import com.wire.kalium.logic.data.session.StoreSessionParam
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.di.RootPathsProvider
import com.wire.kalium.logic.feature.call.CallManager
import com.wire.kalium.logic.feature.connection.ConnectionScope
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.sync.UserSessionWorkScheduler
import com.wire.kalium.logic.util.stubs.newServerConfig
import com.wire.kalium.network.api.model.UserId as UserIdDTO
import com.wire.kalium.persistence.db.PlatformDatabaseData
import com.wire.kalium.persistence.db.StorageData
import com.wire.kalium.persistence.db.globalDatabaseProvider
import com.wire.kalium.persistence.kmmSettings.GlobalPrefProvider
import com.wire.kalium.usernetwork.di.PlatformUserAuthenticatedNetworkProvider
import com.wire.kalium.userstorage.di.DatabaseStorageType
import com.wire.kalium.userstorage.di.PlatformUserStorageProperties
import com.wire.kalium.userstorage.di.PlatformUserStorageProvider
import dev.zacsweers.metro.createGraphFactory
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class AccountGraphTest {
    private val userId = UserId("account-graph", "example.com")
    private val root = Files.createTempDirectory("account-graph").toFile()
    private val configs = KaliumConfigs(enableCalling = false, mockedRequests = emptyList())
    private val logic = CoreLogic(root.absolutePath, configs, "account-graph-test", useInMemoryStorage = true)
    private val globalDatabase = globalDatabaseProvider(PlatformDatabaseData(StorageData.InMemory), Dispatchers.Default, passphrase = null)
    private val storageProvider = PlatformUserStorageProvider()
    private val networkProvider = PlatformUserAuthenticatedNetworkProvider()
    private val accountScope = CoroutineScope(Job())

    @AfterTest
    fun tearDown() = runTest {
        accountScope.coroutineContext.job.cancelAndJoin()
        globalDatabase.close()
        logic.shutdown()
        root.deleteRecursively()
    }

    @Test
    fun givenNoObjectIsRead_whenCreatingTheGraph_thenNothingIsOpenedOrStarted() {
        createGraph()

        assertNull(storageProvider.get(userId))
        assertNull(networkProvider.get(UserIdDTO(userId.value, userId.domain)))
        assertEquals(0, accountScope.coroutineContext.job.children.count())
    }

    @Test
    fun givenAnObjectWithState_whenReadingItTwice_thenItIsTheSameInstance() = runTest {
        storeAccount()
        val graph = createGraph()

        listOf<AccountGraph.() -> Any>(
            { userStorage }, { sessionManager }, { authenticatedNetworkContainer }, { logger },
            { clientIdProvider }, { selfTeamIdProvider }, { proteusClientProvider }, { mlsClientProvider },
            { epochChangesObserver }, { mlsPublicKeysRepository }, { e2eiRepository },
            { x509CredentialAcquisitionConfigProvider }, { mlsConversationRepository }, { conversationFolderRepository },
            { conversationRepository }, { userRepository }, { userConfigRepository }, { clientRepository }, { legalHoldHandler },
            { notificationEventsManager }, { slowSyncRepository }, { incrementalSyncRepository }, { syncStateObserver.value },
            { syncExecutor }, { keyPackageManager }, { pendingProposalScheduler }, { isClientAsyncNotificationsCapableProvider },
            { pendingOneOnOneResolutions }, { eventRepository }, { eventProcessor }, { localEventManager },
            { ephemeralMessageDeletionHandler }, { confirmationDeliveryHandler }, { typingIndicatorIncomingRepository },
            { assetRepository }, { meetingRepository }, { sendTextMessage }, { notificationAlerts }, { pushTokenRepository },
            { resetMLSKeyPackages },
        ).forEach { read -> assertSame(graph.read(), graph.read()) }
    }

    @Test
    fun givenObjectsWithBackgroundWork_whenReadingThem_thenTheyWaitToBeStarted() = runTest {
        storeAccount()
        val graph = createGraph()

        listOf<AccountGraph.() -> Any>(
            { syncStateObserverWork }, { legalHoldHandler }, { keyPackageManager }, { pendingProposalScheduler },
            { isClientAsyncNotificationsCapableProvider }, { syncExecutor }, { pendingOneOnOneResolutions }, { localEventManager },
            { eventProcessor }, { ephemeralMessageDeletionHandler }, { confirmationDeliveryHandler }, { pendingDeliveryWorker },
        ).forEach { read -> graph.read() }

        assertEquals(0, accountScope.coroutineContext.job.children.count())
    }

    @Test
    fun givenAFeatureScope_whenReadingOneUseCase_thenOnlyWhatItNeedsIsCreated() = runTest {
        storeAccount()
        val cryptoPaths = mutableListOf<String>()
        val connection = ConnectionScope(createGraph(RecordingRootPathsProvider(root.absolutePath, cryptoPaths)))
        assertNull(storageProvider.get(userId))

        connection.markConnectionRequestAsNotified
        assertNotNull(storageProvider.get(userId))
        assertTrue(cryptoPaths.isEmpty())

        connection.blockUser
        assertTrue(cryptoPaths.isNotEmpty())
    }

    private fun createGraph(rootPathsProvider: RootPathsProvider = logic.rootPathsProvider): AccountGraph = createGraphFactory<AccountGraph.Factory>().create(
        AccountInputs(
            userId = userId,
            coroutineScope = accountScope,
            userAgent = UserAgent("account-graph-test"),
            kaliumConfigs = configs,
            clientConfig = ClientConfigImpl(),
            globalScope = logic.getGlobalScope(),
            globalPreferences = GlobalPrefProvider(root.absolutePath, shouldEncryptData = false),
            globalDatabase = globalDatabase,
            authenticationScopeProvider = logic.authenticationScopeProvider,
            rootPathsProvider = rootPathsProvider,
            dataStoragePaths = DataStoragePaths(AssetsStorageFolder("$root/assets"), CacheFolder("$root/cache"), DBFolder("$root/db")),
            userStorageProvider = storageProvider,
            platformUserStorageProperties = PlatformUserStorageProperties(root.absolutePath, DatabaseStorageType.InMemory),
            networkProvider = networkProvider,
            networkStateObserver = logic.networkStateObserver,
            syncShutdownCoordinator = logic.syncShutdownCoordinator,
            userSessionScopeProvider = logic.userSessionScopeProvider.value,
            logoutCallback = logic.logoutCallbackManager,
            resourceAccess = null,
            coreCryptoCentralFactory = { _, _ -> error("Not expected to open CoreCrypto") },
        ),
        object : UnmigratedAccountParts {
            override val callManager: CallManager get() = error("Not expected to call")
            override val workScheduler: UserSessionWorkScheduler get() = error("Not expected to schedule work")
            override val cells: CellsScope get() = error("Not expected to open cells")
        },
    )

    private suspend fun storeAccount() {
        val server = newServerConfig(1)
        val stored = logic.getAuthenticationScope(server, null).serverConfigRepository
            .storeConfig(server.links, server.metaData).getOrFail { error("$it") }
        logic.getGlobalScope().sessionRepository.storeSession(
            StoreSessionParam(
                serverConfigId = stored.id, ssoId = null,
                accountTokens = AccountTokens(userId, "access", "refresh", "Bearer", null),
                proxyCredentials = null, managedBy = null, isPersistentWebSocketEnabled = false,
            )
        ).getOrFail { error("$it") }
    }
}

/** The crypto clients ask for their paths when they are created. */
private class RecordingRootPathsProvider(rootPath: String, private val cryptoPaths: MutableList<String>) : RootPathsProvider(rootPath) {
    override fun rootAccountPath(userId: UserId): String = "$rootPath/${userId.value}"
    override fun rootProteusPath(userId: UserId): String = "${rootAccountPath(userId)}/proteus".also(cryptoPaths::add)
    override fun rootMLSPath(userId: UserId): String = "${rootAccountPath(userId)}/mls".also(cryptoPaths::add)
}
