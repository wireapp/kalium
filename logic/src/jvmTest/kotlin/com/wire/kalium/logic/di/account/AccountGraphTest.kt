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
import com.wire.kalium.logic.feature.connection.ConnectionScope
import com.wire.kalium.logic.feature.conversation.ConversationScope
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.runtime.AccountResources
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
import com.wire.kalium.userstorage.di.UserStorage
import com.wire.kalium.userstorage.di.UserStorageProvider
import dev.zacsweers.metro.createGraphFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
    fun givenAnAccountThatWasNeverStarted_whenClosingIt_thenNothingWasEverOpened() = runTest {
        val cryptoPaths = mutableListOf<String>()
        val graph = createGraph(RecordingRootPathsProvider(root.absolutePath, cryptoPaths))

        graph.runtime.close()

        assertNull(storageProvider.get(userId))
        assertNull(networkProvider.get(UserIdDTO(userId.value, userId.domain)))
        assertTrue(cryptoPaths.isEmpty())
        assertFalse(graph.cells.isInitialized())
    }

    @Test
    fun givenADatabaseThatCannotOpen_whenStartingTheAccount_thenNothingElseWasOpened() = runTest {
        storeAccount()
        val cryptoPaths = mutableListOf<String>()
        val graph = createGraph(RecordingRootPathsProvider(root.absolutePath, cryptoPaths), FailingUserStorageProvider)

        assertFailsWith<UnopenableDatabase> { graph.runtime.start() }

        assertFalse(graph.runtime.backgroundWork.isInitialized())
        assertNull(networkProvider.get(UserIdDTO(userId.value, userId.domain)))
        assertTrue(cryptoPaths.isEmpty())
    }

    @Test
    fun givenFoldersThatCannotBeCreated_whenStartingTheAccount_thenTheCallerGetsTheFailureAndNothingWasOpened() = runTest {
        storeAccount()
        val graph = createGraph(cachePath = root.resolve("file").apply { createNewFile() }.resolve("cache").path)

        assertFailsWith<IOException> { graph.runtime.start() }

        assertFalse(graph.runtime.backgroundWork.isInitialized())
        assertNull(storageProvider.get(userId))
    }

    @Test
    fun givenAnAccountThatIsNotStored_whenStartingIt_thenTheCallerGetsTheFailureAndNoWorkExists() = runTest {
        val graph = createGraph()

        assertFailsWith<IllegalStateException> { graph.runtime.start() }

        assertFalse(graph.runtime.backgroundWork.isInitialized())
    }

    @Test
    fun givenAnAccount_whenStartingIt_thenItsDatabaseIsOpenAndTheWorkStartsInItsOwnCoroutine() = runTest {
        storeAccount()
        val scope = CoroutineScope(Job() + StandardTestDispatcher(testScheduler))
        val graph = createGraph(scope = scope)

        graph.runtime.start()

        assertNotNull(storageProvider.get(userId))
        assertFalse(graph.runtime.backgroundWork.isInitialized())

        runCurrent()

        assertTrue(graph.runtime.backgroundWork.isInitialized())
        assertTrue(scope.coroutineContext.job.children.any())
        scope.coroutineContext.job.cancelAndJoin()
    }

    @Test
    fun givenObjectsThatTheAppOpened_whenClosingTheAccount_thenTheyAreClosed() = runTest {
        storeAccount()
        val graph = createGraph()
        val database = graph.userStorage.database
        val cells = graph.cells.value

        withContext(Dispatchers.Default) { graph.runtime.close() }

        assertTrue(cells.coroutineContext.job.isCompleted)
        assertTrue(database.isClosed)
    }

    @Test
    fun givenObjectsThatOthersCreated_whenStoppingOrClosing_thenTheRuntimeSeesAllOfThem() = runTest {
        storeAccount()
        val graph = createGraph()
        val runtime = graph.runtime

        runtime.backgroundWork.value
        graph.callManager
        graph.sendMultipartMessage

        val runtimeObjects = runtime.lazies()
        val resources = runtime.javaClass.declaredFields.single { it.type == AccountResources::class.java }
            .also { it.isAccessible = true }.get(runtime).lazies()
        assertEquals(setOf("backgroundWork", "syncExecutor", "cells", "callManager"), runtimeObjects.keys)
        assertEquals(setOf("proteusClientProvider", "mlsClientProvider", "network", "storage", "fileSystem"), resources.keys)
        assertEquals(emptySet(), (runtimeObjects + resources).filterValues { !it.isInitialized() }.keys)
    }

    private fun Any.lazies(): Map<String, Lazy<*>> = javaClass.declaredFields
        .filter { it.type == Lazy::class.java }
        .associate { field -> field.name to field.also { it.isAccessible = true }.get(this) as Lazy<*> }

    @Test
    fun givenTheBackgroundWork_whenCreatingIt_thenItWaitsToBeStarted() = runTest {
        storeAccount()

        createGraph().runtime.backgroundWork.value

        assertEquals(0, accountScope.coroutineContext.job.children.count())
    }

    @Test
    fun givenAFeatureScope_whenReadingOneUseCase_thenOnlyWhatItNeedsIsCreated() = runTest {
        storeAccount()
        val cryptoPaths = mutableListOf<String>()
        val graph = createGraph(RecordingRootPathsProvider(root.absolutePath, cryptoPaths))
        val conversations = ConversationScope(graph)
        val connection = ConnectionScope(graph)
        assertNull(storageProvider.get(userId))

        conversations.markConnectionRequestAsNotified
        assertNotNull(storageProvider.get(userId))
        assertTrue(cryptoPaths.isEmpty())

        connection.blockUser
        assertTrue(cryptoPaths.isNotEmpty())
    }

    private fun createGraph(
        rootPathsProvider: RootPathsProvider = logic.rootPathsProvider,
        userStorageProvider: UserStorageProvider = storageProvider,
        scope: CoroutineScope = accountScope,
        cachePath: String = "$root/cache",
    ): AccountGraph = createGraphFactory<AccountGraph.Factory>().create(
        AccountInputs(
            userId = userId,
            userAgent = UserAgent("account-graph-test"),
            kaliumConfigs = configs,
            clientConfig = ClientConfigImpl(),
            globalScope = logic.getGlobalScope(),
            globalCallManager = logic.globalCallManager,
            globalPreferences = GlobalPrefProvider(root.absolutePath, shouldEncryptData = false),
            globalDatabase = globalDatabase,
            authenticationScopeProvider = logic.authenticationScopeProvider,
            rootPathsProvider = rootPathsProvider,
            dataStoragePaths = DataStoragePaths(AssetsStorageFolder("$root/assets"), CacheFolder(cachePath), DBFolder("$root/db")),
            userStorageProvider = userStorageProvider,
            platformUserStorageProperties = PlatformUserStorageProperties(root.absolutePath, DatabaseStorageType.InMemory),
            networkProvider = networkProvider,
            networkStateObserver = logic.networkStateObserver,
            syncShutdownCoordinator = logic.syncShutdownCoordinator,
            userSessionScopeProvider = logic.userSessionScopeProvider.value,
            logoutCallback = logic.logoutCallbackManager,
            coreCryptoCentralFactory = { _, _ -> error("Not expected to open CoreCrypto") },
        ),
        coroutineScope = scope,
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

private class UnopenableDatabase : IllegalStateException()

private object FailingUserStorageProvider : UserStorageProvider() {
    override fun create(
        userId: UserId,
        shouldEncryptData: Boolean,
        platformProperties: PlatformUserStorageProperties,
        dbInvalidationControlEnabled: Boolean,
    ): UserStorage = throw UnopenableDatabase()
}

/** The crypto clients ask for their paths when they are created. */
private class RecordingRootPathsProvider(rootPath: String, private val cryptoPaths: MutableList<String>) : RootPathsProvider(rootPath) {
    override fun rootAccountPath(userId: UserId): String = "$rootPath/${userId.value}"
    override fun rootProteusPath(userId: UserId): String = "${rootAccountPath(userId)}/proteus".also(cryptoPaths::add)
    override fun rootMLSPath(userId: UserId): String = "${rootAccountPath(userId)}/mls".also(cryptoPaths::add)
}
