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
package com.wire.kalium.logic.feature.asset

import com.wire.kalium.logic.feature.asset.GetAssetSizeLimitUseCase.AssetSizeLimits.ASSET_SIZE_DEFAULT_LIMIT_BYTES
import com.wire.kalium.logic.feature.asset.GetAssetSizeLimitUseCase.AssetSizeLimits.ASSET_SIZE_TEAM_USER_LIMIT_BYTES
import com.wire.kalium.logic.feature.asset.GetAssetSizeLimitUseCase.AssetSizeLimits.IMAGE_SIZE_LIMIT_BYTES
import com.wire.kalium.logic.feature.user.IsSelfATeamMemberUseCase
import com.wire.kalium.logic.test_util.TestKaliumDispatcher
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.mock
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class GetAssetSizeLimitUseCaseTest {

    @Test
    fun givenAnImageAsset_whenGettingTheSizeLimit_thenTheSizeLimitIsCorrect() = runTest(dispatcher.default) {
        val isImage = true
        val hasUserTeam = true
        val (_, getAssetSizeLimit) = Arrangement()
            .withIsSelfATeamMember(hasUserTeam)
            .arrange()

        val assetLimit = getAssetSizeLimit(isImage)

        assertEquals(assetLimit, IMAGE_SIZE_LIMIT_BYTES)
    }

    @Test
    fun givenAGenericAssetFromANonTeamUser_whenGettingTheSizeLimit_thenTheSizeLimitIsCorrect() = runTest(dispatcher.default) {
        val isImage = false
        val hasUserTeam = false
        val (_, getAssetSizeLimit) = Arrangement()
            .withIsSelfATeamMember(hasUserTeam)
            .arrange()

        val assetLimit = getAssetSizeLimit(isImage)

        assertEquals(assetLimit, ASSET_SIZE_DEFAULT_LIMIT_BYTES)
    }

    @Test
    fun givenAGenericAssetFromATeamUser_whenGettingTheSizeLimit_thenTheSizeLimitIsCorrect() = runTest(dispatcher.default) {
        val isImage = false
        val hasUserTeam = true
        val (_, getAssetSizeLimit) = Arrangement()
            .withIsSelfATeamMember(hasUserTeam)
            .arrange()

        val assetLimit = getAssetSizeLimit(isImage)

        assertEquals(assetLimit, ASSET_SIZE_TEAM_USER_LIMIT_BYTES)
    }

    private class Arrangement {
        val isSelfATeamMember = mock<IsSelfATeamMemberUseCase>(mode = MockMode.autoUnit)

        suspend fun withIsSelfATeamMember(hasUserTeam: Boolean) = apply {
            everySuspend {
                isSelfATeamMember.invoke()
            } returns hasUserTeam
        }

        fun arrange() = this to GetAssetSizeLimitUseCaseImpl(isSelfATeamMember, dispatcher)
    }

    companion object {
        private val dispatcher = TestKaliumDispatcher
    }
}
