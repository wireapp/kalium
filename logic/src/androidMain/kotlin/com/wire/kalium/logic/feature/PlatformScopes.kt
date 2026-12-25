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
package com.wire.kalium.logic.feature

import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.di.account.AccountScope
import com.wire.kalium.logic.di.account.SelfUserId
import com.wire.kalium.logic.feature.backup.legacy.LegacyBackupScope
import com.wire.kalium.logic.util.SecurityHelperImpl
import com.wire.kalium.persistence.kmmSettings.GlobalPrefProvider
import com.wire.kalium.userstorage.di.UserStorage
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@Inject
@SingleIn(AccountScope::class)
internal actual class PlatformScopes(
    @SelfUserId userId: UserId,
    clientIdProvider: CurrentClientIdProvider,
    userRepository: UserRepository,
    kaliumFileSystem: KaliumFileSystem,
    userStorage: UserStorage,
    globalPreferences: GlobalPrefProvider,
) {
    val legacyBackup = LegacyBackupScope(
        userId = userId,
        clientIdProvider = clientIdProvider,
        userRepository = userRepository,
        kaliumFileSystem = kaliumFileSystem,
        userStorage = userStorage,
        securityHelper = SecurityHelperImpl(globalPreferences.passphraseStorage),
    )
}
