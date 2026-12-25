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
package com.wire.kalium.logic.di.account

import com.wire.kalium.logic.data.asset.KaliumFileSystem
import com.wire.kalium.logic.data.backup.BackupDataSource
import com.wire.kalium.logic.data.backup.BackupRepository
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.backup.CreateMPBackupUseCase
import com.wire.kalium.logic.feature.backup.CreateMPBackupUseCaseImpl
import com.wire.kalium.logic.feature.backup.RestoreMPBackupUseCaseFactory
import com.wire.kalium.logic.feature.backup.RestoreMPBackupUseCaseImpl
import com.wire.kalium.logic.feature.backup.VerifyBackupUseCase
import com.wire.kalium.logic.feature.backup.VerifyMPBackupUseCaseImpl
import com.wire.kalium.logic.feature.conversation.RefreshConversationsWithoutMetadataUseCase
import com.wire.kalium.logic.sync.SyncStateObserver
import com.wire.kalium.persistence.dao.UserDAO
import com.wire.kalium.persistence.dao.conversation.ConversationDAO
import com.wire.kalium.persistence.dao.message.MessageDAO
import com.wire.kalium.persistence.dao.reaction.ReactionDAO
import dev.zacsweers.metro.BindingContainer
import kotlinx.coroutines.CoroutineScope
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

@BindingContainer
internal object BackupBindings {
    @Provides
    @SingleIn(AccountScope::class)
    fun backupRepository(
        @SelfUserId selfUserId: UserId,
        userDAO: UserDAO,
        messageDAO: MessageDAO,
        conversationDAO: ConversationDAO,
        reactionDAO: ReactionDAO,
    ): BackupRepository = BackupDataSource(selfUserId, userDAO, messageDAO, conversationDAO, reactionDAO)

    @Provides
    fun createBackup(
        backupRepository: BackupRepository,
        userRepository: UserRepository,
        kaliumFileSystem: KaliumFileSystem,
    ): CreateMPBackupUseCase = CreateMPBackupUseCaseImpl(backupRepository, userRepository, kaliumFileSystem)

    @Provides fun verifyBackup(@SelfUserId selfUserId: UserId): VerifyBackupUseCase = VerifyMPBackupUseCaseImpl(selfUserId)

    @Provides
    fun restoreBackupFactory(
        @SelfUserId selfUserId: UserId,
        backupRepository: BackupRepository,
        kaliumFileSystem: KaliumFileSystem,
        refreshConversationsWithoutMetadata: RefreshConversationsWithoutMetadataUseCase,
        @AccountCoroutineScope coroutineScope: CoroutineScope,
        syncStateObserver: SyncStateObserver,
    ): RestoreMPBackupUseCaseFactory = RestoreMPBackupUseCaseFactory { progressDispatcher ->
        RestoreMPBackupUseCaseImpl(
            selfUserId = selfUserId,
            backupRepository = backupRepository,
            kaliumFileSystem = kaliumFileSystem,
            refreshConversationsWithoutMetadata = refreshConversationsWithoutMetadata,
            userSessionScope = coroutineScope,
            waitUntilSyncLive = syncStateObserver::waitUntilLive,
            progressDispatcher = progressDispatcher,
        )
    }
}
