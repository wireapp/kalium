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

import com.wire.kalium.network.PlatformHttpEngineConfig
import java.util.concurrent.Executor

/**
 * Resources a host shares across the [CoreLogic]s it runs in one process. Build it once with [KaliumResources] and pass
 * the same instance to each [CoreLogic].
 */
public class KaliumResources internal constructor(internal val platformHttpEngineConfig: PlatformHttpEngineConfig)

public class KaliumResourcesBuilder internal constructor() {
    /**
     * Runs every session's HTTP calls and WebSocket readers. Each open WebSocket holds a thread, so use a cached or
     * virtual-thread executor, not a fixed pool. Borrowed: Kalium never shuts it down.
     */
    public var httpCallExecutor: Executor? = null
}

public fun KaliumResources(configure: KaliumResourcesBuilder.() -> Unit): KaliumResources =
    KaliumResourcesBuilder().apply(configure).let { KaliumResources(PlatformHttpEngineConfig(it.httpCallExecutor)) }
