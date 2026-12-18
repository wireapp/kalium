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
package com.wire.kalium.logic.feature.conversation.mls

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.MLSFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.logic.failure.NoClientsForUser
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.network.api.model.GenericAPIErrorResponse
import com.wire.kalium.network.exceptions.KaliumException
import kotlin.test.Test
import kotlin.test.assertEquals

class MLSJoinFailureResolutionTest {

    @Test
    fun givenFailuresAffectingTheWholeSync_thenSyncFails() = assertResolution(
        MLSJoinFailureResolution.FAIL_SYNC,
        serverMiscommunication(KaliumException.InvalidRequestError(GenericAPIErrorResponse(429, "", ""))),
        serverMiscommunication(KaliumException.ServerError(GenericAPIErrorResponse(500, "", ""))),
        NetworkFailure.NoNetworkConnection(null),
        StorageFailure.Generic(RuntimeException()),
        CoreFailure.MissingClientRegistration,
    )

    @Test
    fun givenFailuresThatCanNeverSucceed_thenConversationIsSkipped() = assertResolution(
        MLSJoinFailureResolution.SKIP,
        serverMiscommunication(KaliumException.InvalidRequestError(GenericAPIErrorResponse(404, "", ""))),
        NetworkFailure.FederatedBackendFailure.FederationDenied("label"),
        NetworkFailure.FeatureNotSupported,
        StorageFailure.DataNotFound,
        CoreFailure.NoCommonProtocolFound.OtherNeedToUpdate,
    )

    @Test
    fun givenFailuresOfOneConversation_thenItIsQueuedForRecovery() = assertResolution(
        MLSJoinFailureResolution.QUEUE_FOR_RECOVERY,
        MLSFailure.Other("The conversation with the specified id is pending"),
        MLSFailure.MessageRejected(NetworkFailure.MlsMessageRejectedFailure.InvalidLeafNodeSignature),
        NetworkFailure.MlsMessageRejectedFailure.StaleMessage,
        NetworkFailure.FederatedBackendFailure.FailedDomains(listOf("other.domain")),
        CoreFailure.MissingKeyPackages(emptySet()),
        NoClientsForUser(TestUser.OTHER_USER_ID),
        CoreFailure.Unknown(null),
    )

    private fun serverMiscommunication(exception: KaliumException) = NetworkFailure.ServerMiscommunication(exception)

    private fun assertResolution(expected: MLSJoinFailureResolution, vararg failures: CoreFailure) {
        failures.forEach { assertEquals(expected, it.mlsJoinFailureResolution(), "for $it") }
    }
}
