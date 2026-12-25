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
import com.wire.kalium.logic.GlobalKaliumScope
import com.wire.kalium.logic.feature.asset.AudioNormalizedLoudnessBuilder
import com.wire.kalium.logic.feature.asset.GetAssetMessageTransferStatusUseCase
import com.wire.kalium.logic.feature.asset.GetAssetMessageTransferStatusUseCaseImpl
import com.wire.kalium.logic.feature.asset.GetImageAssetMessagesForConversationUseCase
import com.wire.kalium.logic.feature.asset.GetImageAssetMessagesForConversationUseCaseImpl
import com.wire.kalium.logic.feature.asset.GetMessageAssetPreviewUseCase
import com.wire.kalium.logic.feature.asset.GetMessageAssetPreviewUseCaseImpl
import com.wire.kalium.logic.feature.asset.GetMessageAssetUseCase
import com.wire.kalium.logic.feature.asset.GetMessageAssetUseCaseImpl
import com.wire.kalium.logic.feature.asset.ObserveAssetStatusesUseCase
import com.wire.kalium.logic.feature.asset.ObserveAssetStatusesUseCaseImpl
import com.wire.kalium.logic.feature.asset.ObserveAssetUploadStateUseCase
import com.wire.kalium.logic.feature.asset.ObserveAssetUploadStateUseCaseImpl
import com.wire.kalium.logic.feature.asset.UpdateAssetMessageTransferStatusUseCase
import com.wire.kalium.logic.feature.asset.UpdateAssetMessageTransferStatusUseCaseImpl
import com.wire.kalium.logic.feature.asset.UpdateAudioMessageNormalizedLoudnessUseCase
import com.wire.kalium.logic.feature.asset.UpdateAudioMessageNormalizedLoudnessUseCaseImpl
import com.wire.kalium.logic.feature.asset.upload.AssetMessageSchedulerFactory
import com.wire.kalium.logic.feature.asset.upload.PersistNewAssetMessageUseCase
import com.wire.kalium.logic.feature.asset.upload.PersistNewAssetMessageUseCaseImpl
import com.wire.kalium.logic.feature.asset.upload.ScheduleNewAssetMessageUseCase
import com.wire.kalium.logic.feature.asset.upload.ScheduleNewAssetMessageUseCaseImpl
import com.wire.kalium.logic.feature.asset.upload.StartTrackedAssetUploadUseCase
import com.wire.kalium.logic.sync.SendPendingAssetMessageUseCase
import com.wire.kalium.logic.sync.SendPendingAssetMessageUseCaseImpl
import com.wire.kalium.logic.sync.UserSessionWorkScheduler
import com.wire.kalium.logic.sync.receiver.asset.AudioNormalizedLoudnessScheduler
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides

/** Sending and receiving asset messages. */
@BindingContainer
internal interface AssetMessageBindings {
    @Binds val GetAssetMessageTransferStatusUseCaseImpl.bind: GetAssetMessageTransferStatusUseCase
    @Binds val SendPendingAssetMessageUseCaseImpl.bind: SendPendingAssetMessageUseCase
    @Binds val PersistNewAssetMessageUseCaseImpl.bind: PersistNewAssetMessageUseCase
    @Binds val GetMessageAssetPreviewUseCaseImpl.bind: GetMessageAssetPreviewUseCase
    @Binds val GetMessageAssetUseCaseImpl.bind: GetMessageAssetUseCase
    @Binds val GetImageAssetMessagesForConversationUseCaseImpl.bind: GetImageAssetMessagesForConversationUseCase
    @Binds val UpdateAssetMessageTransferStatusUseCaseImpl.bind: UpdateAssetMessageTransferStatusUseCase
    @Binds val ObserveAssetStatusesUseCaseImpl.bind: ObserveAssetStatusesUseCase
    @Binds val ObserveAssetUploadStateUseCaseImpl.bind: ObserveAssetUploadStateUseCase
    @Binds val UpdateAudioMessageNormalizedLoudnessUseCaseImpl.bind: UpdateAudioMessageNormalizedLoudnessUseCase
    @Binds val ScheduleNewAssetMessageUseCaseImpl.bind: ScheduleNewAssetMessageUseCase

    companion object {
        @Provides
        fun scheduleAssetMessage(factory: AssetMessageSchedulerFactory): ScheduleNewAssetMessageUseCaseImpl =
            factory.create(scheduleResendOnNetworkLoss = true)

        // The app owns a tracked upload and decides itself whether to retry.
        @Provides
        fun startTrackedAssetUpload(factory: AssetMessageSchedulerFactory): StartTrackedAssetUploadUseCase =
            StartTrackedAssetUploadUseCase(factory.create(scheduleResendOnNetworkLoss = false))

        @Provides
        fun audioNormalizedLoudnessBuilder(globalScope: GlobalKaliumScope): AudioNormalizedLoudnessBuilder =
            globalScope.audioNormalizedLoudnessBuilder

        @Provides
        fun audioNormalizedLoudnessScheduler(workScheduler: Lazy<UserSessionWorkScheduler>): AudioNormalizedLoudnessScheduler =
            workScheduler.value

        @Provides
        fun messageAttachmentDraftRepository(cells: Lazy<CellsScope>): MessageAttachmentDraftRepository =
            cells.value.messageAttachmentsDraftRepository

        @Provides
        fun getMessageAttachments(cells: Lazy<CellsScope>): GetMessageAttachmentsUseCase = cells.value.getMessageAttachmentsUseCase

        @Provides
        fun publishAttachments(cells: Lazy<CellsScope>): PublishAttachmentsUseCase = cells.value.publishAttachments

        @Provides
        fun removeAttachmentDrafts(cells: Lazy<CellsScope>): RemoveAttachmentDraftsUseCase = cells.value.removeAttachments

        @Provides
        fun deleteMessageAttachments(cells: Lazy<CellsScope>): DeleteMessageAttachmentsUseCase = cells.value.deleteAttachmentsUseCase
    }
}
