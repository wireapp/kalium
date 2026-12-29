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

import com.wire.kalium.network.api.model.ProxyCredentialsDTO
import com.wire.kalium.network.api.unbound.configuration.ServerConfigDTO
import com.wire.kalium.network.session.CertificatePinning
import io.ktor.client.engine.HttpClientEngine

/**
 * How the network containers of one client build their HTTP engines. Build it once and pass it to every container.
 *
 * @param mockEngine replaces the real engine, as in tests. Called once per container.
 * @param platform settings only some platforms have, like a shared call executor on JVM and Android.
 */
class HttpEngineConfig(
    val certificatePinning: CertificatePinning,
    val httpTrafficObserver: HttpTrafficObserver? = null,
    val mockEngine: (() -> HttpClientEngine)? = null,
    val platform: PlatformHttpEngineConfig = PlatformHttpEngineConfig(),
) {
    internal fun newEngine(
        apiProxy: ServerConfigDTO.ApiProxy?,
        proxyCredentials: ProxyCredentialsDTO?,
        ignoreSSLCertificates: Boolean = false,
    ): HttpClientEngine = mockEngine?.invoke() ?: defaultHttpEngine(
        serverConfigDTOApiProxy = apiProxy,
        proxyCredentials = proxyCredentials,
        ignoreSSLCertificates = ignoreSSLCertificates,
        certificatePinning = certificatePinning,
        httpTrafficObserver = httpTrafficObserver,
        platform = platform,
    )
}

/** Platform settings for the HTTP engines. The default gives every engine its own resources. */
expect class PlatformHttpEngineConfig()
