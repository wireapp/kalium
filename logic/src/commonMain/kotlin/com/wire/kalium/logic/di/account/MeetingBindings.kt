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

import com.wire.kalium.logic.data.meeting.MeetingDataSource
import com.wire.kalium.logic.data.meeting.MeetingRepository
import com.wire.kalium.logic.feature.meeting.CreateNewMeetingUseCase
import com.wire.kalium.logic.feature.meeting.CreateNewMeetingUseCaseImpl
import com.wire.kalium.logic.feature.meeting.DeleteMeetingForEveryoneUseCase
import com.wire.kalium.logic.feature.meeting.DeleteMeetingForEveryoneUseCaseImpl
import com.wire.kalium.logic.feature.meeting.DeleteMeetingForMeUseCase
import com.wire.kalium.logic.feature.meeting.DeleteMeetingForMeUseCaseImpl
import com.wire.kalium.logic.feature.meeting.EnsureMeetingIsMLSEstablishedUseCase
import com.wire.kalium.logic.feature.meeting.EnsureMeetingIsMLSEstablishedUseCaseImpl
import com.wire.kalium.logic.feature.meeting.GetNextUnfinishedMeetingOccurrenceUseCase
import com.wire.kalium.logic.feature.meeting.GetNextUnfinishedMeetingOccurrenceUseCaseImpl
import com.wire.kalium.logic.feature.meeting.GetPaginatedMeetingOccurrencesUseCase
import com.wire.kalium.logic.feature.meeting.GetPaginatedMeetingOccurrencesUseCaseImpl
import com.wire.kalium.logic.feature.meeting.JoinMeetingViaCodeUseCase
import com.wire.kalium.logic.feature.meeting.JoinMeetingViaCodeUseCaseImpl
import com.wire.kalium.logic.feature.meeting.MaintainMeetingOccurrencesUseCase
import com.wire.kalium.logic.feature.meeting.MaintainMeetingOccurrencesUseCaseImpl
import com.wire.kalium.logic.feature.meeting.MeetingRemindersUseCase
import com.wire.kalium.logic.feature.meeting.MeetingRemindersUseCaseImpl
import com.wire.kalium.logic.feature.meeting.ObserveMeetingOccurrenceUseCase
import com.wire.kalium.logic.feature.meeting.ObserveMeetingOccurrenceUseCaseImpl
import com.wire.kalium.logic.feature.meeting.ObserveMeetingUseCase
import com.wire.kalium.logic.feature.meeting.ObserveMeetingUseCaseImpl
import com.wire.kalium.logic.feature.meeting.RotateMeetingLinkUseCase
import com.wire.kalium.logic.feature.meeting.RotateMeetingLinkUseCaseImpl
import com.wire.kalium.logic.feature.meeting.UpdateMeetingUseCase
import com.wire.kalium.logic.feature.meeting.UpdateMeetingUseCaseImpl
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds

@BindingContainer
internal interface MeetingBindings {
    @Binds val MeetingDataSource.bind: MeetingRepository
    @Binds val MaintainMeetingOccurrencesUseCaseImpl.bind: MaintainMeetingOccurrencesUseCase
    @Binds val GetPaginatedMeetingOccurrencesUseCaseImpl.bind: GetPaginatedMeetingOccurrencesUseCase
    @Binds val GetNextUnfinishedMeetingOccurrenceUseCaseImpl.bind: GetNextUnfinishedMeetingOccurrenceUseCase
    @Binds val ObserveMeetingUseCaseImpl.bind: ObserveMeetingUseCase
    @Binds val ObserveMeetingOccurrenceUseCaseImpl.bind: ObserveMeetingOccurrenceUseCase
    @Binds val CreateNewMeetingUseCaseImpl.bind: CreateNewMeetingUseCase
    @Binds val UpdateMeetingUseCaseImpl.bind: UpdateMeetingUseCase
    @Binds val DeleteMeetingForEveryoneUseCaseImpl.bind: DeleteMeetingForEveryoneUseCase
    @Binds val DeleteMeetingForMeUseCaseImpl.bind: DeleteMeetingForMeUseCase
    @Binds val EnsureMeetingIsMLSEstablishedUseCaseImpl.bind: EnsureMeetingIsMLSEstablishedUseCase
    @Binds val MeetingRemindersUseCaseImpl.bind: MeetingRemindersUseCase
    @Binds val RotateMeetingLinkUseCaseImpl.bind: RotateMeetingLinkUseCase
    @Binds val JoinMeetingViaCodeUseCaseImpl.bind: JoinMeetingViaCodeUseCase
}
