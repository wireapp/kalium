package com.wire.kalium.logic.data.client

import com.wire.kalium.cryptography.exceptions.ProteusStorageMigrationException
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.persistence.dbPassphrase.PassphraseStorage
import com.wire.kalium.util.FileUtil
import com.wire.kalium.util.KaliumDispatcherImpl
import dev.mokkery.answering.calls
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.nio.file.Paths
import kotlin.io.encoding.Base64
import kotlin.io.path.createDirectories
import kotlin.io.path.createDirectory
import kotlin.io.path.createFile
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.test.assertFails
import kotlin.test.assertFalse

class ProteusClientProviderTest {

    @Test
    fun givenGettingOrCreatingAProteusClient_whenMigrationPerformedAndFails_thenCatchErrorAndStartRecovery() = runTest {
        // given
        val (arrangement, proteusClientProvider) = Arrangement()
            .withCorruptedProteusStorage()
            .arrange()

        // when - then
        try {
            proteusClientProvider.getOrCreate()
        } catch (e: ProteusStorageMigrationException) {
            verifySuspend(mode = VerifyMode.exactly(1)) { arrangement.proteusMigrationRecoveryHandler.clearClientData(any()) }
        }
    }

    @Test
    fun givenNativeOpenFailed_whenRetrying_thenOpensAndCleansUp() = runTest {
        val (arrangement, proteusClientProvider) = Arrangement().arrange()
        // A directory in place of the keystore makes CoreCrypto fail to open it.
        val keystore = Paths.get(arrangement.rootProteusPath, Arrangement.KEYSTORE_NAME).createDirectories()

        assertFails { proteusClientProvider.getOrCreate() }

        keystore.deleteExisting()
        proteusClientProvider.getOrCreate()
        proteusClientProvider.clearLocalFiles()
        assertFalse(Paths.get(arrangement.rootProteusPath).exists())
    }

    private class Arrangement {

        val passphraseStorage = mock<PassphraseStorage>()
        val proteusMigrationRecoveryHandler = mock<ProteusMigrationRecoveryHandler>()
        val rootProteusPath = "/tmp/rootProteusPath_${System.nanoTime()}"
        val passphraseBase64 = Base64.encode(ByteArray(32) { 0xAB.toByte() })

        init {
            runBlocking {
                // getPassphrase is a regular (non-suspend) function
                every { passphraseStorage.getPassphrase(any()) }.calls { passphraseBase64 }
            }
        }

        /**
         * Corrupted because it's just an empty file called "prekeys".
         * But nothing to migrate, this is just to test that we are calling recovery.
         */
        fun withCorruptedProteusStorage() = apply {
            val rootProteusPath = Paths.get("/tmp/rootProteusPath")
            if (rootProteusPath.exists()) {
                FileUtil.deleteDirectory(rootProteusPath.toString())
            }
            rootProteusPath.createDirectory()
            rootProteusPath.resolve("prekeys").createFile()
        }

        fun arrange() = this to ProteusClientProviderImpl(
            rootProteusPath = rootProteusPath,
            userId = TestUser.USER_ID,
            passphraseStorage = passphraseStorage,
            dispatcher = KaliumDispatcherImpl,
            proteusMigrationRecoveryHandler = proteusMigrationRecoveryHandler,
        )

        companion object {
            const val KEYSTORE_NAME = "keystore"
        }
    }
}
