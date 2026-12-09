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

package com.wire.kalium.persistence.db

import app.cash.sqldelight.EnumColumnAdapter
import app.cash.sqldelight.adapter.primitive.FloatColumnAdapter
import app.cash.sqldelight.adapter.primitive.IntColumnAdapter
import com.wire.kalium.persistence.AdminlessGroupDelete
import com.wire.kalium.persistence.App
import com.wire.kalium.persistence.Call
import com.wire.kalium.persistence.Client
import com.wire.kalium.persistence.Connection
import com.wire.kalium.persistence.Conversation
import com.wire.kalium.persistence.ConversationFolder
import com.wire.kalium.persistence.ConversationLegalHoldStatusChangeNotified
import com.wire.kalium.persistence.HistoryClient
import com.wire.kalium.persistence.LabeledConversation
import com.wire.kalium.persistence.LastMessage
import com.wire.kalium.persistence.Meeting
import com.wire.kalium.persistence.MeetingOccurrence
import com.wire.kalium.persistence.Member
import com.wire.kalium.persistence.Message
import com.wire.kalium.persistence.MessageForward
import com.wire.kalium.persistence.MessageForwardAttachment
import com.wire.kalium.persistence.MessageIdAlias
import com.wire.kalium.persistence.MessageAssetContent
import com.wire.kalium.persistence.MessageAssetTransferStatus
import com.wire.kalium.persistence.MessageAttachmentDraft
import com.wire.kalium.persistence.MessageAttachments
import com.wire.kalium.persistence.MessageConversationLocationContent
import com.wire.kalium.persistence.MessageDraft
import com.wire.kalium.persistence.MessageLinkPreview
import com.wire.kalium.persistence.MessageMention
import com.wire.kalium.persistence.MessageMissedCallContent
import com.wire.kalium.persistence.MessageRecipientFailure
import com.wire.kalium.persistence.MessageRestrictedAssetContent
import com.wire.kalium.persistence.MessageSystemContent
import com.wire.kalium.persistence.MessageTextContent
import com.wire.kalium.persistence.MessageUnknownContent
import com.wire.kalium.persistence.NewClient
import com.wire.kalium.persistence.PendingDeliveryConfirmations
import com.wire.kalium.persistence.PendingActions
import com.wire.kalium.persistence.Reaction
import com.wire.kalium.persistence.Receipt
import com.wire.kalium.persistence.SelfUser
import com.wire.kalium.persistence.Service
import com.wire.kalium.persistence.UnreadEvent
import com.wire.kalium.persistence.User
import com.wire.kalium.persistence.adapter.BotServiceAdapter
import com.wire.kalium.persistence.adapter.ContentTypeAdapter
import com.wire.kalium.persistence.adapter.ConversationAccessListAdapter
import com.wire.kalium.persistence.adapter.ConversationAccessRoleListAdapter
import com.wire.kalium.persistence.adapter.ConversationTypeAdapter
import com.wire.kalium.persistence.adapter.InstantTypeAdapter
import com.wire.kalium.persistence.adapter.MLSPublicKeysAdapter
import com.wire.kalium.persistence.adapter.MemberRoleAdapter
import com.wire.kalium.persistence.adapter.MentionListAdapter
import com.wire.kalium.persistence.adapter.PendingActionTypeAdapter
import com.wire.kalium.persistence.adapter.QualifiedIDAdapter
import com.wire.kalium.persistence.adapter.QualifiedIDListAdapter
import com.wire.kalium.persistence.adapter.ServiceTagListAdapter
import com.wire.kalium.persistence.adapter.StringListJsonAdapter
import com.wire.kalium.persistence.adapter.SupportedProtocolSetAdapter
import com.wire.kalium.persistence.content.ButtonContent
import com.wire.kalium.persistence.content.PollContent
import com.wire.kalium.persistence.content.PollVoteContent

internal object TableMapper {
    val adminlessGroupDeleteAdapter = AdminlessGroupDelete.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        deletion_timestampAdapter = InstantTypeAdapter,
    )

    val callAdapter = Call.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        statusAdapter = EnumColumnAdapter(),
        conversation_typeAdapter = ConversationTypeAdapter,
        typeAdapter = EnumColumnAdapter()
    )
    val clientAdapter = Client.Adapter(
        user_idAdapter = QualifiedIDAdapter,
        device_typeAdapter = EnumColumnAdapter(),
        client_typeAdapter = EnumColumnAdapter(),
        registration_dateAdapter = InstantTypeAdapter,
        last_activeAdapter = InstantTypeAdapter,
        mls_public_keysAdapter = MLSPublicKeysAdapter
    )
    val connectionAdapter = Connection.Adapter(
        qualified_conversationAdapter = QualifiedIDAdapter,
        qualified_toAdapter = QualifiedIDAdapter,
        statusAdapter = EnumColumnAdapter(),
        last_update_dateAdapter = InstantTypeAdapter,
    )
    val conversationAdapter = Conversation.Adapter(
        qualified_idAdapter = QualifiedIDAdapter,
        typeAdapter = ConversationTypeAdapter,
        mls_group_stateAdapter = EnumColumnAdapter(),
        protocolAdapter = EnumColumnAdapter(),
        muted_statusAdapter = EnumColumnAdapter(),
        access_listAdapter = ConversationAccessListAdapter(),
        access_role_listAdapter = ConversationAccessRoleListAdapter(),
        mls_cipher_suiteAdapter = EnumColumnAdapter(),
        receipt_modeAdapter = EnumColumnAdapter(),
        last_read_dateAdapter = InstantTypeAdapter,
        last_modified_dateAdapter = InstantTypeAdapter,
        last_notified_dateAdapter = InstantTypeAdapter,
        mls_last_keying_material_update_dateAdapter = InstantTypeAdapter,
        archived_date_timeAdapter = InstantTypeAdapter,
        verification_statusAdapter = EnumColumnAdapter(),
        proteus_verification_statusAdapter = EnumColumnAdapter(),
        legal_hold_statusAdapter = EnumColumnAdapter(),
        channel_accessAdapter = EnumColumnAdapter(),
        channel_add_permissionAdapter = EnumColumnAdapter()
    )
    val memberAdapter = Member.Adapter(
        userAdapter = QualifiedIDAdapter,
        conversationAdapter = QualifiedIDAdapter,
        roleAdapter = MemberRoleAdapter
    )
    val messageIdAliasAdapter = MessageIdAlias.Adapter(QualifiedIDAdapter)

    val messageForwardAdapter = MessageForward.Adapter(QualifiedIDAdapter, ContentTypeAdapter)
    val messageForwardAttachmentAdapter = MessageForwardAttachment.Adapter(QualifiedIDAdapter)

    val messageAdapter = Message.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        sender_user_idAdapter = QualifiedIDAdapter,
        statusAdapter = EnumColumnAdapter(),
        content_typeAdapter = ContentTypeAdapter,
        visibilityAdapter = EnumColumnAdapter(),
        creation_dateAdapter = InstantTypeAdapter,
        last_edit_dateAdapter = InstantTypeAdapter,
        self_deletion_end_dateAdapter = InstantTypeAdapter
    )
    val messageAssetContentAdapter = MessageAssetContent.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        asset_widthAdapter = IntColumnAdapter,
        asset_heightAdapter = IntColumnAdapter,
        preview_asset_widthAdapter = IntColumnAdapter,
        preview_asset_heightAdapter = IntColumnAdapter,
    )

    val messageLinkPreviewAdapter = MessageLinkPreview.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        url_offsetAdapter = IntColumnAdapter,
        image_widthAdapter = IntColumnAdapter,
        image_heightAdapter = IntColumnAdapter
    )
    val messageMentionAdapter = MessageMention.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        user_idAdapter = QualifiedIDAdapter,
        startAdapter = IntColumnAdapter,
        lengthAdapter = IntColumnAdapter
    )
    val messageMissedCallContentAdapter = MessageMissedCallContent.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        caller_idAdapter = QualifiedIDAdapter
    )
    val messageRestrictedAssetContentAdapter = MessageRestrictedAssetContent.Adapter(
        conversation_idAdapter = QualifiedIDAdapter
    )
    val messageTextContentAdapter = MessageTextContent.Adapter(
        conversation_idAdapter = QualifiedIDAdapter
    )
    val messageUnknownContentAdapter = MessageUnknownContent.Adapter(
        conversation_idAdapter = QualifiedIDAdapter
    )
    val reactionAdapter = Reaction.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        sender_idAdapter = QualifiedIDAdapter
    )
    val receiptAdapter = Receipt.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        user_idAdapter = QualifiedIDAdapter,
        typeAdapter = EnumColumnAdapter()
    )
    val selfUserAdapter = SelfUser.Adapter(
        idAdapter = QualifiedIDAdapter
    )
    val userAdapter = User.Adapter(
        qualified_idAdapter = QualifiedIDAdapter,
        accent_idAdapter = IntColumnAdapter,
        connection_statusAdapter = EnumColumnAdapter(),
        user_availability_statusAdapter = EnumColumnAdapter(),
        preview_asset_idAdapter = QualifiedIDAdapter,
        complete_asset_idAdapter = QualifiedIDAdapter,
        user_typeAdapter = EnumColumnAdapter(),
        bot_serviceAdapter = BotServiceAdapter(),
        expires_atAdapter = InstantTypeAdapter,
        supported_protocolsAdapter = SupportedProtocolSetAdapter,
        active_one_on_one_conversation_idAdapter = QualifiedIDAdapter
    )

    val unreadEventAdapter = UnreadEvent.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        typeAdapter = EnumColumnAdapter(),
        creation_dateAdapter = InstantTypeAdapter,
    )

    val serviceAdapter = Service.Adapter(
        idAdapter = BotServiceAdapter(),
        tagsAdapter = ServiceTagListAdapter,
        preview_asset_idAdapter = QualifiedIDAdapter,
        complete_asset_idAdapter = QualifiedIDAdapter
    )

    val newClientAdapter = NewClient.Adapter(
        device_typeAdapter = EnumColumnAdapter(),
        registration_dateAdapter = InstantTypeAdapter
    )

    val messageRecipientFailureAdapter = MessageRecipientFailure.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        recipient_failure_listAdapter = QualifiedIDListAdapter,
        recipient_failure_typeAdapter = EnumColumnAdapter()
    )

    val buttonContentAdapter = ButtonContent.Adapter(
        conversation_idAdapter = QualifiedIDAdapter
    )

    val pollContentAdapter = PollContent.Adapter(
        conversation_idAdapter = QualifiedIDAdapter
    )

    val pollVoteContentAdapter = PollVoteContent.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        voter_user_idAdapter = QualifiedIDAdapter,
        creation_dateAdapter = InstantTypeAdapter
    )

    val messageConversationLocationContentAdapter = MessageConversationLocationContent.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        latitudeAdapter = FloatColumnAdapter,
        longitudeAdapter = FloatColumnAdapter,
        zoomAdapter = IntColumnAdapter
    )

    val conversationLegalHoldStatusChangeNotifiedAdapter = ConversationLegalHoldStatusChangeNotified.Adapter(
        conversation_idAdapter = QualifiedIDAdapter
    )

    val messageAssetTransferStatusAdapter = MessageAssetTransferStatus.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        transfer_statusAdapter = EnumColumnAdapter(),
    )

    val messageDraftsAdapter = MessageDraft.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        mention_listAdapter = MentionListAdapter()
    )

    val lastMessageAdapter = LastMessage.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        creation_dateAdapter = InstantTypeAdapter,
    )

    val labeledConversationAdapter = LabeledConversation.Adapter(
        conversation_idAdapter = QualifiedIDAdapter
    )

    val conversationFolderAdapter = ConversationFolder.Adapter(
        folder_typeAdapter = EnumColumnAdapter()
    )

    val messageAttachmentDraftAdapter = MessageAttachmentDraft.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        asset_widthAdapter = IntColumnAdapter,
        asset_heightAdapter = IntColumnAdapter,
    )

    val messageAttachmentsAdapter = MessageAttachments.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
    )

    val historyClientAdapter = HistoryClient.Adapter(
        conversation_idAdapter = QualifiedIDAdapter,
        creation_dateAdapter = InstantTypeAdapter,
    )

    val messageSystemContentAdapter = MessageSystemContent.Adapter(
        conversation_idAdapter = QualifiedIDAdapter
    )

    val appAdapter = App.Adapter(
        idAdapter = QualifiedIDAdapter,
        preview_asset_idAdapter = QualifiedIDAdapter,
        complete_asset_idAdapter = QualifiedIDAdapter
    )

    val pendingDeliveryConfirmationsAdapter = PendingDeliveryConfirmations.Adapter(conversation_idAdapter = QualifiedIDAdapter)

    val pendingActionsAdapter = PendingActions.Adapter(
        action_typeAdapter = PendingActionTypeAdapter,
        qualified_idAdapter = QualifiedIDAdapter
    )

    val meetingAdapter = Meeting.Adapter(
        meeting_idAdapter = QualifiedIDAdapter,
        conversation_idAdapter = QualifiedIDAdapter,
        creator_idAdapter = QualifiedIDAdapter,
        creation_dateAdapter = InstantTypeAdapter,
        last_edit_dateAdapter = InstantTypeAdapter,
        start_dateAdapter = InstantTypeAdapter,
        end_dateAdapter = InstantTypeAdapter,
        recurrence_frequencyAdapter = EnumColumnAdapter(),
        recurrence_end_dateAdapter = InstantTypeAdapter,
        invited_emailsAdapter = StringListJsonAdapter,
        typeAdapter = EnumColumnAdapter(),
    )

    val meetingOccurrenceAdapter = MeetingOccurrence.Adapter(
        meeting_idAdapter = QualifiedIDAdapter,
        occurrence_startAdapter = InstantTypeAdapter,
        occurrence_endAdapter = InstantTypeAdapter
    )
}
