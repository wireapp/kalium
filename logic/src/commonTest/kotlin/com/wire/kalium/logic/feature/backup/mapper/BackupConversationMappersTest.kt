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
package com.wire.kalium.logic.feature.backup.mapper

import com.wire.backup.data.BackupConversation
import com.wire.backup.data.BackupConversationType
import com.wire.backup.data.BackupQualifiedId
import com.wire.kalium.logic.data.MockConversation
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BackupConversationMappersTest {

    @Test
    fun givenOneOnOneAndGroup_whenExporting_thenTypeIsSavedAndPeerOnlyForTheOneOnOne() {
        val peer = UserId("peer", "domain")

        val oneOnOne = MockConversation.oneOnOne().toBackupConversation(peer)
        val group = MockConversation.group().toBackupConversation(peer)
        val self = MockConversation.self().toBackupConversation()
        val channel = MockConversation.group().copy(type = Conversation.Type.Group.Channel).toBackupConversation()

        assertEquals(BackupConversationType.ONE_ON_ONE, oneOnOne.type)
        assertEquals(BackupConversationType.CHANNEL, channel.type)
        assertEquals(BackupQualifiedId("peer", "domain"), oneOnOne.oneOnOnePeerId)
        assertEquals(BackupConversationType.GROUP, group.type)
        assertNull(group.oneOnOnePeerId)
        assertNull(self.type)
    }

    @Test
    fun givenUnnamedGroupWithSavedType_whenRestoring_thenItStaysAGroup() {
        val restored = backupConversation(name = "", type = BackupConversationType.GROUP).toConversation()

        assertEquals(Conversation.Type.Group.Regular, restored?.type)
    }

    @Test
    fun givenChannelWithSavedType_whenRestoring_thenItStaysAChannel() {
        val restored = backupConversation(name = "Announcements", type = BackupConversationType.CHANNEL).toConversation()

        assertEquals(Conversation.Type.Group.Channel, restored?.type)
    }

    @Test
    fun givenNamedOneOnOneWithSavedType_whenRestoring_thenItStaysAOneOnOne() {
        val restored = backupConversation(name = "Old name", type = BackupConversationType.ONE_ON_ONE).toConversation()

        assertEquals(Conversation.Type.OneOnOne, restored?.type)
    }

    @Test
    fun givenOlderBackupWithoutType_whenRestoring_thenTypeIsGuessedFromTheName() {
        assertEquals(Conversation.Type.OneOnOne, backupConversation(name = "", type = null).toConversation()?.type)
        assertEquals(Conversation.Type.Group.Regular, backupConversation(name = "Team", type = null).toConversation()?.type)
    }

    @Test
    fun givenSavedPeer_whenReadingIt_thenOnlyAOneOnOneWithValidIdsReturnsIt() {
        val peer = BackupQualifiedId("peer", "domain")

        assertEquals(
            ConversationId("conversation", "domain") to UserId("peer", "domain"),
            backupConversation(type = BackupConversationType.ONE_ON_ONE, peer = peer).oneOnOnePeerOrNull(),
        )
        assertNull(backupConversation(type = BackupConversationType.GROUP, peer = peer).oneOnOnePeerOrNull())
        assertNull(backupConversation(type = null, peer = peer).oneOnOnePeerOrNull())
        assertNull(backupConversation(type = BackupConversationType.ONE_ON_ONE, peer = null).oneOnOnePeerOrNull())
        assertNull(
            backupConversation(type = BackupConversationType.ONE_ON_ONE, peer = BackupQualifiedId("peer", "")).oneOnOnePeerOrNull()
        )
    }

    private fun backupConversation(
        name: String = "",
        type: BackupConversationType?,
        peer: BackupQualifiedId? = null,
    ) = BackupConversation(
        id = BackupQualifiedId("conversation", "domain"),
        name = name,
        type = type,
        oneOnOnePeerId = peer,
    )
}
