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

package com.wire.kalium.network.networkContainer

import com.wire.kalium.network.WireClientInfo
import com.wire.kalium.network.api.base.unauthenticated.appVersioning.AppVersioningApi
import com.wire.kalium.network.api.base.unauthenticated.appVersioning.AppVersioningApiImpl
import com.wire.kalium.network.api.base.unauthenticated.domainLookup.DomainLookupApi
import com.wire.kalium.network.api.base.unauthenticated.domainregistration.GetDomainRegistrationApi
import com.wire.kalium.network.api.base.unauthenticated.login.LoginApi
import com.wire.kalium.network.api.base.unauthenticated.register.RegisterApi
import com.wire.kalium.network.api.base.unauthenticated.sso.SSOLoginApi
import com.wire.kalium.network.api.base.unauthenticated.verification.VerificationCodeApi
import com.wire.kalium.network.api.base.unbound.configuration.ServerConfigApi
import com.wire.kalium.network.api.base.unbound.configuration.ServerConfigApiImpl
import com.wire.kalium.network.api.base.unbound.versioning.VersionApi
import com.wire.kalium.network.api.base.unbound.versioning.VersionApiImpl
import com.wire.kalium.network.api.unbound.configuration.ServerConfigDTO
import com.wire.kalium.network.api.v10.unauthenticated.GetDomainRegistrationApiV10
import com.wire.kalium.network.api.v15.unauthenticated.SSOLoginApiV15
import com.wire.kalium.network.api.v5.unauthenticated.DomainLookupApiV5
import com.wire.kalium.network.api.v5.unauthenticated.GetDomainRegistrationApiV5
import com.wire.kalium.network.api.v5.unauthenticated.LoginApiV5
import com.wire.kalium.network.api.v5.unauthenticated.RegisterApiV5
import com.wire.kalium.network.api.v5.unauthenticated.SSOLoginApiV5
import com.wire.kalium.network.api.v5.unauthenticated.VerificationCodeApiV5
import com.wire.kalium.network.api.v8.unauthenticated.GetDomainRegistrationApiV8
import io.ktor.client.engine.HttpClientEngine

@Suppress("MagicNumber")
internal class UnauthenticatedNetworkContainerImpl(
    version: Int,
    newEngine: () -> HttpClientEngine,
    backendLinks: ServerConfigDTO,
    developmentApiEnabled: Boolean,
    wireClientInfo: WireClientInfo? = null,
) : UnauthenticatedNetworkContainer,
    UnauthenticatedNetworkClientProvider by UnauthenticatedNetworkClientProviderImpl(
        backendLinks,
        newEngine,
        wireClientInfo,
    ) {

    override val loginApi: LoginApi by lazy { LoginApiV5(unauthenticatedNetworkClient) }

    override val verificationCodeApi: VerificationCodeApi by lazy { VerificationCodeApiV5(unauthenticatedNetworkClient) }

    override val domainLookupApi: DomainLookupApi by lazy { DomainLookupApiV5(unauthenticatedNetworkClient) }

    override val remoteVersion: VersionApi by lazy { VersionApiImpl(unauthenticatedNetworkClient, developmentApiEnabled) }

    override val serverConfigApi: ServerConfigApi by lazy { ServerConfigApiImpl(unauthenticatedNetworkClient) }

    override val registerApi: RegisterApi by lazy { RegisterApiV5(unauthenticatedNetworkClient) }

    override val sso: SSOLoginApi by lazy {
        if (version >= 15) SSOLoginApiV15(unauthenticatedNetworkClient) else SSOLoginApiV5(unauthenticatedNetworkClient)
    }

    override val appVersioningApi: AppVersioningApi by lazy { AppVersioningApiImpl(unauthenticatedNetworkClient) }

    override val getDomainRegistrationApi: GetDomainRegistrationApi by lazy {
        when {
            version >= 10 -> GetDomainRegistrationApiV10(unauthenticatedNetworkClient)
            version >= 8 -> GetDomainRegistrationApiV8(unauthenticatedNetworkClient)
            else -> GetDomainRegistrationApiV5(unauthenticatedNetworkClient)
        }
    }
}
