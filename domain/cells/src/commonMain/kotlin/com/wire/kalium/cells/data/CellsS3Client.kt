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
@file:Suppress("TooManyFunctions")

package com.wire.kalium.cells.data

import com.wire.kalium.cells.data.model.CellNodeDTO
import com.wire.kalium.common.logger.kaliumLogger
import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.HttpStatement
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteWriteChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException as KtorIOException
import okio.Buffer
import okio.BufferedSource
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Sink
import okio.SYSTEM
import okio.buffer
import okio.use
import kotlin.random.Random

@Suppress("TooManyFunctions")
internal class CellsS3Client(
    private val httpClient: HttpClient,
    private val endpointProvider: suspend () -> String,
    private val credentialsProvider: S3CredentialsProvider,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
    private val config: CellsS3ClientConfig = CellsS3ClientConfig(),
) : CellsAwsClient {

    // Keyed by node UUID and version, which stay stable across retries of the same logical upload (see
    // CellUploadManagerImpl.retryUpload). Different versions of one file must never reuse uploaded parts.
    // Lets a multipart upload resume from its last completed part
    // instead of restarting after a connectivity failure. Mutex-guarded since multiple uploads can run
    // concurrently, same pattern as CellsScope's nodeServiceApiMutex.
    private val multipartUploadsMutex = Mutex()
    private val inProgressMultipartUploads = mutableMapOf<String, MultipartUploadState>()

    @Suppress("TooGenericExceptionCaught") // Sink and callback implementations can throw arbitrary exceptions.
    override suspend fun download(
        objectKey: String,
        outFileSink: Sink,
        onProgressUpdate: (Long) -> Unit,
    ) {
        requestWithRetry(
            operation = "Download object",
            request = { credentials ->
                val signedRequest = signedRequest(
                    method = HttpMethod.Get,
                    objectKey = objectKey,
                    credentials = credentials,
                )
                httpClient.prepareRequest(signedRequest.url) {
                    method = HttpMethod.Get
                    signedRequest.headers.forEach { (name, value) -> header(name, value) }
                }
            },
            transform = { response ->
                val expectedContentLength = response.expectedContentLength()
                try {
                    val copiedBytes = response.bodyAsChannel().copyToSink(
                        sink = outFileSink,
                        onProgressUpdate = onProgressUpdate,
                    )
                    if (expectedContentLength != null && copiedBytes != expectedContentLength) {
                        throw S3RequestException(
                            "Download object response body length mismatch: " +
                                    "expected $expectedContentLength bytes but received $copiedBytes bytes"
                        )
                    }
                } catch (cause: CancellationException) {
                    throw cause
                } catch (cause: S3RequestException) {
                    throw cause
                } catch (cause: Exception) {
                    // copyToSink closes the caller-provided sink even if reading fails before the first byte.
                    // Retrying could therefore replay into a partial or closed destination.
                    throw DownloadBodyCopyException(cause)
                }
                Unit
            },
        )
    }

    @Suppress("TooGenericExceptionCaught") // Sink and callback implementations can throw arbitrary exceptions.
    override suspend fun downloadFrom(
        objectKey: String,
        offset: Long,
        openSink: (append: Boolean) -> Sink,
        onProgressUpdate: (Long) -> Unit,
    ) {
        requestWithRetry(
            operation = "Download object range",
            request = { credentials ->
                val signedRequest = signedRequest(
                    method = HttpMethod.Get,
                    objectKey = objectKey,
                    credentials = credentials,
                    signedHeaders = mapOf(HttpHeaders.Range to "bytes=$offset-"),
                )
                httpClient.prepareRequest(signedRequest.url) {
                    method = HttpMethod.Get
                    signedRequest.headers.forEach { (name, value) -> header(name, value) }
                }
            },
            transform = { response ->
                // 206: the range was honoured. A plain 200 means the server sent the whole object instead.
                val isPartial = response.status == HttpStatusCode.PartialContent
                val alreadyDownloaded = if (isPartial) offset else 0L
                val expectedContentLength = response.expectedContentLength()
                try {
                    val copiedBytes = response.bodyAsChannel().copyToSink(
                        sink = openSink(isPartial),
                        onProgressUpdate = { copied -> onProgressUpdate(alreadyDownloaded + copied) },
                    )
                    if (expectedContentLength != null && copiedBytes != expectedContentLength) {
                        throw S3RequestException(
                            "Download object range response body length mismatch: " +
                                    "expected $expectedContentLength bytes but received $copiedBytes bytes"
                        )
                    }
                } catch (cause: CancellationException) {
                    throw cause
                } catch (cause: S3RequestException) {
                    throw cause
                } catch (cause: Exception) {
                    // Same as download: the destination may already hold part of this response, don't replay into it.
                    throw DownloadBodyCopyException(cause)
                }
                Unit
            },
        )
    }

    @Suppress("TooGenericExceptionCaught")
    override suspend fun upload(path: Path, node: CellNodeDTO, onProgressUpdate: (Long) -> Unit) {
        val length = fileSystem.metadata(path).size
            ?: throw IOException("Upload source size is not available")

        try {
            if (length > config.maxRegularUploadSize) {
                uploadMultipart(path, length, node, onProgressUpdate)
            } else {
                uploadRegular(path, length, node, onProgressUpdate)
            }
        } catch (cause: CancellationException) {
            throw cause
        } catch (cause: Throwable) {
            if (cause.isConnectivityFailure()) throw NoNetworkConnectionException(cause) else throw cause
        }
    }

    private suspend fun uploadRegular(
        path: Path,
        length: Long,
        node: CellNodeDTO,
        onProgressUpdate: (Long) -> Unit,
    ) {
        val progressReporter = MonotonicProgressReporter(onProgressUpdate)
        requestWithRetry(
            operation = "Upload object",
            request = { credentials ->
                val signedRequest = signedRequest(
                    method = HttpMethod.Put,
                    objectKey = node.path,
                    credentials = credentials,
                    signedHeaders = node.createDraftNodeHeaders(),
                )
                httpClient.prepareRequest(signedRequest.url) {
                    method = HttpMethod.Put
                    signedRequest.headers.forEach { (name, value) -> header(name, value) }
                    setBody(S3FileContent(fileSystem, path, length, progressReporter::report))
                }
            },
            transform = { response ->
                response.discardBody()
                Unit
            },
        )
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun uploadMultipart(
        path: Path,
        length: Long,
        node: CellNodeDTO,
        onProgressUpdate: (Long) -> Unit,
    ) {
        val uploadKey = "${node.uuid}:${node.versionId}"
        val resumed = multipartState(uploadKey)
        val uploadId = resumed?.uploadId ?: createMultipartUpload(node).also {
            recordMultipartProgress(uploadKey, it, emptyList())
        }
        try {
            val completedParts = uploadParts(
                uploadKey = uploadKey,
                alreadyCompleted = resumed?.completedParts.orEmpty(),
                path = path,
                length = length,
                objectKey = node.path,
                uploadId = uploadId,
                onProgressUpdate = onProgressUpdate,
            )
            completeMultipartUpload(node.path, uploadId, completedParts)
            clearMultipartState(uploadKey)
        } catch (cause: Throwable) {
            // A connectivity failure leaves the multipart upload open server-side, with the parts already
            // sent recorded in inProgressMultipartUploads, so the next attempt resumes instead of
            // restarting. Anything else (bad request, server error, local file problem, cancellation) is
            // terminal: release the server-side upload and forget the recorded progress.
            if (!cause.isConnectivityFailure()) {
                clearMultipartState(uploadKey)
                abortMultipartUpload(node.path, uploadId)
            }
            throw cause
        }
    }

    private suspend fun multipartState(uploadKey: String): MultipartUploadState? =
        multipartUploadsMutex.withLock { inProgressMultipartUploads[uploadKey] }

    private suspend fun recordMultipartProgress(uploadKey: String, uploadId: String, completedParts: List<CompletedS3Part>) {
        multipartUploadsMutex.withLock {
            inProgressMultipartUploads[uploadKey] = MultipartUploadState(uploadId, completedParts)
        }
    }

    private suspend fun clearMultipartState(uploadKey: String) {
        multipartUploadsMutex.withLock { inProgressMultipartUploads.remove(uploadKey) }
    }

    @Suppress("LongParameterList")
    private suspend fun uploadParts(
        uploadKey: String,
        alreadyCompleted: List<CompletedS3Part>,
        path: Path,
        length: Long,
        objectKey: String,
        uploadId: String,
        onProgressUpdate: (Long) -> Unit,
    ): List<CompletedS3Part> {
        val completedParts = alreadyCompleted.toMutableList()
        // Safe because multipartChunkSize is fixed for the lifetime of this config, and every completed
        // part except possibly the last one is full-sized — if the last one were the final part, this
        // upload would already have reached completeMultipartUpload() and never gotten back here.
        val resumeOffset = alreadyCompleted.size.toLong() * config.multipartChunkSize
        var uploaded = resumeOffset
        var partNumber = alreadyCompleted.size + 1

        // Local-source failures are classified right where they happen (openUploadSource/skipToResumeOffset/
        // readPart all throw UploadSourceException on their own), instead of via a catch-all around this
        // whole block: uploadPart() below is a genuine network call, and on the JVM okio.IOException and
        // every network IOException share the same java.io.IOException runtime type, so a blanket catch here
        // would misclassify a real connectivity failure (e.g. wifi dropping) as a local file problem.
        openUploadSource(path).use { source ->
            skipToResumeOffset(source, resumeOffset)
            while (uploaded < length) {
                val partSize = minOf(config.multipartChunkSize, length - uploaded)
                val partData = source.readPart(partSize)
                val eTag = uploadPart(objectKey, uploadId, partNumber, partData)
                uploaded += partData.size
                onProgressUpdate(uploaded)
                completedParts += CompletedS3Part(partNumber, eTag)
                recordMultipartProgress(uploadKey, uploadId, completedParts.toList())
                partNumber++
            }
        }

        return completedParts
    }

    @Suppress("TooGenericExceptionCaught")
    private fun openUploadSource(path: Path): BufferedSource = try {
        fileSystem.source(path).buffer()
    } catch (cause: CancellationException) {
        throw cause
    } catch (cause: IOException) {
        throw UploadSourceException("Failed to open upload source", cause)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun skipToResumeOffset(source: BufferedSource, resumeOffset: Long) {
        try {
            source.skip(resumeOffset)
        } catch (cause: CancellationException) {
            throw cause
        } catch (cause: IOException) {
            throw UploadSourceException("Failed to seek upload source", cause)
        }
    }

    private suspend fun createMultipartUpload(node: CellNodeDTO): String {
        val responseBody = requestWithRetry(
            operation = "Create multipart upload",
            request = { credentials ->
                val signedRequest = signedRequest(
                    method = HttpMethod.Post,
                    objectKey = node.path,
                    credentials = credentials,
                    queryParameters = listOf(S3QueryParameter(UPLOADS_QUERY_PARAMETER, "")),
                    signedHeaders = node.createDraftNodeHeaders(),
                )
                httpClient.prepareRequest(signedRequest.url) {
                    method = HttpMethod.Post
                    signedRequest.headers.forEach { (name, value) -> header(name, value) }
                }
            },
            transform = { response ->
                response.bodyAsText().also { body ->
                    body.throwEmbeddedS3Error("Create multipart upload")
                }
            },
        )
        return responseBody.multipartUploadId()
            ?: throw S3RequestException("Create multipart upload response did not include an UploadId")
    }

    private suspend fun uploadPart(
        objectKey: String,
        uploadId: String,
        partNumber: Int,
        partData: ByteArray,
    ): String {
        val eTag = requestWithRetry(
            operation = "Upload multipart part",
            request = { credentials ->
                val signedRequest = signedRequest(
                    method = HttpMethod.Put,
                    objectKey = objectKey,
                    credentials = credentials,
                    queryParameters = listOf(
                        S3QueryParameter("partNumber", partNumber.toString()),
                        S3QueryParameter("uploadId", uploadId),
                    ),
                )
                httpClient.prepareRequest(signedRequest.url) {
                    method = HttpMethod.Put
                    signedRequest.headers.forEach { (name, value) -> header(name, value) }
                    setBody(ByteArrayContent(partData, ContentType.Application.OctetStream))
                }
            },
            transform = { response ->
                val responseETag = response.headers[HttpHeaders.ETag]
                response.discardBody()
                responseETag
            },
        )
        return eTag
            ?: throw S3RequestException("Upload multipart part response did not include an ETag")
    }

    private suspend fun completeMultipartUpload(
        objectKey: String,
        uploadId: String,
        completedParts: List<CompletedS3Part>,
    ) {
        val body = completedParts.toCompleteMultipartUploadXml()
        requestWithRetry(
            operation = "Complete multipart upload",
            request = { credentials ->
                val signedRequest = signedRequest(
                    method = HttpMethod.Post,
                    objectKey = objectKey,
                    credentials = credentials,
                    queryParameters = listOf(S3QueryParameter("uploadId", uploadId)),
                )
                httpClient.prepareRequest(signedRequest.url) {
                    method = HttpMethod.Post
                    signedRequest.headers.forEach { (name, value) -> header(name, value) }
                    setBody(TextContent(body, ContentType.Application.Xml))
                }
            },
            transform = { response -> validateCompleteMultipartUploadResponse(response.bodyAsText()) },
        )
    }

    /**
     * Releases the parts already stored on the server for a failed upload.
     * Cleanup is awaited even after cancellation, with a total deadline so it cannot block shutdown indefinitely.
     * Failures are ignored so that the original upload failure is the one reported to the caller.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun abortMultipartUpload(objectKey: String, uploadId: String) = withContext(NonCancellable) {
        try {
            withTimeout(S3_ABORT_TIMEOUT_MILLIS) {
                requestWithRetry(
                    operation = "Abort multipart upload",
                    request = { credentials ->
                        val signedRequest = signedRequest(
                            method = HttpMethod.Delete,
                            objectKey = objectKey,
                            credentials = credentials,
                            queryParameters = listOf(S3QueryParameter("uploadId", uploadId)),
                        )
                        httpClient.prepareRequest(signedRequest.url) {
                            method = HttpMethod.Delete
                            signedRequest.headers.forEach { (name, value) -> header(name, value) }
                        }
                    },
                    transform = { response -> response.discardBody() },
                )
            }
        } catch (cause: Exception) {
            kaliumLogger.w("Abort multipart upload failed after an upload failure: ${cause.diagnosticChain()}")
        }
    }

    /**
     * Signs and performs [request] with the access token of the current session, refreshing it only
     * when the gateway rejects it with 401. The rejected request is then replayed once with the new token.
     */
    private suspend fun <T> requestWithRetry(
        operation: String,
        request: suspend (S3Credentials) -> HttpStatement,
        transform: suspend (HttpResponse) -> T,
    ): T {
        val credentials = credentialsProvider.credentials()
        return try {
            requestWithStatusRetry(operation, credentials, request, transform)
        } catch (unauthorized: UnauthorizedS3Exception) {
            val refreshedCredentials = credentialsProvider.refreshedCredentials(credentials.accessKeyId)
            requestWithStatusRetry(operation, refreshedCredentials, request, transform)
        }
    }

    private suspend fun <T> requestWithStatusRetry(
        operation: String,
        credentials: S3Credentials,
        request: suspend (S3Credentials) -> HttpStatement,
        transform: suspend (HttpResponse) -> T,
    ): T {
        var lastRetryableFailure: Exception? = null
        repeat(S3_MAX_ATTEMPTS) { attemptIndex ->
            when (val attempt = performRequestAttempt(operation, { request(credentials) }, transform)) {
                is S3Attempt.Success -> return attempt.value
                is S3Attempt.TerminalFailure -> throw attempt.cause
                is S3Attempt.RetryableFailure -> {
                    lastRetryableFailure = attempt.cause
                    kaliumLogger.w(
                        "S3 $operation attempt ${attemptIndex + 1}/$S3_MAX_ATTEMPTS failed: ${attempt.cause.diagnosticChain()}"
                    )
                    if (attemptIndex < S3_MAX_ATTEMPTS - 1) {
                        delay(s3RetryDelayMillis(attemptIndex + 1))
                    }
                }
            }
        }
        throw requireNotNull(lastRetryableFailure)
    }

    private suspend fun <T> performRequestAttempt(
        operation: String,
        request: suspend () -> HttpStatement,
        transform: suspend (HttpResponse) -> T,
    ): S3Attempt<T> = try {
        request().execute { response ->
            if (!response.status.isSuccess()) {
                response.toS3Failure(operation)
            } else {
                S3Attempt.Success(transform(response))
            }
        }
    } catch (cause: RetryableS3Exception) {
        S3Attempt.RetryableFailure(cause)
    } catch (cause: S3RequestException) {
        S3Attempt.TerminalFailure(cause)
    } catch (cause: RetryableTransportException) {
        S3Attempt.RetryableFailure(cause)
    } catch (cause: ConnectTimeoutException) {
        S3Attempt.RetryableFailure(cause)
    } catch (cause: SocketTimeoutException) {
        S3Attempt.RetryableFailure(cause)
    } catch (cause: KtorIOException) {
        S3Attempt.RetryableFailure(cause)
    }

    private suspend fun signedRequest(
        method: HttpMethod,
        objectKey: String,
        credentials: S3Credentials,
        queryParameters: List<S3QueryParameter> = emptyList(),
        signedHeaders: Map<String, String> = emptyMap(),
    ): SignedS3Request {
        val endpoint = endpointProvider()
        val date = config.dateProvider()
        val s3Url = S3UrlBuilder.build(endpoint, DEFAULT_BUCKET_NAME, objectKey, queryParameters)
        val headers = linkedMapOf(
            HttpHeaders.Host to s3Url.hostHeader,
            X_AMZ_CONTENT_SHA256 to UNSIGNED_PAYLOAD,
            X_AMZ_DATE to date.dateTime,
        )
        signedHeaders.forEach { (name, value) -> headers[name] = value }

        return config.signer.sign(
            method = method.value,
            url = s3Url,
            headers = headers,
            payloadHash = UNSIGNED_PAYLOAD,
            credentials = credentials,
            signingDate = date,
        )
    }

    private class S3FileContent(
        private val fileSystem: FileSystem,
        private val path: Path,
        override val contentLength: Long,
        private val onProgressUpdate: (Long) -> Unit,
    ) : OutgoingContent.WriteChannelContent() {
        override val contentType: ContentType = ContentType.Application.OctetStream

        override suspend fun writeTo(channel: ByteWriteChannel) {
            try {
                transferFile(channel)
            } catch (cause: RetryableTransportException) {
                throw cause
            } catch (cause: UploadSourceException) {
                throw cause
            } catch (cause: IOException) {
                throw UploadSourceException("Failed to read upload source", cause)
            }
            channel.flushUpload()
        }

        private suspend fun transferFile(channel: ByteWriteChannel) {
            var uploaded = 0L
            fileSystem.source(path).buffer().use { source ->
                val buffer = Buffer()
                var read = source.read(buffer, STREAM_BUFFER_SIZE)
                while (read != -1L) {
                    val bytes = buffer.readByteArray()
                    channel.writeUploadBytes(bytes)
                    uploaded += bytes.size
                    onProgressUpdate(uploaded)
                    read = source.read(buffer, STREAM_BUFFER_SIZE)
                }
            }
        }
    }

    private class MonotonicProgressReporter(
        private val onProgressUpdate: (Long) -> Unit,
    ) {
        private var lastReported = 0L

        fun report(uploaded: Long) {
            if (uploaded > lastReported) {
                lastReported = uploaded
                onProgressUpdate(uploaded)
            }
        }
    }

    private companion object {
        const val DEFAULT_BUCKET_NAME = "io"
        const val STREAM_BUFFER_SIZE = 8 * 1024L
        const val UNSIGNED_PAYLOAD = "UNSIGNED-PAYLOAD"
        const val UPLOADS_QUERY_PARAMETER = "uploads"
        const val X_AMZ_CONTENT_SHA256 = "x-amz-content-sha256"
        const val X_AMZ_DATE = "x-amz-date"
    }
}

internal data class CellsS3ClientConfig(
    val signer: AwsSigV4Signer = AwsSigV4Signer(DEFAULT_S3_REGION, S3_SERVICE_NAME),
    val dateProvider: () -> AwsSigningDate = { AwsSigningDate.now() },
    val maxRegularUploadSize: Long = DEFAULT_MAX_REGULAR_UPLOAD_SIZE,
    val multipartChunkSize: Long = DEFAULT_MULTIPART_CHUNK_SIZE,
) {
    init {
        require(multipartChunkSize > 0L) { "Multipart chunk size must be positive" }
    }
}

internal data class S3Credentials(
    val accessKeyId: String,
    val secretAccessKey: String,
)

internal data class CompletedS3Part(
    val partNumber: Int,
    val eTag: String,
)

private data class MultipartUploadState(
    val uploadId: String,
    val completedParts: List<CompletedS3Part>,
)

internal fun CellNodeDTO.createDraftNodeHeaders(): Map<String, String> = mapOf(
    "x-amz-meta-draft-mode" to "true",
    "x-amz-meta-create-resource-uuid" to uuid,
    "x-amz-meta-create-version-id" to versionId,
)

private fun BufferedSource.readPart(size: Long): ByteArray {
    val buffer = Buffer()
    var remaining = size
    while (remaining > 0L) {
        val read = try {
            read(buffer, remaining)
        } catch (cause: IOException) {
            throw UploadSourceException("Failed to read upload source", cause)
        }
        if (read == -1L) {
            throw UploadSourceException("Unexpected end of upload source")
        }
        remaining -= read
    }
    return buffer.readByteArray()
}

private fun List<CompletedS3Part>.toCompleteMultipartUploadXml(): String = buildString {
    append("<CompleteMultipartUpload>")
    this@toCompleteMultipartUploadXml.forEach { part ->
        append("<Part>")
        append("<PartNumber>")
        append(part.partNumber)
        append("</PartNumber>")
        append("<ETag>")
        append(part.eTag.escapeXml())
        append("</ETag>")
        append("</Part>")
    }
    append("</CompleteMultipartUpload>")
}

private fun String.escapeXml(): String =
    replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

private fun String.throwEmbeddedS3Error(operation: String) {
    val embeddedError = embeddedS3Error() ?: return
    val message = "$operation failed: ${embeddedError.code ?: "unknown S3 error"}"
    throw if (embeddedError.isRetryable()) RetryableS3Exception(message) else S3RequestException(message)
}

private fun validateCompleteMultipartUploadResponse(responseBody: String) {
    responseBody.throwEmbeddedS3Error("Complete multipart upload")
    if (!responseBody.containsCompleteMultipartUploadResult()) {
        throw RetryableS3Exception("Complete multipart upload returned an invalid response")
    }
}

private fun S3Error.isRetryable(): Boolean = code in RETRYABLE_S3_ERROR_CODES

/**
 * The classes of [this] and its causes, and an [S3RequestException]'s message, which names only the operation and the
 * S3 error code or HTTP status. Transport messages are left out: they can carry the request URL, and with it a file name.
 */
private fun Throwable.diagnosticChain(): String = generateSequence(this) { it.cause }
    .take(MAX_LOGGED_CAUSES)
    .joinToString(" <- ") { cause ->
        val name = cause::class.simpleName ?: "Throwable"
        if (cause is S3RequestException) "$name(${cause.message})" else name
    }

private fun s3RetryDelayMillis(retryCount: Int): Long {
    val maximumDelay = S3_RETRY_MAX_DELAYS[retryCount - 1]
    return Random.nextLong(maximumDelay + 1)
}

private fun HttpStatusCode.isRetryableS3Status(): Boolean = value in RETRYABLE_S3_STATUS_CODES

private fun HttpResponse.expectedContentLength(): Long? {
    val headerValue = headers[HttpHeaders.ContentLength] ?: return null
    return headerValue.toLongOrNull()
        ?.takeIf { it >= 0L }
        // A structurally invalid response is terminal and is rejected before writing to the caller's sink.
        ?: throw S3RequestException("Download object response has invalid Content-Length: '$headerValue'")
}

private suspend fun HttpResponse.discardBody() = bodyAsChannel().cancel(null)

private suspend fun HttpResponse.toS3Failure(operation: String): S3Attempt<Nothing> {
    val embeddedError = bodyAsText().embeddedS3Error()
    val errorCode = embeddedError?.code?.let { ": $it" }.orEmpty()
    val message = "$operation failed: ${status.value} ${status.description}$errorCode"
    return when {
        status == HttpStatusCode.Unauthorized -> S3Attempt.TerminalFailure(UnauthorizedS3Exception(message))
        status.isRetryableS3Status() || embeddedError?.isRetryable() == true ->
            S3Attempt.RetryableFailure(S3RequestException(message))

        else -> S3Attempt.TerminalFailure(S3RequestException(message))
    }
}

private open class S3RequestException(message: String, cause: Throwable? = null) : IOException(message, cause)

private class RetryableS3Exception(message: String) : S3RequestException(message)

/** Reading the body of a download response, or writing it to the destination, failed midway. */
private class DownloadBodyCopyException(cause: Throwable) :
    S3RequestException("Download object response body could not be copied", cause)

/**
 * The gateway rejected the access token used to sign the request.
 */
private class UnauthorizedS3Exception(message: String) : S3RequestException(message)

private class UploadSourceException(message: String, cause: Throwable? = null) : S3RequestException(message, cause)

/**
 * Thrown by [CellsS3Client.upload] once every retry attempt for a transport-level failure (timeout, dropped
 * connection, failed write channel) has been exhausted, so [CellsDataSource.uploadFile] can tell this apart
 * from a failure the server itself reported (wrong credentials, bad request, 5xx) without needing to know
 * about any of the private exception types above.
 */
internal class NoNetworkConnectionException(cause: Throwable) : Exception(cause)

/**
 * Whether [this] indicates the device lost its connection, as opposed to the server rejecting the request
 * or a local file problem. [S3RequestException] (and its subtypes, including [UploadSourceException]) is
 * checked explicitly and before the generic IOException case below: on the JVM, [okio.IOException] and
 * [KtorIOException] are both `actual typealias`-ed to `java.io.IOException`, so without this, any S3
 * protocol error or local file-read failure — both of which extend [S3RequestException], which itself
 * extends [okio.IOException] — would otherwise be wrongly classified as a connectivity failure too.
 */
private fun Throwable.isConnectivityFailure(): Boolean = when (this) {
    is ConnectTimeoutException, is SocketTimeoutException, is RetryableTransportException -> true
    is S3RequestException -> false
    is KtorIOException -> true
    else -> false
}

/**
 * Whether [this], thrown by [CellsS3Client.download] or [CellsS3Client.downloadFrom], means the device lost its
 * connection, so what was downloaded so far is worth keeping to resume later. A failure to write to the destination
 * only counts if the destination doesn't report it as an [IOException] of its own, see `CellsDataSource`.
 */
internal fun Throwable.isDownloadInterruptedByConnectivity(): Boolean = when (this) {
    is DownloadBodyCopyException -> cause?.isConnectivityFailure() == true
    else -> isConnectivityFailure()
}

private sealed interface S3Attempt<out T> {
    data class Success<T>(val value: T) : S3Attempt<T>
    data class RetryableFailure(val cause: Exception) : S3Attempt<Nothing>
    data class TerminalFailure(val cause: Exception) : S3Attempt<Nothing>
}

private const val S3_ABORT_TIMEOUT_MILLIS = 30_000L
private const val S3_MAX_ATTEMPTS = 3
private const val MAX_LOGGED_CAUSES = 5
private const val S3_FIRST_RETRY_MAX_DELAY_MILLIS = 10L
private const val S3_SECOND_RETRY_MAX_DELAY_MILLIS = 15L
private const val DEFAULT_S3_REGION = "us-east-1"
private const val S3_SERVICE_NAME = "s3"
private const val DEFAULT_MAX_REGULAR_UPLOAD_SIZE = 100 * 1024 * 1024L
private const val DEFAULT_MULTIPART_CHUNK_SIZE = 10 * 1024 * 1024L
private val RETRYABLE_S3_STATUS_CODES = setOf(
    HttpStatusCode.RequestTimeout.value,
    HttpStatusCode.TooManyRequests.value,
    HttpStatusCode.InternalServerError.value,
    HttpStatusCode.BadGateway.value,
    HttpStatusCode.ServiceUnavailable.value,
    HttpStatusCode.GatewayTimeout.value,
)
private val S3_RETRY_MAX_DELAYS = longArrayOf(
    S3_FIRST_RETRY_MAX_DELAY_MILLIS,
    S3_SECOND_RETRY_MAX_DELAY_MILLIS,
)
private val RETRYABLE_S3_ERROR_CODES = setOf(
    "BandwidthLimitExceeded",
    "InternalError",
    "PriorRequestNotComplete",
    "RequestThrottled",
    "RequestThrottledException",
    "RequestTimeout",
    "RequestTimeoutException",
    "ServiceUnavailable",
    "SlowDown",
    "Throttling",
    "ThrottlingException",
)
