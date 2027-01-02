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

import dev.zacsweers.metro.Qualifier

/** Lifetime of one account's session. */
internal abstract class AccountScope private constructor()

/** The account's own user ID. User and conversation IDs are the same type, so an unqualified ID would match both. */
@Qualifier
internal annotation class SelfUserId

/** Lives as long as the account's session and is cancelled when its work stops. */
@Qualifier
internal annotation class AccountCoroutineScope

/** Outlives the account, so it can finish work that ends the account's session. */
@Qualifier
internal annotation class GlobalCoroutineScope
