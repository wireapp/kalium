/*
 * Wire
 * Copyright (C) 2024 Wire Swiss GmbH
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
package com.wire.kalium.logic.data.asset

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AssetMimeTypeTest {

    @Test
    fun givenSupportedVideoMimeTypes_whenCheckingAttachmentType_thenReturnsVideo() {
        for (mimeType in listOf("video/mp4", "video/webm", "video/3gpp", "video/mkv", "video/quicktime")) {
            assertEquals(AttachmentType.VIDEO, AttachmentType.fromMimeTypeString(mimeType), mimeType)
        }
    }

    @Test
    fun givenSupportedAudioMimeTypes_whenCheckingAttachmentType_thenReturnsAudio() {
        val mimeTypes = listOf(
            "audio/mp3", "audio/mp4", "audio/mpeg", "audio/ogg", "audio/wav", "audio/x-wav", "audio/x-pn-wav", "audio/x-m4a"
        )
        for (mimeType in mimeTypes) {
            assertEquals(AttachmentType.AUDIO, AttachmentType.fromMimeTypeString(mimeType), mimeType)
        }
    }

    @Test
    fun givenXM4AAudioMessage_whenVerifyingIfMimeTypeIsAudio_thenReturnAttachmentTypeGenericFile() = runTest {
        // given
        val audioMimeType = "audio/x-m4a-2" // Unknown Audio Mime Type

        // when
        val result = AttachmentType.fromMimeTypeString(audioMimeType)

        // then
        assertEquals(result, AttachmentType.GENERIC_FILE)
    }
}
