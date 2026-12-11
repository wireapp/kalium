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
@file:Suppress("konsist.useCasesShouldNotAccessDaoLayerDirectly")

package com.wire.kalium.logic.feature.backup.legacy

import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.UserSessionScope
import com.wire.kalium.logic.feature.backup.VerifyBackupUseCase
import com.wire.kalium.logic.feature.backup.VerifyBackupUseCaseImpl
import com.wire.kalium.logic.util.SecurityHelper
import com.wire.kalium.logic.util.SecurityHelperImpl
import com.wire.kalium.persistence.backup.legacy.legacyDatabaseExporter
import com.wire.kalium.persistence.backup.legacy.legacyDatabaseImporter
import com.wire.kalium.userstorage.di.UserStorage

/**
 * Legacy Android backup (see [LegacyBackupArchive]), the format Android used before the cross-platform backup.
 *
 * It is only kept so that Android users can still restore backups made by older app versions, and create them
 * while the cross-platform backup is not enabled. Use `UserSessionScope.multiPlatformBackup` for anything new.
 */
public val UserSessionScope.legacyBackup: LegacyBackupScope
    get() = LegacyBackupScope(
        userId = userId,
        clientIdProvider = clientIdProvider,
        userRepository = userRepository,
        kaliumFileSystem = kaliumFileSystem,
        userStorage = userStorage,
        securityHelper = SecurityHelperImpl(globalPreferences.passphraseStorage),
    )

@Suppress("LongParameterList")
public class LegacyBackupScope internal constructor(
    private val userId: UserId,
    private val clientIdProvider: CurrentClientIdProvider,
    private val userRepository: UserRepository,
    private val kaliumFileSystem: KaliumFileSystem,
    private val userStorage: UserStorage,
    private val securityHelper: SecurityHelper,
) {

    public val create: CreateLegacyBackupUseCase
        get() = CreateLegacyBackupUseCaseImpl(
            userId = userId,
            userRepository = userRepository,
            databaseExporter = userStorage.database.legacyDatabaseExporter,
            archiveWriter = LegacyBackupArchiveWriter(userId, clientIdProvider, kaliumFileSystem),
            archiveEncryptor = LegacyBackupArchiveEncryptor(userId, kaliumFileSystem),
            securityHelper = securityHelper,
        )

    /**
     * Tells whether a file is a legacy or a cross-platform backup, so the caller can pick [restore] or
     * `UserSessionScope.multiPlatformBackup.restore`.
     */
    public val verify: VerifyBackupUseCase
        get() = VerifyBackupUseCaseImpl(userId, kaliumFileSystem)

    public val restore: RestoreLegacyBackupUseCase
        get() = RestoreLegacyBackupUseCaseImpl(
            databaseImporter = userStorage.database.legacyDatabaseImporter,
            kaliumFileSystem = kaliumFileSystem,
            userId = userId,
            userRepository = userRepository,
            currentClientIdProvider = clientIdProvider,
        )
}
