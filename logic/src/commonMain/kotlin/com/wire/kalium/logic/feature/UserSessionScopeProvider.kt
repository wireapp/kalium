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

package com.wire.kalium.logic.feature

import co.touchlab.stately.collections.ConcurrentMutableMap
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.onSuccess
import com.wire.kalium.common.logger.kaliumLogger
import com.wire.kalium.logic.data.session.SessionRepository
import com.wire.kalium.logic.data.session.StoreSessionParam
import com.wire.kalium.logic.feature.auth.LogoutUseCaseImpl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.userstorage.di.UserStorage
import com.wire.kalium.userstorage.di.UserStorageProvider
import com.wire.kalium.logic.feature.call.GlobalCallManager

/**
 * Apple only: another process, such as an app extension, kept the account past the app's wait for it. Nothing changed,
 * and opening can be retried. [holder] is what that process recorded when it took the account, for logs.
 */
public class AccountBusyException(public val holder: String?) :
    IllegalStateException("Another process holds the account: ${holder ?: "unknown"}")

/** The Apple account is closing or has already been released; stale UI must stop creating models. */
public class AccountSessionUnavailableException : IllegalStateException("The account session is no longer available")

/** Observations that open every account keep going, with their last values, until another process lets go. */
internal fun <T> Flow<T>.retryWhileAccountBusy(): Flow<T> = retryWhen { cause, _ ->
    (cause is AccountBusyException).also { busy -> if (busy) delay(ACCOUNT_BUSY_RETRY) }
}

private val ACCOUNT_BUSY_RETRY = 1.seconds

internal interface UserSessionScopeProvider {
    suspend fun invalidateReceiving(userId: UserId, originatingScope: CoroutineScope)
    suspend fun prepareReceiving(userId: UserId, originatingScope: CoroutineScope): Either<CoreFailure, Unit>
    fun get(userId: UserId): UserSessionScope?
    suspend fun open(userId: UserId): UserSessionScope
    suspend fun <T> open(userId: UserId, action: UserSessionScope.() -> T): T
    fun getOrCreate(userId: UserId): UserSessionScope
    fun <T> getOrCreate(userId: UserId, action: UserSessionScope.() -> T): T
    suspend fun logout(
        userId: UserId,
        originatingScope: CoroutineScope,
        prepare: suspend () -> Unit,
        clearLocalData: suspend () -> Unit,
    ): Boolean
    suspend fun delete(userId: UserId)
    suspend fun deleteSession(userId: UserId, sessionRepository: SessionRepository): Either<StorageFailure, Unit>
    suspend fun storeSession(session: StoreSessionParam, sessionRepository: SessionRepository): Either<StorageFailure, Unit>
}

internal abstract class UserSessionScopeProviderCommon(
    private val globalCallManager: GlobalCallManager,
    private val userStorageProvider: UserStorageProvider,
    private val removeAuthenticatedNetworkForUser: suspend (UserId) -> Unit,
    protected val userAgent: String,
    private val onStorageRemoved: (UserStorage) -> Unit = {},
    /** Releases what a logged out session still holds, once its work has stopped and its local data is cleared. */
    private val closeLoggedOut: suspend (UserSessionScope) -> Unit = {}
) : UserSessionScopeProvider {

    override suspend fun invalidateReceiving(userId: UserId, originatingScope: CoroutineScope) = Unit

    override suspend fun prepareReceiving(userId: UserId, originatingScope: CoroutineScope): Either<CoreFailure, Unit> = Either.Right(Unit)

    protected val userScopeStorage: ConcurrentMutableMap<UserId, UserSessionScope> by lazy {
        ConcurrentMutableMap()
    }

    private var shuttingDown = false

    /** Stop admitting sessions before taking the snapshot. Never drain work while holding the cache lock. */
    internal fun beginShutdown(): Map<UserId, UserSessionScope> = userScopeStorage.block { scopes ->
        shuttingDown = true
        scopes.toMap()
    }

    override suspend fun open(userId: UserId): UserSessionScope = getOrCreate(userId)

    override suspend fun <T> open(userId: UserId, action: UserSessionScope.() -> T): T = open(userId).action()

    override fun getOrCreate(userId: UserId): UserSessionScope =
        userScopeStorage.block { scopes ->
            check(!shuttingDown) { "CoreLogic has been shut down" }
            scopes.getOrPut(userId) { create(userId) }
        }

    override fun <T> getOrCreate(userId: UserId, action: UserSessionScope.() -> T): T = getOrCreate(userId).action()

    override fun get(userId: UserId): UserSessionScope? = userScopeStorage.get(userId)

    override suspend fun storeSession(session: StoreSessionParam, sessionRepository: SessionRepository): Either<StorageFailure, Unit> =
        sessionRepository.storeSession(session)

    override suspend fun deleteSession(userId: UserId, sessionRepository: SessionRepository): Either<StorageFailure, Unit> =
        sessionRepository.deleteSession(userId).onSuccess {
            get(userId)?.cancel()
            delete(userId)
        }

    override suspend fun logout(
        userId: UserId,
        originatingScope: CoroutineScope,
        prepare: suspend () -> Unit,
        clearLocalData: suspend () -> Unit,
    ): Boolean {
        prepare()
        val scope = get(userId)
        var hasStopped = false
        try {
            hasStopped = scope == null || withContext(NonCancellable) { scope.stopsInTime() }
            clearLocalData()
        } finally {
            // The account's work is cancelled, so the session must not be handed out again even if clearing its data failed.
            withContext(NonCancellable) {
                // Work that did not stop may still be using the clients.
                if (scope != null && hasStopped) closeLoggedOut(scope)
                delete(userId)
            }
        }
        return true
    }

    override suspend fun delete(userId: UserId) {
        globalCallManager.removeInMemoryCallingManagerForUser(userId)
        val removed = userScopeStorage.block { scopes ->
            scopes.remove(userId)
            userStorageProvider.remove(userId)
        }
        try {
            // Closing a JVM pool can block, so do it outside the cache locks.
            if (removed != null) onStorageRemoved(removed)
        } finally {
            removeAuthenticatedNetworkForUser(userId)
        }
    }

    internal abstract fun create(userId: UserId): UserSessionScope
}

/** Whether the account's work stopped in time. A stuck worker must not block logout. */
private suspend fun UserSessionScope.stopsInTime(): Boolean = try {
    runtime.stopWork()
    true
} catch (timeout: TimeoutCancellationException) {
    kaliumLogger.w("Account work did not stop within ${LogoutUseCaseImpl.SCOPE_DRAIN_TIMEOUT_MS}ms; logging out anyway", timeout)
    false
}

internal expect class UserSessionScopeProviderImpl : UserSessionScopeProvider {
    override suspend fun invalidateReceiving(userId: UserId, originatingScope: CoroutineScope)
    override suspend fun prepareReceiving(userId: UserId, originatingScope: CoroutineScope): Either<CoreFailure, Unit>
    override fun get(userId: UserId): UserSessionScope?
    override suspend fun open(userId: UserId): UserSessionScope
    override suspend fun <T> open(userId: UserId, action: UserSessionScope.() -> T): T
    override fun getOrCreate(userId: UserId): UserSessionScope
    override fun <T> getOrCreate(userId: UserId, action: UserSessionScope.() -> T): T
    override suspend fun logout(
        userId: UserId,
        originatingScope: CoroutineScope,
        prepare: suspend () -> Unit,
        clearLocalData: suspend () -> Unit,
    ): Boolean
    override suspend fun delete(userId: UserId)
    override suspend fun deleteSession(userId: UserId, sessionRepository: SessionRepository): Either<StorageFailure, Unit>
    override suspend fun storeSession(session: StoreSessionParam, sessionRepository: SessionRepository): Either<StorageFailure, Unit>
}
