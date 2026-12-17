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

package com.wire.kalium.network.networkContainer

import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.network.api.base.authenticated.AccessTokenApi
import com.wire.kalium.network.api.base.authenticated.CallApi
import com.wire.kalium.network.api.base.authenticated.ServerTimeApi
import com.wire.kalium.network.api.base.authenticated.TeamsApi
import com.wire.kalium.network.api.base.authenticated.UpgradePersonalToTeamApi
import com.wire.kalium.network.api.base.authenticated.WildCardApi
import com.wire.kalium.network.api.base.authenticated.asset.AssetApi
import com.wire.kalium.network.api.base.authenticated.client.ClientApi
import com.wire.kalium.network.api.base.authenticated.connection.ConnectionApi
import com.wire.kalium.network.api.base.authenticated.conversation.ConversationApi
import com.wire.kalium.network.api.base.authenticated.conversation.history.ConversationHistoryApi
import com.wire.kalium.network.api.base.authenticated.e2ei.E2EIApi
import com.wire.kalium.network.api.base.authenticated.featureConfigs.FeatureConfigApi
import com.wire.kalium.network.api.base.authenticated.keypackage.KeyPackageApi
import com.wire.kalium.network.api.base.authenticated.logout.LogoutApi
import com.wire.kalium.network.api.base.authenticated.meeting.MeetingApi
import com.wire.kalium.network.api.base.authenticated.message.EnvelopeProtoMapperImpl
import com.wire.kalium.network.api.base.authenticated.message.MLSMessageApi
import com.wire.kalium.network.api.base.authenticated.message.MessageApi
import com.wire.kalium.network.api.base.authenticated.notification.NotificationApi
import com.wire.kalium.network.api.base.authenticated.prekey.PreKeyApi
import com.wire.kalium.network.api.base.authenticated.properties.PropertiesApi
import com.wire.kalium.network.api.base.authenticated.search.UserSearchApi
import com.wire.kalium.network.api.base.authenticated.self.SelfApi
import com.wire.kalium.network.api.base.authenticated.serverpublickey.MLSPublicKeyApi
import com.wire.kalium.network.api.base.authenticated.userDetails.UserDetailsApi
import com.wire.kalium.network.api.model.UserId
import com.wire.kalium.network.api.v10.authenticated.ConversationApiV10
import com.wire.kalium.network.api.v10.authenticated.TeamsApiV10
import com.wire.kalium.network.api.v11.authenticated.ConversationHistoryApiV11
import com.wire.kalium.network.api.v12.authenticated.AssetApiV12
import com.wire.kalium.network.api.v15.authenticated.TeamsApiV15
import com.wire.kalium.network.api.v16.authenticated.ConversationApiV16
import com.wire.kalium.network.api.v17.authenticated.MeetingApiV17
import com.wire.kalium.network.api.v17.authenticated.UserDetailsApiV17
import com.wire.kalium.network.api.v18.authenticated.ConversationApiV18
import com.wire.kalium.network.api.v19.authenticated.MLSMessageApiV19
import com.wire.kalium.network.api.v19.authenticated.MeetingApiV19
import com.wire.kalium.network.api.v0.authenticated.AccessTokenApiV0
import com.wire.kalium.network.api.v0.authenticated.AssetApiV0
import com.wire.kalium.network.api.v0.authenticated.CallApiV0
import com.wire.kalium.network.api.v0.authenticated.ClientApiV0
import com.wire.kalium.network.api.v0.authenticated.ConnectionApiV0
import com.wire.kalium.network.api.v0.authenticated.ConversationApiV0
import com.wire.kalium.network.api.v0.authenticated.ConversationHistoryApiV0
import com.wire.kalium.network.api.v0.authenticated.E2EIApiV0
import com.wire.kalium.network.api.v0.authenticated.FeatureConfigApiV0
import com.wire.kalium.network.api.v0.authenticated.KeyPackageApiV0
import com.wire.kalium.network.api.v0.authenticated.LogoutApiV0
import com.wire.kalium.network.api.v0.authenticated.MLSMessageApiV0
import com.wire.kalium.network.api.v0.authenticated.MLSPublicKeyApiV0
import com.wire.kalium.network.api.v0.authenticated.MeetingApiV0
import com.wire.kalium.network.api.v0.authenticated.MessageApiV0
import com.wire.kalium.network.api.v0.authenticated.NotificationApiV0
import com.wire.kalium.network.api.v0.authenticated.PreKeyApiV0
import com.wire.kalium.network.api.v0.authenticated.PropertiesApiV0
import com.wire.kalium.network.api.v0.authenticated.SelfApiV0
import com.wire.kalium.network.api.v0.authenticated.ServerTimeApiV0
import com.wire.kalium.network.api.v0.authenticated.TeamsApiV0
import com.wire.kalium.network.api.v0.authenticated.UpgradePersonalToTeamApiV0
import com.wire.kalium.network.api.v0.authenticated.UserDetailsApiV0
import com.wire.kalium.network.api.v0.authenticated.UserSearchApiV0
import com.wire.kalium.network.api.v6.authenticated.ConversationApiV6
import com.wire.kalium.network.api.v7.authenticated.ConversationApiV7
import com.wire.kalium.network.api.v7.authenticated.UpgradePersonalToTeamApiV7
import com.wire.kalium.network.api.v8.authenticated.ConversationApiV8
import com.wire.kalium.network.api.v9.authenticated.ConversationApiV9
import com.wire.kalium.network.api.v9.authenticated.NotificationApiV9
import com.wire.kalium.network.api.v9.authenticated.ServerTimeApiV9
import com.wire.kalium.network.api.vcommon.WildCardApiImpl
import com.wire.kalium.network.session.SessionManager
import io.ktor.client.engine.HttpClientEngine
import io.ktor.websocket.WebSocketSession

@Suppress("MagicNumber", "LongParameterList")
internal class AuthenticatedNetworkContainerImpl(
    version: Int,
    engine: HttpClientEngine,
    sessionManager: SessionManager,
    selfUserId: UserId,
    ownsEngine: Boolean,
    mockWebSocketSession: WebSocketSession?,
    kaliumLogger: KaliumLogger,
) : AuthenticatedNetworkContainer,
    AuthenticatedHttpClientProvider by AuthenticatedHttpClientProviderImpl(
        sessionManager = sessionManager,
        accessTokenApi = ::AccessTokenApiV0,
        engine = engine,
        ownsEngine = ownsEngine,
        kaliumLogger = kaliumLogger,
        webSocketSessionProvider = if (mockWebSocketSession != null) {
            { _, _ -> mockWebSocketSession }
        } else {
            null
        }
    ) {

    override val accessTokenApi: AccessTokenApi by lazy { AccessTokenApiV0(networkClient.httpClient) }

    override val logoutApi: LogoutApi by lazy { LogoutApiV0(networkClient, sessionManager) }

    override val clientApi: ClientApi by lazy { ClientApiV0(networkClient) }

    override val messageApi: MessageApi by lazy { MessageApiV0(networkClient, EnvelopeProtoMapperImpl()) }

    override val mlsMessageApi: MLSMessageApi by lazy {
        if (version >= 19) MLSMessageApiV19(networkClient) else MLSMessageApiV0(networkClient)
    }

    override val e2eiApi: E2EIApi by lazy { E2EIApiV0(networkClient) }

    override val conversationApi: ConversationApi by lazy {
        when {
            version >= 18 -> ConversationApiV18(networkClient)
            version >= 16 -> ConversationApiV16(networkClient)
            version >= 10 -> ConversationApiV10(networkClient)
            version >= 9 -> ConversationApiV9(networkClient)
            version >= 8 -> ConversationApiV8(networkClient)
            version >= 7 -> ConversationApiV7(networkClient)
            version >= 6 -> ConversationApiV6(networkClient)
            else -> ConversationApiV0(networkClient)
        }
    }

    override val keyPackageApi: KeyPackageApi by lazy { KeyPackageApiV0(networkClient) }

    override val preKeyApi: PreKeyApi by lazy { PreKeyApiV0(networkClient) }

    override val assetApi: AssetApi by lazy {
        if (version >= 12) {
            AssetApiV12(networkClientWithoutCompression, selfUserId)
        } else {
            AssetApiV0(networkClientWithoutCompression, selfUserId)
        }
    }

    override val notificationApi: NotificationApi by lazy {
        if (version >= 9) {
            NotificationApiV9(networkClient, websocketClient, backendConfig)
        } else {
            NotificationApiV0(networkClient, websocketClient, backendConfig)
        }
    }

    override val teamsApi: TeamsApi by lazy {
        when {
            version >= 15 -> TeamsApiV15(networkClient)
            version >= 10 -> TeamsApiV10(networkClient)
            else -> TeamsApiV0(networkClient)
        }
    }

    override val selfApi: SelfApi by lazy { SelfApiV0(networkClient, sessionManager) }

    override val userDetailsApi: UserDetailsApi by lazy {
        if (version >= 17) UserDetailsApiV17(networkClient) else UserDetailsApiV0(networkClient)
    }

    override val userSearchApi: UserSearchApi by lazy { UserSearchApiV0(networkClient) }

    override val callApi: CallApi by lazy { CallApiV0(networkClient) }

    override val connectionApi: ConnectionApi by lazy { ConnectionApiV0(networkClient) }

    override val featureConfigApi: FeatureConfigApi by lazy { FeatureConfigApiV0(networkClient) }

    override val mlsPublicKeyApi: MLSPublicKeyApi by lazy { MLSPublicKeyApiV0(networkClient) }

    override val propertiesApi: PropertiesApi by lazy { PropertiesApiV0(networkClient) }

    override val wildCardApi: WildCardApi by lazy { WildCardApiImpl(networkClient) }

    override val conversationHistoryApi: ConversationHistoryApi by lazy {
        if (version >= 11) ConversationHistoryApiV11(networkClient) else ConversationHistoryApiV0()
    }

    override val upgradePersonalToTeamApi: UpgradePersonalToTeamApi by lazy {
        if (version >= 7) UpgradePersonalToTeamApiV7(networkClient) else UpgradePersonalToTeamApiV0(networkClient)
    }

    override val serverTimeApi: ServerTimeApi by lazy {
        if (version >= 9) ServerTimeApiV9(networkClient) else ServerTimeApiV0(networkClient)
    }

    override val meetingApi: MeetingApi by lazy {
        when {
            version >= 19 -> MeetingApiV19(networkClient)
            version >= 17 -> MeetingApiV17(networkClient)
            else -> MeetingApiV0()
        }
    }
}
