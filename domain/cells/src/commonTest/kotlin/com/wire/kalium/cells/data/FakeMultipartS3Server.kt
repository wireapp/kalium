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

import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf

internal const val MULTIPART_CREATED_BODY =
    "<InitiateMultipartUploadResult><UploadId>upload-id</UploadId></InitiateMultipartUploadResult>"

/**
 * Answers and records the requests of a multipart upload. Attempts and part numbers start at 1.
 * Aborts are accepted, so a test that expects none must check [aborts].
 */
internal class FakeMultipartS3Server(
    private val createBody: (attempt: Int) -> String = { MULTIPART_CREATED_BODY },
    private val completeBody: (attempt: Int) -> String = { "<CompleteMultipartUploadResult/>" },
    private val eTag: (partNumber: Int) -> String = { "etag-$it" },
) {
    val creations = mutableListOf<HttpRequestData>()
    val parts = mutableListOf<HttpRequestData>()
    val completions = mutableListOf<HttpRequestData>()
    val aborts = mutableListOf<HttpRequestData>()

    fun answer(scope: MockRequestHandleScope, request: HttpRequestData): HttpResponseData = with(scope) {
        val parameters = request.url.parameters
        when {
            request.method == HttpMethod.Post && parameters.names().contains("uploads") -> {
                creations += request
                respond(content = createBody(creations.size), status = HttpStatusCode.OK)
            }

            request.method == HttpMethod.Put -> {
                parts += request
                respond(
                    content = "",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ETag, eTag(request.partNumber())),
                )
            }

            request.method == HttpMethod.Post && parameters["uploadId"] != null -> {
                completions += request
                respond(content = completeBody(completions.size), status = HttpStatusCode.OK)
            }

            request.method == HttpMethod.Delete -> {
                aborts += request
                respond(content = "", status = HttpStatusCode.NoContent)
            }

            else -> error("Unexpected request: ${request.method} ${request.url}")
        }
    }
}

internal fun HttpRequestData.partNumber(): Int = checkNotNull(url.parameters["partNumber"]).toInt()

internal fun HttpRequestData.uploadId(): String? = url.parameters["uploadId"]
