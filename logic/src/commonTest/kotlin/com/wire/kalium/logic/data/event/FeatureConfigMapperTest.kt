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

package com.wire.kalium.logic.data.event

import com.wire.kalium.logic.data.featureConfig.FeatureConfigMapper
import com.wire.kalium.logic.data.featureConfig.FeatureConfigMapperImpl
import com.wire.kalium.logic.data.featureConfig.Status
import com.wire.kalium.network.api.authenticated.featureConfigs.AllowedGlobalOperationsConfigDTO
import com.wire.kalium.network.api.authenticated.featureConfigs.AppLockConfigDTO
import com.wire.kalium.network.api.authenticated.featureConfigs.ClassifiedDomainsConfigDTO
import com.wire.kalium.network.api.authenticated.featureConfigs.ConferenceCallingConfigDTO
import com.wire.kalium.network.api.authenticated.featureConfigs.E2EIConfigDTO
import com.wire.kalium.network.api.authenticated.featureConfigs.FeatureConfigData
import com.wire.kalium.network.api.authenticated.featureConfigs.FeatureConfigResponse
import com.wire.kalium.network.api.authenticated.featureConfigs.FeatureFlagStatusDTO
import com.wire.kalium.network.api.authenticated.featureConfigs.MLSConfigDTO
import com.wire.kalium.network.api.authenticated.featureConfigs.MLSMigrationConfigDTO
import com.wire.kalium.network.api.authenticated.featureConfigs.SelfDeletingMessagesConfigDTO
import com.wire.kalium.network.api.model.SupportedProtocolDTO
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class FeatureConfigMapperTest {

    @Test
    fun givenApiModelResponse_whenMappingToModel_thenEachFeatureShouldBeMappedCorrectly() {
        val (arrangement, mapper) = Arrangement().arrange()

        val model = mapper.fromDTO(arrangement.featureConfigResponse)

        assertEquals(Status.ENABLED, model.mlsModel.status, "MLS")
        assertEquals(Status.ENABLED, model.mlsMigrationModel?.status, "MLS migration")
        assertEquals(Instant.DISTANT_FUTURE, model.mlsMigrationModel?.startTime, "MLS migration start")
        assertEquals(Instant.DISTANT_FUTURE, model.mlsMigrationModel?.endTime, "MLS migration end")
        assertEquals(Status.ENABLED, model.classifiedDomainsModel.status, "classified domains")
        assertEquals(listOf("wire.com"), model.classifiedDomainsModel.config.domains, "classified domains list")
        assertEquals(Status.ENABLED, model.appLockModel.status, "app lock")
        assertEquals(Status.ENABLED, model.selfDeletingMessagesModel.status, "self-deleting messages")
        assertEquals(0L, model.selfDeletingMessagesModel.config.enforcedTimeoutSeconds, "self-deleting messages timeout")
        assertEquals(Status.ENABLED, model.fileSharingModel.status, "file sharing")
        assertEquals(Status.ENABLED, model.guestRoomLinkModel.status, "guest room link")
        assertEquals(Status.ENABLED, model.conferenceCallingModel.status, "conference calling")
        assertEquals(Status.ENABLED, model.meetingsConfigModel?.status, "meetings")
    }

    @Test
    fun givenApiModelResponse_whenMappingStatusToModel_thenShouldBeMappedCorrectly() {
        val (_, mapper) = Arrangement().arrange()

        val model = mapper.fromDTO(FeatureFlagStatusDTO.DISABLED)

        assertEquals(Status.DISABLED, model)
    }

    @Test
    fun givenPremiumFlagEnabledDisabledOrAbsent_whenMapping_thenMapPremiumIndependently() {
        val (arrangement, mapper) = Arrangement().arrange()
        for (status in listOf(FeatureFlagStatusDTO.ENABLED, FeatureFlagStatusDTO.DISABLED, null)) {
            val response = arrangement.featureConfigResponse.copy(
                meetingsPremium = status?.let { FeatureConfigData.MeetingsPremium(it) }
            )
            val model = mapper.fromDTO(response)
            assertEquals(status?.let { mapper.fromDTO(it) }, model.meetingsPremiumConfigModel?.status)
            assertEquals(Status.ENABLED, model.meetingsConfigModel?.status)
        }
    }

    private class Arrangement {
        val featureConfigResponse = FeatureConfigResponse(
            FeatureConfigData.AppLock(
                AppLockConfigDTO(true, 0),
                FeatureFlagStatusDTO.ENABLED
            ),
            FeatureConfigData.ClassifiedDomains(
                ClassifiedDomainsConfigDTO(listOf("wire.com")),
                FeatureFlagStatusDTO.ENABLED
            ),
            FeatureConfigData.ConferenceCalling(FeatureFlagStatusDTO.ENABLED, ConferenceCallingConfigDTO(false)),
            FeatureConfigData.ConversationGuestLinks(FeatureFlagStatusDTO.ENABLED),
            FeatureConfigData.DigitalSignatures(FeatureFlagStatusDTO.ENABLED),
            FeatureConfigData.FileSharing(FeatureFlagStatusDTO.ENABLED),
            FeatureConfigData.Legalhold(FeatureFlagStatusDTO.ENABLED),
            FeatureConfigData.SearchVisibility(FeatureFlagStatusDTO.ENABLED),
            FeatureConfigData.SelfDeletingMessages(SelfDeletingMessagesConfigDTO(0), FeatureFlagStatusDTO.ENABLED),
            FeatureConfigData.SecondFactorPasswordChallenge(FeatureFlagStatusDTO.ENABLED),
            FeatureConfigData.SSO(FeatureFlagStatusDTO.ENABLED),
            FeatureConfigData.ValidateSAMLEmails(FeatureFlagStatusDTO.ENABLED),
            FeatureConfigData.MLS(
                MLSConfigDTO(
                    SupportedProtocolDTO.MLS,
                    listOf(SupportedProtocolDTO.MLS),
                    listOf(1),
                    1
                ), FeatureFlagStatusDTO.ENABLED
            ),
            FeatureConfigData.E2EI(
                E2EIConfigDTO("url", null, false, 1_000_000L),
                FeatureFlagStatusDTO.ENABLED
            ),
            FeatureConfigData.MLSMigration(
                MLSMigrationConfigDTO(
                    Instant.DISTANT_FUTURE,
                    Instant.DISTANT_FUTURE
                ),
                FeatureFlagStatusDTO.ENABLED
            ),
            FeatureConfigData.Channels(null, FeatureFlagStatusDTO.DISABLED),
            FeatureConfigData.AllowedGlobalOperations(
                AllowedGlobalOperationsConfigDTO(),
                FeatureFlagStatusDTO.DISABLED
            ),
            FeatureConfigData.ConsumableNotifications(FeatureFlagStatusDTO.DISABLED),
            FeatureConfigData.Cells(FeatureFlagStatusDTO.DISABLED),
            FeatureConfigData.CellsInternal(
                status = FeatureFlagStatusDTO.DISABLED,
                config = FeatureConfigData.CellsInternalConfigDTO(null, null, null),
            ),
            FeatureConfigData.Apps(FeatureFlagStatusDTO.DISABLED),
            FeatureConfigData.EnableUserProfileQRCode(FeatureFlagStatusDTO.ENABLED),
            FeatureConfigData.AssetAuditLog(FeatureFlagStatusDTO.ENABLED),
            FeatureConfigData.PreventAdminlessGroups(FeatureFlagStatusDTO.ENABLED),
            FeatureConfigData.Meetings(FeatureFlagStatusDTO.ENABLED),
        )

        val mapper: FeatureConfigMapper = FeatureConfigMapperImpl()

        fun arrange() = this to mapper
    }
}
