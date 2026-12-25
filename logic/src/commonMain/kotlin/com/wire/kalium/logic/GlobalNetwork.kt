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
package com.wire.kalium.logic

import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.network.HttpEngineConfig
import com.wire.kalium.network.networkContainer.UnboundNetworkContainer
import com.wire.kalium.network.networkContainer.UnboundNetworkContainerCommon

/** The network that belongs to no account, and the engine settings that every account shares with it. */
internal class GlobalNetwork(userAgent: String, kaliumConfigs: KaliumConfigs, val httpEngineConfig: HttpEngineConfig) {
    val unboundContainer: UnboundNetworkContainer by lazy {
        UnboundNetworkContainerCommon(
            userAgent,
            kaliumConfigs.ignoreSSLCertificatesForUnboundCalls,
            httpEngineConfig,
            kaliumConfigs.developmentApiEnabled,
            wireClientInfo = kaliumConfigs.wireClientInfo,
        )
    }
}
