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
import com.wire.kalium.logic.data.id.IdMapper
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.message.IsMessageSentInSelfConversationUseCase
import com.wire.kalium.logic.data.message.IsMessageSentInSelfConversationUseCaseImpl
import com.wire.kalium.logic.data.message.PersistReactionUseCase
import com.wire.kalium.logic.data.message.PersistReactionUseCaseImpl
import com.wire.kalium.logic.data.message.ProtoContentMapper
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.asset.ValidateAssetFileTypeUseCase
import com.wire.kalium.logic.feature.asset.ValidateAssetFileTypeUseCaseImpl
import com.wire.kalium.logic.feature.conversation.ClearConversationAssetsLocallyUseCase
import com.wire.kalium.logic.feature.conversation.ClearConversationAssetsLocallyUseCaseImpl
import com.wire.kalium.logic.sync.receiver.asset.AssetMessageHandler
import com.wire.kalium.logic.sync.receiver.asset.AssetMessageHandlerImpl
import com.wire.kalium.logic.sync.receiver.conversation.message.ApplicationMessageHandler
import com.wire.kalium.logic.sync.receiver.conversation.message.ApplicationMessageHandlerImpl
import com.wire.kalium.logic.sync.receiver.conversation.message.MLSMessageUnpacker
import com.wire.kalium.logic.sync.receiver.conversation.message.MLSMessageUnpackerImpl
import com.wire.kalium.logic.sync.receiver.conversation.message.ProteusMessageUnpacker
import com.wire.kalium.logic.sync.receiver.conversation.message.ProteusMessageUnpackerImpl
import com.wire.kalium.logic.sync.receiver.handler.ButtonActionConfirmationHandler
import com.wire.kalium.logic.sync.receiver.handler.ButtonActionConfirmationHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.ButtonActionHandler
import com.wire.kalium.logic.sync.receiver.handler.ButtonActionHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.CallingMessageHandler
import com.wire.kalium.logic.sync.receiver.handler.CallingMessageHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.ClearConversationContentHandler
import com.wire.kalium.logic.sync.receiver.handler.ClearConversationContentHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.DataTransferEventHandler
import com.wire.kalium.logic.sync.receiver.handler.DataTransferEventHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.DeleteForMeHandler
import com.wire.kalium.logic.sync.receiver.handler.DeleteForMeHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.DeleteMessageHandler
import com.wire.kalium.logic.sync.receiver.handler.DeleteMessageHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.LastReadContentHandler
import com.wire.kalium.logic.sync.receiver.handler.LastReadContentHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.MessageCompositeEditHandler
import com.wire.kalium.logic.sync.receiver.handler.MessageCompositeEditHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.MessageMultipartEditHandler
import com.wire.kalium.logic.sync.receiver.handler.MessageMultipartEditHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.MessageTextEditHandler
import com.wire.kalium.logic.sync.receiver.handler.MessageTextEditHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.NSEClearRecovery
import com.wire.kalium.logic.sync.receiver.handler.PollVoteHandler
import com.wire.kalium.logic.sync.receiver.handler.PollVoteHandlerImpl
import com.wire.kalium.logic.sync.receiver.handler.ReceiptMessageHandler
import com.wire.kalium.logic.sync.receiver.handler.ReceiptMessageHandlerImpl
import com.wire.kalium.logic.sync.receiving.PendingConversationCleanup
import com.wire.kalium.logic.util.MessageContentEncoder
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import okio.Path.Companion.toPath

/** Decrypting received messages and applying their content. */
@BindingContainer
internal interface IncomingMessageBindings {
    @Binds val MLSMessageUnpackerImpl.bind: MLSMessageUnpacker
    @Binds val ReceiptMessageHandlerImpl.bind: ReceiptMessageHandler
    @Binds val AssetMessageHandlerImpl.bind: AssetMessageHandler
    @Binds val ButtonActionConfirmationHandlerImpl.bind: ButtonActionConfirmationHandler
    @Binds val DataTransferEventHandlerImpl.bind: DataTransferEventHandler
    @Binds val ButtonActionHandlerImpl.bind: ButtonActionHandler
    @Binds val CallingMessageHandlerImpl.bind: CallingMessageHandler
    @Binds val ApplicationMessageHandlerImpl.bind: ApplicationMessageHandler
    @Binds val MessageTextEditHandlerImpl.bind: MessageTextEditHandler
    @Binds val MessageMultipartEditHandlerImpl.bind: MessageMultipartEditHandler
    @Binds val MessageCompositeEditHandlerImpl.bind: MessageCompositeEditHandler
    @Binds val LastReadContentHandlerImpl.bind: LastReadContentHandler
    @Binds val ClearConversationContentHandlerImpl.bind: ClearConversationContentHandler
    @Binds val DeleteForMeHandlerImpl.bind: DeleteForMeHandler
    @Binds val DeleteMessageHandlerImpl.bind: DeleteMessageHandler
    @Binds val PollVoteHandlerImpl.bind: PollVoteHandler
    @Binds val IsMessageSentInSelfConversationUseCaseImpl.bind: IsMessageSentInSelfConversationUseCase
    @Binds val PersistReactionUseCaseImpl.bind: PersistReactionUseCase
    @Binds val ClearConversationAssetsLocallyUseCaseImpl.bind: ClearConversationAssetsLocallyUseCase

    companion object {
        @Provides
        fun proteusMessageUnpacker(
            @SelfUserId selfUserId: UserId,
            protoContentMapper: ProtoContentMapper,
            idMapper: IdMapper,
        ): ProteusMessageUnpacker = ProteusMessageUnpackerImpl(selfUserId, protoContentMapper, idMapper)

        @Provides @SingleIn(AccountScope::class) fun messageContentEncoder(): MessageContentEncoder = MessageContentEncoder()
        @Provides @SingleIn(AccountScope::class) fun validateAssetFileType(): ValidateAssetFileTypeUseCase =
            ValidateAssetFileTypeUseCaseImpl()

        @Provides
        fun nseClearRecovery(database: UserDatabaseBuilder, fileSystem: KaliumFileSystem): NSEClearRecovery =
            NSEClearRecovery { message, content ->
                PendingConversationCleanup(database) { fileSystem.delete(it.toPath(), mustExist = false) }
                    .recover(message.conversationId.toDao(), message.id, content.conversationId.toDao())
            }
    }
}
