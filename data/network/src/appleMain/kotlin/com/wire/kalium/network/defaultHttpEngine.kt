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
import platform.Foundation.NSBundle
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform

actual fun defaultHttpEngine(
    serverConfigDTOApiProxy: ServerConfigDTO.ApiProxy?,
    proxyCredentials: ProxyCredentialsDTO?,
    ignoreSSLCertificates: Boolean,
    certificatePinning: CertificatePinning,
    httpTrafficObserver: HttpTrafficObserver?,
): HttpClientEngine {
    return Darwin.create {
        pipelining = true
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

@OptIn(ExperimentalNativeApi::class)
internal actual val wireClientHeaders: Map<String, String> by lazy {
    if (Platform.osFamily != OsFamily.IOS) return@lazy emptyMap()
    val bundle = NSBundle.mainBundle
    val version = bundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String
    val build = bundle.objectForInfoDictionaryKey("CFBundleVersion") as? String
    iosClientHeaders(version, build)
}

internal fun iosClientHeaders(version: String?, build: String?): Map<String, String> = buildMap {
    put("Wire-Client", "iOS")
    if (!version.isNullOrBlank() && !build.isNullOrBlank()) {
        put("Wire-Client-Version", "$version+$build")
    }
}
