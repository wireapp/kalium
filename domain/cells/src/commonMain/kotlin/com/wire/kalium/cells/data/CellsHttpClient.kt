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
package com.wire.kalium.cells.data

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig

/**
 * An [HttpClient] for Cells on a named engine. Without one, Ktor takes the first engine on the classpath, and on the JVM
 * the Cells SDK also brings ktor-client-cio, whose TLS fails against the Cells S3 gateway.
 */
internal expect fun cellsHttpClient(block: HttpClientConfig<*>.() -> Unit = {}): HttpClient
