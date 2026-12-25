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

import com.wire.kalium.logic.data.client.LegalHoldClients
import com.wire.kalium.logic.data.client.LegalHoldClientsImpl
import com.wire.kalium.logic.feature.legalhold.ApproveLegalHoldRequestUseCase
import com.wire.kalium.logic.feature.legalhold.ApproveLegalHoldRequestUseCaseImpl
import com.wire.kalium.logic.feature.legalhold.MarkLegalHoldChangeAsNotifiedForSelfUseCase
import com.wire.kalium.logic.feature.legalhold.MarkLegalHoldChangeAsNotifiedForSelfUseCaseImpl
import com.wire.kalium.logic.feature.legalhold.MembersHavingLegalHoldClientUseCase
import com.wire.kalium.logic.feature.legalhold.MembersHavingLegalHoldClientUseCaseImpl
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldChangeNotifiedForSelfUseCase
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldChangeNotifiedForSelfUseCaseImpl
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldRequestUseCase
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldRequestUseCaseImpl
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldStateForSelfUserUseCase
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldStateForSelfUserUseCaseImpl
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldStateForUserUseCase
import com.wire.kalium.logic.feature.legalhold.ObserveLegalHoldStateForUserUseCaseImpl
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldHandler
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldRequestHandler
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldRequestHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldSystemMessagesHandler
import com.wire.kalium.logic.sync.receiver.handler.legalhold.LegalHoldSystemMessagesHandlerImpl
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds

@BindingContainer
internal interface LegalHoldBindings {
    @Binds val LegalHoldHandlerImpl.bind: LegalHoldHandler
    @Binds val LegalHoldRequestHandlerImpl.bind: LegalHoldRequestHandler
    @Binds val LegalHoldSystemMessagesHandlerImpl.bind: LegalHoldSystemMessagesHandler
    @Binds val LegalHoldClientsImpl.bind: LegalHoldClients
    @Binds val ObserveLegalHoldStateForUserUseCaseImpl.bind: ObserveLegalHoldStateForUserUseCase
    @Binds val MembersHavingLegalHoldClientUseCaseImpl.bind: MembersHavingLegalHoldClientUseCase
    @Binds val ObserveLegalHoldStateForSelfUserUseCaseImpl.bind: ObserveLegalHoldStateForSelfUserUseCase
    @Binds val ObserveLegalHoldChangeNotifiedForSelfUseCaseImpl.bind: ObserveLegalHoldChangeNotifiedForSelfUseCase
    @Binds val MarkLegalHoldChangeAsNotifiedForSelfUseCaseImpl.bind: MarkLegalHoldChangeAsNotifiedForSelfUseCase
    @Binds val ObserveLegalHoldRequestUseCaseImpl.bind: ObserveLegalHoldRequestUseCase
    @Binds val ApproveLegalHoldRequestUseCaseImpl.bind: ApproveLegalHoldRequestUseCase
}
