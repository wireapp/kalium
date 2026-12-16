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

package com.wire.kalium.network.api.authenticated.featureConfigs

import com.wire.kalium.network.api.model.SupportedProtocolDTO
import kotlin.time.Instant
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

@Serializable
data class FeatureConfigResponse(
    @SerialName("appLock")
    val appLock: FeatureConfigData.AppLock,
    @SerialName("classifiedDomains")
    val classifiedDomains: FeatureConfigData.ClassifiedDomains,
    @SerialName("conferenceCalling")
    val conferenceCalling: FeatureConfigData.ConferenceCalling,
    @SerialName("conversationGuestLinks")
    val conversationGuestLinks: FeatureConfigData.ConversationGuestLinks,
    @SerialName("digitalSignatures")
    val digitalSignatures: FeatureConfigData.DigitalSignatures,
    @SerialName("fileSharing")
    val fileSharing: FeatureConfigData.FileSharing,
    @SerialName("legalhold")
    val legalHold: FeatureConfigData.Legalhold,
    @SerialName("searchVisibility")
    val searchVisibility: FeatureConfigData.SearchVisibility,
    @SerialName("selfDeletingMessages")
    val selfDeletingMessages: FeatureConfigData.SelfDeletingMessages,
    @SerialName("sndFactorPasswordChallenge")
    val sndFactorPasswordChallenge: FeatureConfigData.SecondFactorPasswordChallenge,
    @SerialName("sso")
    val sso: FeatureConfigData.SSO,
    @SerialName("validateSAMLemails")
    val validateSAMLEmails: FeatureConfigData.ValidateSAMLEmails,
    @SerialName("mls")
    val mls: FeatureConfigData.MLS?,
    @SerialName("mlsE2EId")
    val mlsE2EI: FeatureConfigData.E2EI?,
    @SerialName("mlsMigration")
    val mlsMigration: FeatureConfigData.MLSMigration?,
    @SerialName("channels")
    val channels: FeatureConfigData.Channels?,
    @SerialName("allowedGlobalOperations")
    val allowedGlobalOperations: FeatureConfigData.AllowedGlobalOperations?,
    @SerialName("consumableNotifications")
    val consumableNotifications: FeatureConfigData.ConsumableNotifications?,
    @SerialName("cells")
    val cells: FeatureConfigData.Cells?,
    @SerialName("cellsInternal")
    val cellsInternal: FeatureConfigData.CellsInternal?,
    @SerialName("apps")
    val apps: FeatureConfigData.Apps?,
    @SerialName("simplifiedUserConnectionRequestQRCode")
    val enableUserProfileQRCode: FeatureConfigData.EnableUserProfileQRCode?,
    @SerialName("assetAuditLog")
    val assetAuditLog: FeatureConfigData.AssetAuditLog?,
    @SerialName("preventAdminlessGroups")
    val preventAdminlessGroups: FeatureConfigData.PreventAdminlessGroups?,
    @SerialName("meetings")
    val meetings: FeatureConfigData.Meetings?,
    @SerialName("meetingsPremium")
    val meetingsPremium: FeatureConfigData.MeetingsPremium? = null,
)

@Serializable
enum class FeatureFlagStatusDTO {
    @SerialName("enabled")
    ENABLED,

    @SerialName("disabled")
    DISABLED
}

@Serializable
data class ConferenceCallingConfigDTO(
    @SerialName("useSFTForOneToOneCalls")
    val useSFTForOneToOneCalls: Boolean
)

@Serializable
data class AppLockConfigDTO(
    @SerialName("enforceAppLock")
    val enforceAppLock: Boolean,
    @SerialName("inactivityTimeoutSecs")
    val inactivityTimeoutSecs: Int
)

@Serializable
data class ClassifiedDomainsConfigDTO(
    @SerialName("domains")
    val domains: List<String>
)

@Serializable
data class MLSConfigDTO(
    @SerialName("defaultProtocol")
    val defaultProtocol: SupportedProtocolDTO,
    @SerialName("supportedProtocols")
    val supportedProtocols: List<SupportedProtocolDTO> = listOf(SupportedProtocolDTO.PROTEUS),
    @SerialName("allowedCipherSuites")
    val allowedCipherSuites: List<Int>,
    @SerialName("defaultCipherSuite")
    val defaultCipherSuite: Int
)

@Serializable
data class MLSMigrationConfigDTO(
    // migration start timestamp
    @SerialName("startTime")
    val startTime: Instant?,
    // timestamp of the date until the migration has to finalise
    @SerialName("finaliseRegardlessAfter")
    val finaliseRegardlessAfter: Instant?
)

@Serializable
data class ChannelsConfigDTO(
    @SerialName("allowed_to_create_channels")
    val allowedToCreateChannels: TeamUserType,
    @SerialName("allowed_to_open_channels")
    val allowedToOpenChannels: TeamUserType,
) {
    @Serializable
    enum class TeamUserType {
        @SerialName("admins")
        ADMINS,

        @SerialName("team-members")
        TEAM_MEMBERS,

        @SerialName("everyone")
        EVERYONE,
    }
}

@Serializable
data class SelfDeletingMessagesConfigDTO(
    @SerialName("enforcedTimeoutSeconds")
    val enforcedTimeoutSeconds: Long?
)

@Serializable
data class E2EIConfigDTO(
    @SerialName("acmeDiscoveryUrl")
    val url: String?,
    @SerialName("crlProxy")
    val crlProxy: String?,
    @SerialName("useProxyOnMobile")
    val shouldUseProxy: Boolean?,
    @SerialName("verificationExpiration")
    val verificationExpirationSeconds: Long
)

@Serializable
data class AllowedGlobalOperationsConfigDTO(
    @SerialName("mlsConversationReset")
    val mlsConversationsReset: Boolean = false,
)

@OptIn(ExperimentalSerializationApi::class)
@JsonClassDiscriminator("name")
@Serializable
sealed class FeatureConfigData {

    @Serializable
    data class Unknown(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("appLock")
    @Serializable
    data class AppLock(
        @SerialName("config")
        val config: AppLockConfigDTO,
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("classifiedDomains")
    @Serializable
    data class ClassifiedDomains(
        @SerialName("config")
        val config: ClassifiedDomainsConfigDTO,
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("conferenceCalling")
    @Serializable
    data class ConferenceCalling(
        @SerialName("status")
        val status: FeatureFlagStatusDTO,
        @SerialName("config")
        val config: ConferenceCallingConfigDTO? // TODO make it non optional when the minimum supported API is v6
    ) : FeatureConfigData()

    @SerialName("conversationGuestLinks")
    @Serializable
    data class ConversationGuestLinks(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("digitalSignatures")
    @Serializable
    data class DigitalSignatures(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("fileSharing")
    @Serializable
    data class FileSharing(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("legalhold")
    @Serializable
    data class Legalhold(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("searchVisibility")
    @Serializable
    data class SearchVisibility(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("selfDeletingMessages")
    @Serializable
    data class SelfDeletingMessages(
        @SerialName("config")
        val config: SelfDeletingMessagesConfigDTO,
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("sndFactorPasswordChallenge")
    @Serializable
    data class SecondFactorPasswordChallenge(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("sso")
    @Serializable
    data class SSO(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("validateSAMLemails")
    @Serializable
    data class ValidateSAMLEmails(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("mls")
    @Serializable
    data class MLS(
        @SerialName("config")
        val config: MLSConfigDTO,
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("mlsE2EId")
    @Serializable
    data class E2EI(
        @SerialName("config")
        val config: E2EIConfigDTO,
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("mlsMigration")
    @Serializable
    data class MLSMigration(
        @SerialName("config")
        val config: MLSMigrationConfigDTO,
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("channels")
    @Serializable
    data class Channels(
        @SerialName("config")
        val config: ChannelsConfigDTO?,
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("allowedGlobalOperations")
    @Serializable
    data class AllowedGlobalOperations(
        @SerialName("config")
        val config: AllowedGlobalOperationsConfigDTO,
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("consumableNotifications")
    @Serializable
    data class ConsumableNotifications(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("cells")
    @Serializable
    data class Cells(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("cellsInternal")
    @Serializable
    data class CellsInternal(
        @SerialName("status")
        val status: FeatureFlagStatusDTO,
        @SerialName("config")
        val config: CellsInternalConfigDTO,
    ) : FeatureConfigData()

    @SerialName("apps")
    @Serializable
    data class Apps(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("simplifiedUserConnectionRequestQRCode")
    @Serializable
    data class EnableUserProfileQRCode(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("assetAuditLog")
    @Serializable
    data class AssetAuditLog(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("preventAdminlessGroups")
    @Serializable
    data class PreventAdminlessGroups(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("meetings")
    @Serializable
    data class Meetings(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @SerialName("meetingsPremium")
    @Serializable
    data class MeetingsPremium(
        @SerialName("status")
        val status: FeatureFlagStatusDTO
    ) : FeatureConfigData()

    @Serializable
    data class CellsInternalConfigDTO(
        @SerialName("backend")
        val backend: CellsInternalBackendConfigDTO?,
        @SerialName("collabora")
        val collabora: CellsInternalCollaboraConfigDTO?,
        @SerialName("storage")
        val storage: CellsInternalStorageConfigDTO?,
    )

    @Serializable
    data class CellsInternalBackendConfigDTO(
        @SerialName("url")
        val url: String,
    )

    @Serializable
    data class CellsInternalCollaboraConfigDTO(
        @SerialName("edition")
        val edition: String,
    )

    @Serializable
    data class CellsInternalStorageConfigDTO(
        @SerialName("perUserQuotaBytes")
        val perUserQuotaBytes: Long,
    )
}
