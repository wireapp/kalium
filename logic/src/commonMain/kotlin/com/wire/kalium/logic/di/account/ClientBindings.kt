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

package com.wire.kalium.logic.di.account

import com.wire.kalium.logic.configuration.notification.NotificationTokenDataSource
import com.wire.kalium.logic.configuration.notification.NotificationTokenRepository
import com.wire.kalium.logic.data.client.ClientDataSource
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.notification.PushTokenDataSource
import com.wire.kalium.logic.data.notification.PushTokenRepository
import com.wire.kalium.logic.feature.client.ClearClientDataUseCase
import com.wire.kalium.logic.feature.client.ClearClientDataUseCaseImpl
import com.wire.kalium.logic.feature.client.ClientFingerprintUseCase
import com.wire.kalium.logic.feature.client.ClientFingerprintUseCaseImpl
import com.wire.kalium.logic.feature.client.DeleteClientUseCase
import com.wire.kalium.logic.feature.client.DeleteClientUseCaseImpl
import com.wire.kalium.logic.feature.client.FetchSelfClientsFromRemoteUseCase
import com.wire.kalium.logic.feature.client.FetchSelfClientsFromRemoteUseCaseImpl
import com.wire.kalium.logic.feature.client.GetOrRegisterClientUseCase
import com.wire.kalium.logic.feature.client.GetOrRegisterClientUseCaseImpl
import com.wire.kalium.logic.feature.client.GetProteusFingerprintUseCase
import com.wire.kalium.logic.feature.client.GetProteusFingerprintUseCaseImpl
import com.wire.kalium.logic.feature.client.NeedsToRegisterClientUseCase
import com.wire.kalium.logic.feature.client.NeedsToRegisterClientUseCaseImpl
import com.wire.kalium.logic.feature.client.ObserveClientDetailsUseCase
import com.wire.kalium.logic.feature.client.ObserveClientDetailsUseCaseImpl
import com.wire.kalium.logic.feature.client.ObserveClientsByUserIdUseCase
import com.wire.kalium.logic.feature.client.ObserveCurrentClientIdUseCase
import com.wire.kalium.logic.feature.client.ObserveCurrentClientIdUseCaseImpl
import com.wire.kalium.logic.feature.client.RegisterClientUseCase
import com.wire.kalium.logic.feature.client.RegisterClientUseCaseImpl
import com.wire.kalium.logic.feature.client.UpdateClientVerificationStatusUseCase
import com.wire.kalium.logic.feature.client.VerifyExistingClientUseCase
import com.wire.kalium.logic.feature.client.VerifyExistingClientUseCaseImpl
import com.wire.kalium.logic.feature.session.DeregisterTokenUseCase
import com.wire.kalium.logic.feature.session.DeregisterTokenUseCaseImpl
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides

/** The account's devices and their push tokens. */
@BindingContainer
internal interface ClientBindings {
    @Binds val ClientDataSource.bind: ClientRepository
    @Binds val RegisterClientUseCaseImpl.bind: RegisterClientUseCase
    @Binds val FetchSelfClientsFromRemoteUseCaseImpl.bind: FetchSelfClientsFromRemoteUseCase
    @Binds val ObserveClientDetailsUseCaseImpl.bind: ObserveClientDetailsUseCase
    @Binds val DeleteClientUseCaseImpl.bind: DeleteClientUseCase
    @Binds val NeedsToRegisterClientUseCaseImpl.bind: NeedsToRegisterClientUseCase
    @Binds val DeregisterTokenUseCaseImpl.bind: DeregisterTokenUseCase
    @Binds val ObserveCurrentClientIdUseCaseImpl.bind: ObserveCurrentClientIdUseCase
    @Binds val ClearClientDataUseCaseImpl.bind: ClearClientDataUseCase
    @Binds val GetProteusFingerprintUseCaseImpl.bind: GetProteusFingerprintUseCase
    @Binds val VerifyExistingClientUseCaseImpl.bind: VerifyExistingClientUseCase
    @Binds val GetOrRegisterClientUseCaseImpl.bind: GetOrRegisterClientUseCase
    @Binds val ClientFingerprintUseCaseImpl.bind: ClientFingerprintUseCase
    @Binds val NotificationTokenDataSource.bind: NotificationTokenRepository
    @Binds val PushTokenDataSource.bind: PushTokenRepository

    companion object {
        @Provides
        fun observeClientsByUserId(clientRepository: ClientRepository): ObserveClientsByUserIdUseCase =
            ObserveClientsByUserIdUseCase(clientRepository)

        @Provides
        fun updateClientVerificationStatus(clientRepository: ClientRepository): UpdateClientVerificationStatusUseCase =
            UpdateClientVerificationStatusUseCase(clientRepository)
    }
}
