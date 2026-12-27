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
package com.wire.backup.verification

import com.wire.backup.data.BackupConversation
import com.wire.backup.data.BackupMessage
import com.wire.backup.data.BackupUser
import java.io.File

abstract class Comparator<T> {
    data class ComparisonResult<T>(
        val equalItems: List<ItemMatch> = emptyList(),
        val missingItems: List<ItemMissing<T>> = emptyList(),
        val differentItems: List<ItemDifference<T>> = emptyList()
    )

    data class ItemMatch(
        val itemId: String,
        val sources: Set<BackupId>
    )

    data class ItemMissing<T>(
        val itemId: String,
        val presentIn: Map<BackupId, T>,
        val missingFrom: List<BackupId>
    )

    data class ItemDifference<T>(
        val itemId: String,
        val itemsBySource: Map<BackupId, T>
    )

    protected abstract fun getItemId(item: T): String

    protected abstract fun getAllItems(backupImport: BackupImport): List<T>

    /**
     * Checks if all items are equal
     */
    private fun areAllItemsEqual(items: List<T>): Boolean {
        if (items.isEmpty()) return true
        val first = items.first()
        return items.all { it == first }
    }

    fun compare(backupImports: List<BackupImport>): ComparisonResult<T> {
        val allSources = backupImports.map { it.backupId }
        val allItemIds = backupImports
            .flatMap { getAllItems(it) }
            .map { getItemId(it) }
            .toSet()

        val equalItems = mutableListOf<ItemMatch>()
        val missingItems = mutableListOf<ItemMissing<T>>()
        val differentItems = mutableListOf<ItemDifference<T>>()

        for (itemId in allItemIds) {
            val matchingItemsForId = backupImports.associate { import ->
                import.backupId to getAllItems(import).filter { item ->
                    getItemId(item) == itemId
                }
            }

            val sourcesWithItem = matchingItemsForId.filter { it.value.isNotEmpty() }
            val sourcesWithoutItem = allSources - sourcesWithItem.keys

            when {
                // Item is present in all sources and identical
                sourcesWithItem.size == backupImports.size &&
                        areAllItemsEqual(sourcesWithItem.values.map { it.first() }) -> {
                    equalItems.add(
                        ItemMatch(
                            itemId = itemId,
                            sources = sourcesWithItem.keys.toSet()
                        )
                    )
                }
                // Item is missing in some sources
                sourcesWithoutItem.isNotEmpty() -> {
                    missingItems.add(
                        ItemMissing(
                            itemId = itemId,
                            presentIn = sourcesWithItem.mapValues { it.value.first() },
                            missingFrom = sourcesWithoutItem.toList()
                        )
                    )
                }
                // Item exists in multiple sources but has differences
                else -> {
                    differentItems.add(
                        ItemDifference(
                            itemId = itemId,
                            itemsBySource = sourcesWithItem.mapValues { it.value.first() }
                        )
                    )
                }
            }
        }

        return ComparisonResult(
            equalItems = equalItems,
            missingItems = missingItems,
            differentItems = differentItems
        )
    }
}

class MessageComparator : Comparator<BackupMessage>() {
    override fun getItemId(item: BackupMessage): String = item.id

    override fun getAllItems(backupImport: BackupImport): List<BackupMessage> = backupImport.allMessages
}

class UserComparator : Comparator<BackupUser>() {
    override fun getItemId(item: BackupUser): String = item.id.toString()

    override fun getAllItems(backupImport: BackupImport): List<BackupUser> = backupImport.allUsers
}

class ConversationComparator : Comparator<BackupConversation>() {
    override fun getItemId(item: BackupConversation): String = item.id.toString()

    override fun getAllItems(backupImport: BackupImport): List<BackupConversation> = backupImport.allConversations
}

sealed interface CompleteBackupComparisonResult {
    data class Success(
        val messages: Comparator.ComparisonResult<BackupMessage>,
        val users: Comparator.ComparisonResult<BackupUser>,
        val conversations: Comparator.ComparisonResult<BackupConversation>
    ) : CompleteBackupComparisonResult

    data class Failure(
        val errors: List<File>
    ) : CompleteBackupComparisonResult
}

fun compareBackupMessages(
    messagesFromSources: List<BackupImport>
): CompleteBackupComparisonResult.Success {
    val messageComparator = MessageComparator()
    val userComparator = UserComparator()
    val conversationComparator = ConversationComparator()

    return CompleteBackupComparisonResult.Success(
        messages = messageComparator.compare(messagesFromSources),
        users = userComparator.compare(messagesFromSources),
        conversations = conversationComparator.compare(messagesFromSources)
    )
}
