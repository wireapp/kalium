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
package com.wire.kalium.logic.feature.conversation

import com.wire.kalium.cryptography.MlsCoreCryptoContext
import com.wire.kalium.logic.data.conversation.SubconversationRepository
import com.wire.kalium.logic.data.conversation.WipeSubconversationUseCaseImpl
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.GroupID
import com.wire.kalium.logic.data.id.SubconversationId
import com.wire.kalium.logic.data.id.toCrypto
import com.wire.kalium.logic.data.message.PendingSubconversationProposal
import com.wire.kalium.logic.data.message.PendingSubconversationProposals
import com.wire.kalium.logic.util.shouldFail
import com.wire.kalium.logic.util.shouldSucceed
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.answering.throws
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

class WipeSubconversationUseCaseTest {

    @Test
    fun givenPendingProposal_whenWiping_thenItIsMarkedForRetirementBeforeTheGroupIsRemoved() = runTest {
        val calls = mutableListOf<String>()
        val arrangement = Arrangement(GROUP_ID, PROPOSAL, nativeGroupExists = true)
        everySuspend { arrangement.proposals.markForRetirement(PROPOSAL) } calls {
            calls += "mark"
            PROPOSAL.copy(leaveRequested = true)
        }
        everySuspend { arrangement.subconversations.deleteSubconversation(CONVERSATION_ID, SUBCONVERSATION_ID) } calls { calls += "delete" }
        everySuspend { arrangement.mlsContext.wipeConversation(GROUP_ID.toCrypto()) } calls { calls += "wipe" }

        arrangement.wipe().shouldSucceed()

        assertEquals(listOf("mark", "delete", "wipe"), calls)
        // Only the scheduler may drop it, after the native transaction has been committed.
        verifySuspend(VerifyMode.not) { arrangement.proposals.acknowledge(any()) }
    }

    @Test
    fun givenNoSubconversation_whenWiping_thenNothingIsRemoved() = runTest {
        val arrangement = Arrangement(groupId = null, proposal = null, nativeGroupExists = false)

        arrangement.wipe().shouldSucceed()

        verifySuspend(VerifyMode.not) { arrangement.subconversations.deleteSubconversation(any(), any()) }
        verifySuspend(VerifyMode.not) { arrangement.mlsContext.wipeConversation(any()) }
    }

    @Test
    fun givenNativeGroupIsAlreadyGone_whenWiping_thenOnlyTheMappingIsRemoved() = runTest {
        val arrangement = Arrangement(GROUP_ID, proposal = null, nativeGroupExists = false)

        arrangement.wipe().shouldSucceed()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.subconversations.deleteSubconversation(CONVERSATION_ID, SUBCONVERSATION_ID)
        }
        verifySuspend(VerifyMode.not) { arrangement.mlsContext.wipeConversation(any()) }
    }

    @Test
    fun givenMarkingTheProposalFails_whenWiping_thenLocalStateIsPreserved() = runTest {
        val arrangement = Arrangement(GROUP_ID, PROPOSAL, nativeGroupExists = true)
        everySuspend { arrangement.proposals.markForRetirement(any()) } throws IllegalStateException("Storage unavailable")

        arrangement.wipe().shouldFail()

        verifySuspend(VerifyMode.not) { arrangement.subconversations.deleteSubconversation(any(), any()) }
        verifySuspend(VerifyMode.not) { arrangement.mlsContext.wipeConversation(any()) }
    }

    private class Arrangement(
        private val groupId: GroupID?,
        private val proposal: PendingSubconversationProposal?,
        private val nativeGroupExists: Boolean,
    ) {
        val subconversations = mock<SubconversationRepository>(mode = MockMode.autoUnit)
        val proposals = mock<PendingSubconversationProposals>(mode = MockMode.autoUnit)
        val mlsContext = mock<MlsCoreCryptoContext>(mode = MockMode.autoUnit)

        init {
            everySuspend { subconversations.getSubconversationInfo(CONVERSATION_ID, SUBCONVERSATION_ID) } returns groupId
            everySuspend { proposals.current(any()) } returns proposal
            everySuspend { mlsContext.conversationExists(any()) } returns nativeGroupExists
        }

        suspend fun wipe() = WipeSubconversationUseCaseImpl(subconversations, proposals)(mlsContext, CONVERSATION_ID, SUBCONVERSATION_ID)
    }

    private companion object {
        val CONVERSATION_ID = ConversationId("conversation", "domain")
        val SUBCONVERSATION_ID = SubconversationId("conference")
        val GROUP_ID = GroupID("subgroup")
        val PROPOSAL = PendingSubconversationProposal(GROUP_ID, Instant.parse("2020-01-01T00:00:00Z"), "token")
    }
}
