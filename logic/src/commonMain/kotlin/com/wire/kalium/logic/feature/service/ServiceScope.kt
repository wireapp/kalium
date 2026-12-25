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
package com.wire.kalium.logic.feature.service

import com.wire.kalium.logic.feature.featureConfig.ObserveIsAppsAllowedForUsageUseCase

public class ServiceScope internal constructor(private val account: ServiceAccessors) {
    public val getServiceById: GetServiceByIdUseCase get() = account.getServiceById
    public val observeIsServiceMember: ObserveIsServiceMemberUseCase get() = account.observeIsServiceMember
    public val observeAllServices: ObserveAllServicesUseCase get() = account.observeAllServices
    public val hasWhitelistedServices: HasWhitelistedServicesUseCase get() = account.hasWhitelistedServices
    public val syncServices: SyncServicesUseCase get() = account.syncServices
    public val searchServicesByName: SearchServicesByNameUseCase get() = account.searchServicesByName
    public val observeIsAppsAllowedForUsage: ObserveIsAppsAllowedForUsageUseCase get() = account.observeIsAppsAllowedForUsage
}

/** What [ServiceScope] reads from the account graph. */
internal interface ServiceAccessors {
    val getServiceById: GetServiceByIdUseCase
    val observeIsServiceMember: ObserveIsServiceMemberUseCase
    val observeAllServices: ObserveAllServicesUseCase
    val hasWhitelistedServices: HasWhitelistedServicesUseCase
    val syncServices: SyncServicesUseCase
    val searchServicesByName: SearchServicesByNameUseCase
    val observeIsAppsAllowedForUsage: ObserveIsAppsAllowedForUsageUseCase
}
