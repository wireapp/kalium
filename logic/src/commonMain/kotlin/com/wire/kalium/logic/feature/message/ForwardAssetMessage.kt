/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.logic.feature.message

import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.asset.AssetTransferStatus
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.message.AssetContent
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.message.MessageRepository
import com.wire.kalium.logic.feature.asset.GetAssetMessageTransferStatusUseCase
import com.wire.kalium.logic.feature.asset.GetMessageAssetUseCase
import com.wire.kalium.logic.feature.asset.MessageAssetResult
import com.wire.kalium.logic.feature.asset.upload.AssetUploadCompletion
import com.wire.kalium.logic.feature.asset.upload.AssetUploadParams
import com.wire.kalium.logic.feature.asset.upload.ForwardAssetUpload
import com.wire.kalium.logic.feature.asset.upload.ScheduleNewAssetMessageResult.Failure
import com.wire.kalium.logic.feature.asset.upload.ScheduleNewAssetMessageUseCaseImpl
import com.wire.kalium.logic.feature.asset.upload.StartTrackedAssetUploadResult
import com.wire.kalium.logic.feature.asset.upload.standaloneAsset
import com.wire.kalium.logic.feature.message.ForwardMessageResult.Rejection
import kotlin.uuid.Uuid

internal class ForwardAssetMessage(
    private val messages: MessageRepository,
    private val getAsset: GetMessageAssetUseCase,
    private val transferStatus: GetAssetMessageTransferStatusUseCase,
    private val scheduler: ScheduleNewAssetMessageUseCaseImpl,
    private val validateTarget: ValidateForwardTarget,
) {
    @Suppress("ReturnCount", "LongMethod")
    suspend operator fun invoke(
        source: Message.Regular,
        asset: AssetContent,
        origin: MessageContent.QuoteReference?,
        target: ConversationId,
        expectsReadConfirmation: Boolean,
    ): ForwardMessageResult {
        val name = asset.name.orEmpty()
        val sharing = scheduler.validateSharing(name, asset.mimeType)
        if (sharing is Either.Left) return sharing.value.toForwardResult()
        if (isMissing(source)) return ForwardMessageResult.Rejected(Rejection.SOURCE_ASSET_MISSING)

        val downloaded = when (val result = getAsset(source.conversationId, source.id).await()) {
            is MessageAssetResult.Success -> result
            is MessageAssetResult.Failure -> return if (isMissing(source)) {
                ForwardMessageResult.Rejected(Rejection.SOURCE_ASSET_MISSING)
            } else {
                ForwardMessageResult.Failed(result.coreFailure)
            }
        }
        when (val validation = validateTarget(target)) {
            is Either.Left -> return ForwardMessageResult.Failed(validation.value)
            is Either.Right -> (validation.value as? ForwardTarget.Rejected)?.let {
                return ForwardMessageResult.Rejected(it.reason)
            }
        }
        when (val current = messages.getMessageById(source.conversationId, source.id)) {
            is Either.Left -> return if (current.value == StorageFailure.DataNotFound) {
                ForwardMessageResult.Rejected(Rejection.SOURCE_UNAVAILABLE)
            } else {
                ForwardMessageResult.Failed(current.value)
            }
            is Either.Right -> {
                val message = current.value as? Message.Regular
                val currentAsset = message?.content?.standaloneAsset()?.value
                if (message == null || !message.isEligibleToForward() ||
                    currentAsset?.isCompleteForForwarding() != true || currentAsset.remoteData != asset.remoteData
                ) {
                    return ForwardMessageResult.Rejected(Rejection.SOURCE_NOT_FORWARDABLE)
                }
            }
        }

        val image = asset.metadata as? AssetContent.AssetMetadata.Image
        val video = asset.metadata as? AssetContent.AssetMetadata.Video
        val audio = asset.metadata as? AssetContent.AssetMetadata.Audio
        val params = AssetUploadParams(
            conversationId = target,
            assetDataPath = downloaded.decodedAssetPath,
            assetDataSize = downloaded.assetSize,
            assetName = name,
            assetMimeType = asset.mimeType,
            assetWidth = image?.width ?: video?.width,
            assetHeight = image?.height ?: video?.height,
            audioLengthInMs = audio?.durationMs ?: video?.durationMs ?: 0L,
            audioNormalizedLoudness = null,
            preview = null,
        )
        return when (val result = scheduler.startTracked(params, Uuid.random().toString(), ForwardAssetUpload(origin, expectsReadConfirmation))) {
            is StartTrackedAssetUploadResult.Failure -> result.reason.toForwardResult()
            is StartTrackedAssetUploadResult.Started -> {
                val operation = result.operation
                when (val completion = operation.awaitCompletion()) {
                    AssetUploadCompletion.Success -> ForwardMessageResult.Sent(operation.messageId)
                    AssetUploadCompletion.Cancelled -> ForwardMessageResult.Failed(StorageFailure.DataNotFound, operation.messageId)
                    is AssetUploadCompletion.Failure -> if (completion.coreFailure is NetworkFailure.NoNetworkConnection) {
                        ForwardMessageResult.Queued(operation.messageId)
                    } else {
                        ForwardMessageResult.Failed(completion.coreFailure, operation.messageId)
                    }
                }
            }
        }
    }

    private suspend fun isMissing(source: Message.Regular): Boolean =
        transferStatus(source.conversationId, source.id) == AssetTransferStatus.NOT_FOUND

    private fun Failure.toForwardResult(): ForwardMessageResult = when (this) {
        Failure.DisabledByTeam -> ForwardMessageResult.Rejected(Rejection.ASSET_SHARING_DISABLED)
        Failure.RestrictedFileType -> ForwardMessageResult.Rejected(Rejection.ASSET_TYPE_RESTRICTED)
        is Failure.Generic -> ForwardMessageResult.Failed(coreFailure)
    }
}
