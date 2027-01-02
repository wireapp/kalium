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

package com.wire.kalium.logic.feature.asset.upload

import com.wire.kalium.logic.data.asset.AssetRepository
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.data.message.PersistMessageUseCase
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.di.account.AccountCoroutineScope
import com.wire.kalium.logic.di.account.AccountScope
import com.wire.kalium.logic.di.account.SelfUserId
import com.wire.kalium.logic.feature.asset.AudioNormalizedLoudnessBuilder
import com.wire.kalium.logic.feature.asset.UpdateAssetMessageTransferStatusUseCase
import com.wire.kalium.logic.feature.asset.UpdateAudioMessageNormalizedLoudnessUseCase
import com.wire.kalium.logic.feature.asset.ValidateAssetFileTypeUseCase
import com.wire.kalium.logic.feature.user.ObserveFileSharingStatusUseCase
import com.wire.kalium.messaging.sending.MessageSendFailureHandler
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.util.KaliumDispatcher
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope

@Suppress("LongParameterList")
@Inject
@SingleIn(AccountScope::class)
internal class AssetMessageSchedulerFactory(
    private val persistNewAssetMessage: PersistNewAssetMessageUseCase,
    private val persistMessage: PersistMessageUseCase,
    private val updateAssetMessageTransferStatus: UpdateAssetMessageTransferStatusUseCase,
    private val updateAudioNormalizedLoudness: UpdateAudioMessageNormalizedLoudnessUseCase,
    private val audioNormalizedLoudnessBuilder: AudioNormalizedLoudnessBuilder,
    private val observeFileSharingStatus: ObserveFileSharingStatusUseCase,
    private val validateAssetFileType: ValidateAssetFileTypeUseCase,
    private val messageSender: MessageSender,
    private val messageSendFailureHandler: MessageSendFailureHandler,
    private val assetRepository: AssetRepository,
    private val messageRepository: MessageRepository,
    private val slowSyncRepository: SlowSyncRepository,
    @SelfUserId private val selfUserId: UserId,
    @AccountCoroutineScope private val scope: CoroutineScope,
    private val dispatcher: KaliumDispatcher,
) {
    fun create(scheduleResendOnNetworkLoss: Boolean): ScheduleNewAssetMessageUseCaseImpl = ScheduleNewAssetMessageUseCaseImpl(
        persistNewAssetMessage = persistNewAssetMessage,
        uploadAsset = UploadAssetUseCaseImpl(
            assetDataSource = assetRepository,
            messageSender = messageSender,
            messageSendFailureHandler = messageSendFailureHandler,
            updateAssetMessageTransferStatus = updateAssetMessageTransferStatus,
            updateAudioNormalizedLoudness = updateAudioNormalizedLoudness,
            persistMessage = persistMessage,
            audioNormalizedLoudnessBuilder = audioNormalizedLoudnessBuilder,
            scheduleResendOnNetworkLoss = scheduleResendOnNetworkLoss,
            dispatcher = dispatcher,
        ),
        updateAssetMessageTransferStatus = updateAssetMessageTransferStatus,
        userId = selfUserId,
        slowSyncRepository = slowSyncRepository,
        messageRepository = messageRepository,
        observeFileSharingStatus = observeFileSharingStatus,
        validateAssetFileUseCase = validateAssetFileType,
        messageSendFailureHandler = messageSendFailureHandler,
        scheduleResendOnNetworkLoss = scheduleResendOnNetworkLoss,
        scope = scope,
        dispatcher = dispatcher,
    )
}
