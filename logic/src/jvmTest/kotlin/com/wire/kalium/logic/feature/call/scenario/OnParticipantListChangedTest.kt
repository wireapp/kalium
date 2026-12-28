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
package com.wire.kalium.logic.feature.call.scenario

import com.wire.kalium.logic.data.call.CallHelper
import com.wire.kalium.logic.data.call.CallRepository
import com.wire.kalium.logic.data.call.ParticipantMinimized
import com.wire.kalium.logic.data.call.mapper.ParticipantMapper
import com.wire.kalium.logic.data.id.QualifiedID
import com.wire.kalium.logic.data.id.QualifiedIdMapper
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.network.tools.KtxSerializer
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.verify.VerifyMode
import dev.mokkery.matcher.any
import dev.mokkery.everySuspend
import dev.mokkery.verifySuspend
import dev.mokkery.every
import dev.mokkery.mock
import dev.mokkery.verify
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnParticipantListChangedTest {

    @BeforeTest
    fun setup() {
        testScope = TestScope()
    }

    @Test
    fun givenCallRepository_whenParticipantListChangedCallBackHappens_thenUpdateCallParticipantsOnce() =
        testScope.runTest {
            val (arrangement, onParticipantListChanged) = Arrangement()
                .withParticipantMapper()
                .withShouldEndSFTOneOnOneCall(false)
                .arrange()

            onParticipantListChanged.onParticipantChanged(
                REMOTE_CONVERSATION_ID, data, null
            )
            yield()

            verify(VerifyMode.exactly(2)) {
                arrangement.participantMapper.fromCallMemberToParticipantMinimized(any())
            }

            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.callRepository.updateCallParticipants(any(), any())
            }
        }

    @Test
    fun givenMlsCallHelperReturnsTrue_whenParticipantListChangedCallBackHappens_thenEndCall() =
        testScope.runTest {
            val (arrangement, onParticipantListChanged) = Arrangement()
                .withParticipantMapper()
                .withShouldEndSFTOneOnOneCall(true)
                .arrange()

            onParticipantListChanged.onParticipantChanged(
                REMOTE_CONVERSATION_ID, data, null
            )
            advanceUntilIdle()
            yield()

            assertTrue { arrangement.isEndCallInvoked }
        }


    @Test
    fun givenMlsCallHelperReturnsFalse_whenParticipantListChangedCallBackHappens_thenDoNotEndCall() =
        testScope.runTest {
            val (arrangement, onParticipantListChanged) = Arrangement()
                .withParticipantMapper()
                .withShouldEndSFTOneOnOneCall(false)
                .arrange()

            onParticipantListChanged.onParticipantChanged(
                REMOTE_CONVERSATION_ID, data, null
            )
            yield()

            assertFalse { arrangement.isEndCallInvoked }
        }

    @Test
    fun givenParticipantListHasUnknownKeys_whenParticipantListChangedCallBackHappens_thenUpdateCallParticipants() =
        testScope.runTest {
            val (arrangement, onParticipantListChanged) = Arrangement()
                .withParticipantMapper()
                .withShouldEndSFTOneOnOneCall(false)
                .arrange()

            onParticipantListChanged.onParticipantChanged(
                REMOTE_CONVERSATION_ID, dataWithUnknownKeys, null
            )
            yield()

            verify(VerifyMode.exactly(2)) {
                arrangement.participantMapper.fromCallMemberToParticipantMinimized(any())
            }

            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.callRepository.updateCallParticipants(any(), any())
            }
        }

    internal class Arrangement {
        val callRepository = mock<CallRepository>(mode = MockMode.autoUnit)
        val participantMapper = mock<ParticipantMapper>(mode = MockMode.autoUnit)
        val callHelper = mock<CallHelper>(mode = MockMode.autoUnit)

        var isEndCallInvoked = false

        private val qualifiedIdMapper = QualifiedIdMapper(TestUser.SELF.id)

        fun arrange() = this to OnParticipantListChanged(
            callRepository = callRepository,
            participantMapper = participantMapper,
            callHelper = callHelper,
            qualifiedIdMapper = qualifiedIdMapper,
            endCall = {
                isEndCallInvoked = true
            },
            callingScope = testScope,
            jsonDecoder = KtxSerializer.json
        )

        fun withParticipantMapper() = apply {
            every {
                participantMapper.fromCallMemberToParticipantMinimized(any())
            } returns (participant)
        }

        suspend fun withShouldEndSFTOneOnOneCall(result: Boolean) = apply {
            everySuspend {
                callHelper.shouldEndSFTOneOnOneCall(any(), any())
            } returns (result)
        }
    }

    companion object {
        lateinit var testScope: TestScope
        private const val REMOTE_CONVERSATION_ID = "c9mGRDNE7YRVRbk6jokwXNXPgU1n37iS"
        private val data = """
            {
              "convid": "c9mGRDNE7YRVRbk6jokwXNXPgU1n37iS",
              "members": [
                {
                  "userid": "userid1",
                  "clientid": "clientid1",
                  "aestab": "1",
                  "vrecv": "1",
                  "muted": "0"
                },
                {
                  "userid": "userid2",
                  "clientid": "clientid2",
                  "aestab": "1",
                  "vrecv": "1",
                  "muted": "0"
                }
              ]
            }
        """
        private val dataWithUnknownKeys = """
            {
              "convid": "c9mGRDNE7YRVRbk6jokwXNXPgU1n37iS",
              "ignored": true,
              "members": [
                {
                  "userid": "userid1",
                  "clientid": "clientid1",
                  "aestab": "1",
                  "vrecv": "1",
                  "muted": "0",
                  "unknownfield": false
                },
                {
                  "userid": "userid2",
                  "clientid": "clientid2",
                  "aestab": "1",
                  "vrecv": "1",
                  "muted": "0",
                  "unknownfield": false
                }
              ]
            }
        """
        val participant = ParticipantMinimized(
            id = QualifiedID("userid1", "domain"),
            userId = QualifiedID("participantId", "participantDomain"),
            clientId = "abcd",
            isMuted = true,
            isCameraOn = false,
            isSharingScreen = false,
            hasEstablishedAudio = true
        )
    }
}
