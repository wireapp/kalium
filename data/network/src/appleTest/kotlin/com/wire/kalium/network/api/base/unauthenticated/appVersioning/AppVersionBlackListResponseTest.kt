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

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppVersionBlackListResponseTest {

    @Test
    fun givenVersionBelowMinimum_whenChecking_thenUpdateIsRequired() {
        val response = AppVersionBlackListResponse(minimumAccepted = "100", blacklisted = emptyList())

        assertTrue(response.isAppNeedsToBeUpdated(99))
        assertFalse(response.isAppNeedsToBeUpdated(100))
    }

    @Test
    fun givenExplicitlyExcludedVersion_whenChecking_thenUpdateIsRequired() {
        val response = AppVersionBlackListResponse(minimumAccepted = "100", blacklisted = listOf("150"))

        assertTrue(response.isAppNeedsToBeUpdated(150))
        assertFalse(response.isAppNeedsToBeUpdated(151))
    }

    @Test
    fun givenInvalidMinimum_whenChecking_thenResponseFailsOpen() {
        val response = AppVersionBlackListResponse(minimumAccepted = "invalid", blacklisted = listOf("150"))

        assertFalse(response.isAppNeedsToBeUpdated(150))
    }
}
