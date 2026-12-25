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

import com.wire.kalium.logger.KaliumLogger
import com.wire.kalium.logic.di.account.AccountCoroutineScope
import com.wire.kalium.logic.di.account.AccountScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration

/** Asks for the queued one-on-ones to be resolved after a delay, once sync is live and outside the caller's transaction. */
internal fun interface RequestPendingOneOnOneResolutions {
    operator fun invoke(after: Duration)
}

/**
 * The only reader of the queue, so a burst of requests doesn't resolve the same users several times.
 * A request made during a run causes one more run.
 */
@Inject
@SingleIn(AccountScope::class)
internal class PendingOneOnOneResolutionRunner(
    private val recoverPendingOneOnOneResolutions: RecoverPendingOneOnOneResolutionsUseCase,
    private val logger: KaliumLogger,
    @AccountCoroutineScope private val accountScope: CoroutineScope,
) : RequestPendingOneOnOneResolutions {
    private val requests = Channel<Unit>(Channel.CONFLATED)

    override fun invoke(after: Duration) {
        if (after == Duration.ZERO) {
            requests.trySend(Unit)
        } else {
            accountScope.launch {
                delay(after)
                requests.trySend(Unit)
            }
        }
    }

    suspend fun run() {
        requests.consumeEach {
            @Suppress("TooGenericExceptionCaught")
            try {
                recoverPendingOneOnOneResolutions()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                logger.w("Unable to resolve pending one-on-one conversations", exception)
            }
        }
    }
}
