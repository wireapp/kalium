/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.network

import com.wire.kalium.network.api.model.ProxyCredentialsDTO
import com.wire.kalium.network.api.unbound.configuration.ServerConfigDTO
import io.ktor.client.engine.darwin.DarwinClientEngineConfig
import platform.Foundation.NSURLSessionConfiguration
import platform.Security.tls_protocol_version_TLSv10
import platform.Security.tls_protocol_version_TLSv12
import kotlin.test.Test
import kotlin.test.assertEquals

class AppleTlsVersionTest {
    @Test
    fun givenTheProductionEngine_whenItConfiguresItsSession_thenTlsOlderThan12IsRefused() {
        assertEquals(tls_protocol_version_TLSv12, configuredSession(apiProxy = null).TLSMinimumSupportedProtocolVersion)
    }

    @Test
    fun givenASocksProxy_whenTheEngineConfiguresItsSession_thenTheTlsFloorStillApplies() {
        val configuration = configuredSession(ServerConfigDTO.ApiProxy(true, "proxy.example", 1080))

        assertEquals(tls_protocol_version_TLSv12, configuration.TLSMinimumSupportedProtocolVersion)
        assertEquals("alice", configuration.connectionProxyDictionary?.get("kCFStreamPropertySOCKSUser"))
    }

    @Test
    fun givenCertificatePinning_whenTheEngineConfiguresItsSession_thenTheTlsFloorStillApplies() {
        val pinning = mapOf("sha256/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=" to listOf("example.com"))

        assertEquals(tls_protocol_version_TLSv12, configuredSession(apiProxy = null, pinning).TLSMinimumSupportedProtocolVersion)
    }

    /**
     * Builds the engine the way the network containers do and applies its session settings to a session that starts at
     * TLS 1.0. The system default differs between OS versions (recent macOS already starts at 1.2), so the test sets it.
     */
    private fun configuredSession(
        apiProxy: ServerConfigDTO.ApiProxy?,
        certificatePinning: Map<String, List<String>> = emptyMap(),
    ): NSURLSessionConfiguration {
        val engine = HttpEngineConfig(certificatePinning).newEngine(apiProxy, ProxyCredentialsDTO("alice", "secret"))
        try {
            return NSURLSessionConfiguration.ephemeralSessionConfiguration().also {
                it.TLSMinimumSupportedProtocolVersion = tls_protocol_version_TLSv10
                (engine.config as DarwinClientEngineConfig).sessionConfig(it)
            }
        } finally {
            engine.close()
        }
    }
}
