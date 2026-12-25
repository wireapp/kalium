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

import com.wire.kalium.logic.data.giphy.GiphyDataSource
import com.wire.kalium.logic.data.giphy.GiphyRepository
import com.wire.kalium.logic.feature.asset.ValidateAssetFileTypeUseCase
import com.wire.kalium.logic.feature.asset.upload.ScheduleNewAssetMessageUseCase
import com.wire.kalium.logic.feature.giphy.DownloadGifUseCase
import com.wire.kalium.logic.feature.giphy.DownloadGifUseCaseImpl
import com.wire.kalium.logic.feature.giphy.GetGifSuggestionsUseCase
import com.wire.kalium.logic.feature.giphy.GetGifSuggestionsUseCaseImpl
import com.wire.kalium.logic.feature.giphy.GetTrendingGifsUseCase
import com.wire.kalium.logic.feature.giphy.GetTrendingGifsUseCaseImpl
import com.wire.kalium.logic.feature.giphy.SearchGifsUseCase
import com.wire.kalium.logic.feature.giphy.SearchGifsUseCaseImpl
import com.wire.kalium.logic.feature.giphy.SendGifMessageUseCase
import com.wire.kalium.logic.feature.giphy.SendGifMessageUseCaseImpl
import com.wire.kalium.logic.feature.message.SendTextMessageUseCase
import com.wire.kalium.logic.feature.user.ObserveFileSharingStatusUseCase
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import kotlinx.coroutines.CoroutineScope
import dev.zacsweers.metro.Provides

@BindingContainer
internal interface GiphyBindings {
    @Binds val GiphyDataSource.bind: GiphyRepository
    @Binds val SearchGifsUseCaseImpl.bind: SearchGifsUseCase
    @Binds val GetTrendingGifsUseCaseImpl.bind: GetTrendingGifsUseCase
    @Binds val GetGifSuggestionsUseCaseImpl.bind: GetGifSuggestionsUseCase
    @Binds val DownloadGifUseCaseImpl.bind: DownloadGifUseCase

    companion object {
        @Provides
        fun sendGifMessage(
            sendTextMessage: SendTextMessageUseCase,
            sendAssetMessage: ScheduleNewAssetMessageUseCase,
            observeFileSharingStatus: ObserveFileSharingStatusUseCase,
            validateAssetFileType: ValidateAssetFileTypeUseCase,
            @AccountCoroutineScope coroutineScope: CoroutineScope,
        ): SendGifMessageUseCase = SendGifMessageUseCaseImpl(
            sendText = { conversationId, text, quotedMessageId ->
                sendTextMessage(conversationId, text, quotedMessageId = quotedMessageId)
            },
            sendAssetMessage = sendAssetMessage,
            observeFileSharingStatus = observeFileSharingStatus,
            validateAssetFileType = validateAssetFileType,
            scope = coroutineScope,
        )
    }
}
