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

import com.wire.kalium.logic.data.connection.ConnectionDataSource
import com.wire.kalium.logic.data.connection.ConnectionRepository
import com.wire.kalium.logic.feature.connection.AcceptConnectionRequestUseCase
import com.wire.kalium.logic.feature.connection.AcceptConnectionRequestUseCaseImpl
import com.wire.kalium.logic.feature.connection.BlockUserUseCase
import com.wire.kalium.logic.feature.connection.BlockUserUseCaseImpl
import com.wire.kalium.logic.feature.connection.CancelConnectionRequestUseCase
import com.wire.kalium.logic.feature.connection.CancelConnectionRequestUseCaseImpl
import com.wire.kalium.logic.feature.connection.ConnectionScope
import com.wire.kalium.logic.feature.connection.IgnoreConnectionRequestUseCase
import com.wire.kalium.logic.feature.connection.IgnoreConnectionRequestUseCaseImpl
import com.wire.kalium.logic.feature.connection.MarkConnectionRequestAsNotifiedUseCase
import com.wire.kalium.logic.feature.connection.MarkConnectionRequestAsNotifiedUseCaseImpl
import com.wire.kalium.logic.feature.connection.SendConnectionRequestUseCase
import com.wire.kalium.logic.feature.connection.SendConnectionRequestUseCaseImpl
import com.wire.kalium.logic.feature.connection.UnblockUserUseCase
import com.wire.kalium.logic.feature.connection.UnblockUserUseCaseImpl
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@BindingContainer
internal interface ConnectionBindings {
    @Binds val ConnectionDataSource.bind: ConnectionRepository
    @Binds val SendConnectionRequestUseCaseImpl.bind: SendConnectionRequestUseCase
    @Binds val AcceptConnectionRequestUseCaseImpl.bind: AcceptConnectionRequestUseCase
    @Binds val CancelConnectionRequestUseCaseImpl.bind: CancelConnectionRequestUseCase
    @Binds val IgnoreConnectionRequestUseCaseImpl.bind: IgnoreConnectionRequestUseCase
    @Binds val MarkConnectionRequestAsNotifiedUseCaseImpl.bind: MarkConnectionRequestAsNotifiedUseCase
    @Binds val BlockUserUseCaseImpl.bind: BlockUserUseCase
    @Binds val UnblockUserUseCaseImpl.bind: UnblockUserUseCase

    companion object {
        @Provides
        @SingleIn(AccountScope::class)
        fun connectionScope(
            sendConnectionRequest: SendConnectionRequestUseCase,
            acceptConnectionRequest: AcceptConnectionRequestUseCase,
            cancelConnectionRequest: CancelConnectionRequestUseCase,
            ignoreConnectionRequest: IgnoreConnectionRequestUseCase,
            markConnectionRequestAsNotified: MarkConnectionRequestAsNotifiedUseCase,
            blockUser: BlockUserUseCase,
            unblockUser: UnblockUserUseCase,
        ): ConnectionScope = ConnectionScope(
            sendConnectionRequest = sendConnectionRequest,
            acceptConnectionRequest = acceptConnectionRequest,
            cancelConnectionRequest = cancelConnectionRequest,
            ignoreConnectionRequest = ignoreConnectionRequest,
            markConnectionRequestAsNotified = markConnectionRequestAsNotified,
            blockUser = blockUser,
            unblockUser = unblockUser,
        )
    }
}
