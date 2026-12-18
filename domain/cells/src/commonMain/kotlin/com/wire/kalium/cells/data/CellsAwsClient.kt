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
package com.wire.kalium.cells.data

import com.wire.kalium.cells.CellsCredentialsProvider
import com.wire.kalium.cells.data.model.CellNodeDTO
import com.wire.kalium.network.api.base.authenticated.AccessTokenApi
import com.wire.kalium.network.session.SessionManager
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import okio.FileSystem
import okio.Path
import okio.SYSTEM
import okio.Sink

internal interface CellsAwsClient {
    suspend fun download(
        objectKey: String,
        outFileSink: Sink,
        onProgressUpdate: (Long) -> Unit,
    )

    /**
     * Downloads [objectKey] from byte [offset] on, to resume a download the connection interrupted.
     *
     * [openSink] is called once the response arrives, with whether the server honoured the range: if so the bytes
     * continue what was downloaded so far and must be appended, otherwise the whole object comes again and the
     * destination must be overwritten. [onProgressUpdate] reports the bytes of the whole object, [offset] included.
     */
    suspend fun downloadFrom(
        objectKey: String,
        offset: Long,
        openSink: (append: Boolean) -> Sink,
        onProgressUpdate: (Long) -> Unit,
    )

    suspend fun upload(path: Path, node: CellNodeDTO, onProgressUpdate: (Long) -> Unit)
}

/**
 * [engine] is the app's, so S3 transfers get its TLS setup, proxy and certificate pinning. The client is S3's own:
 * the app client's authentication headers would break S3 request signing.
 */
internal fun cellsAwsClient(
    engine: HttpClientEngine,
    credentials: CellsCredentialsProvider,
    sessionManager: SessionManager,
    accessTokenApi: AccessTokenApi
): CellsAwsClient = CellsS3Client(
    httpClient = HttpClient(engine) {
        installCellsS3HttpTimeout()
    },
    endpointProvider = {
        credentials.credentialsOrThrow().serverUrl
    },
    credentialsProvider = CellsS3CredentialsProvider(
        cellsCredentials = credentials,
        sessionManager = sessionManager,
        accessTokenApi = accessTokenApi,
    ),
    fileSystem = FileSystem.SYSTEM,
)
