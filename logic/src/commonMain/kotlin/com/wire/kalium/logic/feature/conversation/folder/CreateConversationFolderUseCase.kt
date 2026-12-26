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

package com.wire.kalium.logic.feature.conversation.folder

import dev.zacsweers.metro.Inject
import kotlin.uuid.Uuid
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.logic.data.conversation.ConversationFolder
import com.wire.kalium.logic.data.conversation.FolderType
import com.wire.kalium.logic.data.conversation.folders.ConversationFolderRepository
import com.wire.kalium.common.functional.fold
import com.wire.kalium.util.KaliumDispatcher
import com.wire.kalium.util.KaliumDispatcherImpl
import kotlinx.coroutines.withContext

/**
 * This use case will create a new conversation folder.
 */
public interface CreateConversationFolderUseCase {
    /**
     * @param folderName the name of the folder
     * @return the [Result] indicating a successful operation, otherwise a [CoreFailure]
     */
    public suspend operator fun invoke(
        folderName: String
    ): Result

    public sealed interface Result {
        public data class Success(val folderId: String) : Result
        public data class Failure(val cause: CoreFailure) : Result
    }
}

@Inject
internal class CreateConversationFolderUseCaseImpl(
    private val conversationFolderRepository: ConversationFolderRepository,
    private val dispatchers: KaliumDispatcher = KaliumDispatcherImpl
) : CreateConversationFolderUseCase {
    override suspend fun invoke(folderName: String): CreateConversationFolderUseCase.Result = withContext(dispatchers.io) {
        val folder = ConversationFolder(
            id = Uuid.random().toString(),
            name = folderName,
            type = FolderType.USER
        )
        conversationFolderRepository.addFolder(folder)
            .fold({
                CreateConversationFolderUseCase.Result.Failure(it)
            }, {
                CreateConversationFolderUseCase.Result.Success(folder.id)
            })
    }
}
