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

package com.wire.kalium.network.networkContainer

import com.wire.kalium.network.DevelopmentApiVersions
import com.wire.kalium.network.HttpTrafficObserver
import com.wire.kalium.network.SupportedApiVersions
import com.wire.kalium.network.UnauthenticatedNetworkClient
import com.wire.kalium.network.WireClientInfo
import com.wire.kalium.network.api.base.unauthenticated.appVersioning.AppVersioningApi
import com.wire.kalium.network.api.base.unauthenticated.domainLookup.DomainLookupApi
import com.wire.kalium.network.api.base.unauthenticated.domainregistration.GetDomainRegistrationApi
import com.wire.kalium.network.api.base.unauthenticated.login.LoginApi
import com.wire.kalium.network.api.base.unauthenticated.register.RegisterApi
import com.wire.kalium.network.api.base.unauthenticated.sso.SSOLoginApi
import com.wire.kalium.network.api.base.unauthenticated.verification.VerificationCodeApi
import com.wire.kalium.network.api.base.unbound.configuration.ServerConfigApi
import com.wire.kalium.network.api.base.unbound.versioning.VersionApi
import com.wire.kalium.network.api.model.ProxyCredentialsDTO
import com.wire.kalium.network.api.unbound.configuration.ServerConfigDTO
import com.wire.kalium.network.defaultHttpEngine
import com.wire.kalium.network.session.CertificatePinning
import io.ktor.client.engine.HttpClientEngine

interface UnauthenticatedNetworkContainer {
    val loginApi: LoginApi
    val registerApi: RegisterApi
    val sso: SSOLoginApi
    val appVersioningApi: AppVersioningApi
    val verificationCodeApi: VerificationCodeApi
    val domainLookupApi: DomainLookupApi
    val remoteVersion: VersionApi
    val serverConfigApi: ServerConfigApi
    val getDomainRegistrationApi: GetDomainRegistrationApi

    companion object {
        @Suppress("LongParameterList")
        fun create(
            serverConfigDTO: ServerConfigDTO,
            proxyCredentials: ProxyCredentialsDTO?,
            userAgent: String,
            developmentApiEnabled: Boolean,
            certificatePinning: CertificatePinning,
            mockEngine: HttpClientEngine?,
            httpTrafficObserver: HttpTrafficObserver? = null,
            wireClientInfo: WireClientInfo? = null,
        ): UnauthenticatedNetworkContainer {
            val version = serverConfigDTO.metaData.commonApiVersion.version
            if (version !in SupportedApiVersions && version !in DevelopmentApiVersions) error("Unsupported version: $version")

            KaliumUserAgentProvider.setUserAgent(userAgent)
            val engine = mockEngine ?: defaultHttpEngine(
                serverConfigDTOApiProxy = serverConfigDTO.links.apiProxy,
                proxyCredentials = proxyCredentials,
                certificatePinning = certificatePinning,
                httpTrafficObserver = httpTrafficObserver,
            )

            return UnauthenticatedNetworkContainerImpl(
                version = version,
                engine = engine,
                backendLinks = serverConfigDTO,
                developmentApiEnabled = developmentApiEnabled,
                wireClientInfo = wireClientInfo,
            )
        }
    }
}

internal interface UnauthenticatedNetworkClientProvider {
    val unauthenticatedNetworkClient: UnauthenticatedNetworkClient
}

internal class UnauthenticatedNetworkClientProviderImpl internal constructor(
    backendLinks: ServerConfigDTO,
    engine: HttpClientEngine,
    wireClientInfo: WireClientInfo? = null,
) : UnauthenticatedNetworkClientProvider {
    override val unauthenticatedNetworkClient by lazy {
        UnauthenticatedNetworkClient(engine, backendLinks, wireClientInfo)
    }
}
