/*
 * Wire
 * Copyright (C) 2026 Wire Swiss GmbH
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.wire.kalium.network

import com.wire.kalium.api.TEST_BACKEND_CONFIG
import com.wire.kalium.api.TestSessionManager
import com.wire.kalium.network.api.unbound.configuration.ApiVersionDTO
import com.wire.kalium.network.api.v10.authenticated.ConversationApiV10
import com.wire.kalium.network.api.v10.authenticated.TeamsApiV10
import com.wire.kalium.network.api.v10.unauthenticated.GetDomainRegistrationApiV10
import com.wire.kalium.network.api.v11.authenticated.ConversationHistoryApiV11
import com.wire.kalium.network.api.v12.authenticated.AssetApiV12
import com.wire.kalium.network.api.v15.authenticated.TeamsApiV15
import com.wire.kalium.network.api.v15.unauthenticated.SSOLoginApiV15
import com.wire.kalium.network.api.v16.authenticated.ConversationApiV16
import com.wire.kalium.network.api.v17.authenticated.MeetingApiV17
import com.wire.kalium.network.api.v17.authenticated.UserDetailsApiV17
import com.wire.kalium.network.api.v18.authenticated.ConversationApiV18
import com.wire.kalium.network.api.v19.authenticated.MLSMessageApiV19
import com.wire.kalium.network.api.v19.authenticated.MeetingApiV19
import com.wire.kalium.network.api.v5.authenticated.AssetApiV5
import com.wire.kalium.network.api.v5.authenticated.ConversationApiV5
import com.wire.kalium.network.api.v5.authenticated.ConversationHistoryApiV5
import com.wire.kalium.network.api.v5.authenticated.MLSMessageApiV5
import com.wire.kalium.network.api.v5.authenticated.MeetingApiV5
import com.wire.kalium.network.api.v5.authenticated.NotificationApiV5
import com.wire.kalium.network.api.v5.authenticated.ServerTimeApiV5
import com.wire.kalium.network.api.v5.authenticated.TeamsApiV5
import com.wire.kalium.network.api.v5.authenticated.UpgradePersonalToTeamApiV5
import com.wire.kalium.network.api.v5.authenticated.UserDetailsApiV5
import com.wire.kalium.network.api.v5.unauthenticated.GetDomainRegistrationApiV5
import com.wire.kalium.network.api.v5.unauthenticated.SSOLoginApiV5
import com.wire.kalium.network.api.v6.authenticated.ConversationApiV6
import com.wire.kalium.network.api.v7.authenticated.ConversationApiV7
import com.wire.kalium.network.api.v7.authenticated.UpgradePersonalToTeamApiV7
import com.wire.kalium.network.api.v8.authenticated.ConversationApiV8
import com.wire.kalium.network.api.v8.unauthenticated.GetDomainRegistrationApiV8
import com.wire.kalium.network.api.v9.authenticated.ConversationApiV9
import com.wire.kalium.network.api.v9.authenticated.NotificationApiV9
import com.wire.kalium.network.api.v9.authenticated.ServerTimeApiV9
import com.wire.kalium.network.networkContainer.AuthenticatedNetworkContainer
import com.wire.kalium.network.networkContainer.UnauthenticatedNetworkContainer
import com.wire.kalium.network.session.SessionManager
import io.ktor.client.engine.mock.MockEngine
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

internal class NetworkContainerVersionTest {
    @Test
    fun eachVersionUsesTheLatestApplicableImplementation() = runTest {
        for (version in 5..19) {
            val config = TEST_BACKEND_CONFIG.copy(
                metaData = TEST_BACKEND_CONFIG.metaData.copy(commonApiVersion = ApiVersionDTO.Valid(version))
            )
            val manager = object : SessionManager by TestSessionManager() {
                override fun serverConfig() = config
            }
            val engine = MockEngine { error("Unexpected request") }
            val auth = AuthenticatedNetworkContainer.create(
                manager, TestSessionManager.SESSION.userId, "test", HttpEngineConfig(emptyMap(), mockEngine = { engine }), null,
                kaliumLogger
            )
            val guest = UnauthenticatedNetworkContainer.create(
                config, null, "test", false, HttpEngineConfig(emptyMap(), mockEngine = { engine })
            )

            fun expect(api: Any, vararg implementations: Pair<Int, KClass<*>>) {
                assertEquals(implementations.last { it.first <= version }.second, api::class, "API v$version")
            }

            try {
                expect(auth.mlsMessageApi, 5 to MLSMessageApiV5::class, 19 to MLSMessageApiV19::class)
                expect(
                    auth.conversationApi,
                    5 to ConversationApiV5::class,
                    6 to ConversationApiV6::class,
                    7 to ConversationApiV7::class,
                    8 to ConversationApiV8::class,
                    9 to ConversationApiV9::class,
                    10 to ConversationApiV10::class,
                    16 to ConversationApiV16::class,
                    18 to ConversationApiV18::class
                )
                expect(auth.assetApi, 5 to AssetApiV5::class, 12 to AssetApiV12::class)
                expect(auth.notificationApi, 5 to NotificationApiV5::class, 9 to NotificationApiV9::class)
                expect(auth.teamsApi, 5 to TeamsApiV5::class, 10 to TeamsApiV10::class, 15 to TeamsApiV15::class)
                expect(auth.userDetailsApi, 5 to UserDetailsApiV5::class, 17 to UserDetailsApiV17::class)
                expect(auth.conversationHistoryApi, 5 to ConversationHistoryApiV5::class, 11 to ConversationHistoryApiV11::class)
                expect(auth.upgradePersonalToTeamApi, 5 to UpgradePersonalToTeamApiV5::class, 7 to UpgradePersonalToTeamApiV7::class)
                expect(auth.serverTimeApi, 5 to ServerTimeApiV5::class, 9 to ServerTimeApiV9::class)
                expect(auth.meetingApi, 5 to MeetingApiV5::class, 17 to MeetingApiV17::class, 19 to MeetingApiV19::class)
                expect(guest.sso, 5 to SSOLoginApiV5::class, 15 to SSOLoginApiV15::class)
                expect(
                    guest.getDomainRegistrationApi,
                    5 to GetDomainRegistrationApiV5::class,
                    8 to GetDomainRegistrationApiV8::class,
                    10 to GetDomainRegistrationApiV10::class
                )
            } finally {
                auth.close()
                engine.close()
            }
        }
    }
}
