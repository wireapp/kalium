/* Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later */
package com.wire.kalium.share

import kotlin.test.Test
import kotlin.test.assertEquals

class SharePickerAppLockTest {
    @Test
    fun teamAppLockListsConversationsOnlyOnceTheHostUnlocked() {
        val picker = SharePicker(
            selfName = "self",
            appLock = true,
            files = null,
            conversations = listOf(SharePicker.Conversation("group", "wire.test", "Group", isGroup = true, acceptsFiles = true)),
        )
        assertEquals("APP_LOCK", picker.toKalium(appLockUnlocked = false).failureReason)
        assertEquals(listOf("group"), picker.toKalium(appLockUnlocked = true).conversations.map { it.conversationValue })
    }
}
