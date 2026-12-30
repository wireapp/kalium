/*
 * Wire
 * Copyright (C) 2024 Wire Swiss GmbH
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

package com.wire.kalium.api.common

import com.wire.kalium.network.BackendMetaDataUtilImpl
import com.wire.kalium.network.DevelopmentApiVersions
import com.wire.kalium.network.SupportedApiVersions
import com.wire.kalium.network.api.unbound.configuration.ApiVersionDTO
import com.wire.kalium.network.api.unbound.configuration.ServerConfigDTO
import com.wire.kalium.network.api.unbound.versioning.VersionInfoDTO
import kotlin.test.Test
import kotlin.test.assertEquals

class BackendMetaDataUtilTest {

    @Test
    fun givenDevelopmentApiDisabled_whenCalculateApiVersion_thenTheHighestCommonVersionDoesNotIncludeServerDevelopmentVersion() =
        assertCalculatedVersion(
            expected = ApiVersionDTO.Valid(4),
            server = versionInfo(supported = listOf(0, 1, 2, 3, 4), development = listOf(5)),
            app = setOf(1, 2, 3, 4, 5),
            appDevelopment = emptySet(),
            developmentApiEnabled = false,
        )

    @Test
    fun givenDevelopmentApiDisabled_whenCalculateApiVersion_thenTheHighestCommonVersionDoesNotIncludeAppDevelopmentVersion() =
        assertCalculatedVersion(
            expected = ApiVersionDTO.Valid(4),
            server = versionInfo(supported = listOf(0, 1, 2, 3, 4, 5), development = listOf(6)),
            app = setOf(1, 2, 3, 4),
            appDevelopment = setOf(5),
            developmentApiEnabled = false,
        )

    @Test
    fun givenDevelopmentApiEnabled_whenCalculateApiVersion_thenTheHighestCommonVersionIncludesAppDevelopmentVersion() =
        assertCalculatedVersion(
            expected = ApiVersionDTO.Valid(5),
            server = versionInfo(supported = listOf(0, 1, 2, 3, 4), development = listOf(5)),
            app = setOf(1, 2, 3, 4),
            appDevelopment = setOf(5),
            developmentApiEnabled = true,
        )

    @Test
    fun givenServerDevelopmentVersionIsNull_whenCalculateApiVersion_thenTheHighestCommonVersionDoesNotIncludeAppDevelopmentVersion() =
        assertCalculatedVersion(
            expected = ApiVersionDTO.Valid(4),
            server = versionInfo(supported = listOf(0, 1, 2, 3, 4), development = null),
            app = setOf(1, 2, 3, 4),
            appDevelopment = setOf(5),
            developmentApiEnabled = true,
        )

    @Test
    fun givenServerSupportedVersionIsOutOfRange_whenCalculateApiVersion_thenTheUnknownServerIsReturned() =
        assertCalculatedVersion(
            expected = ApiVersionDTO.Invalid.Unknown,
            server = versionInfo(supported = listOf(0, 1, 2, 3, 4), development = null),
            developmentApiEnabled = false,
        )

    @Test
    fun givenAppSupportedVersionIsOutOfRange_whenCalculateApiVersion_thenTheUnknownServerIsReturned() =
        assertCalculatedVersion(
            expected = ApiVersionDTO.Invalid.New,
            server = versionInfo(supported = listOf(1, 2, 3), development = listOf(4)),
            app = setOf(0),
            appDevelopment = emptySet(),
            developmentApiEnabled = false,
        )

    @Test
    fun givenAnEmptyServerSupportedVersionList_whenCalculateApiVersion_thenTheUnknownServerIsReturned() =
        assertCalculatedVersion(
            expected = ApiVersionDTO.Invalid.Unknown,
            server = versionInfo(supported = emptyList(), development = null),
            app = setOf(0),
            appDevelopment = emptySet(),
            developmentApiEnabled = false,
        )

    @Test
    fun givenAnEmptyAppSupportedVersionList_whenCalculateApiVersion_thenTheUnknownServerIsReturned() =
        assertCalculatedVersion(
            expected = ApiVersionDTO.Invalid.Unknown,
            server = versionInfo(supported = listOf(1, 2, 3), development = null),
            app = emptySet(),
            appDevelopment = emptySet(),
            developmentApiEnabled = false,
        )

    private fun versionInfo(supported: List<Int>, development: List<Int>?) =
        VersionInfoDTO(development, "domain.com", false, supported)

    private fun assertCalculatedVersion(
        expected: ApiVersionDTO,
        server: VersionInfoDTO,
        app: Set<Int> = SupportedApiVersions,
        appDevelopment: Set<Int> = DevelopmentApiVersions,
        developmentApiEnabled: Boolean,
    ) = assertEquals(
        ServerConfigDTO.MetaData(server.federation, expected, server.domain),
        BackendMetaDataUtilImpl.calculateApiVersion(server, app, appDevelopment, developmentApiEnabled)
    )
}
