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

package com.wire.kalium.logic.configuration

import com.wire.kalium.logic.configuration.server.ApiVersionMapper
import com.wire.kalium.logic.configuration.server.CommonApiVersionType
import com.wire.kalium.logic.configuration.server.ServerConfig
import com.wire.kalium.logic.configuration.server.ServerConfigMapper
import com.wire.kalium.logic.configuration.server.ServerConfigMapperImpl
import com.wire.kalium.logic.configuration.server.toCommonApiVersionType
import com.wire.kalium.logic.util.stubs.newServerConfig
import com.wire.kalium.logic.util.stubs.newServerConfigDTO
import com.wire.kalium.logic.util.stubs.newServerConfigEntity
import com.wire.kalium.network.api.unbound.configuration.ApiVersionDTO
import com.wire.kalium.network.api.unbound.configuration.ServerConfigDTO
import com.wire.kalium.persistence.model.ServerConfigEntity
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.mock
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ServerConfigMapperTest {

    private lateinit var serverConfigMapper: ServerConfigMapper

    private val versionMapper = mock<ApiVersionMapper>()

    @BeforeTest
    fun setup() {
        serverConfigMapper = ServerConfigMapperImpl(versionMapper)
        every { versionMapper.toDTO(SERVER_CONFIG_TEST.metaData.commonApiVersion) } returns ApiVersionDTO.Valid(5)
    }

    @Test
    fun givenServerConfigDtoWithSupportEmail_whenMappingToLinks_thenSupportEmailIsRetained() {
        val links = newServerConfigDTO(1).links.copy(supportEmail = "support@example.com")

        val actual = serverConfigMapper.fromDTO(links)

        assertEquals("support@example.com", actual.supportEmail)
    }

    @Test
    fun givenAServerConfig_whenMappingToBackendConfig_thenValuesAreMappedCorrectly() {
        val supportEmail = "support@example.com"
        val config = SERVER_CONFIG_WITH_PROXY.run { copy(links = links.copy(supportEmail = supportEmail)) }
        val expected = newServerConfigDTO(1).run {
            copy(
                links = links.copy(
                    isOnPremises = true,
                    apiProxy = ServerConfigDTO.ApiProxy(needsAuthentication = true, host = "proxy.example.com", port = 1080),
                    supportEmail = supportEmail
                )
            )
        }

        assertEquals(newServerConfigDTO(1), serverConfigMapper.toDTO(SERVER_CONFIG_TEST))
        assertEquals(expected, serverConfigMapper.toDTO(config))
    }

    @Test
    fun givenANetworkConfigEntity_whenMappingFromNetworkConfig_thenValuesAreMappedCorrectly() {
        assertEquals(SERVER_CONFIG_TEST, serverConfigMapper.fromEntity(ENTITY_TEST))
        assertEquals(SERVER_CONFIG_WITH_PROXY, serverConfigMapper.fromEntity(ENTITY_WITH_PROXY))
    }

    @Test
    fun givenAServerConfig_whenMappingToNetworkConfig_thenValuesAreMappedCorrectly() {
        assertEquals(ENTITY_TEST, serverConfigMapper.toEntity(SERVER_CONFIG_TEST))
        assertEquals(ENTITY_WITH_PROXY, serverConfigMapper.toEntity(SERVER_CONFIG_WITH_PROXY))
    }

    @Test
    fun givenACommonApiVersion_whenMapping_thenValuesAreMappedCorrectly() {
        val expectedUnknown = -2
        val actualUnknown = expectedUnknown.toCommonApiVersionType()
        assertIs<CommonApiVersionType.Unknown>(actualUnknown)
        assertEquals(expectedUnknown, actualUnknown.version)

        val expectedNew = -1
        val actualNew = expectedNew.toCommonApiVersionType()
        assertIs<CommonApiVersionType.New>(actualNew)
        assertEquals(expectedNew, actualNew.version)

        for (version in 0..4) {
            assertIs<CommonApiVersionType.Unknown>(version.toCommonApiVersionType())
            assertIs<ApiVersionDTO.Invalid.Unknown>(ApiVersionDTO.fromInt(version))
        }

        val expectedValid = 5
        val actualValid = expectedValid.toCommonApiVersionType()
        assertIs<CommonApiVersionType.Valid>(actualValid)
        assertEquals(expectedValid, actualValid.version)
    }

    private companion object {
        val SERVER_CONFIG_TEST: ServerConfig = newServerConfig(1)
        val ENTITY_TEST: ServerConfigEntity = newServerConfigEntity(1)
        val SERVER_CONFIG_WITH_PROXY: ServerConfig = SERVER_CONFIG_TEST.run {
            copy(
                links = links.copy(
                    isOnPremises = true,
                    apiProxy = ServerConfig.ApiProxy(needsAuthentication = true, host = "proxy.example.com", port = 1080)
                )
            )
        }
        val ENTITY_WITH_PROXY: ServerConfigEntity = ENTITY_TEST.run {
            copy(
                links = links.copy(
                    isOnPremises = true,
                    apiProxy = ServerConfigEntity.ApiProxy(needsAuthentication = true, host = "proxy.example.com", port = 1080)
                )
            )
        }
    }
}
