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

@file:OptIn(com.wire.kalium.util.InternalKaliumApi::class, com.wire.kalium.util.DelicateKaliumApi::class)

package com.wire.kalium.logic

import app.cash.sqldelight.async.coroutines.synchronous

import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.logic.data.auth.AccountTokens
import com.wire.kalium.logic.data.session.SessionRepository
import com.wire.kalium.logic.data.session.StoreSessionParam
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.mls.CipherSuite
import com.wire.kalium.logic.data.mls.SupportedCipherSuite
import com.wire.kalium.logic.sync.receiving.ApplePreparedAccountStore
import dev.mokkery.mock
import dev.mokkery.everySuspend
import dev.mokkery.answering.calls
import dev.mokkery.matcher.any
import okio.FileSystem
import okio.Path.Companion.toPath
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.AccountSessionUnavailableException
import com.wire.kalium.logic.feature.AccountBusyException
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.sync.receiving.AccountRuntimeFailure
import com.wire.kalium.logic.sync.receiving.AppleAccountRuntimeOwner
import com.wire.kalium.logic.sync.receiving.AppleAccountRuntime
import com.wire.kalium.logic.data.client.toCrypto
import com.wire.kalium.cryptography.CryptoQualifiedClientId
import com.wire.kalium.cryptography.CryptoUserID
import com.wire.kalium.cryptography.MLSTransporter
import com.wire.kalium.cryptography.MLSEpochObserver
import com.wire.kalium.cryptography.MLSGroupId
import com.wire.kalium.cryptography.CommitBundle
import com.wire.kalium.cryptography.exceptions.ProteusException
import com.wire.kalium.persistence.kmmSettings.ApplePersistenceConfig
import com.wire.kalium.persistence.kmmSettings.GlobalPrefProvider
import com.wire.kalium.logic.util.databaseSecurityHelper
import com.wire.kalium.persistence.dao.UserIDEntity
import com.wire.kalium.persistence.daokaliumdb.ServerConfigurationDAO
import com.wire.kalium.persistence.db.PlatformDatabaseData
import com.wire.kalium.persistence.db.StorageData
import com.wire.kalium.persistence.db.globalDatabaseProvider
import com.wire.kalium.util.KaliumDispatcherImpl
import io.ktor.client.request.HttpSendPipeline
import io.ktor.client.request.get
import kotlinx.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.posix.getpid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class AppleAccountSessionTest {
    private val userId = UserId("fcbe2b38-c66a-4fbe-9e54-6fab39c017a4", "example.com")
    private val fileManager = NSFileManager.defaultManager

    @Test
    fun `queued screen lookup during logout and after release reports unavailable without reopening`() = runTest {
        withContext(Dispatchers.Default) {
            val (root, logic) = fixture(prepared = true)
            val scope = logic.openSessionScope(userId)
            val provider = logic.userSessionScopeProvider.value
            val preparing = CompletableDeferred<Unit>()
            val finishPreparation = CompletableDeferred<Unit>()
            val logout = async {
                provider.logout(userId, scope, prepare = {
                    preparing.complete(Unit)
                    finishPreparation.await()
                }, clearLocalData = {})
            }
            try {
                preparing.await()
                // The durable account and old UI still exist while preparation waits on network work.
                assertEquals(Either.Right(true), logic.getGlobalScope().sessionRepository.doesSessionExist(userId))
                assertFailsWith<AccountSessionUnavailableException> { logic.getSessionScope(userId) }
                assertNull(provider.get(userId))
                finishPreparation.complete(Unit)
                assertTrue(logout.await())
                assertFailsWith<AccountSessionUnavailableException> { logic.getSessionScope(userId) }
                // A stale factory must not reacquire ownership or create another account scope.
                val lease = assertIs<Either.Right<*>>(AppleAccountRuntimeOwner(root).tryAcquire(userId)).value
                    as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease
                lease.release()
            } finally {
                finishPreparation.complete(Unit)
                logout.join()
                logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            }
        }
    }

    @Test
    fun `synchronous lookup cannot construct an unowned account`() = runTest {
        val (root, logic) = fixture()
        try {
            assertFailsWith<IllegalStateException> { logic.getSessionScope(userId) }
            assertFalse(fileManager.fileExistsAtPath(logic.rootPathsProvider.rootAccountPath(userId)))
        } finally {
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            fileManager.removeItemAtPath(root, null)
        }
    }

    @Test
    fun `cancelled waiting app open creates no account storage`() = runTest {
        val (root, logic) = fixture()
        val owner = AppleAccountRuntimeOwner(root)
        val lease = assertIs<Either.Right<*>>(owner.tryAcquire(userId)).value
            as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease
        try {
            val opening = async { logic.openSessionScope(userId) }
            runCurrent()
            assertFalse(opening.isCompleted)
            assertFalse(fileManager.fileExistsAtPath(logic.rootPathsProvider.rootAccountPath(userId)))
            opening.cancelAndJoin()
            assertEquals(Either.Left(AccountRuntimeFailure.BUSY), owner.tryAcquire(userId))
        } finally {
            lease.release()
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            fileManager.removeItemAtPath(root, null)
        }
    }

    @Test
    fun `partial session construction retains account ownership`() = runTest {
        val (root, logic) = fixture()
        val owner = AppleAccountRuntimeOwner(root)
        try {
            // There is no prepared global account. Construction opens user SQLite before the
            // authenticated container rejects the missing account, exercising a real partial open.
            assertFailsWith<IllegalStateException> { logic.openSessionScope(userId) }
            assertTrue(fileManager.fileExistsAtPath("${logic.rootPathsProvider.rootAccountPath(userId)}/storage"))
            assertEquals(Either.Left(AccountRuntimeFailure.BUSY), owner.tryAcquire(userId))
            assertFailsWith<IllegalStateException> { logic.getSessionScope(userId) }
            assertFailsWith<IllegalStateException> { logic.openSessionScope(userId) }
            assertFailsWith<IllegalStateException> { logic.releaseSessionScope(userId) }
            assertEquals(Either.Left(AccountRuntimeFailure.BUSY), owner.tryAcquire(userId))
        } finally {
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            // The failed constructor's lease deliberately survives until this native process exits.
            // Its unique temporary root must likewise stay in place while that lease is held.
        }
    }

    @Test
    fun `background handoff keeps session and DAO identity while releasing ownership`() = runTest {
        withContext(Dispatchers.Default) {
            val (root, logic) = fixture(prepared = true)
            val first = logic.openSessionScope(userId)
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            val metadata = first.graph.userStorage.database.metadataDAO
            metadata.insertValue("before", "handoff-test")
            try {
                logic.enterBackground()
                kotlin.test.assertSame(first, logic.getSessionScope(userId))
                val pendingRead = async(start = CoroutineStart.UNDISPATCHED) { metadata.valueByKey("handoff-test") }
                assertFalse(pendingRead.isCompleted)
                val ordinaryOpen = async(start = CoroutineStart.UNDISPATCHED) { logic.openSessionScope(userId) }
                assertFalse(ordinaryOpen.isCompleted)
                val lease = assertIs<Either.Right<*>>(AppleAccountRuntimeOwner(root).tryAcquire(userId)).value
                    as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease
                val pending = async(start = CoroutineStart.UNDISPATCHED) { metadata.insertValue("after", "handoff-test") }
                assertFalse(pending.isCompleted)
                lease.release()
                val second = logic.reopen(userId)
                kotlin.test.assertSame(first, second)
                kotlin.test.assertSame(first, ordinaryOpen.await())
                pendingRead.await()
                pending.await()
                assertEquals("after", metadata.valueByKey("handoff-test"))
            } finally {
                logic.setForeground(true)
                logic.releaseSessionScope(userId)
            }
        }
    }

    @Test
    fun `reopening after background handoff waits for another owner cancellably`() = runTest {
        withContext(Dispatchers.Default) {
            val (root, logic) = fixture(prepared = true)
            val first = logic.openSessionScope(userId)
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            try {
                logic.enterBackground()
                val lease = assertIs<Either.Right<*>>(AppleAccountRuntimeOwner(root).tryAcquire(userId)).value
                    as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease
                val reopening = async { logic.reopen(userId) }
                delay(200)
                assertFalse(reopening.isCompleted)
                // The wait used to run inside the non-cancellable restore and outlived its caller.
                withTimeout(5.seconds) { reopening.cancelAndJoin() }
                lease.release()
                kotlin.test.assertSame(first, logic.openSessionScope(userId))
            } finally {
                logic.setForeground(true)
                logic.releaseSessionScope(userId)
            }
        }
    }

    @Test
    fun `an account whose first open was cancelled before a background handoff opens in the foreground`() = runTest {
        withContext(Dispatchers.Default) {
            val (root, logic) = fixture(prepared = true)
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            val lease = assertIs<Either.Right<*>>(AppleAccountRuntimeOwner(root).tryAcquire(userId)).value
                as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease
            try {
                val opening = async(start = CoroutineStart.UNDISPATCHED) { logic.openSessionScope(userId) }
                delay(200)
                assertFalse(opening.isCompleted)
                withTimeout(5.seconds) { opening.cancelAndJoin() }
                logic.enterBackground()
                logic.setForeground(true)
                lease.release()
                // Opens used to wait forever for a resume that skipped this account.
                withTimeout(30.seconds) { logic.openSessionScope(userId) }
            } finally {
                lease.release()
                logic.setForeground(true)
                logic.releaseSessionScope(userId)
            }
        }
    }

    @Test
    fun `reopening gives up on an account another process keeps and can reopen it later`() = runTest {
        withContext(Dispatchers.Default) {
            val (root, logic) = fixture(prepared = true)
            val first = logic.openSessionScope(userId)
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            try {
                logic.enterBackground()
                val lease = assertIs<Either.Right<*>>(AppleAccountRuntimeOwner(root).tryAcquire(userId)).value
                    as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease
                val busy = assertFailsWith<AccountBusyException> { logic.reopen(userId) }
                assertTrue(busy.holder.orEmpty().contains("pid=${getpid()}"), busy.holder)
                lease.release()
                kotlin.test.assertSame(first, logic.openSessionScope(userId))
            } finally {
                logic.setForeground(true)
                logic.releaseSessionScope(userId)
            }
        }
    }

    @Test
    fun `app closes real account storage before releasing and can reopen it`() = runTest {
        withContext(Dispatchers.Default) {
            val (root, logic) = fixture(prepared = true)
            val owner = AppleAccountRuntimeOwner(root)
            try {
                val first = logic.openSessionScope(userId)
                assertEquals(Either.Left(AccountRuntimeFailure.BUSY), owner.tryAcquire(userId))
                logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
                logic.releaseSessionScope(userId)
                val lease = assertIs<Either.Right<*>>(owner.tryAcquire(userId)).value
                    as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease
                lease.release()
                val second = logic.openSessionScope(userId)
                assertNotSame(first, second)
                assertFalse(logic.userSessionScopeProvider.value.logout(userId, first, { error("Stale logout ran") }, { error("Stale clear ran") }))
                assertEquals(Either.Left(AccountRuntimeFailure.BUSY), owner.tryAcquire(userId))
                logic.releaseSessionScope(userId)
            } finally {
                logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
                // CoreLogic's global database has process lifetime; keep its unique root until exit.
            }
        }
    }

    @Test
    fun `cancelled session removal waits for ownership before changing the account`() = runTest {
        val (root, logic) = fixture(prepared = true)
        val owner = AppleAccountRuntimeOwner(root)
        val lease = assertIs<Either.Right<*>>(owner.tryAcquire(userId)).value
            as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease
        try {
            val removal = async { logic.getGlobalScope().deleteSession(userId) }
            runCurrent()
            assertFalse(removal.isCompleted)
            removal.cancelAndJoin()
            assertEquals(Either.Right(true), logic.getGlobalScope().sessionRepository.doesSessionExist(userId))
            assertFalse(fileManager.fileExistsAtPath(logic.rootPathsProvider.rootAccountPath(userId)))
            assertEquals(Either.Left(AccountRuntimeFailure.BUSY), owner.tryAcquire(userId))
        } finally {
            lease.release()
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun `release and duplicate logout wait for the complete originating logout`() = runTest {
        withContext(Dispatchers.Default) {
            val (root, logic) = fixture(prepared = true)
            val scope = logic.openSessionScope(userId)
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            val provider = logic.userSessionScopeProvider.value
            val cells = scope.cells
            val cellsWorker = cells.launch(start = CoroutineStart.UNDISPATCHED) { awaitCancellation() }
            val entered = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val logout = async {
                provider.logout(userId, scope, {
                    entered.complete(Unit)
                    finish.await()
                }, {
                    assertTrue(cellsWorker.isCompleted)
                    assertTrue(cells.coroutineContext.job.isCompleted)
                })
            }
            entered.await()
            val duplicate = async(start = CoroutineStart.UNDISPATCHED) {
                provider.logout(userId, scope, { error("Duplicate logout ran") }, { error("Duplicate clear ran") })
            }
            val release = async(start = CoroutineStart.UNDISPATCHED) { logic.releaseSessionScope(userId) }
            assertFalse(duplicate.isCompleted)
            assertFalse(release.isCompleted)
            assertEquals(Either.Left(AccountRuntimeFailure.BUSY), AppleAccountRuntimeOwner(root).tryAcquire(userId))
            finish.complete(Unit)
            assertTrue(logout.await())
            assertFalse(duplicate.await())
            release.await()
        }
    }

    @Test
    fun `cancelled credential installation cannot write before ownership`() = runTest {
        val (root, logic) = fixture(prepared = true)
        val owner = AppleAccountRuntimeOwner(root)
        val lease = assertIs<Either.Right<*>>(owner.tryAcquire(userId)).value
            as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease
        val repository = mock<SessionRepository>()
        everySuspend { repository.storeSession(any()) } calls { error("Credentials changed without ownership") }
        try {
            val storing = async { logic.userSessionScopeProvider.value.storeSession(session(), repository) }
            runCurrent()
            assertFalse(storing.isCompleted)
            storing.cancelAndJoin()
            assertFalse(fileManager.fileExistsAtPath(logic.rootPathsProvider.rootAccountPath(userId)))
        } finally {
            lease.release()
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun `credential replacement closes old workers and revokes readiness before writing`() = runTest {
        withContext(Dispatchers.Default) {
            val (root, logic) = fixture(prepared = true)
            val previous = logic.openSessionScope(userId)
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            val ready = "${logic.rootPathsProvider.rootAccountPath(userId)}/notification-extension-ready.json".toPath()
            FileSystem.SYSTEM.write(ready) { writeUtf8("old readiness") }
            val repository = mock<SessionRepository>()
            everySuspend { repository.storeSession(any()) } calls {
                assertTrue(previous.coroutineContext.job.isCompleted)
                assertFalse(FileSystem.SYSTEM.exists(ready))
                assertEquals(Either.Left(AccountRuntimeFailure.BUSY), AppleAccountRuntimeOwner(root).tryAcquire(userId))
                assertFailsWith<IllegalStateException> { logic.getSessionScope(userId) }
                Either.Right(Unit)
            }
            assertEquals(Either.Right(Unit), logic.userSessionScopeProvider.value.storeSession(session(), repository))
            assertNotSame(previous, logic.openSessionScope(userId))
            logic.releaseSessionScope(userId)
        }
    }

    @Test
    fun `failed credential installation stays unready and retains ownership`() = runTest {
        val (root, logic) = fixture(prepared = true)
        val accountRoot = logic.rootPathsProvider.rootAccountPath(userId)
        assertTrue(fileManager.createDirectoryAtPath(accountRoot, true, null, null))
        val ready = "$accountRoot/notification-extension-ready.json".toPath()
        FileSystem.SYSTEM.write(ready) { writeUtf8("old readiness") }
        val repository = mock<SessionRepository>()
        everySuspend { repository.storeSession(any()) } calls { Either.Left(StorageFailure.DataNotFound) }
        assertIs<Either.Left<*>>(logic.userSessionScopeProvider.value.storeSession(session(), repository))
        assertFalse(FileSystem.SYSTEM.exists(ready))
        assertEquals(Either.Left(AccountRuntimeFailure.BUSY), AppleAccountRuntimeOwner(root).tryAcquire(userId))
        assertFailsWith<IllegalStateException> { logic.openSessionScope(userId) }
        logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
    }

    @Test
    fun `failed readiness revocation prevents account removal`() = runTest {
        val (root, logic) = fixture(prepared = true)
        val ready = "${logic.rootPathsProvider.rootAccountPath(userId)}/notification-extension-ready.json"
        assertTrue(fileManager.createDirectoryAtPath(ready, true, null, null))
        assertIs<Either.Left<*>>(logic.userSessionScopeProvider.value.deleteSession(userId, logic.getGlobalScope().sessionRepository))
        assertEquals(Either.Right(true), logic.getGlobalScope().sessionRepository.doesSessionExist(userId))
        assertEquals(Either.Left(AccountRuntimeFailure.BUSY), AppleAccountRuntimeOwner(root).tryAcquire(userId))
        assertFalse(fileManager.fileExistsAtPath("${logic.rootPathsProvider.rootAccountPath(userId)}/storage"))
        logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
    }

    @Test
    fun `prepared real Proteus and MLS stores stay ready across reopen and handoff`() = runTest {
        withContext(Dispatchers.Default) {
            val (root, logic, keychainConfig) = fixture(prepared = true)
            val first = logic.openSessionScope(userId)
            val clientId = ClientId("abc123")
            val cipher = CipherSuite.MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519
            assertIs<Either.Right<*>>(logic.getGlobalScope().sessionRepository.storeSession(session()))
            assertIs<Either.Right<*>>(first.graph.clientRepository.persistClientId(clientId))
            val proteus = first.graph.proteusClientProvider.getOrCreate()
            val fingerprint = proteus.transaction("app-fingerprint") { it.getLocalFingerprint() }
            assertIs<Either.Right<*>>(first.graph.userConfigRepository.setMLSEnabled(true))
            assertIs<Either.Right<*>>(first.graph.userConfigRepository.setSupportedCipherSuite(SupportedCipherSuite(listOf(cipher), cipher)))
            val mls = assertIs<Either.Right<com.wire.kalium.cryptography.MLSClient>>(first.graph.mlsClientProvider.getMLSClient(clientId)).value
            mls.initializeBasicCredential()
            val publicKey = mls.getPublicKey().first.toList()
            assertIs<Either.Right<*>>(first.graph.clientRepository.setHasRegisteredMLSClient())
            assertIs<Either.Right<*>>(logic.userSessionScopeProvider.value.prepareReceiving(userId, first))
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            logic.releaseSessionScope(userId)
            val owner = AppleAccountRuntimeOwner(root)
            val lease = assertIs<Either.Right<*>>(owner.tryAcquire(userId)).value
                as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease
            val prepared = assertNotNull(ApplePreparedAccountStore(root, userId).read(lease))
            assertEquals(cipher, prepared.mlsCipherSuite)
            assertEquals(clientId.value, prepared.clientId)
            lease.release()
            assertEquals(Either.Right(fingerprint), AppleAccountRuntime.use(root, userId, keychainConfig, "nse-test", emptyMap()) { runtime ->
                assertEquals(Either.Left(AccountRuntimeFailure.BUSY), owner.tryAcquire(userId))
                assertNotNull(runtime.network.clientApi)
                val receivingMLS = checkNotNull(runtime.mlsCoreCrypto).mlsClient(
                    CryptoQualifiedClientId(clientId.value, CryptoUserID(userId.value, userId.domain)), cipher.toCrypto(),
                    object : MLSTransporter {
                        override suspend fun sendCommitBundle(commitBundle: CommitBundle) { error("Unexpected outgoing commit") }
                    },
                    object : MLSEpochObserver {
                        override suspend fun onEpochChange(groupId: MLSGroupId, epoch: ULong) { error("Unexpected epoch change") }
                    },
                    runtime.processingScope
                )
                assertEquals(publicKey, receivingMLS.getPublicKey().first.toList())
                runtime.proteusCoreCrypto.proteusClient().transaction("extension-fingerprint") { it.getLocalFingerprint() }
            })
            val ready = "${logic.rootPathsProvider.rootAccountPath(userId)}/notification-extension-ready.json".toPath()
            val second = logic.openSessionScope(userId)
            // The app can die while it owns the account: opening and resuming keep readiness for the extensions.
            assertTrue(FileSystem.SYSTEM.exists(ready))
            logic.enterBackground()
            kotlin.test.assertSame(second, logic.reopen(userId))
            assertTrue(FileSystem.SYSTEM.exists(ready))
            assertEquals(fingerprint, second.graph.proteusClientProvider.getOrCreate().transaction("reopened-fingerprint") {
                it.getLocalFingerprint()
            })
            val reopenedMLS = assertIs<Either.Right<com.wire.kalium.cryptography.MLSClient>>(second.graph.mlsClientProvider.getMLSClient()).value
            assertEquals(publicKey, reopenedMLS.getPublicKey().first.toList())
            assertIs<Either.Right<*>>(logic.userSessionScopeProvider.value.storeSession(session(), logic.getGlobalScope().sessionRepository))
            val third = logic.openSessionScope(userId)
            assertIs<Either.Right<*>>(logic.userSessionScopeProvider.value.prepareReceiving(userId, third))
            // Registration revokes readiness, and releasing never publishes it again.
            logic.userSessionScopeProvider.value.invalidateReceiving(userId, third)
            logic.releaseSessionScope(userId)
            val afterInvalidation = assertIs<Either.Right<*>>(owner.tryAcquire(userId)).value
                as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease
            assertNull(ApplePreparedAccountStore(root, userId).read(afterInvalidation))
            afterInvalidation.release()
            // Files and credentials alone cannot authorize an interrupted registration, including
            // after a fresh scope opens with no readiness record.
            logic.openSessionScope(userId)
            logic.releaseSessionScope(userId)
            val afterReopen = assertIs<Either.Right<*>>(owner.tryAcquire(userId)).value
                as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease
            assertNull(ApplePreparedAccountStore(root, userId).read(afterReopen))
            afterReopen.release()
        }
    }

    @Test
    fun `background handoff drains crypto callback writes without replacing the session`() = runTest {
        withContext(Dispatchers.Default) {
            val (root, logic) = fixture(prepared = true)
            val scope = logic.openSessionScope(userId)
            assertIs<Either.Right<*>>(logic.getGlobalScope().sessionRepository.storeSession(session()))
            assertIs<Either.Right<*>>(scope.graph.clientRepository.persistClientId(ClientId("abc123")))
            val proteus = scope.graph.proteusClientProvider.getOrCreate()
            assertIs<Either.Right<*>>(logic.userSessionScopeProvider.value.prepareReceiving(userId, scope))
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            val entered = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val worker = async {
                proteus.transaction("handoff-callback") {
                    entered.complete(Unit)
                    finish.await()
                    scope.graph.userStorage.database.metadataDAO.insertValue(value = "committed", key = "crypto-callback")
                }
            }
            entered.await()
            val handoff = async(start = CoroutineStart.UNDISPATCHED) { logic.enterBackground() }
            try {
                assertFalse(handoff.isCompleted)
                finish.complete(Unit)
                worker.await()
                handoff.await()
                val lease = assertIs<Either.Right<*>>(AppleAccountRuntimeOwner(root).tryAcquire(userId)).value
                    as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease
                lease.release()
                kotlin.test.assertSame(scope, logic.reopen(userId))
                assertEquals("committed", scope.graph.userStorage.database.metadataDAO.valueByKey("crypto-callback"))
                // The retained client must lazily open a new native generation after the handoff.
                assertTrue(proteus.newPreKeysAuto(1).isNotEmpty())
            } finally {
                finish.complete(Unit)
                worker.await()
                handoff.await()
                logic.setForeground(true)
                logic.releaseSessionScope(userId)
            }
        }
    }

    @Test
    fun `background handoff interrupts a request holding a crypto transaction within four seconds`() = runTest {
        withContext(Dispatchers.Default) {
            val (root, logic) = fixture(prepared = true)
            val scope = logic.openSessionScope(userId)
            assertIs<Either.Right<*>>(logic.getGlobalScope().sessionRepository.storeSession(session()))
            assertIs<Either.Right<*>>(scope.graph.clientRepository.persistClientId(ClientId("abc123")))
            val proteus = scope.graph.proteusClientProvider.getOrCreate()
            assertIs<Either.Right<*>>(logic.userSessionScopeProvider.value.prepareReceiving(userId, scope))
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            val entered = CompletableDeferred<Unit>()
            // A read receipt can wait for HTTP from inside a non-cancellable native crypto callback.
            scope.graph.authenticatedNetworkContainer.cellsHttpClient.sendPipeline.intercept(HttpSendPipeline.Before) {
                entered.complete(Unit)
                awaitCancellation()
            }
            val worker = async {
                runCatching {
                    proteus.transaction("background-request") { scope.graph.authenticatedNetworkContainer.cellsHttpClient.get("handoff-test") }
                }
            }
            try {
                withTimeout(10.seconds) { entered.await() }
                // iOS suspended the app about 4.8 s after backgrounding, while the release still waited on a request.
                withTimeout(4.seconds) { logic.enterBackground() }
                val failure = assertIs<ProteusException>(worker.await().exceptionOrNull())
                assertIs<IOException>(failure.cause)
                val lease = assertIs<Either.Right<*>>(AppleAccountRuntimeOwner(root).tryAcquire(userId)).value
                    as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease
                lease.release()
                kotlin.test.assertSame(scope, logic.reopen(userId))
                assertTrue(proteus.newPreKeysAuto(1).isNotEmpty())
            } finally {
                // Unblock the worker if the release missed the deadline, so the test ends.
                withContext(NonCancellable) {
                    scope.runtime.failNetworkRequests { worker.await() }
                    logic.setForeground(true)
                    logic.releaseSessionScope(userId)
                }
            }
        }
    }

    @Test
    fun `release times out draining a real crypto transaction before readiness validation`() = runTest {
        withContext(Dispatchers.Default) {
            val (root, logic) = fixture(prepared = true)
            val scope = logic.openSessionScope(userId)
            assertIs<Either.Right<*>>(logic.getGlobalScope().sessionRepository.storeSession(session()))
            assertIs<Either.Right<*>>(scope.graph.clientRepository.persistClientId(ClientId("abc123")))
            val proteus = scope.graph.proteusClientProvider.getOrCreate()
            assertIs<Either.Right<*>>(logic.userSessionScopeProvider.value.prepareReceiving(userId, scope))
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            val entered = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val worker = scope.launch {
                proteus.transaction("stalled-worker") {
                    entered.complete(Unit)
                    finish.await()
                }
            }
            entered.await()
            try {
                assertFailsWith<TimeoutCancellationException> { logic.releaseSessionScope(userId) }
                assertEquals(Either.Left(AccountRuntimeFailure.BUSY), AppleAccountRuntimeOwner(root).tryAcquire(userId))
                assertFailsWith<IllegalStateException> { logic.openSessionScope(userId) }
            } finally {
                finish.complete(Unit)
                worker.join()
                // The failed drain deliberately quarantines this account until process exit.
            }
            // Its background release fails too: only the process's exit lets this lock go, and nothing holds it.
            logic.setForeground(false)
            assertFalse(logic.releaseBackgroundAccounts())
            assertTrue(logic.lockedAccounts().hasUnreleasable)
            assertFalse(logic.lockedAccounts().hasHolds)
        }
    }

    @Test
    fun `background keeps the lock free for a login and for an open that waited on another process`() = runTest {
        withContext(Dispatchers.Default) {
            val (root, logic) = fixture(prepared = true)
            val owner = AppleAccountRuntimeOwner(root)
            val extension = assertIs<Either.Right<*>>(owner.tryAcquire(userId)).value
                as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease
            val opening = async { logic.openSessionScope(userId) }
            delay(200)
            logic.setForeground(false)
            extension.release()
            val login = async {
                logic.userSessionScopeProvider.value.storeSession(session(), logic.getGlobalScope().sessionRepository)
            }
            delay(500)
            assertFalse(opening.isCompleted)
            assertFalse(login.isCompleted)
            // Neither took the account once the app lost its execution time, so the extensions can.
            (assertIs<Either.Right<*>>(owner.tryAcquire(userId)).value as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease)
                .release()
            logic.setForeground(true)
            withTimeout(10.seconds) {
                opening.await()
                assertEquals(Either.Right(Unit), login.await())
            }
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            logic.releaseSessionScope(userId)
        }
    }

    @Test
    fun `a hold keeps its account in the background and an open waiting through a logout opens in the foreground`() = runTest {
        withContext(Dispatchers.Default) {
            val (root, logic) = fixture(prepared = true)
            val owner = AppleAccountRuntimeOwner(root)
            val first = logic.openSessionScope(userId)
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            val hold = logic.holdSessionScope(userId, "CALL")
            kotlin.test.assertSame(first, hold.scope)
            logic.enterBackground()
            assertEquals(Either.Left(AccountRuntimeFailure.BUSY), owner.tryAcquire(userId))
            assertTrue(logic.lockedAccounts().hasHolds)
            assertTrue("=CALL@" in logic.lockedAccounts().toString(), logic.lockedAccounts().toString())
            val entered = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val logout = async {
                logic.userSessionScopeProvider.value.logout(userId, first, {
                    entered.complete(Unit)
                    finish.await()
                }, {})
            }
            entered.await()
            // The release drains the logout, which replaces the account's gate meanwhile.
            val releasing = async { hold.release() }
            val opening = try {
                delay(200)
                // Still releasing, not failed: nothing to end the app for.
                assertFalse(logic.lockedAccounts().hasUnreleasable, logic.lockedAccounts().toString())
                async { logic.openSessionScope(userId) }
            } finally {
                finish.complete(Unit)
            }
            assertTrue(logout.await())
            releasing.await()
            (assertIs<Either.Right<*>>(owner.tryAcquire(userId)).value as com.wire.kalium.logic.sync.receiving.AccountRuntimeLease)
                .release()
            assertFalse(opening.isCompleted)
            logic.setForeground(true)
            assertNotSame(first, withTimeout(10.seconds) { opening.await() })
            logic.releaseSessionScope(userId)
        }
    }

    /**
     * As the app does when iOS ends its foreground time: no new locks, then every account no hold keeps is released.
     * Cleanup that may follow a failure here sets the foreground first: releasing an account waits for execution time.
     */
    private suspend fun CoreLogic.enterBackground() {
        setForeground(false)
        assertTrue(releaseBackgroundAccounts())
    }

    /** As the app does on its return: an account the background release paused opens again on first use. */
    private suspend fun CoreLogic.reopen(userId: UserId) = setForeground(true).let { openSessionScope(userId) }

    private fun session() = StoreSessionParam(
        serverConfigId = "test-server", ssoId = null,
        accountTokens = AccountTokens(userId, "access", "refresh", "Bearer", "cookie"),
        proxyCredentials = null, managedBy = null, isPersistentWebSocketEnabled = false,
    )

    private suspend fun fixture(prepared: Boolean = false): Triple<String, CoreLogic, ApplePersistenceConfig> {
        val identity = NSUUID.UUID().UUIDString
        val root = "${NSTemporaryDirectory()}kalium-account-session-$identity"
        assertTrue(fileManager.createDirectoryAtPath(root, true, null, null))
        val keychainConfig = ApplePersistenceConfig("com.wire.kalium.test.$identity", keychainAccessibility = null)
        if (prepared) {
            val secret = databaseSecurityHelper(GlobalPrefProvider(keychainConfig).passphraseStorage)
                .globalDBKeyMaterial(databaseExists = false).rawKey
            val database = globalDatabaseProvider(
                PlatformDatabaseData(StorageData.FileBacked("$root/global-storage")), KaliumDispatcherImpl.io, secret, enableWAL = true
            )
            try {
                database.serverConfigurationDAO.insert(ServerConfigurationDAO.InsertData(
                    id = "test-server", apiBaseUrl = "https://example.invalid", accountBaseUrl = "https://example.invalid",
                    webSocketBaseUrl = "wss://example.invalid", blackListUrl = "https://example.invalid",
                    teamsUrl = "https://example.invalid", websiteUrl = "https://example.invalid", title = "Test",
                    isOnPremises = false, federation = false, domain = userId.domain, commonApiVersion = 8,
                    apiProxyHost = null, apiProxyNeedsAuthentication = null, apiProxyPort = null,
                ))
                database.accountsDAO.insertOrReplace(
                    UserIDEntity(userId.value, userId.domain), null, null, "test-server", false, null,
                )
            } finally {
                database.close()
            }
        }
        val logic = CoreLogic(
            rootPath = root,
            keychainConfig = keychainConfig,
            kaliumConfigs = KaliumConfigs(enableCalling = false, mockedRequests = emptyList()),
            userAgent = "kalium-native-account-test",
            useInMemoryStorage = !prepared,
        )
        return Triple(root, logic, keychainConfig)
    }
}
