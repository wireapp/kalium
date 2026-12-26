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

package com.wire.kalium.logic.data.conversation

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.E2EIFailure
import com.wire.kalium.common.error.MLSFailure
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.error.wrapApiRequest
import com.wire.kalium.common.error.wrapMLSRequest
import com.wire.kalium.common.error.wrapStorageRequest
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.Either.Left
import com.wire.kalium.common.functional.Either.Right
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.flatMapLeft
import com.wire.kalium.common.functional.flatten
import com.wire.kalium.common.functional.fold
import com.wire.kalium.common.functional.left
import com.wire.kalium.common.functional.map
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.common.functional.right
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.cryptography.CryptoCredentialRef
import com.wire.kalium.cryptography.CryptoQualifiedClientId
import com.wire.kalium.cryptography.MLSClient
import com.wire.kalium.cryptography.MlsCoreCryptoContext
import com.wire.kalium.cryptography.WireIdentity
import com.wire.kalium.logic.data.client.toDao
import com.wire.kalium.logic.data.client.toModel
import com.wire.kalium.logic.data.conversation.mls.KeyPackageClaimResult
import com.wire.kalium.logic.data.conversation.mls.MLSAdditionResult
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.GroupID
import com.wire.kalium.logic.data.id.IdMapper
import com.wire.kalium.logic.data.id.QualifiedClientID
import com.wire.kalium.logic.data.id.toApi
import com.wire.kalium.logic.data.id.toCrypto
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.id.toModel
import com.wire.kalium.logic.data.keypackage.KeyPackageLimitsProvider
import com.wire.kalium.logic.data.keypackage.KeyPackageRepository
import com.wire.kalium.logic.data.mls.CipherSuite
import com.wire.kalium.logic.data.mls.MLSMemberAdder
import com.wire.kalium.logic.data.mls.MLSPublicKeys
import com.wire.kalium.logic.data.mlspublickeys.MLSPublicKeysRepository
import com.wire.kalium.logic.data.mlspublickeys.getRemovalKey
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.di.MapperProvider
import com.wire.kalium.logic.di.account.AccountScope
import com.wire.kalium.logic.di.account.SelfUserId
import com.wire.kalium.network.api.base.authenticated.client.ClientApi
import com.wire.kalium.persistence.dao.conversation.ConversationDAO
import com.wire.kalium.persistence.dao.conversation.ConversationEntity
import com.wire.kalium.util.DateTimeUtil
import com.wire.kalium.util.KaliumDispatcher
import com.wire.kalium.util.KaliumDispatcherImpl
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.io.encoding.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

internal data class PreparedX509KeyPackages(
    val keyPackages: List<ByteArray>,
    val cipherSuite: CipherSuite
) {
    override fun equals(other: Any?): Boolean =
        other is PreparedX509KeyPackages &&
                cipherSuite == other.cipherSuite &&
                keyPackages.size == other.keyPackages.size &&
                keyPackages.zip(other.keyPackages).all { (left, right) -> left.contentEquals(right) }

    override fun hashCode(): Int = keyPackages.fold(cipherSuite.hashCode()) { result, keyPackage ->
        31 * result + keyPackage.contentHashCode()
    }
}

@Suppress("TooManyFunctions", "LongParameterList")
internal interface MLSConversationRepository : MLSMemberAdder {
    suspend fun decryptMessage(
        mlsContext: MlsCoreCryptoContext,
        message: ByteArray,
        groupID: GroupID
    ): Either<CoreFailure, List<DecryptedMessageBundle>>

    suspend fun encryptMessage(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        content: ByteArray
    ): Either<CoreFailure, ByteArray>

    suspend fun encryptTransientMessage(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        content: ByteArray
    ): Either<CoreFailure, ByteArray>

    suspend fun encryptTargetedMessage(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        recipient: CryptoQualifiedClientId,
        content: ByteArray,
        transient: Boolean
    ): Either<CoreFailure, ByteArray>

    /**
     * Establishes an MLS (Messaging Layer Security) group with the specified group ID and members.
     *
     * Allows partial addition of members through the [allowSkippingUsersWithoutKeyPackages] parameter.
     * If this parameter is set to true, users without key packages will be ignored and the rest will be added to the group.
     *
     * @param groupID The ID of the group to be established. Must be of type [GroupID].
     * @param members The list of user IDs (of type [UserId]) to be added as members to the group.
     * @param allowSkippingUsersWithoutKeyPackages Flag indicating whether to allow a partial member list in case of some users
     * not having key packages available. Default value is false. If false, will return [Either.Left] containing
     * [CoreFailure.MissingKeyPackages] for the missing users.
     * @return An instance of [Either] indicating the result of the operation. It can be either [Either.Right] if the
     *         group was successfully established, or [Either.Left] if an error occurred. If successful, returns [Unit].
     *         Possible types of [Either.Left] are defined in the sealed interface [CoreFailure].
     */
    suspend fun establishMLSGroup(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        members: List<UserId>,
        publicKeys: MLSPublicKeys? = null,
        allowSkippingUsersWithoutKeyPackages: Boolean = false
    ): Either<CoreFailure, MLSAdditionResult>

    suspend fun establishMLSSubConversationGroup(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        parentId: ConversationId
    ): Either<CoreFailure, Unit>

    suspend fun hasEstablishedMLSGroup(mlsContext: MlsCoreCryptoContext, groupID: GroupID): Either<MLSFailure, Boolean>

    /**
     * Whether the external sender of [groupID], a group hosted on the self backend, is not the self backend's removal
     * key, so every proposal the backend sends to the group fails its signature check.
     */
    suspend fun hasWrongExternalSender(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        cipherSuite: CipherSuite
    ): Either<CoreFailure, Boolean>

    suspend fun getLocalGroupEpoch(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID
    ): Either<CoreFailure, ULong>

    suspend fun removeMembersFromMLSGroup(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        userIdList: List<UserId>
    ): Either<CoreFailure, Unit>

    suspend fun removeClientsFromMLSGroup(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        clientIdList: List<QualifiedClientID>
    ): Either<CoreFailure, Unit>

    suspend fun leaveGroup(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID
    ): Either<CoreFailure, Unit>

    suspend fun joinGroupByExternalCommit(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        groupInfo: ByteArray
    ): Either<CoreFailure, Unit>

    /**
     * Determines whether the known group epoch is stale (outdated), when compared to the provided epoch.
     *
     * @param mlsContext The MLS (Messaging Layer Security) core crypto context.
     * @param groupID The ID of the group being evaluated.
     * @param currentRemoteEpoch The current epoch of the group to compare against.
     * @return An instance of [Either]. Returns [Either.Right] containing `true` if the provided epoch
     *         is outdated, or `false` otherwise. Returns [Either.Left] containing [CoreFailure] if any error occurs.
     */
    suspend fun isLocalGroupEpochStale(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        currentRemoteEpoch: ULong
    ): Either<CoreFailure, Boolean>

    suspend fun getMLSGroupsRequiringKeyingMaterialUpdate(threshold: Duration): Either<CoreFailure, List<GroupID>>
    suspend fun updateKeyingMaterial(mlsContext: MlsCoreCryptoContext, groupID: GroupID): Either<CoreFailure, Unit>
    suspend fun commitPendingProposals(mlsContext: MlsCoreCryptoContext, groupID: GroupID): Either<CoreFailure, Unit>
    suspend fun setProposalTimer(timer: ProposalTimer, inMemory: Boolean = false)
    suspend fun clearProposalTimer(groupID: GroupID)
    fun observeProposalTimers(): Flow<ProposalTimer>

    /** Migrate [groupID] when it still uses another credential. */
    suspend fun migrateConversationCredential(
        mlsContext: MlsCoreCryptoContext,
        credentialRef: CryptoCredentialRef,
        groupID: GroupID
    )

    /** Generate a replacement set of key packages for an installed credential. */
    suspend fun prepareX509KeyPackages(
        mlsContext: MlsCoreCryptoContext,
        credentialRef: CryptoCredentialRef
    ): PreparedX509KeyPackages

    /** Replace backend key packages. This must run outside a Core Crypto transaction. */
    suspend fun replaceX509KeyPackages(
        clientId: ClientId,
        preparedKeyPackages: PreparedX509KeyPackages
    ): Either<E2EIFailure, Unit>

    suspend fun getClientIdentity(
        mlsContext: MlsCoreCryptoContext,
        clientId: ClientId
    ): Either<CoreFailure, WireIdentity?>

    suspend fun getUserIdentity(
        mlsContext: MlsCoreCryptoContext,
        userId: UserId
    ): Either<CoreFailure, List<WireIdentity>>

    suspend fun getMembersIdentities(
        mlsClient: MLSClient,
        conversationId: ConversationId,
        userIds: List<UserId>
    ): Either<CoreFailure, Map<UserId, List<WireIdentity>>>

    suspend fun updateGroupIdAndState(
        conversationId: ConversationId,
        newGroupId: GroupID,
        newEpoch: Long,
        groupState: ConversationEntity.GroupState = ConversationEntity.GroupState.PENDING_JOIN
    ): Either<CoreFailure, Unit>
}

private sealed interface CommitStrategy {
    data object Retry : CommitStrategy
    data object Abort : CommitStrategy
    data class AddMissingUsers(val users: List<UserId>) : CommitStrategy
}

private fun CoreFailure.getStrategy(
    remainingAttempts: Int,
    retryOnClientMismatch: Boolean = true,
    retryOnStaleMessage: Boolean = true,
    retryOnGroupOutOfSync: Boolean = true,
): CommitStrategy {
    return if (this is MLSFailure.MessageRejected && remainingAttempts > 0) {
        when (val cause = this.cause) {
            NetworkFailure.MlsMessageRejectedFailure.ClientMismatch -> if (retryOnClientMismatch) {
                CommitStrategy.Retry
            } else {
                CommitStrategy.Abort
            }

            NetworkFailure.MlsMessageRejectedFailure.CommitMissingReferences -> CommitStrategy.Retry
            NetworkFailure.MlsMessageRejectedFailure.StaleMessage -> if (retryOnStaleMessage) {
                CommitStrategy.Retry
            } else {
                CommitStrategy.Abort
            }

            NetworkFailure.MlsMessageRejectedFailure.InvalidLeafNodeIndex,
            NetworkFailure.MlsMessageRejectedFailure.InvalidLeafNodeSignature -> CommitStrategy.Abort

            is NetworkFailure.MlsMessageRejectedFailure.GroupOutOfSync -> if (retryOnGroupOutOfSync) {
                CommitStrategy.AddMissingUsers(cause.missingUsers)
            } else { CommitStrategy.Abort }
            NetworkFailure.MlsMessageRejectedFailure.MissingGroupInfo,
            is NetworkFailure.MlsMessageRejectedFailure.Other -> CommitStrategy.Abort
        }
    } else {
        CommitStrategy.Abort
    }
}

// TODO: refactor this repository as it's doing too much.
// A Repository should be a dummy class that get and set some values
@Suppress("TooManyFunctions", "LongParameterList", "LargeClass")
@Inject
@SingleIn(AccountScope::class)
internal class MLSConversationDataSource(
    @SelfUserId private val selfUserId: UserId,
    private val keyPackageRepository: KeyPackageRepository,
    private val conversationDAO: ConversationDAO,
    private val clientApi: ClientApi,
    private val mlsPublicKeysRepository: MLSPublicKeysRepository,
    private val keyPackageLimitsProvider: KeyPackageLimitsProvider,
    private val idMapper: IdMapper = MapperProvider.idMapper(),
    private val conversationMapper: ConversationMapper = MapperProvider.conversationMapper(selfUserId),
    private val dispatchers: KaliumDispatcher = KaliumDispatcherImpl
) : MLSConversationRepository {

    private val mutex = Mutex()
    private val proposalTimersFlow = MutableSharedFlow<ProposalTimer>()

    private val logger = kaliumLogger.withTextTag("MLSConversationDataSource")

    /**
     * Performs a work using the Mutex lock returning its result, exactly like the regular withLock function.
     * However, this will monitor the work and log warnings using the provided [workIdentifier]
     * every 10 seconds, while the work isn't completed.
     */
    @Suppress("MagicNumber")
    private suspend fun <T> Mutex.withLock(workIdentifier: String, block: suspend () -> T): T = coroutineScope {
        val asyncLockWork = async {
            withLock {
                block()
            }
        }
        val startInstant = Clock.System.now()
        val waitJob = launch(dispatchers.default) {
            while (asyncLockWork.isActive) {
                delay(10.seconds)
                if (asyncLockWork.isActive) {
                    val currentInstant = Clock.System.now()
                    val elapsedTime = currentInstant.minus(startInstant)
                    logger.w("Waiting for Mutex work '$workIdentifier' to complete for a long time! Elapsed time: $elapsedTime.")
                }
            }
        }
        asyncLockWork.invokeOnCompletion {
            waitJob.cancel()
        }
        asyncLockWork.await()
    }

    override suspend fun decryptMessage(
        mlsContext: MlsCoreCryptoContext,
        message: ByteArray,
        groupID: GroupID
    ): Either<CoreFailure, List<DecryptedMessageBundle>> = decryptMLSMessage(mlsContext, message, groupID, idMapper)

    override suspend fun encryptMessage(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        content: ByteArray
    ): Either<CoreFailure, ByteArray> {
        logger.d("Encrypting message for group ${groupID.toLogString()}")
        return wrapMLSRequest {
            mlsContext.encryptMessage(idMapper.toCryptoModel(groupID), content)
        }
    }

    override suspend fun encryptTransientMessage(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        content: ByteArray
    ): Either<CoreFailure, ByteArray> {
        logger.d("Encrypting transient message for group ${groupID.toLogString()}")
        return wrapMLSRequest {
            mlsContext.encryptTransientMessage(idMapper.toCryptoModel(groupID), content)
        }
    }

    override suspend fun encryptTargetedMessage(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        recipient: CryptoQualifiedClientId,
        content: ByteArray,
        transient: Boolean
    ): Either<CoreFailure, ByteArray> {
        logger.d("Encrypting targeted message (transient = $transient) for group ${groupID.toLogString()}")
        return wrapMLSRequest {
            mlsContext.encryptTargetedMessage(idMapper.toCryptoModel(groupID), recipient, content, transient)
        }
    }

    override suspend fun hasEstablishedMLSGroup(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID
    ): Either<MLSFailure, Boolean> = wrapMLSRequest {
        mlsContext.conversationExists(idMapper.toCryptoModel(groupID))
    }

    override suspend fun hasWrongExternalSender(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        cipherSuite: CipherSuite
    ): Either<CoreFailure, Boolean> = wrapMLSRequest {
        mlsContext.getExternalSenders(idMapper.toCryptoModel(groupID)).value
    }.flatMap { externalSender ->
        selfBackendRemovalKeys(cipherSuite).map { selfBackendKeys -> selfBackendKeys.none { it.contentEquals(externalSender) } }
    }

    // Fetched, because the keys cached for the session may be the ones that were replaced. This also refreshes the cache
    // that a following reset establishes the group with.
    // The stored cipher suite stays unknown when another client established the group (e.g. after a reset) until the
    // conversation is fetched again, so it is compared with all the self backend's removal keys.
    private suspend fun selfBackendRemovalKeys(cipherSuite: CipherSuite): Either<CoreFailure, List<ByteArray>> =
        mlsPublicKeysRepository.fetchKeys().flatMap { keys ->
            if (cipherSuite is CipherSuite.UNKNOWN) {
                keys.removal.orEmpty().values.map { Base64.decode(it) }.right()
            } else {
                keys.getRemovalKey(cipherSuite).map { listOf(it) }
            }
        }

    override suspend fun getLocalGroupEpoch(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID
    ): Either<CoreFailure, ULong> = wrapMLSRequest {
        mlsContext.conversationEpoch(idMapper.toCryptoModel(groupID))
    }

    override suspend fun joinGroupByExternalCommit(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        groupInfo: ByteArray
    ): Either<CoreFailure, Unit> = wrapMLSRequest {
        logger.d("Joining group ${groupID.toLogString()} by external commit")
        mlsContext.joinByExternalCommit(groupInfo)
    }.flatMap {
        wrapMLSRequest {
            mlsContext.conversationEpoch(idMapper.toCryptoModel(groupID))
        }
    }.flatMap { localEpoch ->
        wrapStorageRequest {
            val localGroupId = idMapper.toCryptoModel(groupID)
            val existingConversation = conversationDAO.getConversationByGroupID(localGroupId)
            if (existingConversation != null) {
                conversationDAO.updateMLSGroupIdAndState(
                    existingConversation.id,
                    localGroupId,
                    localEpoch.toLong(),
                    ConversationEntity.GroupState.ESTABLISHED
                )
            } else {
                conversationDAO.updateConversationGroupState(
                    ConversationEntity.GroupState.ESTABLISHED,
                    localGroupId
                )
            }
        }
    }.map { }

    override suspend fun isLocalGroupEpochStale(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        currentRemoteEpoch: ULong
    ): Either<CoreFailure, Boolean> = wrapMLSRequest {
        mlsContext.conversationEpoch(idMapper.toCryptoModel(groupID)) < currentRemoteEpoch
    }

    override suspend fun getMLSGroupsRequiringKeyingMaterialUpdate(threshold: Duration): Either<CoreFailure, List<GroupID>> =
        wrapStorageRequest {
            conversationDAO.getConversationsByKeyingMaterialUpdate(threshold).map(idMapper::fromGroupIDEntity)
        }

    override suspend fun updateKeyingMaterial(mlsContext: MlsCoreCryptoContext, groupID: GroupID): Either<CoreFailure, Unit> {
        logger.d("Updating keying material for group ${groupID.toLogString()}")
        return mutex.withLock {
            produceAndSendCommitWithRetryAndResult(mlsContext, groupID) {
                wrapMLSRequest {
                    mlsContext.updateKeyingMaterial(idMapper.toCryptoModel(groupID))
                }.flatMap {
                    wrapStorageRequest {
                        conversationDAO.updateKeyingMaterial(
                            idMapper.toCryptoModel(groupID),
                            DateTimeUtil.currentInstant()
                        )
                    }
                }
            }
        }
    }

    override suspend fun commitPendingProposals(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID
    ): Either<CoreFailure, Unit> {
        return commitPendingMLSProposals(mlsContext, groupID, conversationDAO)
    }

    override suspend fun setProposalTimer(timer: ProposalTimer, inMemory: Boolean) {
        if (inMemory) {
            proposalTimersFlow.emit(timer)
        } else {
            conversationDAO.setProposalTimer(conversationMapper.toDAOProposalTimer(timer))
        }
    }

    override suspend fun clearProposalTimer(groupID: GroupID) {
        conversationDAO.clearProposalTimer(idMapper.toCryptoModel(groupID))
    }

    override fun observeProposalTimers(): Flow<ProposalTimer> =
        merge(
            proposalTimersFlow,
            conversationDAO.getProposalTimers().map { it.map(conversationMapper::fromDaoModel) }.flatten()
        )

    override suspend fun addMemberToMLSGroup(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        userIdList: List<UserId>,
        cipherSuite: CipherSuite,
        allowPartialMemberList: Boolean,
    ): Either<CoreFailure, MLSAdditionResult> =
        internalAddMemberToMLSGroup(
            mlsContext = mlsContext,
            groupID = groupID,
            userIdList = userIdList,
            retryOnStaleMessage = true,
            retryOnMissingUsers = true,
            allowPartialMemberList = allowPartialMemberList,
            cipherSuite = cipherSuite
        )

    private suspend fun internalAddMemberToMLSGroup(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        userIdList: List<UserId>,
        retryOnStaleMessage: Boolean,
        retryOnMissingUsers: Boolean,
        cipherSuite: CipherSuite,
        allowPartialMemberList: Boolean = false,
    ): Either<CoreFailure, MLSAdditionResult> = commitPendingProposals(mlsContext, groupID).flatMap {
        logger.d("adding ${userIdList.count()} users to MLS group ${groupID.toLogString()}")
        produceAndSendCommitWithRetryAndResult(
            mlsContext = mlsContext,
            groupID = groupID,
            retryOnStaleMessage = retryOnStaleMessage,
            retryOnMissingUsers = retryOnMissingUsers
        ) {
            claimKeyPackages(userIdList, cipherSuite, allowPartialMemberList).flatMap { result ->
                when {
                    result.usersWithoutKeyPackages.isNotEmpty() && !allowPartialMemberList -> {
                        logger.d(
                            "add members to MLS Group: failed " +
                                    "${result.usersWithoutKeyPackages.count()} user(s) missing KeyPackages"
                        )
                        Either.Left(CoreFailure.MissingKeyPackages(result.usersWithoutKeyPackages))
                    }
                    result.usersWithUnreachableBackend.isNotEmpty() && !allowPartialMemberList -> {
                        val domains = result.usersWithUnreachableBackend.map { it.domain }.distinct()
                        logger.d(
                            "add members to MLS Group: failed " +
                                    "${result.usersWithUnreachableBackend.count()} user(s) on unreachable backend(s): $domains"
                        )
                        Either.Left(NetworkFailure.FederatedBackendFailure.FailedDomains(domains))
                    }
                    else -> {
                        logger.d("add members to MLS Group: claiming KeyPackages succeed")
                        Either.Right(result)
                    }
                }
            }.flatMap { result ->
                val keyPackages = result.successfullyFetchedKeyPackages
                val clientKeyPackageList = keyPackages.map { Base64.decode(it.keyPackage) }
                wrapMLSRequest {
                    if (clientKeyPackageList.isEmpty()) {
                        // We are creating a group with only our self client which technically
                        // doesn't need be added with a commit, but our backend API requires one,
                        // so we create a commit by updating our key material.
                        logger.d("add members to MLS Group: updating keying material for self client")
                        mlsContext.updateKeyingMaterial(idMapper.toCryptoModel(groupID))
                        null
                    } else {
                        logger.d("add members to MLS Group: executing for groupID ${groupID.toLogString()}")
                        mlsContext.addMember(idMapper.toCryptoModel(groupID), clientKeyPackageList)
                    }
                }.map {
                    MLSAdditionResult(
                        successfullyAddedUsers = result.successfullyFetchedKeyPackages
                            .map { user -> UserId(user.userId, user.domain) }.toSet(),
                        usersWithoutKeyPackages = result.usersWithoutKeyPackages,
                        usersWithUnreachableBackend = result.usersWithUnreachableBackend
                    )
                }
            }
        }
    }

    /**
     * Claiming for the self user also takes key packages from its other clients. When every user must be added, a
     * missing user fails the add, so claim the others first and the self user only once they all succeeded.
     */
    private suspend fun claimKeyPackages(
        userIdList: List<UserId>,
        cipherSuite: CipherSuite,
        allowPartialMemberList: Boolean,
    ): Either<CoreFailure, KeyPackageClaimResult> {
        val others = userIdList.filter { it != selfUserId }
        if (allowPartialMemberList || others.isEmpty() || others.size == userIdList.size) {
            return keyPackageRepository.claimKeyPackages(userIdList, cipherSuite)
        }
        return keyPackageRepository.claimKeyPackages(others, cipherSuite).flatMap { othersResult ->
            if (othersResult.usersWithoutKeyPackages.isNotEmpty() || othersResult.usersWithUnreachableBackend.isNotEmpty()) {
                Either.Right(othersResult)
            } else {
                keyPackageRepository.claimKeyPackages(listOf(selfUserId), cipherSuite).map { selfResult ->
                    selfResult.copy(
                        successfullyFetchedKeyPackages = othersResult.successfullyFetchedKeyPackages +
                            selfResult.successfullyFetchedKeyPackages
                    )
                }
            }
        }
    }

    override suspend fun removeMembersFromMLSGroup(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        userIdList: List<UserId>
    ): Either<CoreFailure, Unit> {
        logger.d("Removing ${userIdList.count()} users from MLS group ${groupID.toLogString()}")
        return mutex.withLock {
            commitPendingProposals(mlsContext, groupID).flatMap {
                produceAndSendCommitWithRetryAndResult(mlsContext, groupID) {
                    wrapApiRequest { clientApi.listClientsOfUsers(userIdList.map { it.toApi() }) }.map { userClientsList ->
                        val usersCryptoQualifiedClientIDs = userClientsList.flatMap { userClients ->
                            userClients.value.map { userClient ->
                                CryptoQualifiedClientId(
                                    userClient.id,
                                    idMapper.toCryptoQualifiedIDId(userClients.key.toModel())
                                )
                            }
                        }
                        return@produceAndSendCommitWithRetryAndResult wrapMLSRequest {
                            removeMember(idMapper.toCryptoModel(groupID), usersCryptoQualifiedClientIDs)
                        }
                    }
                }
            }
        }
    }

    override suspend fun removeClientsFromMLSGroup(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        clientIdList: List<QualifiedClientID>
    ): Either<CoreFailure, Unit> {
        logger.d("Attempt to remove ${clientIdList.count()} clients from MLS group ${groupID.toLogString()}")
        return mutex.withLock {
            commitPendingProposals(mlsContext, groupID).flatMap {
                produceAndSendCommitWithRetryAndResult(mlsContext, groupID, retryOnClientMismatch = false) {
                    val qualifiedClientIDs = clientIdList.map { userClient ->
                        CryptoQualifiedClientId(
                            userClient.clientId.value,
                            userClient.userId.toCrypto()
                        )
                    }
                    wrapMLSRequest { members(groupID.toCrypto()) }
                        .flatMap { memberList ->
                            val clientsToRemove = qualifiedClientIDs.filter { client ->
                                memberList.any {
                                    it == client
                                }
                            }
                            if (clientsToRemove.isEmpty()) {
                                logger.d("Clients were already removed from MLS group ${groupID.toLogString()}")
                                Either.Right(Unit)
                            } else {
                                logger.d("Removing ${clientsToRemove.count()} clients from MLS group ${groupID.toLogString()}")
                                wrapMLSRequest {
                                    removeMember(groupID.toCrypto(), clientsToRemove)
                                }
                            }
                        }
                }
            }
        }
    }

    override suspend fun leaveGroup(mlsContext: MlsCoreCryptoContext, groupID: GroupID): Either<CoreFailure, Unit> =
        wrapMLSRequest {
            mlsContext.wipeConversation(idMapper.toCryptoModel(groupID))
        }.onSuccess {
            clearProposalTimer(groupID)
        }

    override suspend fun establishMLSGroup(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        members: List<UserId>,
        publicKeys: MLSPublicKeys?,
        allowSkippingUsersWithoutKeyPackages: Boolean
    ): Either<CoreFailure, MLSAdditionResult> {
        logger.d("Establishing MLS group ${groupID.toLogString()}")
        return mutex.withLock {
            val cipherSuite = mlsContext.getDefaultCipherSuite().toModel()
            val keys = publicKeys?.getRemovalKey(cipherSuite) ?: mlsPublicKeysRepository.getKeyForCipherSuite(cipherSuite)

            keys.flatMap { externalSenders ->
                establishMLSGroup(
                    mlsContext = mlsContext,
                    groupID = groupID,
                    members = members,
                    externalSenders = externalSenders,
                    allowPartialMemberList = allowSkippingUsersWithoutKeyPackages
                )
            }
        }
    }

    override suspend fun establishMLSSubConversationGroup(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        parentId: ConversationId
    ): Either<CoreFailure, Unit> {
        logger.d("Establishing MLS sub-conversation group ${groupID.toLogString()} with parent $parentId")
        return mutex.withLock {
            conversationDAO.getMLSGroupIdByConversationId(parentId.toDao())?.let { parentGroupId ->
                val externalSenderKey = mlsContext.getExternalSenders(GroupID(parentGroupId).toCrypto())
                establishMLSGroup(
                    mlsContext = mlsContext,
                    groupID = groupID,
                    members = emptyList(),
                    externalSenders = externalSenderKey.value,
                    allowPartialMemberList = false
                ).map { Unit }
            } ?: Either.Left(StorageFailure.DataNotFound)
        }
    }

    private suspend fun establishMLSGroup(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        members: List<UserId>,
        externalSenders: ByteArray,
        allowPartialMemberList: Boolean = false,
    ): Either<CoreFailure, MLSAdditionResult> {
        logger.d("establish MLS group: ${groupID.toLogString()}")
        return wrapMLSRequest {
            mlsContext.createConversation(
                idMapper.toCryptoModel(groupID),
                externalSenders
            )
        }.flatMapLeft {
            if (it is MLSFailure.ConversationAlreadyExists) {
                Either.Right(Unit)
            } else {
                Either.Left(it)
            }
        }.flatMap {
            internalAddMemberToMLSGroup(
                mlsContext = mlsContext,
                groupID = groupID,
                userIdList = members,
                retryOnStaleMessage = false,
                retryOnMissingUsers = true,
                allowPartialMemberList = allowPartialMemberList,
                cipherSuite = mlsContext.getDefaultCipherSuite().toModel()
            ).onFailure {
                wrapMLSRequest {
                    mlsContext.wipeConversation(groupID.toCrypto())
                }
            }
        }.flatMap { additionResult ->
            wrapStorageRequest {
                conversationDAO.updateMlsGroupStateAndCipherSuite(
                    ConversationEntity.GroupState.ESTABLISHED,
                    mlsContext.getDefaultCipherSuite().toDao(),
                    idMapper.toGroupIDEntity(groupID)
                )
            }.map { additionResult }
        }
    }

    override suspend fun migrateConversationCredential(
        mlsContext: MlsCoreCryptoContext,
        credentialRef: CryptoCredentialRef,
        groupID: GroupID
    ) {
        val cryptoGroupID = groupID.toCrypto()
        if (!mlsContext.conversationExists(cryptoGroupID)) return

        val currentCredentialRef = mlsContext.getConversationCredentialRef(cryptoGroupID)
        if (currentCredentialRef.credentialType() != credentialRef.credentialType() ||
            !currentCredentialRef.publicKeyHash().contentEquals(credentialRef.publicKeyHash())
        ) {
            mlsContext.setConversationCredential(cryptoGroupID, credentialRef)
        }
    }

    override suspend fun prepareX509KeyPackages(
        mlsContext: MlsCoreCryptoContext,
        credentialRef: CryptoCredentialRef
    ): PreparedX509KeyPackages {
        // A crash after generation but before checkpointing can leave an unreferenced batch.
        // Removing it here makes preparation idempotent before the backend phase starts.
        mlsContext.removeKeyPackages(credentialRef)
        return PreparedX509KeyPackages(
            keyPackages = mlsContext.generateKeyPackages(
                keyPackageLimitsProvider.refillAmount(),
                credentialRef
            ),
            cipherSuite = mlsContext.getDefaultCipherSuite().toModel()
        )
    }

    override suspend fun replaceX509KeyPackages(
        clientId: ClientId,
        preparedKeyPackages: PreparedX509KeyPackages
    ): Either<E2EIFailure, Unit> = keyPackageRepository.replaceKeyPackages(
        clientId,
        preparedKeyPackages.keyPackages,
        preparedKeyPackages.cipherSuite
    ).fold({ failure ->
            if (failure is E2EIFailure.RotationAndMigration) {
                failure.left()
            } else {
                E2EIFailure.RotationAndMigration(failure).left()
            }
        }, { Either.Right(Unit) })

    override suspend fun getClientIdentity(mlsContext: MlsCoreCryptoContext, clientId: ClientId) =
        wrapStorageRequest { conversationDAO.getE2EIConversationClientInfoByClientId(clientId.value) }
            .flatMap { conversationClientInfo ->
                wrapMLSRequest {
                    mlsContext.getDeviceIdentities(
                        conversationClientInfo.mlsGroupId,
                        listOf(
                            CryptoQualifiedClientId(
                                conversationClientInfo.clientId,
                                conversationClientInfo.userId.toModel().toCrypto()
                            )
                        )
                    ).firstOrNull()
                }
            }

    override suspend fun getUserIdentity(mlsContext: MlsCoreCryptoContext, userId: UserId) =
        wrapStorageRequest {
            if (userId == selfUserId) {
                conversationDAO.getEstablishedSelfMLSGroupId()
            } else {
                conversationDAO.getMLSGroupIdByUserId(userId.toDao())
            }
        }.flatMap { mlsGroupId ->
            wrapMLSRequest {
                mlsContext.getUserIdentities(
                    mlsGroupId,
                    listOf(userId.toCrypto())
                )[userId.value] ?: emptyList()
            }
        }

    override suspend fun getMembersIdentities(
        mlsClient: MLSClient,
        conversationId: ConversationId,
        userIds: List<UserId>
    ): Either<CoreFailure, Map<UserId, List<WireIdentity>>> =
        wrapStorageRequest {
            conversationDAO.getMLSGroupIdByConversationId(conversationId.toDao())
        }.flatMap { mlsGroupId ->
            wrapMLSRequest {
                val userIdsAndIdentity = mutableMapOf<UserId, List<WireIdentity>>()

                mlsClient.getUserIdentities(mlsGroupId, userIds.map { it.toCrypto() })
                    .forEach { (userIdValue, identities) ->
                        userIds.firstOrNull { it.value == userIdValue }?.also {
                            userIdsAndIdentity[it] = identities
                        }
                    }

                userIdsAndIdentity
            }
        }

    /**
     * Takes an operation that generates a commit, performs it and sends the commit to remote.
     * This allows returning a value with the produced commit.
     * For convenience, it provides a MLSClient scope within the [operation].
     * In case of success, will return the latest result of the [operation], including the last result obtained during a retry.
     * In case of failure, will follow [CoreFailure.getStrategy], retrying the [operation], retrying the sending of the commit, or just
     * aborting.
     * If the [operation] produces a null commit, will skip the sending of the commit and just return success.
     *
     * @param groupID The ID of the group to send the commit for.
     * @param retryOnClientMismatch Whether to retry if a client mismatch occurs. Default is true.
     * @param retryOnStaleMessage Whether to retry if a stale message occurs. Default is true.
     * @param operation The operation to perform, which should return an [Either] containing a [CoreFailure] or [T].
     * @return An [Either] containing a [CoreFailure] or [Unit], indicating whether the operation was successful.
     *
     */
    private suspend fun <T> produceAndSendCommitWithRetryAndResult(
        mlsContext: MlsCoreCryptoContext,
        groupID: GroupID,
        retryOnClientMismatch: Boolean = true,
        retryOnStaleMessage: Boolean = true,
        retryOnMissingUsers: Boolean = true,
        operation: suspend MlsCoreCryptoContext.() -> Either<CoreFailure, T>
    ): Either<CoreFailure, T> = mlsContext.operation().flatMapLeft { failure ->
        handleCommitFailure(
            mlsContext = mlsContext,
            failure = failure,
            groupID = groupID,
            remainingAttempts = 2,
            retryOnClientMismatch = retryOnClientMismatch,
            retryOnStaleMessage = retryOnStaleMessage,
            retryOnMissingUsers = retryOnMissingUsers,
        ) { mlsContext.operation() }
    }

    private suspend fun <T> handleCommitFailure(
        mlsContext: MlsCoreCryptoContext,
        failure: CoreFailure,
        groupID: GroupID,
        remainingAttempts: Int,
        retryOnClientMismatch: Boolean,
        retryOnStaleMessage: Boolean,
        retryOnMissingUsers: Boolean,
        retryOperation: suspend () -> Either<CoreFailure, T>
    ): Either<CoreFailure, T> = // Handle error in case the sending fails
        when (
            val strategy = failure.getStrategy(
                remainingAttempts = remainingAttempts,
                retryOnClientMismatch = retryOnClientMismatch,
                retryOnStaleMessage = retryOnStaleMessage,
                retryOnGroupOutOfSync = retryOnMissingUsers,
            )
        ) {
            CommitStrategy.Retry -> {
                // In case of RETRY, retry the operation, sending the new commit
                logger.w("Failed commit, retrying operation")
                retryOperation()
                    .flatMapLeft {
                        handleCommitFailure(
                            mlsContext = mlsContext,
                            failure = it,
                            groupID = groupID,
                            remainingAttempts = remainingAttempts - 1,
                            retryOnClientMismatch = retryOnClientMismatch,
                            retryOnStaleMessage = retryOnStaleMessage,
                            retryOnMissingUsers = retryOnMissingUsers,
                            retryOperation = retryOperation
                        )
                    }
            }

            is CommitStrategy.AddMissingUsers -> {
                wrapStorageRequest { conversationDAO.getConversationByGroupID(groupID.value) }.flatMap {
                    val protocolInfo = it.protocolInfo
                    if (protocolInfo is ConversationEntity.ProtocolInfo.MLSCapable) {
                        Right(CipherSuite.fromTag(protocolInfo.cipherSuite.cipherSuiteTag))
                    } else {
                        Left(MLSFailure.ConversationDoesNotSupportMLS)
                    }
                }.flatMap { cipherSuite ->
                    internalAddMemberToMLSGroup(mlsContext, groupID, strategy.users, retryOnStaleMessage, false, cipherSuite)
                }.flatMap {
                    retryOperation()
                }.flatMapLeft {
                    handleCommitFailure(
                        mlsContext = mlsContext,
                        failure = it,
                        groupID = groupID,
                        remainingAttempts = remainingAttempts - 1,
                        retryOnClientMismatch = retryOnClientMismatch,
                        retryOnStaleMessage = retryOnStaleMessage,
                        retryOnMissingUsers = retryOnMissingUsers,
                        retryOperation = retryOperation
                    )
                }
            }

            CommitStrategy.Abort -> Left(failure)
        }

    override suspend fun updateGroupIdAndState(
        conversationId: ConversationId,
        newGroupId: GroupID,
        newEpoch: Long,
        groupState: ConversationEntity.GroupState
    ): Either<CoreFailure, Unit> =
        wrapStorageRequest {
            conversationDAO.updateMLSGroupIdAndState(
                conversationId.toDao(),
                idMapper.toCryptoModel(newGroupId),
                newEpoch,
                groupState
            )
        }
}
