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

import java.util.concurrent.ExecutorService

/**
 * @param callExecutor runs the OkHttp calls of every engine built with this config, instead of each engine
 * starting its own threads. Closing an engine doesn't shut it down; its owner does.
 */
actual data class HttpEngineConfig(val callExecutor: ExecutorService?) {
    actual constructor() : this(null)
}
