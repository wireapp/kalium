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
package com.wire.kalium.logic.feature.e2ei.usecase

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.conversation.MLSConversationRepository
import com.wire.kalium.logic.di.account.AccountScope
import com.wire.kalium.logic.feature.e2ei.MLSClientIdentity
import com.wire.kalium.common.functional.fold
import com.wire.kalium.logic.data.client.CryptoTransactionProvider
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * This use case is used to get the e2ei certificate
 */
public interface GetMLSClientIdentityUseCase {
    public suspend operator fun invoke(clientId: ClientId): GetMLSClientIdentityResult
}

public sealed class GetMLSClientIdentityResult {
    public data class Success(val identity: MLSClientIdentity) : GetMLSClientIdentityResult()

    public sealed class Failure : GetMLSClientIdentityResult() {
        public data object IdentityNotFound : Failure()

        /**
         * E2EI identity cannot be fetched because there is no common MLS conversation
         * with the user whose device identity is being queried.
         */
        public data object E2EINotAvailable : Failure()
        public data class Generic(val coreFailure: CoreFailure) : Failure()
    }
}

@Inject
@SingleIn(AccountScope::class)
internal class GetMLSClientIdentityUseCaseImpl internal constructor(
    private val mlsConversationRepository: MLSConversationRepository,
    private val transactionProvider: CryptoTransactionProvider
) : GetMLSClientIdentityUseCase {
    override suspend operator fun invoke(clientId: ClientId): GetMLSClientIdentityResult =
        transactionProvider
            .mlsTransaction("GetMLSClientIdentity") { mlsContext ->
                mlsConversationRepository.getClientIdentity(mlsContext, clientId)
            }
            .fold(
                { failure ->
                    when (failure) {
                        is StorageFailure.DataNotFound -> GetMLSClientIdentityResult.Failure.E2EINotAvailable
                        else -> GetMLSClientIdentityResult.Failure.Generic(failure)
                    }
                },
                { wireIdentity ->
                    wireIdentity?.let {
                        GetMLSClientIdentityResult.Success(MLSClientIdentity.fromWireIdentity(it))
                    } ?: GetMLSClientIdentityResult.Failure.IdentityNotFound
                }
            )
}
