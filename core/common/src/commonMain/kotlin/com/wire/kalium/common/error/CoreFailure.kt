/*
 * Wire
 * Copyright (C) 2025 Wire Swiss GmbH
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

package com.wire.kalium.common.error

import com.wire.kalium.cryptography.exceptions.ProteusException
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.network.api.model.MLSErrorResponse
import com.wire.kalium.network.exceptions.KaliumException
import com.wire.kalium.network.exceptions.isMissingLegalHoldConsent
import com.wire.kalium.network.utils.obfuscateUrls
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

sealed interface CoreFailure {

    val isInvalidRequestError: Boolean
        get() = this is NetworkFailure.ServerMiscommunication
                && this.kaliumException is KaliumException.InvalidRequestError

    val hasUnreachableDomainsError: Boolean
        get() = this is NetworkFailure.FederatedBackendFailure.FailedDomains && this.domains.isNotEmpty()

    val hasConflictingDomainsError: Boolean
        get() = this is NetworkFailure.FederatedBackendFailure.ConflictingBackends && this.domains.isNotEmpty()

    val isRetryable: Boolean
        get() = when {
            this is NetworkFailure.FederatedBackendFailure.RetryableFailure -> true
            isMissingLegalHoldConsentError -> true
            else -> false
        }

    val isMissingLegalHoldConsentError: Boolean
        get() = this is NetworkFailure.ServerMiscommunication
                && this.kaliumException is KaliumException.InvalidRequestError
                && this.kaliumException.isMissingLegalHoldConsent()

    /**
     * The attempted operation requires that this client is registered.
     */
    data object MissingClientRegistration : CoreFailure

    /**
     * Represents a failure indicating that key packages are missing for user IDs.
     *
     * @property failedUserIds The set of user IDs for which key packages are missing.
     */
    data class MissingKeyPackages(
        val failedUserIds: Set<UserId>
    ) : CoreFailure

    /**
     * It's not allowed to run the application with development API enabled when
     * connecting to the production environment.
     */
    data object DevelopmentAPINotAllowedOnProduction : CoreFailure

    data class Unknown(val rootCause: Throwable?) : CoreFailure {
        override fun toString(): String = "Unknown(rootCause=${rootCause?.toClassChain()})"
    }

    abstract class FeatureFailure : CoreFailure

    /**
     * It's only allowed to insert system messages as bulk for all conversations.
     */
    data object OnlySystemMessageAllowed : FeatureFailure()

    /**
     * The sender ID of the event is invalid.
     * usually happens with events that alter a message state [ButtonActionConfirmation]
     * when the sender ID is not the same are the original message sender id
     */
    data object InvalidEventSenderID : FeatureFailure()

    /**
     * This operation is not supported by proteus conversations
     */
    data object NotSupportedByProteus : FeatureFailure()

    /**
     * The desired event was not found when fetching pending events.
     * This can happen when this client has been offline for a long period of time,
     * and the backend has deleted old events.
     *
     * This is a recoverable error, the client should:
     * - Do a full slow sync
     * - Try incremental sync again using the oldest event ID available in the backend
     * - Warn the user that some events might have been missed.
     *
     * This could also mean that the client was deleted. In this case, SlowSync will fail.
     * The client should identify this scenario through other means and logout.
     */
    data object SyncEventOrClientNotFound : FeatureFailure()

    /** No notification in the legacy stream is visible to this client (`GET /notifications/last` returned 404). */
    data object NotificationStreamEmpty : FeatureFailure()

    /**
     * No common Protocol found in order to establish a conversation between parties.
     * Could be, for example, that the desired user only supports Proteus, but we only support MLS.
     */
    sealed class NoCommonProtocolFound : FeatureFailure() {
        /**
         * SelfClient needs to update to support MLS
         */
        data object SelfNeedToUpdate : NoCommonProtocolFound()

        /**
         * Other User needs to update to support MLS
         */
        data object OtherNeedToUpdate : NoCommonProtocolFound()
    }
}

sealed class NetworkFailure : CoreFailure {
    /**
     * Failed to establish a connection with the necessary servers in order to pull/push data.
     *
     * Caused by weak – or complete lack of – internet connection:
     * - Device not connected at all
     * - Timeout due to slow connection
     * - Server is offline
     * - Unreachable due to ISP blocks
     * - _many_ others, we just can't say specifically, and we handle them all the same way
     *
     * [cause] can help to understand better what was caused and triggered this failure
     */
    class NoNetworkConnection(val cause: Throwable?) : NetworkFailure()

    class ProxyError(val cause: Throwable?) : NetworkFailure()

    /**
     * Server internal error, or we can't parse the response,
     * or anything API-related that is out of control from the user.
     * Either fix our app or our backend.
     */
    class ServerMiscommunication(val kaliumException: KaliumException) : NetworkFailure() {
        constructor(cause: Throwable) : this(KaliumException.GenericError(cause))

        val rootCause: Throwable get() = kaliumException

        override fun toString(): String {
            return obfuscateUrls("ServerMiscommunication(cause = $rootCause)")
        }

    }

    /**
     * Failure due to a federated backend context
     */
    sealed class FederatedBackendFailure : NetworkFailure() {

        /**
         * Failure due to a federated backend context that can be retried
         */
        interface RetryableFailure {
            val domains: List<String>
        }

        data class General(val label: String) : FederatedBackendFailure()
        data class FederationDenied(val label: String) : FederatedBackendFailure()
        data class FederationNotEnabled(val label: String) : FederatedBackendFailure()
        data class FederationNotImplemented(val label: String) : FederatedBackendFailure()

        data class ConflictingBackends(override val domains: List<String>) : FederatedBackendFailure(), RetryableFailure

        data class FailedDomains(override val domains: List<String> = emptyList()) : FederatedBackendFailure(), RetryableFailure

    }

    /**
     * Result of requests rejected by the distribution service (API).
     */
    @Serializable
    sealed class MlsMessageRejectedFailure : NetworkFailure() {
        @Serializable
        data object ClientMismatch : MlsMessageRejectedFailure()

        @Serializable
        data object CommitMissingReferences : MlsMessageRejectedFailure()

        @Serializable
        data object StaleMessage : MlsMessageRejectedFailure()

        @Serializable
        data object MissingGroupInfo : MlsMessageRejectedFailure()

        @Serializable
        data object InvalidLeafNodeIndex : MlsMessageRejectedFailure()

        @Serializable
        data object InvalidLeafNodeSignature : MlsMessageRejectedFailure()

        @Serializable
        data class Other(@SerialName("remoteCause") val remoteCause: MLSErrorResponse) : MlsMessageRejectedFailure()

        @Serializable
        data class GroupOutOfSync(@SerialName("missingUsers") val missingUsers: List<UserId>) : MlsMessageRejectedFailure()
    }

    /**
     * Failure due to a feature not supported by the current client/backend.
     */
    data object FeatureNotSupported : NetworkFailure()
}

class CommonizedMLSException(
    val failure: MLSFailure,
    override val cause: Throwable
) : Exception(
    "An error occurred during MLS operation: $failure",
    cause
)

sealed interface MLSFailure : CoreFailure {

    data object WrongEpoch : MLSFailure

    data object DuplicateMessage : MLSFailure

    data object BufferedFutureMessage : MLSFailure

    data object SelfCommitIgnored : MLSFailure

    data object UnmergedPendingGroup : MLSFailure

    data object ConversationAlreadyExists : MLSFailure
    data object MessageEpochTooOld : MLSFailure
    data object ConversationDoesNotSupportMLS : MLSFailure
    data object StaleProposal : MLSFailure
    data object StaleCommit : MLSFailure

    /** The pending proposals include the removal of this client, which MLS doesn't allow it to commit. */
    data object CommitRemovesSelf : MLSFailure
    data object InternalErrors : MLSFailure
    data object Disabled : MLSFailure
    data object CommitForMissingProposal : MLSFailure
    data object ConversationNotFound : MLSFailure
    data object OrphanWelcome : MLSFailure
    data object BufferedCommit : MLSFailure
    data object InvalidGroupId : MLSFailure
    data object InvalidCredentials : MLSFailure
    data class MessageRejected(val cause: NetworkFailure.MlsMessageRejectedFailure) : MLSFailure
    data class FederatedBackendConflict(val domains: List<String>) : MLSFailure

    data object TransportUnavailable : MLSFailure

    data class Other(val message: String) : MLSFailure {
        // The message is CoreCrypto's text, which can hold a URL.
        override fun toString(): String = obfuscateUrls("Other(message=$message)")
    }

    data class Generic(val rootCause: Throwable) : MLSFailure {
        override fun toString(): String = "Generic(rootCause=${rootCause.toClassChain()})"
    }
}

fun CoreFailure.wrapNetworkMlsFailureIfApplicable(): CoreFailure = if (this is NetworkFailure.MlsMessageRejectedFailure) {
    MLSFailure.MessageRejected(this)
} else this

fun CoreFailure.normalizeFederatedBackendConflict(): CoreFailure =
    if (this is MLSFailure.FederatedBackendConflict) {
        NetworkFailure.FederatedBackendFailure.ConflictingBackends(domains)
    } else {
        this
    }

interface E2EIFailure : CoreFailure {
    data object Disabled : E2EIFailure
    data object MissingDiscoveryUrl : E2EIFailure
    data class MissingMLSClient(internal val reason: CoreFailure) : E2EIFailure
    data class MissingE2EIClient(internal val reason: CoreFailure) : E2EIFailure
    data object MissingTeamSettings : E2EIFailure
    data class GettingE2EIClient(internal val reason: CoreFailure) : E2EIFailure
    data class TrustAnchors(internal val reason: CoreFailure) : E2EIFailure
    data class IntermediateCert(internal val reason: CoreFailure) : E2EIFailure
    data class CRL(internal val reason: CoreFailure) : E2EIFailure
    data class OAuthRefreshToken(internal val reason: CoreFailure) : E2EIFailure
    data class AcmeNonce(internal val reason: CoreFailure) : E2EIFailure
    data class AcmeNewAccount(internal val reason: CoreFailure) : E2EIFailure
    data class AcmeDirectories(internal val reason: CoreFailure) : E2EIFailure
    data class AcmeNewOrder(internal val reason: CoreFailure) : E2EIFailure
    data object AcmeAuthorizations : E2EIFailure
    data class OAuth(val reason: String) : E2EIFailure
    data class WireNonce(internal val reason: CoreFailure) : E2EIFailure
    data class DPoPToken(internal val reason: CoreFailure) : E2EIFailure
    data class WireAccessToken(internal val reason: CoreFailure) : E2EIFailure
    data class DPoPChallenge(internal val reason: CoreFailure) : E2EIFailure
    data class OIDCChallenge(internal val reason: CoreFailure) : E2EIFailure

    // returned as success from ChallengeResponse with status=invalid when user tries to login with different credentials
    object InvalidChallenge : E2EIFailure
    data class CheckOrderRequest(internal val reason: CoreFailure) : E2EIFailure
    data class FinalizeRequest(internal val reason: CoreFailure) : E2EIFailure
    data class RotationAndMigration(internal val reason: CoreFailure) : E2EIFailure
    data class InitMLSClient(internal val reason: CoreFailure) : E2EIFailure
    data class Certificate(internal val reason: CoreFailure) : E2EIFailure
    class Generic(internal val exception: Exception) : E2EIFailure {
        val rootCause: Throwable get() = exception
    }
}

class ProteusFailure(val proteusException: ProteusException) : CoreFailure {

    val rootCause: Throwable get() = proteusException
}

sealed class EncryptionFailure : CoreFailure.FeatureFailure() {
    data object GenericEncryptionError : EncryptionFailure()
    data object GenericDecryptionError : EncryptionFailure()
    data object WrongAssetHash : EncryptionFailure()
}

sealed class StorageFailure : CoreFailure {
    data object DataNotFound : StorageFailure()
    data class Generic(val rootCause: Throwable) : StorageFailure() {
        override fun toString(): String {
            return "Generic(rootCause = ${rootCause.toLogString()})"
        }
    }
}
