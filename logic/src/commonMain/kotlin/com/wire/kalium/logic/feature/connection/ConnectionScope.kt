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

package com.wire.kalium.logic.feature.connection

public class ConnectionScope internal constructor(private val account: ConnectionAccessors) {
    public val sendConnectionRequest: SendConnectionRequestUseCase get() = account.sendConnectionRequest
    public val acceptConnectionRequest: AcceptConnectionRequestUseCase get() = account.acceptConnectionRequest
    public val cancelConnectionRequest: CancelConnectionRequestUseCase get() = account.cancelConnectionRequest
    public val ignoreConnectionRequest: IgnoreConnectionRequestUseCase get() = account.ignoreConnectionRequest
    internal val markConnectionRequestAsNotified: MarkConnectionRequestAsNotifiedUseCase get() = account.markConnectionRequestAsNotified
    public val blockUser: BlockUserUseCase get() = account.blockUser
    public val unblockUser: UnblockUserUseCase get() = account.unblockUser
}

/** What [ConnectionScope] reads from the account graph. Each read creates only the object that is read. */
internal interface ConnectionAccessors {
    val sendConnectionRequest: SendConnectionRequestUseCase
    val acceptConnectionRequest: AcceptConnectionRequestUseCase
    val cancelConnectionRequest: CancelConnectionRequestUseCase
    val ignoreConnectionRequest: IgnoreConnectionRequestUseCase
    val markConnectionRequestAsNotified: MarkConnectionRequestAsNotifiedUseCase
    val blockUser: BlockUserUseCase
    val unblockUser: UnblockUserUseCase
}
