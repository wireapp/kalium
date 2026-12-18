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

import com.wire.kalium.network.HttpTrafficObserver
import com.wire.kalium.network.UnauthenticatedNetworkClient
import com.wire.kalium.network.WireClientInfo
import com.wire.kalium.network.WireClientInfoProvider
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
import com.wire.kalium.network.api.v0.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV0
import com.wire.kalium.network.api.v10.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV10
import com.wire.kalium.network.api.v11.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV11
import com.wire.kalium.network.api.v12.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV12
import com.wire.kalium.network.api.v13.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV13
import com.wire.kalium.network.api.v14.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV14
import com.wire.kalium.network.api.v15.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV15
import com.wire.kalium.network.api.v16.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV16
import com.wire.kalium.network.api.v17.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV17
import com.wire.kalium.network.api.v18.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV18
import com.wire.kalium.network.api.v2.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV2
import com.wire.kalium.network.api.v4.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV4
import com.wire.kalium.network.api.v5.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV5
import com.wire.kalium.network.api.v6.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV6
import com.wire.kalium.network.api.v7.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV7
import com.wire.kalium.network.api.v8.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV8
import com.wire.kalium.network.api.v9.unauthenticated.networkContainer.UnauthenticatedNetworkContainerV9
import com.wire.kalium.network.defaultHttpEngine
import com.wire.kalium.network.session.CertificatePinning
import io.ktor.client.engine.HttpClientEngine

@Suppress("MagicNumber", "LongParameterList")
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

    @Suppress("LongMethod", "CyclomaticComplexMethod")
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

            KaliumUserAgentProvider.setUserAgent(userAgent)

            WireClientInfoProvider.set(wireClientInfo)

            // Precomputed once here (rather than left to each version's own default) so that
            // [httpTrafficObserver], when provided, is installed regardless of API version -
            // without needing to touch every per-version container class below.
            val engine = mockEngine ?: defaultHttpEngine(
                serverConfigDTOApiProxy = serverConfigDTO.links.apiProxy,
                proxyCredentials = proxyCredentials,
                certificatePinning = certificatePinning,
                httpTrafficObserver = httpTrafficObserver,
            )

            return when (serverConfigDTO.metaData.commonApiVersion.version) {
                0 -> UnauthenticatedNetworkContainerV0(
                    developmentApiEnabled = developmentApiEnabled,
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine,
                    engine = engine,
                )

                1 -> UnauthenticatedNetworkContainerV0(
                    developmentApiEnabled,
                    serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine,
                    engine = engine,
                )

                2 -> UnauthenticatedNetworkContainerV2(
                    developmentApiEnabled = developmentApiEnabled,
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    engine = engine,
                )

                // this is intentional since we should drop support for api v3
                // and we default back to v2
                3 -> UnauthenticatedNetworkContainerV2(
                    developmentApiEnabled = developmentApiEnabled,
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    engine = engine,
                )

                4 -> UnauthenticatedNetworkContainerV4(
                    developmentApiEnabled = developmentApiEnabled,
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    engine = engine,
                )

                5 -> UnauthenticatedNetworkContainerV5(
                    developmentApiEnabled = developmentApiEnabled,
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    engine = engine,
                )

                6 -> UnauthenticatedNetworkContainerV6(
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    developmentApiEnabled = developmentApiEnabled,
                    engine = engine,
                )

                7 -> UnauthenticatedNetworkContainerV7(
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    developmentApiEnabled = developmentApiEnabled,
                    engine = engine,
                )

                8 -> UnauthenticatedNetworkContainerV8(
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    developmentApiEnabled = developmentApiEnabled,
                    engine = engine,
                )

                9 -> UnauthenticatedNetworkContainerV9(
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    developmentApiEnabled = developmentApiEnabled,
                    engine = engine,
                )

                10 -> UnauthenticatedNetworkContainerV10(
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    developmentApiEnabled = developmentApiEnabled,
                    engine = engine,
                )

                11 -> UnauthenticatedNetworkContainerV11(
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    developmentApiEnabled = developmentApiEnabled,
                    engine = engine,
                )

                12 -> UnauthenticatedNetworkContainerV12(
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    developmentApiEnabled = developmentApiEnabled,
                    engine = engine,
                )

                13 -> UnauthenticatedNetworkContainerV13(
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    developmentApiEnabled = developmentApiEnabled,
                    engine = engine,
                )

                14 -> UnauthenticatedNetworkContainerV14(
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    developmentApiEnabled = developmentApiEnabled,
                    engine = engine,
                )

                15 -> UnauthenticatedNetworkContainerV15(
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    developmentApiEnabled = developmentApiEnabled,
                    engine = engine,
                )

                16 -> UnauthenticatedNetworkContainerV16(
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    developmentApiEnabled = developmentApiEnabled,
                    engine = engine,
                )

                17 -> UnauthenticatedNetworkContainerV17(
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    developmentApiEnabled = developmentApiEnabled,
                    engine = engine,
                )

                18 -> UnauthenticatedNetworkContainerV18(
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    developmentApiEnabled = developmentApiEnabled,
                    engine = engine,
                )

                19 -> UnauthenticatedNetworkContainerV18(
                    backendLinks = serverConfigDTO,
                    proxyCredentials = proxyCredentials,
                    certificatePinning = certificatePinning,
                    mockEngine = mockEngine,
                    developmentApiEnabled = developmentApiEnabled,
                    engine = engine,
                )

                // You can use scripts/generate_new_api_version.sh or gradle task network:generateNewApiVersion to
                // bump API version and generate all needed classes
                else -> error("Unsupported version: ${serverConfigDTO.metaData.commonApiVersion.version}")
            }
        }
    }
}

internal interface UnauthenticatedNetworkClientProvider {
    val unauthenticatedNetworkClient: UnauthenticatedNetworkClient
}

internal class UnauthenticatedNetworkClientProviderImpl internal constructor(
    backendLinks: ServerConfigDTO,
    engine: HttpClientEngine
) : UnauthenticatedNetworkClientProvider {
    override val unauthenticatedNetworkClient by lazy {
        UnauthenticatedNetworkClient(engine, backendLinks)
    }
}
