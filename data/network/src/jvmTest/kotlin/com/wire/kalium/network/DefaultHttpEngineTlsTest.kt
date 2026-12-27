/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.network

import com.wire.kalium.network.api.unbound.configuration.ServerConfigDTO
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttpEngine
import okhttp3.ConnectionSpec
import okhttp3.TlsVersion
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Checks the engine the network containers actually build, not a client made for the test. Android 4.5.x shipped
 * TLS 1.2 only while a test on a different client still saw TLS 1.3.
 */
class DefaultHttpEngineTlsTest {
    @Test
    fun givenTheProductionEngine_thenOnlyRestrictedTlsIsAllowed() =
        assertRestrictedTls(HttpEngineConfig(emptyMap()).newEngine(null, null))

    @Test
    fun givenASocksProxy_thenOnlyRestrictedTlsIsAllowed() =
        assertRestrictedTls(HttpEngineConfig(emptyMap()).newEngine(ServerConfigDTO.ApiProxy(false, "proxy.example", 1080), null))

    @Test
    fun givenCertificatePinning_thenOnlyRestrictedTlsIsAllowed() = assertRestrictedTls(
        HttpEngineConfig(mapOf("sha256/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=" to listOf("example.com"))).newEngine(null, null)
    )

    @Test
    fun givenCertificateChecksAreIgnored_thenOnlyRestrictedTlsIsStillAllowed() =
        assertRestrictedTls(HttpEngineConfig(emptyMap()).newEngine(null, null, ignoreSSLCertificates = true))

    private fun assertRestrictedTls(engine: HttpClientEngine) {
        try {
            val connectionSpecs = (engine as OkHttpEngine).config.preconfigured!!.connectionSpecs
            assertEquals(listOf(ConnectionSpec.RESTRICTED_TLS), connectionSpecs)
            assertEquals(listOf(TlsVersion.TLS_1_3, TlsVersion.TLS_1_2), connectionSpecs.single().tlsVersions)
        } finally {
            engine.close()
        }
    }
}
