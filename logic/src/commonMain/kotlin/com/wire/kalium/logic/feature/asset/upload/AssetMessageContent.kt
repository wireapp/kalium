/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.logic.feature.asset.upload

import com.wire.kalium.logic.data.message.MessageContent

internal fun MessageContent.standaloneAsset(): MessageContent.Asset? =
    (if (this is MessageContent.Forward) body else this) as? MessageContent.Asset

/** Replaces the staged asset while retaining the envelope that identifies a forward. */
internal fun MessageContent.withUploadedAsset(asset: MessageContent.Asset): MessageContent.Regular =
    if (this is MessageContent.Forward) copy(body = asset) else asset

internal data class ForwardAssetUpload(
    val origin: MessageContent.QuoteReference?,
    val expectsReadConfirmation: Boolean,
)
