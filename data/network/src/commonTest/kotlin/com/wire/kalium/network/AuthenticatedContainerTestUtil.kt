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

package com.wire.kalium.network

import com.wire.kalium.api.TEST_BACKEND_CONFIG
import com.wire.kalium.api.TestSessionManager
import com.wire.kalium.network.api.model.UserId
import com.wire.kalium.network.api.unbound.configuration.ApiVersionDTO
import com.wire.kalium.network.networkContainer.AuthenticatedNetworkContainer
import com.wire.kalium.network.session.SessionManager
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.job

/**
 * Runs [block] with a real container for API [version] that sends its requests to [engine], then closes both.
 * [sessionManager] provides the session; its server config and proxy are replaced.
 */
internal suspend fun withAuthenticatedContainer(
    engine: HttpClientEngine,
    version: Int,
    sessionManager: SessionManager = TestSessionManager(),
    block: suspend (AuthenticatedNetworkContainer) -> Unit,
) {
    val manager = object : SessionManager by sessionManager {
        override fun serverConfig() = TEST_BACKEND_CONFIG.copy(
            metaData = TEST_BACKEND_CONFIG.metaData.copy(commonApiVersion = ApiVersionDTO.Valid(version))
        )

        override fun proxyCredentials() = null
    }
    val container = AuthenticatedNetworkContainer.create(
        manager,
        selfUserId = UserId("self", "wire.com"),
        userAgent = "test",
        httpEngineConfig = HttpEngineConfig(emptyMap(), mockEngine = { engine }),
        mockWebSocketSession = null,
        kaliumLogger = kaliumLogger,
    )
    try {
        block(container)
    } finally {
        container.close()
        engine.close()
        engine.coroutineContext.job.join()
    }
}
