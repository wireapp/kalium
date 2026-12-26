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
package com.wire.kalium.cells.domain

import com.wire.kalium.cells.CellsCredentialsProvider
import com.wire.kalium.cells.data.credentialsOrThrow
import com.wire.kalium.cells.sdk.kmp.api.NodeServiceApi
import io.ktor.client.HttpClient

private const val API_VERSION = "v2"

/**
 * Creates the API with the authenticated [httpClient] of one session.
 * Keep it free of shared state: sessions of several accounts create theirs at the same time.
 */
internal suspend fun createNodeServiceApi(httpClient: HttpClient, credentials: CellsCredentialsProvider): NodeServiceApi =
    NodeServiceApi(
        baseUrl = "${credentials.credentialsOrThrow().serverUrl}/$API_VERSION",
        httpClient = httpClient,
    )
