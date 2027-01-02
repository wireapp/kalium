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

import com.wire.kalium.logic.feature.conversation.folder.AddConversationToFavoritesUseCase
import com.wire.kalium.logic.feature.conversation.folder.AddConversationToFavoritesUseCaseImpl
import com.wire.kalium.logic.feature.conversation.folder.CreateConversationFolderUseCase
import com.wire.kalium.logic.feature.conversation.folder.CreateConversationFolderUseCaseImpl
import com.wire.kalium.logic.feature.conversation.folder.GetFavoriteFolderUseCase
import com.wire.kalium.logic.feature.conversation.folder.GetFavoriteFolderUseCaseImpl
import com.wire.kalium.logic.feature.conversation.folder.ManageConversationFolderUseCase
import com.wire.kalium.logic.feature.conversation.folder.ManageConversationFolderUseCaseImpl
import com.wire.kalium.logic.feature.conversation.folder.MoveConversationToFolderUseCase
import com.wire.kalium.logic.feature.conversation.folder.MoveConversationToFolderUseCaseImpl
import com.wire.kalium.logic.feature.conversation.folder.ObserveConversationsFromFolderUseCase
import com.wire.kalium.logic.feature.conversation.folder.ObserveConversationsFromFolderUseCaseImpl
import com.wire.kalium.logic.feature.conversation.folder.ObserveUserFoldersUseCase
import com.wire.kalium.logic.feature.conversation.folder.ObserveUserFoldersUseCaseImpl
import com.wire.kalium.logic.feature.conversation.folder.RemoveConversationFromFavoritesUseCase
import com.wire.kalium.logic.feature.conversation.folder.RemoveConversationFromFavoritesUseCaseImpl
import com.wire.kalium.logic.feature.conversation.folder.RemoveConversationFromFolderUseCase
import com.wire.kalium.logic.feature.conversation.folder.RemoveConversationFromFolderUseCaseImpl
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds

@BindingContainer
internal interface ConversationFolderBindings {
    @Binds val ObserveConversationsFromFolderUseCaseImpl.bind: ObserveConversationsFromFolderUseCase
    @Binds val GetFavoriteFolderUseCaseImpl.bind: GetFavoriteFolderUseCase
    @Binds val AddConversationToFavoritesUseCaseImpl.bind: AddConversationToFavoritesUseCase
    @Binds val RemoveConversationFromFavoritesUseCaseImpl.bind: RemoveConversationFromFavoritesUseCase
    @Binds val ObserveUserFoldersUseCaseImpl.bind: ObserveUserFoldersUseCase
    @Binds val MoveConversationToFolderUseCaseImpl.bind: MoveConversationToFolderUseCase
    @Binds val RemoveConversationFromFolderUseCaseImpl.bind: RemoveConversationFromFolderUseCase
    @Binds val CreateConversationFolderUseCaseImpl.bind: CreateConversationFolderUseCase
    @Binds val ManageConversationFolderUseCaseImpl.bind: ManageConversationFolderUseCase
}
