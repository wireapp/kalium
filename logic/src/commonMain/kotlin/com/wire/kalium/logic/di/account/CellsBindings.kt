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

import com.wire.kalium.cells.CellsScope
import com.wire.kalium.cells.domain.MessageAttachmentDraftRepository
import com.wire.kalium.cells.domain.usecase.DeleteMessageAttachmentsUseCase
import com.wire.kalium.cells.domain.usecase.GetMessageAttachmentsUseCase
import com.wire.kalium.cells.domain.usecase.PublishAttachmentsUseCase
import com.wire.kalium.cells.domain.usecase.RemoveAttachmentDraftsUseCase
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.network.NetworkStateObserver
import com.wire.kalium.network.networkContainer.AuthenticatedNetworkContainer
import com.wire.kalium.network.session.SessionManager
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** Cells creates its own objects; the account graph owns the one [CellsScope] and hands out what messages need from it. */
@BindingContainer
internal object CellsBindings {
    @Provides
    @SingleIn(AccountScope::class)
    fun cells(
        network: AuthenticatedNetworkContainer,
        database: UserDatabaseBuilder,
        sessionManager: SessionManager,
        @SelfUserId selfUserId: UserId,
        networkStateObserver: NetworkStateObserver,
    ): CellsScope = CellsScope(
        cellsClient = network.cellsHttpClient,
        dao = CellsScope.CellScopeDao(
            attachmentDraftDao = database.messageAttachmentDraftDao,
            conversationsDao = database.conversationDAO,
            attachmentsDao = database.messageAttachments,
            cellFileDao = database.cellFileDao,
            userDao = database.userDAO,
            memberDao = database.memberDAO,
            publicLinkDao = database.publicLinks,
            userConfigDAO = database.userConfigDAO,
        ),
        sessionManager = sessionManager,
        accessTokenApi = network.accessTokenApi,
        userId = selfUserId,
        networkStateObserver = networkStateObserver,
    )

    @Provides
    @SingleIn(AccountScope::class)
    fun messageAttachmentDraftRepository(cells: CellsScope): MessageAttachmentDraftRepository = cells.messageAttachmentsDraftRepository

    @Provides fun getMessageAttachments(cells: CellsScope): GetMessageAttachmentsUseCase = cells.getMessageAttachmentsUseCase
    @Provides fun publishAttachments(cells: CellsScope): PublishAttachmentsUseCase = cells.publishAttachments
    @Provides fun removeAttachmentDrafts(cells: CellsScope): RemoveAttachmentDraftsUseCase = cells.removeAttachments
    @Provides fun deleteMessageAttachments(cells: CellsScope): DeleteMessageAttachmentsUseCase = cells.deleteAttachmentsUseCase
}
