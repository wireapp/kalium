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

@file:OptIn(InternalKaliumApi::class)

package com.wire.kalium.logic.featureFlags

import com.wire.kalium.logic.util.KaliumMockWebsocket
import com.wire.kalium.network.HttpTrafficObserver
import com.wire.kalium.network.NetworkStateObserver
import com.wire.kalium.network.WireClientInfo
import com.wire.kalium.network.utils.TestRequestHandler
import com.wire.kalium.util.InternalKaliumApi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

public data class KaliumConfigs(
    val forceConstantBitrateCalls: Boolean = false,
    // Lazy provider for file restriction state - evaluated when needed
    val fileRestrictionState: Lazy<BuildFileRestrictionState> = lazy { BuildFileRestrictionState.NoRestriction },
    // Lazy provider for encryption setting - evaluated when needed
    // Disabling db-encryption will crash on android-api level below 30
    val shouldEncryptData: () -> Boolean = { true },
    val encryptProteusStorage: Boolean = false, // TODO not used can be removed
    val lowerKeyPackageLimits: Boolean = false,
    val developmentApiEnabled: Boolean = false,
    val ignoreSSLCertificatesForUnboundCalls: Boolean = false,
    val guestRoomLink: Boolean = true,
    val selfDeletingMessages: Boolean = true,
    val wipeOnCookieInvalid: Boolean = false,
    val wipeOnDeviceRemoval: Boolean = false,
    val wipeOnRootedDevice: Boolean = false,
    val certPinningConfig: Map<String, List<String>> = emptyMap(),
    val mockedRequests: List<TestRequestHandler>? = null,
    val mockNetworkStateObserver: NetworkStateObserver? = null,
    val mockedWebSocket: KaliumMockWebsocket? = null,
    // Interval between attempts to advance the proteus to MLS migration
    val mlsMigrationInterval: Duration = 24.hours,
    // limit for the number of team members to fetch during slow sync
    // if null there will be no limit and all team members will be fetched
    // preferably it should be a multiple of TeamRepository.FETCH_TEAM_MEMBER_PAGE_SIZE
    val limitTeamMembersFetchDuringSlowSync: Int? = null,
    val maxRemoteSearchResultCount: Int = 30,
    val enableCalling: Boolean = true,
    val isMlsResetEnabled: Boolean = false,
    val securePublicLinkSettings: Boolean = false,
    val collaboraIntegration: Boolean = false,
    val dbInvalidationControlEnabled: Boolean = false,
    val linkPreviewEnabled: Boolean = false,
    val domainWithFaultyKeysMap: Map<String, List<String>> = emptyMap(),
    // Consumer-provided debug mode used by persistence and debug-only flows.
    val isDebug: Boolean = false,

    // When true, cross-backend login from deep links is blocked while another
    // session is active on a different backend.
    val blockCrossBackendLogin: Boolean = false,

    /**
     * Optional transformer for call configuration JSON.
     * Applied before passing config to AVS. Used by CLI for testing purposes.
     * Should NOT be set in production mobile/web clients.
     */
    val callConfigTransformer: ((String) -> String)? = null,
    val drivePermissionsEnabled: Boolean = false,
    // When false, MLS messages addressed to specific users/clients or marked as transient are instead sent as
    // persistent application messages to the whole conversation.
    val targetedAndTransientMLSMessagesEnabled: Boolean = false,
    // Opt-in hook to observe real HTTP traffic (including bodies) for debugging purposes.
    // See HttpTrafficObserver's documentation for how this differs from KaliumHttpLogger.
    val httpTrafficObserver: HttpTrafficObserver? = null,
    // App identity for Wire backends; null sends no Wire-Client headers.
    val wireClientInfo: WireClientInfo? = null,
    // When true, logs show IDs and local paths in full. Credentials stay masked either way.
    val isLogMaskingRelaxed: Boolean = false,
)
