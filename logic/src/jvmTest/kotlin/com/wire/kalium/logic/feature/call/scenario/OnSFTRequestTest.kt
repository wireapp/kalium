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
package com.wire.kalium.logic.feature.call.scenario

import co.touchlab.kermit.LogWriter
import co.touchlab.kermit.Severity
import com.sun.jna.Memory
import com.wire.kalium.calling.Calling
import com.wire.kalium.calling.types.Handle
import com.wire.kalium.calling.types.Size_t
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.left
import com.wire.kalium.common.functional.right
import com.wire.kalium.common.logger.callingLogger
import com.wire.kalium.logger.KaliumLogLevel
import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.feature.call.AvsSFTError
import com.wire.kalium.logic.feature.call.CallManagerImpl
import com.wire.kalium.network.NetworkState
import com.wire.kalium.network.NetworkStateObserver
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.verify.VerifyMode
import dev.mokkery.matcher.any
import dev.mokkery.everySuspend
import dev.mokkery.verifySuspend
import dev.mokkery.every
import dev.mokkery.matcher.matches
import dev.mokkery.mock
import dev.mokkery.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class OnSFTRequestTest {
    private val testScope = TestScope()

    @Test
    fun givenSuccess_whenCallingOnSFTRequest_thenReturnResult() = testScope.runTest {
        val networkStateFlow = MutableStateFlow<NetworkState>(NetworkState.ConnectedWithInternet)
        val result = "result".toByteArray()
        val (arrangement, onSFTRequest) = Arrangement(testScope)
            .withNetworkStateFlow(networkStateFlow)
            .withConnectToSFTResult(result.right())
            .arrange()

        val url = "url"
        val content = "calling_content"
        val memory = Memory((content.length + 1).toLong())
        memory.setString(0, content, CallManagerImpl.UTF8_ENCODING)

        onSFTRequest.onSFTRequest(ctx = null, url = url, data = memory.share(0), length = Size_t(memory.size()), arg = null)
        advanceTimeBy(1.seconds)

        verify(VerifyMode.exactly(1)) {
            arrangement.calling.wcall_sft_resp(
                inst = arrangement.handle,
                error = AvsSFTError.NONE.value,
                data = matches { it.isNotEmpty() && it.contentEquals(result) },
                length = result.size,
                ctx = any()
            )
        }
    }

    @Test
    fun givenFailure_whenCallingOnSFTRequest_thenReturnNull() = testScope.runTest {
        val networkStateFlow = MutableStateFlow<NetworkState>(NetworkState.ConnectedWithInternet)
        val (arrangement, onSFTRequest) = Arrangement(testScope)
            .withNetworkStateFlow(networkStateFlow)
            .withConnectToSFTResult(CoreFailure.Unknown(Throwable("error")).left())
            .arrange()

        val url = "url"
        val content = "calling_content"
        val memory = Memory((content.length + 1).toLong())
        memory.setString(0, content, CallManagerImpl.UTF8_ENCODING)

        onSFTRequest.onSFTRequest(ctx = null, url = url, data = memory.share(0), length = Size_t(memory.size()), arg = null)
        advanceTimeBy(1.seconds)

        verify(VerifyMode.exactly(1)) {
            arrangement.calling.wcall_sft_resp(
                inst = arrangement.handle,
                error = AvsSFTError.NO_RESPONSE_DATA.value,
                data = matches { it.isEmpty() },
                length = 0,
                ctx = any()
            )
        }
    }

    @Test
    fun givenNoNetwork_whenCallingOnSFTRequest_andNetworkConnectsBackWithinTimeout_thenReturnResult() = testScope.runTest {
        val networkStateFlow = MutableStateFlow<NetworkState>(NetworkState.NotConnected)
        val result = "result".toByteArray()
        val (arrangement, onSFTRequest) = Arrangement(testScope)
            .withNetworkStateFlow(networkStateFlow)
            .withConnectToSFTResult(result.right())
            .arrange()

        val url = "url"
        val content = "calling_content"
        val memory = Memory((content.length + 1).toLong())
        memory.setString(0, content, CallManagerImpl.UTF8_ENCODING)

        onSFTRequest.onSFTRequest(ctx = null, url = url, data = memory.share(0), length = Size_t(memory.size()), arg = null)
        advanceTimeBy(1.seconds)

        networkStateFlow.value = NetworkState.ConnectedWithInternet
        advanceTimeBy(1.seconds)

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.callRepository.connectToSFT(url = url, data = content)
        }
        verify(VerifyMode.exactly(1)) {
            arrangement.calling.wcall_sft_resp(
                inst = arrangement.handle,
                error = AvsSFTError.NONE.value,
                data = matches { it.isNotEmpty() && it.contentEquals(result) },
                length = result.size,
                ctx = any()
            )
        }
    }

    @Test
    fun givenNoNetwork_whenCallingOnSFTRequest_andNetworkDoesNotConnectBackWithinTimeout_thenReturnNull() = testScope.runTest {
        val networkStateFlow = MutableStateFlow<NetworkState>(NetworkState.NotConnected)
        val (arrangement, onSFTRequest) = Arrangement(testScope)
            .withNetworkStateFlow(networkStateFlow)
            .arrange()

        val url = "url"
        val content = "calling_content"
        val memory = Memory((content.length + 1).toLong())
        memory.setString(0, content, CallManagerImpl.UTF8_ENCODING)

        onSFTRequest.onSFTRequest(
            ctx = null,
            url = url,
            data = memory.share(0),
            length = Size_t(memory.size()),
            arg = null,
        )
        advanceTimeBy(arrangement.timeout + 1.seconds)

        verifySuspend(VerifyMode.not) {
            arrangement.callRepository.connectToSFT(url = url, data = content)
        }
        verify(VerifyMode.exactly(1)) {
            arrangement.calling.wcall_sft_resp(
                inst = arrangement.handle,
                error = AvsSFTError.NO_RESPONSE_DATA.value,
                data = matches { it.isEmpty() },
                length = 0,
                ctx = any()
            )
        }
    }

    @Test
    fun givenRequestData_whenCallingOnSFTRequest_thenOnlyTheDataSizeIsLogged() = testScope.runTest {
        val (_, onSFTRequest) = Arrangement(testScope)
            .withConnectToSFTResult("result".toByteArray().right())
            .arrange()
        val content = """{"sample-secret-sdp":"é"}"""
        val byteCount = content.encodeToByteArray().size
        val memory = Memory((byteCount + 1).toLong())
        memory.setString(0, content, CallManagerImpl.UTF8_ENCODING)

        val logs = captureCallingLogs {
            onSFTRequest.onSFTRequest(ctx = null, url = "url", data = memory.share(0), length = Size_t(memory.size()), arg = null)
            advanceTimeBy(1.seconds)
        }

        assertContains(logs, "[OnSFTRequest] -> Connecting to SFT Server with data size=$byteCount bytes")
        assertContains(logs, "[OnSFTRequest] -> Connected to SFT Server: url/")
        assertFalse(logs.any { "sample-secret-sdp" in it })
    }

    @Test
    fun givenNoRequestData_whenCallingOnSFTRequest_thenTheNullDataIsLogged() = testScope.runTest {
        val (_, onSFTRequest) = Arrangement(testScope).arrange()

        val logs = captureCallingLogs {
            onSFTRequest.onSFTRequest(ctx = null, url = "url", data = null, length = Size_t(0), arg = null)
            advanceTimeBy(1.seconds)
        }

        assertContains(logs, "[OnSFTRequest] -> Connecting to SFT Server with data null")
    }

    @Test
    fun givenSuccess_whenCallingOnSFTRequest_thenTheUrlIsLoggedWithItsIdHintedAndCredentialMasked() = testScope.runTest {
        val (arrangement, onSFTRequest) = Arrangement(testScope)
            .withConnectToSFTResult("result".toByteArray().right())
            .arrange()

        val logs = requestAndCaptureLogs(onSFTRequest, SFT_URL)

        assertContains(logs, "[OnSFTRequest] -> Connecting to SFT Server: $LOGGED_SFT_URL")
        assertContains(logs, "[OnSFTRequest] -> Connected to SFT Server: $LOGGED_SFT_URL")
        assertFalse(logs.any { SFT_ID in it || SFT_CREDENTIAL in it })
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.callRepository.connectToSFT(url = SFT_URL, data = "content")
        }
    }

    @Test
    fun givenFailure_whenCallingOnSFTRequest_thenTheUrlIsLoggedWithItsIdHintedAndCredentialMasked() = testScope.runTest {
        val (_, onSFTRequest) = Arrangement(testScope)
            .withConnectToSFTResult(CoreFailure.Unknown(Throwable("error")).left())
            .arrange()

        val logs = requestAndCaptureLogs(onSFTRequest, SFT_URL)

        assertContains(logs, "[OnSFTRequest] -> Could not connect to SFT Server: $LOGGED_SFT_URL")
        assertFalse(logs.any { SFT_ID in it || SFT_CREDENTIAL in it })
    }

    @Test
    fun givenUrlWithoutScheme_whenCallingOnSFTRequest_thenTheHostIsLoggedAsTheHost() = testScope.runTest {
        val (_, onSFTRequest) = Arrangement(testScope)
            .withConnectToSFTResult("result".toByteArray().right())
            .arrange()

        val logs = requestAndCaptureLogs(onSFTRequest, SFT_URL.removePrefix("https://"))

        assertContains(logs, "[OnSFTRequest] -> Connecting to SFT Server: $LOGGED_SFT_URL")
    }

    @Test
    fun givenMalformedUrl_whenCallingOnSFTRequest_thenTheRawUrlIsNotLoggedAndTheRequestIsSent() = testScope.runTest {
        val (arrangement, onSFTRequest) = Arrangement(testScope)
            .withConnectToSFTResult("result".toByteArray().right())
            .arrange()
        val malformedUrl = "https://sft.example.com:notaport/sfts/$SFT_ID?token=$SFT_CREDENTIAL"

        val logs = requestAndCaptureLogs(onSFTRequest, malformedUrl)

        assertContains(logs, "[OnSFTRequest] -> Connecting to SFT Server: unparsable URL")
        assertContains(logs, "[OnSFTRequest] -> Connected to SFT Server: unparsable URL")
        assertFalse(logs.any { SFT_ID in it || SFT_CREDENTIAL in it })
        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.callRepository.connectToSFT(url = malformedUrl, data = "content")
        }
    }

    private fun requestAndCaptureLogs(onSFTRequest: OnSFTRequest, url: String): List<String> {
        val content = "content"
        val memory = Memory((content.length + 1).toLong())
        memory.setString(0, content, CallManagerImpl.UTF8_ENCODING)

        return captureCallingLogs {
            onSFTRequest.onSFTRequest(ctx = null, url = url, data = memory.share(0), length = Size_t(memory.size()), arg = null)
            testScope.advanceTimeBy(1.seconds)
        }
    }

    private fun captureCallingLogs(block: () -> Unit): List<String> {
        val logs = mutableListOf<String>()
        val previousLogger = callingLogger
        callingLogger = KaliumLogger(
            config = KaliumLogger.Config(
                KaliumLogLevel.VERBOSE,
                listOf(object : LogWriter() {
                    override fun log(severity: Severity, message: String, tag: String, throwable: Throwable?) {
                        logs += message
                    }
                })
            ),
            tag = "OnSFTRequestTest"
        )
        try {
            block()
        } finally {
            callingLogger = previousLogger
        }
        return logs
    }

    private companion object {
        const val SFT_ID = "3f2504e0-4f89-41d3-9a0c-0305e82c3301"
        const val SFT_CREDENTIAL = "sample-credential"
        const val SFT_URL = "https://sft01.example.com/sfts/$SFT_ID?access_token=$SFT_CREDENTIAL"
        const val LOGGED_SFT_URL = "sft01.example.com/sfts/3f2504e***?access_token=***"
    }

    private class Arrangement(val testScope: TestScope) {
        val calling = mock<Calling>(mode = MockMode.autoUnit)
        val callRepository: CallRepository = mock<CallRepository>(mode = MockMode.autoUnit)
        val networkStateObserver = mock<NetworkStateObserver>(mode = MockMode.autoUnit)
        val handle = Handle(42)
        val timeout = 15.seconds

        init {
            withNetworkStateFlow(MutableStateFlow(NetworkState.ConnectedWithInternet))
        }

        fun arrange() = this to OnSFTRequest(
            handle = testScope.async { handle },
            calling = calling,
            callRepository = callRepository,
            callingScope = testScope,
            networkStateObserver = networkStateObserver,
            waitUntilConnectedTimeout = timeout,
        )

        fun withNetworkStateFlow(networkStateFlow: StateFlow<NetworkState>): Arrangement = apply {
            every {
                networkStateObserver.observeNetworkState()
            } returns (networkStateFlow)
        }

        suspend fun withConnectToSFTResult(result: Either<CoreFailure, ByteArray>): Arrangement = apply {
            everySuspend {
                callRepository.connectToSFT(url = any(), data = any())
            } returns (result)
        }
    }
}
