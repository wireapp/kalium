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
package com.wire.kalium.logic.feature.e2ei

import com.wire.kalium.cryptography.CredentialType
import com.wire.kalium.cryptography.CryptoCertificateStatus
import com.wire.kalium.cryptography.CryptoQualifiedClientId
import com.wire.kalium.cryptography.WireIdentity
import com.wire.kalium.logic.data.conversation.mls.NameAndHandle
import com.wire.kalium.logic.data.id.toCrypto
import com.wire.kalium.logic.data.user.UserId
import kotlin.time.Instant

internal fun getMockedIdentity(
    userId: UserId,
    nameAndHandle: NameAndHandle,
    status: CryptoCertificateStatus = CryptoCertificateStatus.VALID
) = WireIdentity(
    CryptoQualifiedClientId(
        value = userId.value,
        userId = userId.toCrypto()
    ),
    status,
    thumbprint = "thumbprint",
    credentialType = CredentialType.X509,
    x509Identity = WireIdentity.X509Identity(
        WireIdentity.Handle(
            scheme = "wireapp",
            handle = nameAndHandle.handle!!,
            domain = userId.domain
        ),
        displayName = nameAndHandle.name!!,
        domain = userId.domain,
        certificate = "cert1",
        serialNumber = "serial1",
        notBefore = Instant.DISTANT_PAST.epochSeconds,
        notAfter = Instant.DISTANT_FUTURE.epochSeconds
    )
)
