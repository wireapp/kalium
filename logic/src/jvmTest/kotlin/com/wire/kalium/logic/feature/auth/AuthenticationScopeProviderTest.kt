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
package com.wire.kalium.logic.feature.auth

import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.util.shouldSucceed
import com.wire.kalium.logic.util.stubs.newServerConfig
import com.wire.kalium.network.HttpEngineConfig
import com.wire.kalium.persistence.db.PlatformDatabaseData
import com.wire.kalium.persistence.db.StorageData
import com.wire.kalium.persistence.db.globalDatabaseProvider
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame

class AuthenticationScopeProviderTest {

    private val database = globalDatabaseProvider(PlatformDatabaseData(StorageData.InMemory), Dispatchers.Default, passphrase = null)
    private var engines = 0
    private val provider = AuthenticationScopeProvider(
        userAgent = "test",
        httpEngineConfig = HttpEngineConfig(emptyMap(), mockEngine = {
            engines++
            MockEngine { respondOk("""{"supported":[15],"federation":false,"domain":"example.com"}""") }
        }),
    )

    @AfterTest
    fun tearDown() {
        database.close()
    }

    @Test
    fun givenServerWasUpgradedAfterLogin_whenRegisteringTheClient_thenTheCodeIsStillKnown() {
        val login = scope(apiVersion = 15)
        login.secondFactorVerificationRepository.storeVerificationCode("me@example.com", "123456")

        val account = scope(apiVersion = 16)

        assertNotSame(login, account)
        assertEquals("123456", account.secondFactorVerificationRepository.getStoredVerificationCode("me@example.com"))
    }

    @Test
    fun givenAKnownServer_whenPreparingLogin_thenNoHttpClientIsCreated() = runTest {
        val config = newServerConfig(1, apiVersion = 15)
        val scope = scope(apiVersion = 15)
        scope.serverConfigRepository.storeConfig(config.links, config.metaData).shouldSucceed()

        scope.serverConfigRepository.getOrFetchMetadata(config.links).shouldSucceed()
        scope.login
        scope.requestSecondFactorVerificationCode
        assertEquals(0, engines)

        scope.serverConfigRepository.updateConfigMetaData(config)
        assertEquals(1, engines)
    }

    private fun scope(apiVersion: Int) =
        provider.provide(newServerConfig(1, apiVersion = apiVersion), null, database, KaliumConfigs())
}
