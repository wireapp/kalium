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

package com.wire.kalium.logic.data.user

import com.wire.kalium.common.error.wrapStorageRequest
import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.common.functional.isLeft
import com.wire.kalium.persistence.dao.MetadataDAO
import kotlinx.coroutines.flow.map
import kotlin.uuid.Uuid

internal class PendingAvailabilityStatusRepository(
    private val accountRepository: AccountRepository,
    private val metadata: MetadataDAO,
) {
    val pending = metadata.valueByKeyFlow(PENDING_KEY).map(PendingAvailability::parse)

    suspend fun recordSelection(status: UserAvailabilityStatus): Boolean {
        val update = PendingAvailability(Uuid.random().toString(), status, AvailabilitySyncPhase.PENDING)
        return !accountRepository.updateSelfAvailabilityAndQueue(status, PENDING_KEY, update.encode()).isLeft()
    }

    suspend fun get(): PendingAvailability? =
        PendingAvailability.parse(wrapStorageRequest { metadata.valueByKey(PENDING_KEY).orEmpty() }.getOrNull())

    suspend fun save(update: PendingAvailability): Boolean =
        !wrapStorageRequest { metadata.insertValue(update.encode(), PENDING_KEY) }.isLeft()

    suspend fun clear() {
        wrapStorageRequest { metadata.deleteValue(PENDING_KEY) }
    }

    private companion object {
        const val PENDING_KEY = "pending_self_availability"
    }
}

internal enum class AvailabilitySyncPhase { PENDING, WAITING, FAILED }

internal data class PendingAvailability(
    val id: String,
    val status: UserAvailabilityStatus,
    val phase: AvailabilitySyncPhase,
) {
    fun encode(): String = "$id|${status.name}|${phase.name}"

    companion object {
        private const val ENCODED_FIELD_COUNT = 3

        fun parse(value: String?): PendingAvailability? {
            val (id, statusName, phaseName) = value?.split('|')
                ?.takeIf { it.size == ENCODED_FIELD_COUNT }
                ?: return null
            val status = UserAvailabilityStatus.entries.firstOrNull { it.name == statusName }
            val phase = AvailabilitySyncPhase.entries.firstOrNull { it.name == phaseName }
            return if (status != null && phase != null) PendingAvailability(id, status, phase) else null
        }
    }
}
