/*
 * Wire
 * Copyright (C) 2026 Wire Swiss GmbH
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.wire.kalium.network.api.base.unauthenticated.appVersioning

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppVersionBlackListResponseTest {

    @Test
    fun givenVersionBelowMinimum_whenChecking_thenUpdateIsRequired() {
        val response = response(prismMinimumAccepted = "100")

        assertTrue(response.isAppNeedsToBeUpdated(99))
        assertFalse(response.isAppNeedsToBeUpdated(100))
    }

    @Test
    fun givenExplicitlyExcludedVersion_whenChecking_thenUpdateIsRequired() {
        val response = response(prismMinimumAccepted = "100", prismBlacklisted = listOf("150"))

        assertTrue(response.isAppNeedsToBeUpdated(150))
        assertFalse(response.isAppNeedsToBeUpdated(151))
    }

    @Test
    fun givenInvalidMinimum_whenChecking_thenResponseFailsOpen() {
        val response = response(prismMinimumAccepted = "invalid", prismBlacklisted = listOf("150"))

        assertFalse(response.isAppNeedsToBeUpdated(150))
    }

    @Test
    fun givenLegacyOnlyResponse_whenDecoding_thenBuildIsAllowed() {
        val response = decode(
            """{"min_version":"999","exclude":["150"]}"""
        )

        assertFalse(response.isAppNeedsToBeUpdated(150))
    }

    @Test
    fun givenPrismResponseWithoutLegacyFields_whenDecoding_thenExplicitExclusionBlocksBuild() {
        val response = decode(
            """{"prism":{"min_version":"100","exclude":["150"]}}"""
        )

        assertTrue(response.isAppNeedsToBeUpdated(150))
    }

    @Test
    fun givenPrismResponseWithoutLegacyExclusions_whenDecoding_thenMinimumBlocksBuild() {
        val response = decode(
            """{"min_version":"0","prism":{"min_version":"151","exclude":[]}}"""
        )

        assertTrue(response.isAppNeedsToBeUpdated(150))
    }

    @Test
    fun givenPrismResponseWithoutLegacyMinimum_whenDecoding_thenPrismAllowsBuild() {
        val response = decode(
            """{"exclude":["150"],"prism":{"min_version":"100","exclude":[]}}"""
        )

        assertFalse(response.isAppNeedsToBeUpdated(150))
    }

    @Test
    fun givenPrismBlockInIosResponse_whenDecoding_thenPrismValuesAreUsed() {
        val response = Json.decodeFromString<AppVersionBlackListResponse>(
            """
            {
              "min_version": "12345",
              "exclude": ["1111", "2222", "3333"],
              "prism": {
                "min_version": "150",
                "exclude": ["444"]
              }
            }
            """.trimIndent()
        )

        assertTrue(response.isAppNeedsToBeUpdated(149))
        assertTrue(response.isAppNeedsToBeUpdated(444))
        assertFalse(response.isAppNeedsToBeUpdated(150))
        assertFalse(response.isAppNeedsToBeUpdated(1111))
    }

    private fun response(
        prismMinimumAccepted: String?,
        prismBlacklisted: List<String> = emptyList(),
        legacyMinimumAccepted: String = "12345",
        legacyBlacklisted: List<String> = emptyList()
    ) = AppVersionBlackListResponse(
        minimumAccepted = legacyMinimumAccepted,
        blacklisted = legacyBlacklisted,
        prism = prismMinimumAccepted?.let { PrismAppVersionBlackList(it, prismBlacklisted) }
    )

    private fun decode(json: String) = Json.decodeFromString<AppVersionBlackListResponse>(json)
}
