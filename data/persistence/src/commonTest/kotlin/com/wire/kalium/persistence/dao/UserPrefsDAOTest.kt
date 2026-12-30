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

package com.wire.kalium.persistence.dao

import com.wire.kalium.persistence.BaseDatabaseTest
import com.wire.kalium.persistence.config.AppLockConfigEntity
import com.wire.kalium.persistence.config.ClassifiedDomainsEntity
import com.wire.kalium.persistence.config.IsFileSharingEnabledEntity
import com.wire.kalium.persistence.config.IsGuestRoomLinkEnabledEntity
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

internal class UserPrefsDAOTest : BaseDatabaseTest() {

    private lateinit var db: UserDatabaseBuilder
    private val selfUserId = UserIDEntity("selfValue", "selfDomain")

    @BeforeTest
    fun setUp() {
        deleteDatabase(selfUserId)
        db = createDatabase(selfUserId, encryptedDBSecret, true)
    }

    @Test
    fun givenBooleanSettings_whenPersistingThem_thenTheyCanBeReadAndAreStoredUnderTheirKeys() = runTest(dispatcher) {
        val prefs = db.userPrefsDAO
        for (enabled in listOf(false, true)) {
            prefs.persistConferenceCalling(enabled)
            prefs.persistReadReceipts(enabled)
            prefs.persistLinkPreviews(enabled)
            prefs.persistSecondFactorPasswordChallengeStatus(enabled)
            prefs.persistScreenshotCensoring(enabled)

            assertEquals(enabled, prefs.isConferenceCallingEnabled(), "conference calling")
            assertEquals(enabled, prefs.areReadReceiptsEnabled().first(), "read receipts")
            assertEquals(enabled, prefs.isLinkPreviewsEnabled().first(), "link previews")
            assertEquals(enabled, prefs.isSecondFactorPasswordChallengeRequired(), "second factor password challenge")
            assertEquals(enabled, prefs.isScreenshotCensoringEnabledFlow().first(), "screenshot censoring")
            listOf(
                "enable_conference_calling",
                "enable_read_receipts",
                "enable_link_previews",
                "require_second_factor_password_challenge",
                "enable_screenshot_censoring"
            ).forEach { key -> assertEquals(enabled.toString(), db.metadataDAO.valueByKey(key), key) }
        }
    }

    @Test
    fun givenSerializedSettings_whenPersistingThem_thenTheyCanBeReadAndAreStoredUnderTheirKeys() = runTest(dispatcher) {
        val prefs = db.userPrefsDAO
        for (status in listOf(true, false)) {
            prefs.persistFileSharingStatus(status, null)
            assertEquals(IsFileSharingEnabledEntity(status, null), prefs.isFileSharingEnabled())

            prefs.persistGuestRoomLinkFeatureFlag(status, isStatusChanged = false)
            assertEquals(IsGuestRoomLinkEnabledEntity(status, false), prefs.isGuestRoomLinkEnabled())
        }

        val classifiedDomains = ClassifiedDomainsEntity(true, listOf("bella.com", "anta.wire"))
        prefs.persistClassifiedDomainsStatus(classifiedDomains.status, classifiedDomains.trustedDomains)
        assertEquals(classifiedDomains, prefs.isClassifiedDomainsEnabledFlow().first())

        val appLock = AppLockConfigEntity(enforceAppLock = true, inactivityTimeoutSecs = 60, isStatusChanged = false)
        prefs.persistAppLockStatus(appLock.enforceAppLock, appLock.inactivityTimeoutSecs, appLock.isStatusChanged)
        assertEquals(appLock, prefs.appLockStatus())

        listOf("file_sharing", "guest_room_link", "enable_classified_domains", "app_lock").forEach { key ->
            assertNotNull(db.metadataDAO.valueByKey(key), key)
        }
    }

    @Test
    fun givenDefaultProtocolIsSetToMls_whenGettingItsValue_thenItShouldBeMls() = runTest(dispatcher) {
        db.userPrefsDAO.persistDefaultProtocol(SupportedProtocolEntity.MLS)

        assertEquals(SupportedProtocolEntity.MLS, db.userPrefsDAO.defaultProtocol())
        assertEquals("MLS", db.metadataDAO.valueByKey("default_protocol"))
    }

    @Test
    fun whenMarkingFileSharingAsNotified_thenIsChangedIsSetToFalse() = runTest(dispatcher) {
        db.userPrefsDAO.persistFileSharingStatus(true, true)

        db.userPrefsDAO.setFileSharingAsNotified()

        assertEquals(IsFileSharingEnabledEntity(true, false), db.userPrefsDAO.isFileSharingEnabled())
    }

    @Test
    fun givenClassifiedDomainsStatusIsNotSet_whenGettingItsValue_thenItShouldBeNull() = runTest(dispatcher) {
        assertNull(db.userPrefsDAO.isClassifiedDomainsEnabledFlow().first())
    }

    @Test
    fun givenLinkPreviewsConfigIsNotSet_whenGettingItsValue_thenItShouldBeFalseByDefault() = runTest(dispatcher) {
        assertFalse(db.userPrefsDAO.isLinkPreviewsEnabled().first())
    }

    @Test
    fun givenPasswordChallengeRequirementIsNotSet_whenGettingItsValue_thenItShouldBeFalseByDefault() = runTest(dispatcher) {
        assertFalse(db.userPrefsDAO.isSecondFactorPasswordChallengeRequired())
    }

    @Test
    fun givenDefaultProtocolIsNotSet_whenGettingItsValue_thenItShouldBeProteus() = runTest(dispatcher) {
        assertEquals(SupportedProtocolEntity.PROTEUS, db.userPrefsDAO.defaultProtocol())
    }
}
