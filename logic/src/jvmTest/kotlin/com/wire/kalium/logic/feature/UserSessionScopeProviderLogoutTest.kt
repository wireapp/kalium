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
package com.wire.kalium.logic.feature

import com.wire.kalium.logic.CoreLogic
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.session.GetAllSessionsResult
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.persistence.dao.UserIDEntity
import com.wire.kalium.persistence.daokaliumdb.ServerConfigurationDAO
import com.wire.kalium.persistence.db.PlatformDatabaseData
import com.wire.kalium.persistence.db.StorageData
import com.wire.kalium.persistence.db.globalDatabaseProvider
import com.wire.kalium.util.KaliumDispatcherImpl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class UserSessionScopeProviderLogoutTest {

    @Test
    fun anotherProvidersWipeInvalidatesTheCachedSession() = runTest {
        // Session release drains with withTimeout; run on a real dispatcher so it is not measured in virtual time.
        withContext(Dispatchers.Default) { assertWipeInvalidatesOtherProvidersCachedSession() }
    }

    private suspend fun assertWipeInvalidatesOtherProvidersCachedSession() {
        val root = Files.createTempDirectory("shared-wipe").toFile()
        val userId = UserId("shared-wipe", "example.com")
        storeAccount(root, userId)
        fun newCore() = CoreLogic(root.absolutePath, KaliumConfigs(enableCalling = false, mockedRequests = emptyList()), "wipe-test")
        val first = newCore()
        val second = newCore()
        try {
            val owner = first.getSessionScope(userId)
            val cached = second.getSessionScope(userId)
            val database = owner.graph.userStorage.database
            // Only GLOBAL shares the builder. LOCAL providers have independent connections.
            if (database !== cached.graph.userStorage.database) return
            database.metadataDAO.insertValue("old", "test")
            // A database may only be closed once nothing uses it. The cached session itself stays active.
            listOf(owner, cached).forEach { it.stopBackgroundWork() }
            assertTrue(cached.coroutineContext.job.isActive)
            assertTrue(database.nuke())
            assertNull(second.userSessionScopeProvider.value.get(userId))
            assertTrue(cached.coroutineContext.job.isCancelled)
            val replacement = second.getSessionScope(userId)
            assertTrue(cached !== replacement)
            first.deleteSessionScope(userId)
            assertNull(replacement.graph.userStorage.database.metadataDAO.valueByKey("test"))
        } finally {
            first.deleteSessionScope(userId)
            second.deleteSessionScope(userId)
            first.getGlobalScope().coroutineContext.job.cancel()
            second.getGlobalScope().coroutineContext.job.cancel()
            root.deleteRecursively()
        }
    }

    @Test
    fun givenAccountWorkDoesNotStop_whenLoggingOut_thenLocalDataIsStillCleared() = runTest {
        val root = Files.createTempDirectory("logout-drain").toFile()
        val userId = UserId("user", "example.com")
        storeAccount(root, userId)
        val logic = CoreLogic(
            rootPath = root.absolutePath,
            kaliumConfigs = KaliumConfigs(enableCalling = false, mockedRequests = emptyList()),
            userAgent = "kalium-logout-test",
        )
        val provider = logic.userSessionScopeProvider.value
        val scope = provider.getOrCreate(userId)
        val release = CompletableDeferred<Unit>()
        val stuckWorker = scope.launch { withContext(NonCancellable) { release.await() } }
        var cleared = false
        try {
            assertTrue(provider.logout(userId, scope, prepare = {}, clearLocalData = { cleared = true }))
            assertTrue(cleared)
            assertFalse(scope.isCellsInitialized)
            assertNull(provider.get(userId))
        } finally {
            release.complete(Unit)
            stuckWorker.join()
            root.deleteRecursively()
        }
    }

    @Test
    fun givenInitializedCells_whenLoggingOut_thenCellsWorkDrainsBeforeLocalDataIsCleared() = runTest {
        val root = Files.createTempDirectory("logout-cells").toFile()
        val userId = UserId("user", "example.com")
        storeAccount(root, userId)
        val logic = CoreLogic(
            rootPath = root.absolutePath,
            kaliumConfigs = KaliumConfigs(enableCalling = false, mockedRequests = emptyList()),
            userAgent = "kalium-logout-test",
        )
        val provider = logic.userSessionScopeProvider.value
        val scope = provider.getOrCreate(userId)
        val cells = scope.cells
        val worker = cells.launch(start = CoroutineStart.UNDISPATCHED) { awaitCancellation() }
        try {
            assertTrue(scope.isCellsInitialized)
            withContext(Dispatchers.Default) {
                assertTrue(provider.logout(userId, scope, prepare = {}, clearLocalData = {
                    assertTrue(worker.isCompleted)
                    assertTrue(cells.coroutineContext.job.isCompleted)
                }))
            }
            assertNull(provider.get(userId))
        } finally {
            worker.cancel()
            logic.getGlobalScope().coroutineContext.job.cancel()
            root.deleteRecursively()
        }
    }

    @Test
    fun logoutClosesFileStorageAndReloginRetainsData() = runTest {
        val root = Files.createTempDirectory("logout-storage").toFile()
        val userId = UserId("user", "example.com")
        storeAccount(root, userId)
        val logic = CoreLogic(
            rootPath = root.absolutePath,
            kaliumConfigs = KaliumConfigs(enableCalling = false, mockedRequests = emptyList()),
            userAgent = "kalium-logout-test"
        )
        val provider = logic.userSessionScopeProvider.value
        try {
            val scope = provider.getOrCreate(userId)
            val metadata = scope.graph.userStorage.database.metadataDAO
            metadata.insertValue("kept", "test")
            assertEquals("kept", metadata.valueByKey("test"))
            assertTrue(provider.logout(userId, scope, prepare = {}, clearLocalData = {}))
            assertFailsWith<IllegalStateException> { metadata.valueByKey("test") }

            val reopened = provider.getOrCreate(userId)
            assertEquals("kept", reopened.graph.userStorage.database.metadataDAO.valueByKey("test"))
            assertTrue(provider.logout(userId, reopened, prepare = {}, clearLocalData = { reopened.graph.userStorage.database.nuke() }))
        } finally {
            provider.delete(userId)
            logic.getGlobalScope().coroutineContext.job.cancel()
            root.deleteRecursively()
        }
    }

    @Test
    fun logoutClosesTheCryptoClient() = runTest {
        val root = Files.createTempDirectory("logout-crypto").toFile()
        val userId = UserId("user", "example.com")
        storeAccount(root, userId)
        val logic = CoreLogic(
            rootPath = root.absolutePath,
            kaliumConfigs = KaliumConfigs(enableCalling = false, mockedRequests = emptyList()),
            userAgent = "kalium-logout-test"
        )
        val provider = logic.userSessionScopeProvider.value
        try {
            withContext(Dispatchers.Default) {
                val scope = provider.getOrCreate(userId)
                val proteus = scope.graph.proteusClientProvider.getOrCreate()
                proteus.transaction("fingerprint") { it.getLocalFingerprint() }
                assertTrue(provider.logout(userId, scope, prepare = {}, clearLocalData = {}))
                assertFails { proteus.transaction("fingerprint") { it.getLocalFingerprint() } }
            }
        } finally {
            provider.delete(userId)
            logic.getGlobalScope().coroutineContext.job.cancel()
            root.deleteRecursively()
        }
    }

    @Test
    fun givenClearingLocalDataFails_whenLoggingOut_thenTheEndedSessionIsStillDropped() = runTest {
        val root = Files.createTempDirectory("logout-failure").toFile()
        val userId = UserId("user", "example.com")
        storeAccount(root, userId)
        val logic = CoreLogic(root.absolutePath, KaliumConfigs(enableCalling = false, mockedRequests = emptyList()), "kalium-logout-test")
        val provider = logic.userSessionScopeProvider.value
        try {
            withContext(Dispatchers.Default) {
                val ended = provider.getOrCreate(userId)
                assertFailsWith<IllegalStateException> {
                    provider.logout(userId, ended, prepare = {}, clearLocalData = { error("disk full") })
                }
                assertNull(provider.get(userId))
                assertTrue(provider.getOrCreate(userId).coroutineContext.job.isActive)
            }
        } finally {
            withContext(Dispatchers.Default) { logic.shutdown() }
            root.deleteRecursively()
        }
    }

    @Test
    fun shutdownDrainsWorkAndClosesBothDatabasesWithoutLoggingOut() = runTest {
        val root = Files.createTempDirectory("core-shutdown").toFile()
        val userId = UserId("shutdown", "example.com")
        storeAccount(root, userId)
        fun newCore() = CoreLogic(
            rootPath = root.absolutePath,
            kaliumConfigs = KaliumConfigs(enableCalling = false, mockedRequests = emptyList()),
            userAgent = "kalium-shutdown-test"
        )
        val logic = newCore()
        try {
            val global = logic.getGlobalScope()
            val sessions = global.session.allSessionsIncludingInvalid
            assertIs<GetAllSessionsResult.Success>(sessions())
            val scope = logic.getSessionScope(userId)
            val metadata = scope.graph.userStorage.database.metadataDAO
            metadata.insertValue("kept", "test")
            val worker = scope.launch(start = CoroutineStart.UNDISPATCHED) { awaitCancellation() }

            List(2) { async(Dispatchers.Default) { logic.shutdown() } }.awaitAll()
            assertTrue(global.coroutineContext.job.isCompleted)
            assertTrue(worker.isCompleted)
            assertNull(logic.userStorageProvider.get(userId))
            assertIs<GetAllSessionsResult.Failure.Generic>(sessions())
            assertFailsWith<IllegalStateException> { metadata.valueByKey("test") }
            assertFailsWith<IllegalStateException> { logic.getGlobalScope() }
            assertFailsWith<IllegalStateException> { logic.getSessionScope(userId) }
            assertFailsWith<IllegalStateException> { logic.openSessionScope(userId) }

            val reopened = newCore()
            try {
                assertEquals("kept", reopened.getSessionScope(userId).graph.userStorage.database.metadataDAO.valueByKey("test"))
            } finally {
                reopened.shutdown()
            }
        } finally {
            logic.shutdown()
            root.deleteRecursively()
        }
    }

    @Test
    fun slowShutdownReportsCleanupFailureWithoutCancellingTheCaller() = runTest {
        val root = Files.createTempDirectory("slow-shutdown").toFile()
        val userId = UserId("slow-shutdown", "example.com")
        storeAccount(root, userId)
        val logic = CoreLogic(root.absolutePath, KaliumConfigs(enableCalling = false, mockedRequests = emptyList()), "shutdown-test")
        val scope = logic.getSessionScope(userId)
        val release = CompletableDeferred<Unit>()
        val worker = scope.launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { release.await() } }
        try {
            repeat(2) {
                val failure = assertFailsWith<IllegalStateException> { logic.shutdown() }
                assertFalse(failure is CancellationException)
                // Coroutine stack trace recovery may wrap the original exception on dispatcher changes.
                assertTrue(generateSequence<Throwable>(failure) { it.cause }.any { it is TimeoutCancellationException })
            }
            assertTrue(scope.graph.userStorage.database.isClosed)
        } finally {
            release.complete(Unit)
            worker.join()
            root.deleteRecursively()
        }
    }

    @Test
    fun shutdownBeforeFirstUseDoesNotCreateSessionProvider() = runTest {
        val root = Files.createTempDirectory("unused-core").toFile()
        try {
            val logic = CoreLogic(root.absolutePath, KaliumConfigs(enableCalling = false), "kalium-shutdown-test")
            logic.shutdown()
            assertFalse(logic.userSessionScopeProvider.isInitialized())
            assertFailsWith<IllegalStateException> { logic.getSessionScope(UserId("unused", "example.com")) }
            assertFalse(logic.userSessionScopeProvider.isInitialized())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun sessionSharesTheMLSKeyCacheAndThePkiEnvironmentLock() = runTest {
        val root = Files.createTempDirectory("shared-state").toFile()
        val userId = UserId("shared-state", "example.com")
        storeAccount(root, userId)
        val logic = CoreLogic(root.absolutePath, KaliumConfigs(enableCalling = false, mockedRequests = emptyList()), "shared-state-test")
        try {
            val scope = logic.getSessionScope(userId)
            // Both keep state in the instance, so a second one would have its own cache or lock.
            assertSame(scope.graph.mlsPublicKeysRepository, scope.graph.mlsPublicKeysRepository)
            assertSame(scope.graph.e2eiRepository, scope.graph.e2eiRepository)
            listOf<UserSessionScope.() -> Any>(
                { client }, { conversations }, { channels }, { debug }, { messages }, { giphy }, { users }, { search }, { team },
                { service }, { apps }, { calls }, { connection }, { meetings }, { multiPlatformBackup }, { cells }, { longWork },
            ).forEach { read -> assertSame(scope.read(), scope.read()) }
        } finally {
            withContext(Dispatchers.Default) { logic.shutdown() }
            root.deleteRecursively()
        }
    }

    private suspend fun storeAccount(root: File, userId: UserId) {
        val database = globalDatabaseProvider(
            platformDatabaseData = PlatformDatabaseData(StorageData.FileBacked(File(root, "global-storage"))),
            queriesContext = KaliumDispatcherImpl.io,
            passphrase = null,
        )
        try {
            database.serverConfigurationDAO.insert(
                ServerConfigurationDAO.InsertData(
                    id = SERVER_CONFIG_ID, apiBaseUrl = URL, accountBaseUrl = URL, webSocketBaseUrl = "wss://example.invalid",
                    blackListUrl = URL, teamsUrl = URL, websiteUrl = URL, title = "Test", isOnPremises = false,
                    federation = false, domain = userId.domain, commonApiVersion = 8,
                    apiProxyHost = null, apiProxyNeedsAuthentication = null, apiProxyPort = null,
                )
            )
            database.accountsDAO.insertOrReplace(UserIDEntity(userId.value, userId.domain), null, null, SERVER_CONFIG_ID, false)
        } finally {
            database.close()
        }
    }

    private suspend fun UserSessionScope.stopBackgroundWork() {
        val job = coroutineContext.job
        // Work that is still starting can add jobs, so wait only for the ones that were cancelled.
        while (job.children.any()) {
            job.children.toList().forEach { it.cancelAndJoin() }
        }
    }

    private companion object {
        const val SERVER_CONFIG_ID = "test-server"
        const val URL = "https://example.invalid"
    }
}
