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
package com.wire.kalium.persistence.config

import app.cash.turbine.test
import com.wire.kalium.persistence.BaseDatabaseTest
import com.wire.kalium.persistence.dao.UserIDEntity
import com.wire.kalium.persistence.dao.UserConfigDAO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class UserConfigDAOTest : BaseDatabaseTest() {

    private lateinit var userConfigDAO: UserConfigDAO
    private val selfUserId = UserIDEntity("selfValue", "selfDomain")
     init {
         Dispatchers.setMain(dispatcher)
     }

    @BeforeTest
    fun setUp() {
        deleteDatabase(selfUserId)
        val db = createDatabase(selfUserId, encryptedDBSecret, enableWAL = true)
        userConfigDAO = db.userConfigDAO
    }

    @Test
    fun givenValidEnabledTeamSettingsSelfDeletingStatus_whenGettingItsValue_thenItShouldBeRetrievedCorrectly() = runTest {
        val teamSettingsSelfDeletionStatusEntity = TeamSettingsSelfDeletionStatusEntity(
            selfDeletionTimerEntity = SelfDeletionTimerEntity.Enabled,
            isStatusChanged = false
        )
        userConfigDAO.setTeamSettingsSelfDeletionStatus(teamSettingsSelfDeletionStatusEntity)
        userConfigDAO.getTeamSettingsSelfDeletionStatus().let {
            assertIs<SelfDeletionTimerEntity.Enabled>(it?.selfDeletionTimerEntity)
            assertEquals(teamSettingsSelfDeletionStatusEntity.selfDeletionTimerEntity, it?.selfDeletionTimerEntity)
            assertFalse(it?.isStatusChanged!!)
        }
    }

    @Test
    fun givenValidEnforcedTeamSettingsSelfDeletingStatus_whenGettingItsValue_thenItShouldBeRetrievedCorrectly() = runTest {
        val enforcedTimeout = 1000.seconds
        val teamSettingsSelfDeletionStatusEntity = TeamSettingsSelfDeletionStatusEntity(
            selfDeletionTimerEntity = SelfDeletionTimerEntity.Enforced(enforcedTimeout),
            isStatusChanged = false
        )
        userConfigDAO.setTeamSettingsSelfDeletionStatus(teamSettingsSelfDeletionStatusEntity)
        userConfigDAO.getTeamSettingsSelfDeletionStatus().let {
            assertTrue(it?.selfDeletionTimerEntity is SelfDeletionTimerEntity.Enforced)
            val retrievedDuration = it.selfDeletionTimerEntity.enforcedDuration
            assertEquals(enforcedTimeout, retrievedDuration)
            assertFalse(it.isStatusChanged!!)
        }
    }

    @Test
    fun givenValidDisabledTeamSettingsSelfDeletingStatus_whenObservingItsValue_thenItShouldBeRetrievedCorrectly() = runTest {
        val teamSettingsSelfDeletionStatusEntity = TeamSettingsSelfDeletionStatusEntity(
            selfDeletionTimerEntity = SelfDeletionTimerEntity.Disabled,
            isStatusChanged = false
        )
        userConfigDAO.setTeamSettingsSelfDeletionStatus(teamSettingsSelfDeletionStatusEntity)

        userConfigDAO.getTeamSettingsSelfDeletionStatus().also {
            assertIs<SelfDeletionTimerEntity.Disabled>(it?.selfDeletionTimerEntity)
            assertFalse(it?.isStatusChanged!!)
        }
    }

    @Test
    fun givenValidEnabledTeamSettingsSelfDeletingStatus_whenObservingItsValue_thenItShouldBeRetrievedCorrectly() = runTest {
        userConfigDAO.observeTeamSettingsSelfDeletingStatus().test {
            val firstNullValue = awaitItem()
            assertNull(firstNullValue)

            val expectedFirstValue = TeamSettingsSelfDeletionStatusEntity(
                selfDeletionTimerEntity = SelfDeletionTimerEntity.Enabled,
                isStatusChanged = false
            )

            userConfigDAO.setTeamSettingsSelfDeletionStatus(expectedFirstValue)
            val firstValue = awaitItem()
            assertEquals(expectedFirstValue, firstValue)

            val expectedSecondValue = TeamSettingsSelfDeletionStatusEntity(
                selfDeletionTimerEntity = SelfDeletionTimerEntity.Disabled,
                isStatusChanged = true
            )
            userConfigDAO.setTeamSettingsSelfDeletionStatus(expectedSecondValue)
            val secondValue = awaitItem()
            assertEquals(expectedSecondValue, secondValue)

            val thirdExpectedValue = expectedSecondValue.copy(isStatusChanged = false)
            userConfigDAO.setTeamSettingsSelfDeletionStatus(thirdExpectedValue)
            val thirdValue = awaitItem()
            assertEquals(thirdExpectedValue, thirdValue)
        }
    }

    @Test
    fun givenE2EIRotationCheckpoint_whenStoredAndDeleted_thenItCanNoLongerBeRead() = runTest {
        val checkpoint = "opaque-rotation-checkpoint"

        userConfigDAO.setE2EIRotationCheckpoint(checkpoint)
        assertEquals(checkpoint, userConfigDAO.getE2EIRotationCheckpoint())

        userConfigDAO.deleteE2EIRotationCheckpoint()
        assertNull(userConfigDAO.getE2EIRotationCheckpoint())
    }

    @Test
    fun givenMlsFaultyKeysRepairFingerprint_whenStoredAndCleared_thenItCanNoLongerBeRead() = runTest {
        val fingerprint = "repair-fingerprint"

        userConfigDAO.setMlsFaultyKeysRepairFingerprint(fingerprint)
        assertEquals(fingerprint, userConfigDAO.getMlsFaultyKeysRepairFingerprint())

        userConfigDAO.setMlsFaultyKeysRepairFingerprint(null)
        assertNull(userConfigDAO.getMlsFaultyKeysRepairFingerprint())
    }

    @Test
    fun givenShouldJoinPendingMLSConversationsIsUpdated_whenObserving_thenLatestValueIsEmitted() = runTest {
        userConfigDAO.observeShouldJoinPendingMLSConversations().test {
            assertFalse(awaitItem())

            userConfigDAO.setShouldJoinPendingMLSConversations(true)
            assertTrue(awaitItem())

            userConfigDAO.setShouldJoinPendingMLSConversations(false)
            assertFalse(awaitItem())
        }
    }

    @Test
    fun givenNoPremiumConfig_whenUpdatingPremium_thenDefaultToDisabledAndKeepMeetingsUnchanged() = runTest {
        assertFalse(userConfigDAO.isMeetingsPremiumEnabled())
        userConfigDAO.setMeetingsEnabled(false)
        userConfigDAO.observeIsMeetingsPremiumEnabled().test {
            assertFalse(awaitItem())
            userConfigDAO.setMeetingsPremiumEnabled(true)
            assertTrue(awaitItem())
            assertTrue(userConfigDAO.isMeetingsPremiumEnabled())
            assertFalse(userConfigDAO.isMeetingsEnabled())
            userConfigDAO.setMeetingsPremiumEnabled(false)
            assertFalse(awaitItem())
            assertFalse(userConfigDAO.isMeetingsPremiumEnabled())
            cancelAndIgnoreRemainingEvents()
        }
    }
}
