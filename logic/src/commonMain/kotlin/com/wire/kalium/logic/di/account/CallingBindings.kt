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

import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.call.CallDataSource
import com.wire.kalium.logic.data.call.CallModerationActionsDataSource
import com.wire.kalium.logic.data.call.CallModerationActionsRepository
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.call.EndCallOnMLSResetUseCase
import com.wire.kalium.logic.data.call.InCallReactionsDataSource
import com.wire.kalium.logic.data.call.InCallReactionsRepository
import com.wire.kalium.logic.feature.call.usecase.ConversationClientsInCallUpdater
import com.wire.kalium.logic.feature.call.usecase.ConversationClientsInCallUpdaterImpl
import com.wire.kalium.logic.feature.call.usecase.EndCallOnMLSResetUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.EndCallResultListener
import com.wire.kalium.logic.feature.call.usecase.EndCallResultListenerImpl
import com.wire.kalium.logic.feature.call.usecase.EndCallUseCase
import com.wire.kalium.logic.feature.call.usecase.EndCallUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.MuteCallUseCase
import com.wire.kalium.logic.feature.call.usecase.MuteCallUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.ObserveEstablishedCallsUseCase
import com.wire.kalium.logic.feature.call.usecase.ObserveEstablishedCallsUseCaseImpl
import com.wire.kalium.logic.feature.call.usecase.UpdateConversationClientsForCurrentCallUseCase
import com.wire.kalium.logic.feature.call.usecase.UpdateConversationClientsForCurrentCallUseCaseImpl
import com.wire.kalium.logic.feature.user.ShouldAskCallFeedbackUseCase
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides

/** The parts of calling that receiving events and logging out need. */
@BindingContainer
internal interface CallingBindings {
    @Binds val CallDataSource.bind: CallRepository
    @Binds val InCallReactionsDataSource.bind: InCallReactionsRepository
    @Binds val CallModerationActionsDataSource.bind: CallModerationActionsRepository
    @Binds val MuteCallUseCaseImpl.bind: MuteCallUseCase
    @Binds val EndCallOnMLSResetUseCaseImpl.bind: EndCallOnMLSResetUseCase
    @Binds val ConversationClientsInCallUpdaterImpl.bind: ConversationClientsInCallUpdater
    @Binds val UpdateConversationClientsForCurrentCallUseCaseImpl.bind: UpdateConversationClientsForCurrentCallUseCase
    @Binds val ObserveEstablishedCallsUseCaseImpl.bind: ObserveEstablishedCallsUseCase
    @Binds val EndCallUseCaseImpl.bind: EndCallUseCase

    companion object {
        @Provides fun endCallResultListener(): EndCallResultListener = EndCallResultListenerImpl

        @Provides
        fun shouldAskCallFeedback(userConfigRepository: UserConfigRepository): ShouldAskCallFeedbackUseCase =
            ShouldAskCallFeedbackUseCase(userConfigRepository)
    }
}
