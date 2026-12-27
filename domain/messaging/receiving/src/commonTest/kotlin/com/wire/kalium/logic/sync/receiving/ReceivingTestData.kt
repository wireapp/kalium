/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.logic.sync.receiving

import com.wire.kalium.logic.sync.receiving.FakeNotificationApi.Companion.event
import com.wire.kalium.network.api.authenticated.notification.ConsumableNotificationResponse
import com.wire.kalium.network.api.authenticated.notification.EventDataDTO
import com.wire.kalium.network.api.authenticated.notification.SynchronizationDataDTO
import com.wire.kalium.network.api.base.authenticated.notification.WebSocketEvent
import com.wire.kalium.persistence.dao.QualifiedIDEntity
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import kotlin.time.Instant

internal fun consumableEvent(id: String, deliveryTag: ULong) = WebSocketEvent.BinaryPayloadReceived<ConsumableNotificationResponse>(
    ConsumableNotificationResponse.EventNotification(EventDataDTO(deliveryTag, event(id)))
)

internal fun synchronizationMarker(deliveryTag: ULong, marker: String) =
    WebSocketEvent.BinaryPayloadReceived<ConsumableNotificationResponse>(
        ConsumableNotificationResponse.SynchronizationNotification(SynchronizationDataDTO(deliveryTag, marker))
    )

/** A one-on-one Proteus conversation that was never read; tests change what they need with `copy`. */
internal fun testConversation(id: QualifiedIDEntity, creatorId: String) = ConversationEntity(
    id = id,
    name = "Conversation",
    type = ConversationEntity.Type.ONE_ON_ONE,
    teamId = null,
    protocolInfo = ConversationEntity.ProtocolInfo.Proteus,
    creatorId = creatorId,
    lastNotificationDate = null,
    lastModifiedDate = Instant.DISTANT_PAST,
    lastReadDate = Instant.DISTANT_PAST,
    access = emptyList(),
    accessRole = emptyList(),
    receiptMode = ConversationEntity.ReceiptMode.DISABLED,
    messageTimer = null,
    userMessageTimer = null,
    archived = false,
    archivedInstant = null,
    mlsVerificationStatus = ConversationEntity.VerificationStatus.NOT_VERIFIED,
    proteusVerificationStatus = ConversationEntity.VerificationStatus.NOT_VERIFIED,
    legalHoldStatus = ConversationEntity.LegalHoldStatus.DISABLED,
    channelAccess = null,
    channelAddPermission = null,
    wireCell = null,
    historySharingRetentionSeconds = 0,
)
