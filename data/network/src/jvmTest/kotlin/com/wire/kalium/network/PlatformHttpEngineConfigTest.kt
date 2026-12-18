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

import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttpEngine
import io.ktor.client.request.get
import kotlinx.coroutines.test.runTest
import okhttp3.ConnectionSpec
import java.net.InetSocketAddress
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PlatformHttpEngineConfigTest {

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { it.sendResponseHeaders(204, -1); it.close() }
        start()
    }
    private val url = "http://127.0.0.1:${server.address.port}/"

    @AfterTest
    fun stopServer() = server.stop(0)

    @Test
    fun givenEnginesSharingAnExecutor_whenOneShutsItsExecutorDown_thenTheOtherKeepsRunningCallsOnIt() = runTest {
        val pool = Executors.newCachedThreadPool()
        val calls = AtomicInteger()
        val executor = Executor { calls.incrementAndGet(); pool.execute(it) }
        val first = engine(executor)
        val second = engine(executor)

        first.config.preconfigured!!.dispatcher.executorService.shutdown() // What Ktor does when it closes an engine.
        HttpClient(second).use { it.get(url) }

        assertEquals(1, calls.get())
        assertFalse(pool.isShutdown)
        assertEquals(15, second.config.preconfigured!!.dispatcher.maxRequestsPerHost)
        pool.shutdown()
    }

    private fun engine(executor: Executor?): OkHttpEngine =
        (HttpEngineConfig(emptyMap(), platform = PlatformHttpEngineConfig(executor)).newEngine(null, null) as OkHttpEngine)
            .apply {
                // The production engine is TLS-only. Allow the loopback HTTP fixture in this test.
                config.preconfigured = config.preconfigured!!.newBuilder().connectionSpecs(listOf(ConnectionSpec.CLEARTEXT)).build()
            }
}
