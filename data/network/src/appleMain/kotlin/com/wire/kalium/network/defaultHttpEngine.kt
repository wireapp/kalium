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

package com.wire.kalium.network

import com.wire.kalium.network.api.model.ProxyCredentialsDTO
import com.wire.kalium.network.session.CertificatePinning
import com.wire.kalium.network.api.unbound.configuration.ServerConfigDTO
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.ProxyBuilder
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.engine.darwin.certificates.CertificatePinner
import platform.Foundation.NSURLSessionConfiguration
import platform.Security.tls_protocol_version_TLSv12

actual fun defaultHttpEngine(
    serverConfigDTOApiProxy: ServerConfigDTO.ApiProxy?,
    proxyCredentials: ProxyCredentialsDTO?,
    ignoreSSLCertificates: Boolean,
    certificatePinning: CertificatePinning,
    httpTrafficObserver: HttpTrafficObserver?,
    platform: PlatformHttpEngineConfig,
): HttpClientEngine {
    return Darwin.create {
        pipelining = true
        configureSession { requireRestrictedTlsVersions() }
        serverConfigDTOApiProxy?.let { apiProxy ->
            proxy = ProxyBuilder.socks(apiProxy.host, apiProxy.port)
            configureSession {
                configureSocksProxyAuthentication(proxyCredentials.takeIf { apiProxy.needsAuthentication })
            }
        }

        if (certificatePinning.isNotEmpty()) {
            val certPinner: CertificatePinner = CertificatePinner.Builder().apply {
                certificatePinning.forEach { (cert, hosts) ->
                    hosts.forEach { host ->
                        add(host, cert)
                    }
                }
            }.build()
            handleChallenge(certPinner)
        }

    }
}

/**
 * Refuses anything older than TLS 1.2, like OkHttp's `ConnectionSpec.RESTRICTED_TLS` on JVM and Android. The maximum
 * stays the system's, TLS 1.3. URLSession chooses cipher suites itself and has no API to restrict them.
 */
internal fun NSURLSessionConfiguration.requireRestrictedTlsVersions() {
    TLSMinimumSupportedProtocolVersion = tls_protocol_version_TLSv12
}

actual class PlatformHttpEngineConfig actual constructor()
