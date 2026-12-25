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

package com.wire.kalium.logic.di.account

import com.wire.kalium.logic.data.app.AppDataSource
import com.wire.kalium.logic.data.app.AppRepository
import com.wire.kalium.logic.data.id.SelfTeamIdProvider
import com.wire.kalium.logic.data.service.ServiceDataSource
import com.wire.kalium.logic.data.service.ServiceRepository
import com.wire.kalium.logic.data.team.TeamDataSource
import com.wire.kalium.logic.data.team.TeamRepository
import com.wire.kalium.logic.feature.app.GetAppByIdUseCase
import com.wire.kalium.logic.feature.app.GetAppByIdUseCaseImpl
import com.wire.kalium.logic.feature.app.ObserveAllAppsUseCase
import com.wire.kalium.logic.feature.app.ObserveAllAppsUseCaseImpl
import com.wire.kalium.logic.feature.app.ObserveIsAppMemberUseCase
import com.wire.kalium.logic.feature.app.ObserveIsAppMemberUseCaseImpl
import com.wire.kalium.logic.feature.app.SearchAppsByNameUseCase
import com.wire.kalium.logic.feature.app.SearchAppsByNameUseCaseImpl
import com.wire.kalium.logic.feature.app.SyncAppsUseCase
import com.wire.kalium.logic.feature.app.SyncAppsUseCaseImpl
import com.wire.kalium.logic.feature.featureConfig.ObserveIsAppsAllowedForUsageUseCase
import com.wire.kalium.logic.feature.featureConfig.ObserveIsAppsAllowedForUsageUseCaseImpl
import com.wire.kalium.logic.feature.service.GetServiceByIdUseCase
import com.wire.kalium.logic.feature.service.GetServiceByIdUseCaseImpl
import com.wire.kalium.logic.feature.service.HasWhitelistedServicesUseCase
import com.wire.kalium.logic.feature.service.HasWhitelistedServicesUseCaseImpl
import com.wire.kalium.logic.feature.service.ObserveAllServicesUseCase
import com.wire.kalium.logic.feature.service.ObserveAllServicesUseCaseImpl
import com.wire.kalium.logic.feature.service.ObserveIsServiceMemberUseCase
import com.wire.kalium.logic.feature.service.ObserveIsServiceMemberUseCaseImpl
import com.wire.kalium.logic.feature.service.SearchServicesByNameUseCase
import com.wire.kalium.logic.feature.service.SearchServicesByNameUseCaseImpl
import com.wire.kalium.logic.feature.service.SyncServicesUseCase
import com.wire.kalium.logic.feature.service.SyncServicesUseCaseImpl
import com.wire.kalium.logic.feature.team.SyncSelfTeamInfoUseCase
import com.wire.kalium.logic.feature.user.IsSelfATeamMemberUseCase
import com.wire.kalium.logic.feature.user.IsSelfATeamMemberUseCaseImpl
import com.wire.kalium.network.session.SessionManager
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides

/** Team, services and apps. */
@BindingContainer
internal interface TeamBindings {
    @Binds val TeamDataSource.bind: TeamRepository
    @Binds val IsSelfATeamMemberUseCaseImpl.bind: IsSelfATeamMemberUseCase
    @Binds val ServiceDataSource.bind: ServiceRepository
    @Binds val GetServiceByIdUseCaseImpl.bind: GetServiceByIdUseCase
    @Binds val ObserveIsServiceMemberUseCaseImpl.bind: ObserveIsServiceMemberUseCase
    @Binds val ObserveAllServicesUseCaseImpl.bind: ObserveAllServicesUseCase
    @Binds val HasWhitelistedServicesUseCaseImpl.bind: HasWhitelistedServicesUseCase
    @Binds val SyncServicesUseCaseImpl.bind: SyncServicesUseCase
    @Binds val SearchServicesByNameUseCaseImpl.bind: SearchServicesByNameUseCase
    @Binds val ObserveIsAppsAllowedForUsageUseCaseImpl.bind: ObserveIsAppsAllowedForUsageUseCase
    @Binds val AppDataSource.bind: AppRepository
    @Binds val GetAppByIdUseCaseImpl.bind: GetAppByIdUseCase
    @Binds val ObserveIsAppMemberUseCaseImpl.bind: ObserveIsAppMemberUseCase
    @Binds val ObserveAllAppsUseCaseImpl.bind: ObserveAllAppsUseCase
    @Binds val SearchAppsByNameUseCaseImpl.bind: SearchAppsByNameUseCase

    companion object {
        @Provides
        fun syncSelfTeamInfo(selfTeamIdProvider: SelfTeamIdProvider, teamRepository: TeamRepository): SyncSelfTeamInfoUseCase =
            SyncSelfTeamInfoUseCase(selfTeamIdProvider, teamRepository)

        @Provides
        fun syncApps(
            appRepository: AppRepository,
            selfTeamIdProvider: SelfTeamIdProvider,
            sessionManager: SessionManager,
        ): SyncAppsUseCase =
            SyncAppsUseCaseImpl(appRepository, selfTeamIdProvider, sessionManager.serverConfig().metaData.commonApiVersion.version)
    }
}
