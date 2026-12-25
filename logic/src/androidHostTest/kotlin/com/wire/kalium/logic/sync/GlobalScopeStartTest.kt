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
package com.wire.kalium.logic.sync

import android.app.Application
import android.os.Build
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.wire.kalium.logic.GlobalKaliumScope
import com.wire.kalium.logic.GlobalNetwork
import com.wire.kalium.logic.feature.auth.AuthenticationScopeProvider
import com.wire.kalium.logic.feature.auth.LogoutCallbackManagerImpl
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.sync.periodic.UpdateApiVersionsWorker
import com.wire.kalium.network.HttpEngineConfig
import com.wire.kalium.persistence.db.PlatformDatabaseData
import com.wire.kalium.persistence.db.globalDatabaseProvider
import com.wire.kalium.persistence.kmmSettings.GlobalPrefProvider
import dev.mokkery.mock
import kotlinx.coroutines.Dispatchers
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU])
class GlobalScopeStartTest {

    @Test
    fun givenANewGlobalScope_whenItIsReady_thenTheVersionCheckIsScheduledAfterwards() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        fun scheduled() = WorkManager.getInstance(app).getWorkInfosForUniqueWork("${UpdateApiVersionsWorker.name}-periodic").get()

        newGlobalScope(app)
        assertEquals(0, scheduled().size)

        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, scheduled().size)
    }

    private fun newGlobalScope(app: Application): GlobalKaliumScope {
        val configs = KaliumConfigs()
        val engineConfig = HttpEngineConfig(emptyMap())
        return GlobalKaliumScope(
            globalDatabase = globalDatabaseProvider(PlatformDatabaseData(app), Dispatchers.Default, passphrase = null, enableWAL = false),
            globalPreferences = GlobalPrefProvider(app, shouldEncryptData = false),
            kaliumConfigs = configs,
            userSessionScopeProvider = lazy { error("No account is opened") },
            authenticationScopeProvider = AuthenticationScopeProvider("test", engineConfig),
            logoutCallbackManager = LogoutCallbackManagerImpl(),
            workSchedulerProvider = WorkSchedulerProviderImpl(app),
            audioNormalizedLoudnessBuilder = mock(),
            network = GlobalNetwork("test", configs, engineConfig),
        )
    }
}
