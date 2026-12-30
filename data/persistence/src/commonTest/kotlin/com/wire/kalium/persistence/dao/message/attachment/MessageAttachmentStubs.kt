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
package com.wire.kalium.persistence.dao.message.attachment

internal fun newMessageAttachmentEntity(assetId: String, index: Int = 0) = MessageAttachmentEntity(
    assetId = assetId,
    cellAsset = true,
    mimeType = "image/png",
    assetPath = null,
    assetSize = 128,
    localPath = "/tmp/$assetId",
    previewUrl = null,
    assetWidth = 64,
    assetHeight = 64,
    assetDuration = null,
    assetTransferStatus = "SAVED_INTERNALLY",
    contentUrl = null,
    contentHash = null,
    assetIndex = index,
    contentExpiresAt = null,
    isEditSupported = false,
)
