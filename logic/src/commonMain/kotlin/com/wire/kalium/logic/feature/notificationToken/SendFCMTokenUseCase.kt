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
package com.wire.kalium.logic.feature.notificationToken

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.getOrElse
import com.wire.kalium.logic.configuration.notification.NotificationTokenRepository
import com.wire.kalium.logic.data.client.ClientRepository
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import dev.zacsweers.metro.Inject

/**
 * Sends to the API locally stored FCM push token
 */
public interface SendFCMTokenUseCase {
    public suspend operator fun invoke(): SendFCMTokenResult
}

public sealed class SendFCMTokenResult {
    public data object Success : SendFCMTokenResult()
    public data class Failure(val error: SendFCMTokenError) : SendFCMTokenResult()
}

public data class SendFCMTokenError(
    val status: Reason,
    val error: String? = null,
) {
    public enum class Reason {
        CANT_GET_CLIENT_ID, CANT_GET_NOTIFICATION_TOKEN, CANT_REGISTER_TOKEN,
    }
}

@Inject
internal class SendFCMTokenToAPIUseCaseImpl internal constructor(
    private val currentClientIdProvider: CurrentClientIdProvider,
    private val clientRepository: ClientRepository,
    private val notificationTokenRepository: NotificationTokenRepository,
) : SendFCMTokenUseCase {

    @Suppress("ReturnCount")
    override suspend fun invoke(): SendFCMTokenResult {
        val clientId = currentClientIdProvider().getOrElse { return failure(SendFCMTokenError.Reason.CANT_GET_CLIENT_ID, it) }
        val notificationToken = notificationTokenRepository.getNotificationToken()
            .getOrElse { return failure(SendFCMTokenError.Reason.CANT_GET_NOTIFICATION_TOKEN, it) }

        return clientRepository.registerToken(
            senderId = notificationToken.applicationId,
            client = clientId.value,
            token = notificationToken.token,
            transport = notificationToken.transport
        ).fold(
            { failure(SendFCMTokenError.Reason.CANT_REGISTER_TOKEN, it) },
            { SendFCMTokenResult.Success }
        )
    }

    private fun failure(reason: SendFCMTokenError.Reason, cause: CoreFailure) =
        SendFCMTokenResult.Failure(SendFCMTokenError(reason, cause.toString()))
}
