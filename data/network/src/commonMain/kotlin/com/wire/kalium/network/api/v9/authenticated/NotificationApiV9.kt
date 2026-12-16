/*
 * Wire
 * Copyright (C) 2025 Wire Swiss GmbH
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

package com.wire.kalium.network.api.v9.authenticated

import com.wire.kalium.logger.KaliumLogger.Companion.ApplicationFlow.EVENT_RECEIVER
import com.wire.kalium.network.AuthenticatedNetworkClient
import com.wire.kalium.network.AuthenticatedWebSocketClient
import com.wire.kalium.network.api.authenticated.notification.ConsumableNotificationResponse
import com.wire.kalium.network.api.authenticated.notification.EventAcknowledgeRequest
import com.wire.kalium.network.api.base.authenticated.notification.WebSocketEvent
import com.wire.kalium.network.api.unbound.configuration.ServerConfigDTO
import com.wire.kalium.network.api.v0.authenticated.NotificationApiV0.V0.CLIENT_QUERY_KEY
import com.wire.kalium.network.api.v0.authenticated.NotificationApiV0.V0.PATH_EVENTS
import com.wire.kalium.network.api.v0.authenticated.NotificationApiV0.V0.SYNC_MARKER_KEY
import com.wire.kalium.network.api.v8.authenticated.NotificationApiV8
import com.wire.kalium.network.kaliumLogger
import com.wire.kalium.network.tools.KtxSerializer
import com.wire.kalium.network.exceptions.KaliumException
import com.wire.kalium.network.utils.NetworkResponse
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CancellationException
import com.wire.kalium.network.utils.deleteSensitiveItemsFromJson
import com.wire.kalium.network.utils.mapSuccess
import com.wire.kalium.network.utils.setWSSUrl
import com.wire.kalium.network.utils.wrapRequest
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.encodeToJsonElement

internal open class NotificationApiV9 internal constructor(
    private val authenticatedNetworkClient: AuthenticatedNetworkClient,
    private val authenticatedWebSocketClient: AuthenticatedWebSocketClient,
    val serverLinks: ServerConfigDTO.Links
) : NotificationApiV8(authenticatedNetworkClient, authenticatedWebSocketClient, serverLinks) {
    private var session: WebSocketSession? = null
    private val mutex = Mutex()

    /**
     * Creates a new WebSocket session or returns an existing one.
     * @param clientId the clientId of the user to connect to the websocket
     */
    protected suspend fun getOrCreateAsyncEventsWebSocketSession(clientId: String, markerId: String, origin: String): WebSocketSession {
        mutex.withLock {
            if (session == null) {
                kaliumLogger.d("Creating new WebSocket session on $this by $origin")
                session = authenticatedWebSocketClient.createWebSocketSession(clientId) {
                    setWSSUrl(authenticatedWebSocketClient.createWSSUrl(shouldAddApiVersion = true), PATH_EVENTS)
                    parameter(CLIENT_QUERY_KEY, clientId)
                    parameter(SYNC_MARKER_KEY, markerId)
                }
            }
            return session!!
        }
    }

    override suspend fun acknowledgeEvents(clientId: String, markerId: String, eventAcknowledgeRequest: EventAcknowledgeRequest) {
        val session = getOrCreateAsyncEventsWebSocketSession(clientId, markerId, ::acknowledgeEvents.name)

        KtxSerializer.json.encodeToJsonElement(eventAcknowledgeRequest).let { json ->
            val result = session.outgoing.trySend(Frame.Text(json.toString()))
            if (result.isSuccess) {
                kaliumLogger.i("Acknowledge event sent successfully $json on $this")
            } else {
                kaliumLogger.e("Failed to send acknowledge event $json", result.exceptionOrNull())
            }
        }
    }

    override suspend fun acknowledgeEventsOnOpenSession(
        clientId: String,
        markerId: String,
        eventAcknowledgeRequest: EventAcknowledgeRequest,
    ): NetworkResponse<Unit> {
        val open = mutex.withLock { session }
            ?: return NetworkResponse.Error(KaliumException.GenericError(IllegalStateException("No open consumable session")))
        return try {
            open.outgoing.send(Frame.Text(KtxSerializer.json.encodeToJsonElement(eventAcknowledgeRequest).toString()))
            NetworkResponse.Success(Unit, emptyMap(), HttpStatusCode.OK.value)
        } catch (closed: ClosedSendChannelException) {
            NetworkResponse.Error(KaliumException.GenericError(closed))
        } catch (cancelled: CancellationException) {
            // A failed session cancels its outgoing channel; only the caller's own cancellation propagates.
            currentCoroutineContext().ensureActive()
            NetworkResponse.Error(KaliumException.GenericError(cancelled))
        }
    }

    override suspend fun consumeLiveEvents(
        clientId: String,
        markerId: String
    ): NetworkResponse<Flow<WebSocketEvent<ConsumableNotificationResponse>>> =
        cookies().mapSuccess {
            flow {
                // TODO: Delete this once we can intercept and handle token refresh when connecting WebSocket
                //       WebSocket requests are not intercept-able, and they throw
                //       exceptions when the backend returns 401 instead of triggering a token refresh.
                //       This call to lastNotification will make sure that if the token is expired, it will be refreshed
                //       before attempting to open the websocket
                val session = getOrCreateAsyncEventsWebSocketSession(clientId, markerId, ::consumeLiveEvents.name)
                emitWebSocketEvents(session)
            }
        }

    private suspend fun cookies(): NetworkResponse<Unit> = wrapRequest {
        authenticatedNetworkClient.httpClient.get("/cookies")
    }

    private suspend fun FlowCollector<WebSocketEvent<ConsumableNotificationResponse>>.emitWebSocketEvents(
        openSession: WebSocketSession
    ) {
        val logger = kaliumLogger.withFeatureId(EVENT_RECEIVER)
        // Preserve the Close event for receive failures without emitting into a failed collector.
        var closeCause: Throwable? = null
        try {
            logger.i("Websocket open")
            emit(WebSocketEvent.Open(shouldProcessPendingEvents = false))

            openSession.incoming
                .consumeAsFlow()
                .map<Frame, WebSocketEvent<ConsumableNotificationResponse>> { frame ->
                    logger.v("Websocket Received Frame: $frame")
                    when (frame) {
                        is Frame.Binary -> {
                            // assuming here the byteArray is an ASCII/UTF-8 character set
                            val jsonString = frame.data.decodeToString()

                            logger.v("Binary frame content: '${deleteSensitiveItemsFromJson(jsonString)}'")
                            val event = KtxSerializer.json.decodeFromString<ConsumableNotificationResponse>(jsonString)
                            WebSocketEvent.BinaryPayloadReceived(event)
                        }

                        else -> {
                            logger.v("Websocket frame not handled: $frame")
                            WebSocketEvent.NonBinaryPayloadReceived(frame.data)
                        }
                    }
                }
                .catch { closeCause = it }
                .collect { emit(it) }
        } finally {
            // The collector may be cancelled while handling Open, before it reads any frames.
            withContext(NonCancellable) {
                mutex.withLock {
                    if (session === openSession) session = null
                }
                openSession.cancel()
            }
        }
        logger.w("Websocket Closed", closeCause)
        emit(WebSocketEvent.Close(closeCause))
        closeCause?.let { throw it }
    }
}
