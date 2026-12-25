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

package com.wire.kalium.logic.feature.backup

import kotlinx.coroutines.CoroutineDispatcher

public class MultiPlatformBackupScope internal constructor(private val account: MultiPlatformBackupAccessors) {
    public val create: CreateMPBackupUseCase get() = account.createMPBackup

    /** Checks a cross-platform backup before [restore]. On Android, `LegacyBackupScope.verify` also recognizes legacy backups. */
    public val verify: VerifyBackupUseCase get() = account.verifyMPBackup

    public val restore: RestoreMPBackupUseCase get() = account.restoreMPBackup.create(progressDispatcher = null)

    /**
     * Creates a restore use case that dispatches progress callbacks on [progressDispatcher].
     * This allows consumers without a UI main dispatcher to restore history.
     * The existing `restore` property continues to dispatch progress on the main dispatcher.
     */
    public fun restore(progressDispatcher: CoroutineDispatcher): RestoreMPBackupUseCase =
        account.restoreMPBackup.create(progressDispatcher)
}

/** What [MultiPlatformBackupScope] reads from the account graph. Each read creates only the object that is read. */
internal interface MultiPlatformBackupAccessors {
    val createMPBackup: CreateMPBackupUseCase
    val verifyMPBackup: VerifyBackupUseCase
    val restoreMPBackup: RestoreMPBackupUseCaseFactory
}

/** Without a dispatcher, progress is reported on the main dispatcher. */
internal fun interface RestoreMPBackupUseCaseFactory {
    fun create(progressDispatcher: CoroutineDispatcher?): RestoreMPBackupUseCase
}
