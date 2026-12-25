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

package com.wire.kalium.logic.feature.client

import com.wire.kalium.logic.feature.keypackage.MLSKeyPackageCountUseCase
import com.wire.kalium.logic.sync.slow.RestartSlowSyncProcessForRecoveryUseCase

public class ClientScope internal constructor(private val account: ClientAccessors) {
    public val fetchSelfClients: FetchSelfClientsFromRemoteUseCase get() = account.fetchSelfClients
    public val fetchUsersClients: FetchUsersClientsFromRemoteUseCase get() = account.fetchUsersClients
    public val getOtherUserClients: ObserveClientsByUserIdUseCase get() = account.getOtherUserClients
    public val observeClientDetailsUseCase: ObserveClientDetailsUseCase get() = account.observeClientDetailsUseCase
    public val deleteClient: DeleteClientUseCase get() = account.deleteClient
    public val needsToRegisterClient: NeedsToRegisterClientUseCase get() = account.needsToRegisterClient
    public val mlsKeyPackageCountUseCase: MLSKeyPackageCountUseCase get() = account.mlsKeyPackageCountUseCase
    public val restartSlowSyncProcessForRecoveryUseCase: RestartSlowSyncProcessForRecoveryUseCase
        get() = account.restartSlowSyncProcessForRecoveryUseCase
    public val observeCurrentClientId: ObserveCurrentClientIdUseCase get() = account.observeCurrentClientId
    public val getProteusFingerprint: GetProteusFingerprintUseCase get() = account.getProteusFingerprint
    public val getOrRegister: GetOrRegisterClientUseCase get() = account.getOrRegister
    public val remoteClientFingerPrint: ClientFingerprintUseCase get() = account.remoteClientFingerPrint
    public val updateClientVerificationStatus: UpdateClientVerificationStatusUseCase get() = account.updateClientVerificationStatus
}

/** What [ClientScope] reads from the account graph. */
internal interface ClientAccessors {
    val fetchSelfClients: FetchSelfClientsFromRemoteUseCase
    val fetchUsersClients: FetchUsersClientsFromRemoteUseCase
    val getOtherUserClients: ObserveClientsByUserIdUseCase
    val observeClientDetailsUseCase: ObserveClientDetailsUseCase
    val deleteClient: DeleteClientUseCase
    val needsToRegisterClient: NeedsToRegisterClientUseCase
    val mlsKeyPackageCountUseCase: MLSKeyPackageCountUseCase
    val restartSlowSyncProcessForRecoveryUseCase: RestartSlowSyncProcessForRecoveryUseCase
    val observeCurrentClientId: ObserveCurrentClientIdUseCase
    val getProteusFingerprint: GetProteusFingerprintUseCase
    val getOrRegister: GetOrRegisterClientUseCase
    val remoteClientFingerPrint: ClientFingerprintUseCase
    val updateClientVerificationStatus: UpdateClientVerificationStatusUseCase
}
