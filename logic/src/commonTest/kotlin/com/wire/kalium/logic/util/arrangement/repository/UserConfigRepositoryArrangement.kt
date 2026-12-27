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
package com.wire.kalium.logic.util.arrangement.repository

import com.wire.kalium.cells.domain.model.WireCellsConfig
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.configuration.FileSharingStatus
import com.wire.kalium.logic.configuration.UserConfigRepository
import dev.mokkery.matcher.any
import dev.mokkery.everySuspend
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.mock

internal interface UserConfigRepositoryArrangement {
    val userConfigRepository: UserConfigRepository

    suspend fun withDeleteLegalHoldRequestSuccess(): UserConfigRepositoryArrangement
    suspend fun withFileSharingEnabledReturning(result: Either<StorageFailure, FileSharingStatus>)
    suspend fun withSetMlsConversationsResetEnabledReturning(result: Either<StorageFailure, Unit>)
    suspend fun withSetCellsEnabledReturning(result: Either<StorageFailure, Unit>)
    suspend fun withSetWireCellsConfigReturning(result: Either<StorageFailure, Unit>)
    suspend fun withSetAssetAuditLogEnabledReturning(result: Either<StorageFailure, Unit>)
    suspend fun withSetProfileQRCodeEnabledReturning(result: Either<StorageFailure, Unit>)
    suspend fun withSetPreventAdminlessGroupsEnabledReturning(result: Either<StorageFailure, Unit>)
}

internal class UserConfigRepositoryArrangementImpl : UserConfigRepositoryArrangement {

    override val userConfigRepository: UserConfigRepository = mock<UserConfigRepository>(mode = MockMode.autoUnit)

    override suspend fun withDeleteLegalHoldRequestSuccess() = apply {
        everySuspend { userConfigRepository.deleteLegalHoldRequest() }.returns(Either.Right(Unit))
    }

    override suspend fun withFileSharingEnabledReturning(result: Either<StorageFailure, FileSharingStatus>) {
        everySuspend { userConfigRepository.isFileSharingEnabled() }.returns(result)
    }

    override suspend fun withSetMlsConversationsResetEnabledReturning(result: Either<StorageFailure, Unit>) {
        everySuspend { userConfigRepository.setMlsConversationsResetEnabled(any()) }.returns(result)
    }

    override suspend fun withSetCellsEnabledReturning(result: Either<StorageFailure, Unit>) {
        everySuspend { userConfigRepository.setCellsEnabled(any()) }.returns(result)
    }

    override suspend fun withSetWireCellsConfigReturning(result: Either<StorageFailure, Unit>) {
        everySuspend { userConfigRepository.setWireCellsConfig(any<WireCellsConfig?>()) }.returns(result)
    }

    override suspend fun withSetAssetAuditLogEnabledReturning(result: Either<StorageFailure, Unit>) {
        everySuspend { userConfigRepository.setAssetAuditLogEnabled(any()) }.returns(result)
    }

    override suspend fun withSetProfileQRCodeEnabledReturning(result: Either<StorageFailure, Unit>) {
        everySuspend { userConfigRepository.setProfileQRCodeEnabled(any()) }.returns(result)
    }

    override suspend fun withSetPreventAdminlessGroupsEnabledReturning(result: Either<StorageFailure, Unit>) {
        everySuspend { userConfigRepository.setPreventAdminlessGroupsEnabled(any()) }.returns(result)
    }
}
