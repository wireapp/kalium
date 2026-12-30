/*
 * Wire
 * Copyright (C) 2025 Wire Swiss GmbH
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

package com.wire.kalium.logic

import com.wire.kalium.logger.DelicateLogMaskingApi
import com.wire.kalium.logger.LogMasking
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(DelicateLogMaskingApi::class)
class CoreLogicLogMaskingTest {

    private lateinit var root: File

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("log-masking-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        LogMasking.isRelaxed = false
        root.deleteRecursively()
    }

    @Test
    fun givenRelaxedConfig_whenCreatingCoreLogic_thenIdsAreLoggedInFull() {
        createCoreLogic(KaliumConfigs(enableCalling = false, isLogMaskingRelaxed = true))

        assertEquals(USER_ID.toString(), USER_ID.toLogString())
    }

    @Test
    fun givenDefaultConfig_whenCreatingCoreLogic_thenIdsAreMaskedAgain() {
        LogMasking.isRelaxed = true

        createCoreLogic(KaliumConfigs(enableCalling = false))

        assertEquals("9a1d6c0***@wire.com", USER_ID.toLogString())
    }

    private fun createCoreLogic(configs: KaliumConfigs) =
        CoreLogic(root.absolutePath, configs, "log-masking-test", useInMemoryStorage = true)

    private companion object {
        val USER_ID = UserId("9a1d6c0e-4b7f-4c55-9d0e-2f6b8a1c3d4e", "wire.com")
    }
}
