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

package com.wire.kalium.userstorage.di

import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.persistence.dao.UserIDEntity
import com.wire.kalium.persistence.db.clearInMemoryDatabase
import com.wire.kalium.persistence.db.inMemoryDatabase
import com.wire.kalium.util.KaliumDispatcherImpl
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class UserStorageProviderTest {
    private val testUserId: UserId = QualifiedID(
        value = "userstorage-provider-test-user",
        domain = "wire.test"
    )
    private val testProperties = PlatformUserStorageProperties(
        rootPath = "test-root",
        databaseInfo = DatabaseStorageType.InMemory
    )
    private val testUserIdEntity = UserIDEntity(testUserId.value, testUserId.domain)

    @Test
    fun givenSameProvider_whenGetOrCreateSameUser_thenStorageIsCreatedOnce() {
        val createCount = AtomicInteger(0)
        val provider = TestUserStorageProvider(createCount)

        val firstStorage = provider.getOrCreate(
            userId = testUserId,
            platformUserStorageProperties = testProperties,
            shouldEncryptData = false,
            dbInvalidationControlEnabled = false
        )
        val secondStorage = provider.getOrCreate(
            userId = testUserId,
            platformUserStorageProperties = testProperties,
            shouldEncryptData = false,
            dbInvalidationControlEnabled = false
        )

        assertEquals(1, createCount.get())
        assertSame(firstStorage, secondStorage)

        cleanup(provider)
    }

    @Test
    fun givenTwoProviders_whenOpeningTheSameUser_thenEachKeepsItsOwnStorage() {
        val createCount = AtomicInteger(0)
        val first = TestUserStorageProvider(createCount)
        val second = TestUserStorageProvider(createCount)
        fun UserStorageProvider.open() = getOrCreate(testUserId, testProperties, false, false)

        val firstStorage = first.open()
        assertNull(second.remove(testUserId))
        assertNotSame(firstStorage, second.open())
        assertEquals(2, createCount.get())
        assertSame(firstStorage, first.get(testUserId))

        cleanup(first, second)
    }

    @Test
    fun removedFileStorageCanBeClosedAndOpenedAgain() = runBlocking {
        val directory = Files.createTempDirectory("user-storage").toFile()
        val properties = PlatformUserStorageProperties(directory.path, DatabaseStorageType.FiledBacked(directory))
        val provider = PlatformUserStorageProvider()
        fun UserStorageProvider.open() = getOrCreate(testUserId, properties, false, false).database
        try {
            val database = provider.open()
            assertSame(database, provider.open())
            database.metadataDAO.insertValue("kept", "test")
            assertEquals("kept", database.metadataDAO.valueByKey("test"))
            assertSame(database, provider.remove(testUserId)?.database)
            database.close()
            assertFailsWith<IllegalStateException> { database.metadataDAO.valueByKey("test") }
            assertFalse(directory.resolve("main.db-wal").exists())
            assertFalse(directory.resolve("main.db-shm").exists())
            val reopened = provider.open()
            assertNotSame(database, reopened)
            assertEquals("kept", reopened.metadataDAO.valueByKey("test"))
            reopened.nuke()
            provider.remove(testUserId)
            assertFalse(directory.resolve("main.db").exists())
        } finally {
            provider.remove(testUserId)?.database?.close()
            directory.deleteRecursively()
        }
        Unit
    }

    @Test
    fun wipeInvalidatesTheCachedStorage() = runBlocking {
        val directory = Files.createTempDirectory("user-storage-wipe").toFile()
        val properties = PlatformUserStorageProperties(directory.path, DatabaseStorageType.FiledBacked(directory))
        val provider = PlatformUserStorageProvider()
        fun UserStorageProvider.open() = getOrCreate(testUserId, properties, false, false).database
        try {
            val original = provider.open()
            original.metadataDAO.insertValue("removed", "test")
            original.nuke()
            assertNull(provider.get(testUserId))
            provider.remove(testUserId)

            val reopened = provider.open()
            assertNotSame(original, reopened)
            assertFalse(original.nuke())
            assertNull(reopened.metadataDAO.valueByKey("test"))
            reopened.metadataDAO.insertValue("new", "test")
            assertSame(reopened, provider.open())
            assertTrue(directory.resolve("main.db").isFile)
        } finally {
            provider.remove(testUserId)?.database?.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun storageCannotBeOpenedUntilTheWipeHasDeletedTheFile() = runBlocking {
        val directory = Files.createTempDirectory("user-storage-drain").toFile()
        val properties = PlatformUserStorageProperties(directory.path, DatabaseStorageType.FiledBacked(directory))
        val provider = PlatformUserStorageProvider()
        fun UserStorageProvider.open() = getOrCreate(testUserId, properties, false, false).database
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            val database = provider.open()
            val writer = async(Dispatchers.IO) {
                database.writeMessageEffects {
                    started.countDown()
                    check(release.await(15, TimeUnit.SECONDS))
                }
            }
            assertTrue(started.await(10, TimeUnit.SECONDS))
            val wipe = async(Dispatchers.IO) { database.nuke() }
            try {
                withTimeout(10_000) { while (!database.isWiping) yield() }
                assertNull(provider.get(testUserId))
                assertNull(provider.remove(testUserId))
                assertFailsWith<IllegalStateException> { provider.open() }
            } finally {
                release.countDown()
            }
            writer.await()
            assertTrue(wipe.await())
            assertNotSame(database, provider.open())
        } finally {
            release.countDown()
            provider.remove(testUserId)?.database?.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun inMemoryStorageSurvivesProviderEviction() = runBlocking {
        val provider = PlatformUserStorageProvider()
        try {
            val database = provider.getOrCreate(testUserId, testProperties, false, false).database
            database.metadataDAO.insertValue("kept", "test")
            provider.remove(testUserId)
            val reopened = provider.getOrCreate(testUserId, testProperties, false, false).database
            assertSame(database, reopened)
            assertEquals("kept", reopened.metadataDAO.valueByKey("test"))
        } finally {
            cleanup(provider)
        }
    }

    @Test
    fun givenDifferentRootPaths_whenOpeningInMemoryStorageOfTheSameUser_thenDatabasesAreIsolated() = runBlocking {
        val first = PlatformUserStorageProvider()
        val second = PlatformUserStorageProvider()
        fun UserStorageProvider.open(rootPath: String) =
            getOrCreate(testUserId, PlatformUserStorageProperties(rootPath, DatabaseStorageType.InMemory), false, false).database
        try {
            first.open("first-root").metadataDAO.insertValue("first", "test")
            assertNull(second.open("second-root").metadataDAO.valueByKey("test"))
            assertEquals("first", first.open("first-root").metadataDAO.valueByKey("test"))
        } finally {
            listOf("first-root", "second-root").forEach { clearInMemoryDatabase(testUserIdEntity, it) }
            cleanup(first, second)
        }
    }

    @Test
    fun givenWipedInMemoryStorage_whenOpeningItAgain_thenANewDatabaseIsCreated() = runBlocking {
        val provider = PlatformUserStorageProvider()
        try {
            val wiped = provider.getOrCreate(testUserId, testProperties, false, false).database
            wiped.metadataDAO.insertValue("wiped", "test")
            wiped.nuke()
            provider.remove(testUserId)
            val reopened = provider.getOrCreate(testUserId, testProperties, false, false).database
            assertNotSame(wiped, reopened)
            assertNull(reopened.metadataDAO.valueByKey("test"))
        } finally {
            clearInMemoryDatabase(testUserIdEntity, testProperties.rootPath)
            cleanup(provider)
        }
    }

    private fun cleanup(vararg providers: UserStorageProvider) {
        providers.forEach { it.remove(testUserId)?.database?.nuke() }
        clearInMemoryDatabase(testUserIdEntity)
    }

    private class TestUserStorageProvider(
        private val createCount: AtomicInteger
    ) : UserStorageProvider() {

        override fun create(
            userId: UserId,
            shouldEncryptData: Boolean,
            platformProperties: PlatformUserStorageProperties,
            dbInvalidationControlEnabled: Boolean
        ): UserStorage {
            createCount.incrementAndGet()
            val userIdEntity = UserIDEntity(userId.value, userId.domain)
            return UserStorage(inMemoryDatabase(userIdEntity, KaliumDispatcherImpl.io))
        }
    }
}
