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
package com.wire.kalium.work

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Work that was never added counts as [Work.Status.Complete]. */
internal class InMemoryWorkRepository {
    private val workMap = MutableStateFlow(mapOf<WorkId, Work>())
    private val newWorksFlow = MutableSharedFlow<Work>()

    suspend fun observeWork(workId: WorkId): Flow<Work.Status> {
        return workMap.map { it[workId]?.status ?: Work.Status.Complete }.distinctUntilChanged()
    }

    suspend fun addOrUpdateWork(work: Work) = if (work.status == Work.Status.Complete) {
        workMap.update { currentMap ->
            currentMap - work.id
        }
    } else {
        workMap.update { currentMap ->
            val isNewWork = !currentMap.containsKey(work.id)
            val result = currentMap + (work.id to work)
            if (isNewWork) {
                newWorksFlow.emit(work)
            }
            result
        }
    }

    suspend fun observeNewWorks(): Flow<Work> {
        return newWorksFlow.buffer()
    }
}
