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

package com.wire.kalium.logic.data.conversation

import com.wire.kalium.network.api.authenticated.conversation.ReceiptMode
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import kotlin.test.Test
import kotlin.test.assertEquals

class ReceiptModeMapperTest {

    private val receiptModeMapper: ReceiptModeMapper = ReceiptModeMapperImpl()

    @Test
    fun givenConversationReceiptModes_whenMappingToDaoModel_thenReturnMatchingEntityReceiptModes() {
        assertEquals(ConversationEntity.ReceiptMode.ENABLED, receiptModeMapper.toDaoModel(Conversation.ReceiptMode.ENABLED))
        assertEquals(ConversationEntity.ReceiptMode.DISABLED, receiptModeMapper.toDaoModel(Conversation.ReceiptMode.DISABLED))
    }

    @Test
    fun givenApiReceiptModes_whenMappingFromApiToDaoModel_thenReturnMatchingEntityReceiptModes() {
        assertEquals(ConversationEntity.ReceiptMode.ENABLED, receiptModeMapper.fromApiToDaoModel(ReceiptMode.ENABLED))
        assertEquals(ConversationEntity.ReceiptMode.DISABLED, receiptModeMapper.fromApiToDaoModel(ReceiptMode.DISABLED))
    }

    @Test
    fun givenApiReceiptModes_whenMappingFromApiToModel_thenReturnMatchingConversationReceiptModes() {
        assertEquals(Conversation.ReceiptMode.ENABLED, receiptModeMapper.fromApiToModel(ReceiptMode.ENABLED))
        assertEquals(Conversation.ReceiptMode.DISABLED, receiptModeMapper.fromApiToModel(ReceiptMode.DISABLED))
    }

    @Test
    fun givenEntityReceiptModes_whenMappingFromEntityToModel_thenReturnMatchingConversationReceiptModes() {
        assertEquals(Conversation.ReceiptMode.ENABLED, receiptModeMapper.fromEntityToModel(ConversationEntity.ReceiptMode.ENABLED))
        assertEquals(Conversation.ReceiptMode.DISABLED, receiptModeMapper.fromEntityToModel(ConversationEntity.ReceiptMode.DISABLED))
    }

    @Test
    fun givenConversationReceiptModes_whenMappingFromModelToApi_thenReturnMatchingApiReceiptModes() {
        assertEquals(ReceiptMode.ENABLED, receiptModeMapper.fromModelToApi(Conversation.ReceiptMode.ENABLED))
        assertEquals(ReceiptMode.DISABLED, receiptModeMapper.fromModelToApi(Conversation.ReceiptMode.DISABLED))
    }
}
