/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */

package com.wire.kalium.logic.feature.giphy


/**
 * GIF search and sending through the backend's Giphy proxy.
 * Search requests go through the Wire backend; GIF files load directly from Giphy's CDN.
 */
public class GiphyScope internal constructor(private val account: GiphyAccessors) {
    public val searchGifs: SearchGifsUseCase get() = account.searchGifs
    public val getTrendingGifs: GetTrendingGifsUseCase get() = account.getTrendingGifs
    public val getGifSuggestions: GetGifSuggestionsUseCase get() = account.getGifSuggestions
    public val downloadGif: DownloadGifUseCase get() = account.downloadGif
    public val sendGifMessage: SendGifMessageUseCase get() = account.sendGifMessage
}

/** What [GiphyScope] reads from the account graph. Each read creates only the object that is read. */
internal interface GiphyAccessors {
    val searchGifs: SearchGifsUseCase
    val getTrendingGifs: GetTrendingGifsUseCase
    val getGifSuggestions: GetGifSuggestionsUseCase
    val downloadGif: DownloadGifUseCase
    val sendGifMessage: SendGifMessageUseCase
}
