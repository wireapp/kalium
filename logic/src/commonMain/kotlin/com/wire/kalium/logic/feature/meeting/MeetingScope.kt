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

package com.wire.kalium.logic.feature.meeting


public class MeetingScope internal constructor(private val account: MeetingAccessors) {
    public val maintainMeetingOccurrences: MaintainMeetingOccurrencesUseCase get() = account.maintainMeetingOccurrences
    public val getPaginatedMeetingOccurrenceDetails: GetPaginatedMeetingOccurrencesUseCase
        get() = account.getPaginatedMeetingOccurrenceDetails
    public val observeMeeting: ObserveMeetingUseCase get() = account.observeMeeting
    public val observeMeetingOccurrence: ObserveMeetingOccurrenceUseCase get() = account.observeMeetingOccurrence
    public val deleteMeetingForEveryone: DeleteMeetingForEveryoneUseCase get() = account.deleteMeetingForEveryone
    public val deleteMeetingForMe: DeleteMeetingForMeUseCase get() = account.deleteMeetingForMe
    public val getNextUnfinishedMeetingOccurrence: GetNextUnfinishedMeetingOccurrenceUseCase
        get() = account.getNextUnfinishedMeetingOccurrence
    public val ensureMeetingIsMLSEstablished: EnsureMeetingIsMLSEstablishedUseCase get() = account.ensureMeetingIsMLSEstablished
    public val createNewMeeting: CreateNewMeetingUseCase get() = account.createNewMeeting
    public val updateMeeting: UpdateMeetingUseCase get() = account.updateMeeting
    public val meetingReminders: MeetingRemindersUseCase get() = account.meetingReminders
    public val rotateMeetingLink: RotateMeetingLinkUseCase get() = account.rotateMeetingLink
    public val joinMeetingViaCode: JoinMeetingViaCodeUseCase get() = account.joinMeetingViaCode
}

/** What [MeetingScope] reads from the account graph. Each read creates only the object that is read. */
internal interface MeetingAccessors {
    val maintainMeetingOccurrences: MaintainMeetingOccurrencesUseCase
    val getPaginatedMeetingOccurrenceDetails: GetPaginatedMeetingOccurrencesUseCase
    val observeMeeting: ObserveMeetingUseCase
    val observeMeetingOccurrence: ObserveMeetingOccurrenceUseCase
    val deleteMeetingForEveryone: DeleteMeetingForEveryoneUseCase
    val deleteMeetingForMe: DeleteMeetingForMeUseCase
    val getNextUnfinishedMeetingOccurrence: GetNextUnfinishedMeetingOccurrenceUseCase
    val ensureMeetingIsMLSEstablished: EnsureMeetingIsMLSEstablishedUseCase
    val createNewMeeting: CreateNewMeetingUseCase
    val updateMeeting: UpdateMeetingUseCase
    val meetingReminders: MeetingRemindersUseCase
    val rotateMeetingLink: RotateMeetingLinkUseCase
    val joinMeetingViaCode: JoinMeetingViaCodeUseCase
}
