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

import com.wire.kalium.logic.data.client.CryptoTransactionProvider
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.conversation.JoinExistingMLSConversationUseCase
import com.wire.kalium.logic.data.conversation.resetMLSConversation.ResetMLSConversationUseCase
import com.wire.kalium.logic.data.meeting.MeetingRepository
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.conversation.LeaveConversationUseCase
import com.wire.kalium.logic.feature.conversation.delete.DeleteConversationUseCase
import com.wire.kalium.logic.feature.publicuser.RefreshUsersWithoutMetadataUseCase
import com.wire.kalium.util.KaliumDispatcher

@Suppress("LongParameterList")
public class MeetingScope internal constructor(
    private val dispatcher: KaliumDispatcher,
    private val meetingRepository: MeetingRepository,
    private val userRepository: UserRepository,
    private val conversationRepository: ConversationRepository,
    private val refreshUsersWithoutMetadata: RefreshUsersWithoutMetadataUseCase,
    private val resetMLSConversation: ResetMLSConversationUseCase,
    private val joinExistingMLSConversation: JoinExistingMLSConversationUseCase,
    private val leaveConversation: LeaveConversationUseCase,
    private val deleteConversation: DeleteConversationUseCase,
    private val transactionProvider: CryptoTransactionProvider,
) {
    public val maintainMeetingOccurrences: MaintainMeetingOccurrencesUseCase
        get() = MaintainMeetingOccurrencesUseCaseImpl(dispatcher, meetingRepository)

    public val getPaginatedMeetingOccurrenceDetails: GetPaginatedMeetingOccurrencesUseCase
        get() = GetPaginatedMeetingOccurrencesUseCaseImpl(
            dispatcher = dispatcher,
            meetingRepository = meetingRepository,
        )

    public val observeMeeting: ObserveMeetingUseCase
        get() = ObserveMeetingUseCaseImpl(dispatcher, meetingRepository)

    public val observeMeetingOccurrence: ObserveMeetingOccurrenceUseCase
        get() = ObserveMeetingOccurrenceUseCaseImpl(
            dispatcher = dispatcher,
            meetingRepository = meetingRepository,
        )

    public val deleteMeetingForEveryone: DeleteMeetingForEveryoneUseCase
        get() = DeleteMeetingForEveryoneUseCaseImpl(
            meetingRepository = meetingRepository,
            conversationRepository = conversationRepository,
            deleteConversation = deleteConversation,
            transactionProvider = transactionProvider,
        )

    public val deleteMeetingForMe: DeleteMeetingForMeUseCase
        get() = DeleteMeetingForMeUseCaseImpl(
            meetingRepository = meetingRepository,
            leaveConversation = leaveConversation,
        )

    public val getNextUnfinishedMeetingOccurrence: GetNextUnfinishedMeetingOccurrenceUseCase
        get() = GetNextUnfinishedMeetingOccurrenceUseCaseImpl(
            dispatcher = dispatcher,
            meetingRepository = meetingRepository,
        )

    public val ensureMeetingIsMLSEstablished: EnsureMeetingIsMLSEstablishedUseCase
        get() = EnsureMeetingIsMLSEstablishedUseCaseImpl(
            transactionProvider = transactionProvider,
            conversationRepository = conversationRepository,
            joinExistingMLSConversation = joinExistingMLSConversation,
        )

    public val createNewMeeting: CreateNewMeetingUseCase
        get() = CreateNewMeetingUseCaseImpl(
            meetingRepository = meetingRepository,
            refreshUsersWithoutMetadata = refreshUsersWithoutMetadata,
            transactionProvider = transactionProvider,
        )

    public val updateMeeting: UpdateMeetingUseCase
        get() = UpdateMeetingUseCaseImpl(
            meetingRepository = meetingRepository,
            userRepository = userRepository,
            refreshUsersWithoutMetadata = refreshUsersWithoutMetadata,
            resetMLSConversation = resetMLSConversation,
            transactionProvider = transactionProvider,
        )

    public val meetingReminders: MeetingRemindersUseCase
        get() = MeetingRemindersUseCaseImpl(meetingRepository)

    public val rotateMeetingLink: RotateMeetingLinkUseCase
        get() = RotateMeetingLinkUseCaseImpl(meetingRepository)

    public val joinMeetingViaCode: JoinMeetingViaCodeUseCase
        get() = JoinMeetingViaCodeUseCaseImpl(meetingRepository, transactionProvider)
}
