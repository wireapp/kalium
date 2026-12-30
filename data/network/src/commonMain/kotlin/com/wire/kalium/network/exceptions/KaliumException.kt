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

@file:Suppress("TooManyFunctions")

package com.wire.kalium.network.exceptions

import com.wire.kalium.logger.toLogId
import com.wire.kalium.network.NetworkState
import com.wire.kalium.network.api.authenticated.message.QualifiedSendMessageResponse
import com.wire.kalium.network.api.authenticated.message.QualifiedUserIdToClientMap
import com.wire.kalium.network.api.authenticated.message.SendMessageResponse
import com.wire.kalium.network.api.model.AdminlessConversationErrorResponse
import com.wire.kalium.network.api.model.FederationErrorResponse
import com.wire.kalium.network.api.model.GenericAPIErrorResponse
import com.wire.kalium.network.api.model.MLSErrorResponse
import com.wire.kalium.network.exceptions.NetworkErrorLabel.ACCESS_DENIED
import com.wire.kalium.network.exceptions.NetworkErrorLabel.ACCOUNT_PENDING_ACTIVATION
import com.wire.kalium.network.exceptions.NetworkErrorLabel.ACCOUNT_SUSPENDED
import com.wire.kalium.network.exceptions.NetworkErrorLabel.BAD_CONNECTION_UPDATE
import com.wire.kalium.network.exceptions.NetworkErrorLabel.BAD_REQUEST
import com.wire.kalium.network.exceptions.NetworkErrorLabel.BLACKLISTED_EMAIL
import com.wire.kalium.network.exceptions.NetworkErrorLabel.DOMAIN_BLOCKED_FOR_REGISTRATION
import com.wire.kalium.network.exceptions.NetworkErrorLabel.ENTERPRISE_SERVICE_NOT_ENABLED
import com.wire.kalium.network.exceptions.NetworkErrorLabel.GUEST_LINKS_DISABLED
import com.wire.kalium.network.exceptions.NetworkErrorLabel.HANDLE_EXISTS
import com.wire.kalium.network.exceptions.NetworkErrorLabel.INVALID_CODE
import com.wire.kalium.network.exceptions.NetworkErrorLabel.INVALID_CREDENTIALS
import com.wire.kalium.network.exceptions.NetworkErrorLabel.INVALID_EMAIL
import com.wire.kalium.network.exceptions.NetworkErrorLabel.INVALID_HANDLE
import com.wire.kalium.network.exceptions.NetworkErrorLabel.KEY_EXISTS
import com.wire.kalium.network.exceptions.NetworkErrorLabel.MEETING_NOT_FOUND
import com.wire.kalium.network.exceptions.NetworkErrorLabel.MISSING_AUTH
import com.wire.kalium.network.exceptions.NetworkErrorLabel.MISSING_LEGALHOLD_CONSENT
import com.wire.kalium.network.exceptions.NetworkErrorLabel.MLS_STALE_MESSAGE
import com.wire.kalium.network.exceptions.NetworkErrorLabel.NOT_FOUND
import com.wire.kalium.network.exceptions.NetworkErrorLabel.NOT_TEAM_MEMBER
import com.wire.kalium.network.exceptions.NetworkErrorLabel.NO_CONVERSATION
import com.wire.kalium.network.exceptions.NetworkErrorLabel.NO_CONVERSATION_CODE
import com.wire.kalium.network.exceptions.NetworkErrorLabel.NO_TEAM
import com.wire.kalium.network.exceptions.NetworkErrorLabel.OPERATION_DENIED
import com.wire.kalium.network.exceptions.NetworkErrorLabel.TOO_MANY_CLIENTS
import com.wire.kalium.network.exceptions.NetworkErrorLabel.TOO_MANY_MEMBERS
import com.wire.kalium.network.exceptions.NetworkErrorLabel.UNKNOWN_CLIENT
import com.wire.kalium.network.exceptions.NetworkErrorLabel.USER_CREATION_RESTRICTED
import com.wire.kalium.network.exceptions.NetworkErrorLabel.WRONG_CONVERSATION_PASSWORD
import com.wire.kalium.network.utils.obfuscateUrls
import io.ktor.http.HttpStatusCode

sealed class KaliumException : Exception() {

    data class NoNetwork(val networkState: NetworkState = NetworkState.NotConnected) : KaliumException()

    data class Unauthorized(val errorCode: Int) : KaliumException()

    /**
     * http error 300 .. 399
     */
    data class RedirectError(val errorResponse: GenericAPIErrorResponse) : KaliumException()

    /**
     * http error 400 .. 499
     */
    data class InvalidRequestError(
        val errorResponse: GenericAPIErrorResponse,
        /** Server-provided Retry-After delay in seconds; null when absent or invalid. */
        val retryAfterSeconds: Int? = null,
    ) : KaliumException()

    /**
     * http error 500 .. 599
     */
    data class ServerError(val errorResponse: GenericAPIErrorResponse) : KaliumException()

    /**
     * Generic errors e.g. Serialization errors
     */
    data class GenericError(override val cause: Throwable) : KaliumException() {
        // The cause of a failed request can hold its full URL.
        override fun toString(): String = obfuscateUrls("GenericError(cause=$cause)")
    }

    sealed class FeatureError : KaliumException()
}

sealed class SendMessageError : KaliumException.FeatureError() {
    class MissingDeviceError(val errorBody: SendMessageResponse.MissingDevicesResponse) : SendMessageError()
}

data class ProteusClientsChangedError(
    val errorBody: QualifiedSendMessageResponse.MissingDevicesResponse
) : KaliumException.FeatureError() {
    override fun toString(): String = with(errorBody) {
        "ProteusClientsChangedError(missing=${missing.toLogString()}, redundant=${redundant.toLogString()}, " +
                "deleted=${deleted.toLogString()}, failedToConfirm=${failedToConfirmClients?.toLogString()})"
    }
}

private fun QualifiedUserIdToClientMap.toLogString(): String =
    flatMap { (domain, users) ->
        users.map { (user, clients) -> "${user.toLogId()}@$domain=${clients.map { it.toLogId() }}" }
    }.joinToString(prefix = "{", postfix = "}")

data class APINotSupported(
    val errorBody: String
) : KaliumException.FeatureError()

data class MLSError(
    val errorBody: MLSErrorResponse
) : KaliumException.FeatureError()

data class FederationError(val errorResponse: FederationErrorResponse) : KaliumException.FeatureError()

data class AdminlessConversationError(
    val errorResponse: AdminlessConversationErrorResponse
) : KaliumException.FeatureError()

fun KaliumException.InvalidRequestError.isInvalidCredentials(): Boolean {
    return errorResponse.label == INVALID_CREDENTIALS
}

fun KaliumException.InvalidRequestError.isUnknownClient(): Boolean {
    return errorResponse.label == UNKNOWN_CLIENT
}

fun KaliumException.InvalidRequestError.isTooManyClients(): Boolean {
    return errorResponse.label == TOO_MANY_CLIENTS
}

fun KaliumException.InvalidRequestError.isMissingAuth(): Boolean {
    return errorResponse.label == MISSING_AUTH
}

fun KaliumException.InvalidRequestError.isBadRequest(): Boolean {
    return errorResponse.label == BAD_REQUEST
}

fun KaliumException.InvalidRequestError.isNotFound(): Boolean {
    return errorResponse.code == HttpStatusCode.NotFound.value
}

fun KaliumException.InvalidRequestError.isNotFoundLabel(): Boolean {
    return errorResponse.label == NOT_FOUND
}

fun KaliumException.InvalidRequestError.isDomainBlockedForRegistration(): Boolean {
    return errorResponse.label == DOMAIN_BLOCKED_FOR_REGISTRATION
}

fun KaliumException.InvalidRequestError.isKeyExists(): Boolean {
    return errorResponse.label == KEY_EXISTS
}

fun KaliumException.InvalidRequestError.isBlackListedEmail(): Boolean {
    return errorResponse.label == BLACKLISTED_EMAIL
}

fun KaliumException.InvalidRequestError.isInvalidEmail(): Boolean {
    return errorResponse.label == INVALID_EMAIL
}

fun KaliumException.InvalidRequestError.isInvalidHandle(): Boolean {
    return errorResponse.label == INVALID_HANDLE
}

fun KaliumException.InvalidRequestError.isTooManyRequests(): Boolean {
    return errorResponse.code == HttpStatusCode.TooManyRequests.value || errorResponse.code == HTTP_STATUS_NGINZ_TOO_MANY_REQUESTS
}

/** The server did not apply the request and a later retry can succeed: a 5xx, or rate limiting. */
fun KaliumException.isRetryableServerResponse(): Boolean =
    this is KaliumException.ServerError || (this is KaliumException.InvalidRequestError && isTooManyRequests())

fun KaliumException.InvalidRequestError.isHandleExists(): Boolean {
    return errorResponse.label == HANDLE_EXISTS
}

fun KaliumException.InvalidRequestError.isInvalidCode(): Boolean {
    return errorResponse.label == INVALID_CODE
}

fun KaliumException.InvalidRequestError.isUserCreationRestricted(): Boolean {
    return errorResponse.label == USER_CREATION_RESTRICTED
}

fun KaliumException.InvalidRequestError.isTooManyMembers(): Boolean {
    return errorResponse.label == TOO_MANY_MEMBERS
}

fun KaliumException.InvalidRequestError.isNoTeam(): Boolean {
    return errorResponse.label == NO_TEAM
}

fun KaliumException.InvalidRequestError.isOperationDenied(): Boolean {
    return errorResponse.label == OPERATION_DENIED
}

fun KaliumException.InvalidRequestError.isNotTeamMember(): Boolean {
    return errorResponse.label == NOT_TEAM_MEMBER
}

fun KaliumException.InvalidRequestError.isConversationNotFound(): Boolean {
    return errorResponse.label == NO_CONVERSATION
}

fun KaliumException.InvalidRequestError.isConversationHasNoCode(): Boolean {
    return errorResponse.label == NO_CONVERSATION_CODE
}

fun KaliumException.InvalidRequestError.isGuestLinkDisabled(): Boolean {
    return errorResponse.label == GUEST_LINKS_DISABLED
}

fun KaliumException.InvalidRequestError.isAccessDenied(): Boolean {
    return errorResponse.label == ACCESS_DENIED
}

fun KaliumException.InvalidRequestError.isWrongConversationPassword(): Boolean {
    return (errorResponse.label == WRONG_CONVERSATION_PASSWORD) ||
            (errorResponse.label == BAD_REQUEST && errorResponse.message.contains("password"))
}

fun KaliumException.InvalidRequestError.isBadConnectionStatusUpdate(): Boolean {
    return errorResponse.label == BAD_CONNECTION_UPDATE
}

val KaliumException.InvalidRequestError.authenticationCodeFailure: AuthenticationCodeFailure?
    get() = AuthenticationCodeFailure.entries.firstOrNull {
        errorResponse.label == it.responseLabel
    }

fun KaliumException.InvalidRequestError.isMlsStaleMessage(): Boolean = errorResponse.label == MLS_STALE_MESSAGE
fun KaliumException.InvalidRequestError.isMissingLegalHoldConsent(): Boolean = errorResponse.label == MISSING_LEGALHOLD_CONSENT
fun KaliumException.InvalidRequestError.isAccountSuspended(): Boolean = errorResponse.label == ACCOUNT_SUSPENDED
fun KaliumException.InvalidRequestError.isAccountPendingActivation(): Boolean = errorResponse.label == ACCOUNT_PENDING_ACTIVATION

fun KaliumException.ServerError.isEnterpriseServiceNotEnabled(): Boolean =
    errorResponse.code == HttpStatusCode.ServiceUnavailable.value && errorResponse.label == ENTERPRISE_SERVICE_NOT_ENABLED

fun KaliumException.InvalidRequestError.isMeetingNotFound(): Boolean =
    errorResponse.code == HttpStatusCode.NotFound.value && errorResponse.label == MEETING_NOT_FOUND

private const val HTTP_STATUS_NGINZ_TOO_MANY_REQUESTS = 420

fun KaliumException.InvalidRequestError.isWrongMeetingPassword(): Boolean = when (errorResponse.code) {
    HttpStatusCode.Forbidden.value -> errorResponse.label == NetworkErrorLabel.WRONG_MEETING_PASSWORD
    HttpStatusCode.BadRequest.value -> errorResponse.message.contains("Invalid password")
    else -> false
}

fun KaliumException.InvalidRequestError.isInvitationLinkFeatureUnavailable(): Boolean =
    errorResponse.code == HttpStatusCode.Forbidden.value && errorResponse.label == NetworkErrorLabel.INVITATION_LINK_FEATURE_UNAVAILABLE
