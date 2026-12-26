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
package com.wire.kalium.logic.feature.featureConfig

import app.cash.turbine.test
import com.wire.kalium.common.error.NetworkFailure
import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.error.StorageFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.configuration.ChannelsConfigurationStorage
import com.wire.kalium.logic.configuration.FileSharingStatus
import com.wire.kalium.logic.configuration.GuestRoomLinkStatus
import com.wire.kalium.logic.configuration.UserConfigDataSource
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.featureConfig.AllowedGlobalOperationsModel
import com.wire.kalium.logic.data.featureConfig.ChannelFeatureConfiguration
import com.wire.kalium.logic.data.featureConfig.ConferenceCallingModel
import com.wire.kalium.logic.data.featureConfig.ConfigsStatusModel
import com.wire.kalium.logic.data.featureConfig.E2EIConfigModel
import com.wire.kalium.logic.data.featureConfig.E2EIModel
import com.wire.kalium.logic.data.featureConfig.FeatureConfigModel
import com.wire.kalium.logic.data.featureConfig.FeatureConfigRepository
import com.wire.kalium.logic.data.featureConfig.FeatureConfigTest
import com.wire.kalium.logic.data.featureConfig.MeetingsConfigModel
import com.wire.kalium.logic.data.featureConfig.SelfDeletingMessagesConfigModel
import com.wire.kalium.logic.data.featureConfig.SelfDeletingMessagesModel
import com.wire.kalium.logic.data.user.SupportedProtocol
import com.wire.kalium.logic.data.featureConfig.Status
import com.wire.kalium.logic.data.message.SelfDeletionMapper.toTeamSelfDeleteTimer
import com.wire.kalium.logic.data.message.TeamSelfDeleteTimer
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.feature.channels.ChannelsFeatureConfigurationHandler
import com.wire.kalium.logic.feature.client.MLSClientManager
import com.wire.kalium.logic.feature.featureConfig.handler.AppLockConfigHandler
import com.wire.kalium.logic.feature.featureConfig.handler.AppsFeatureHandler
import com.wire.kalium.logic.feature.featureConfig.handler.ClassifiedDomainsConfigHandler
import com.wire.kalium.logic.feature.featureConfig.handler.ConferenceCallingConfigHandler
import com.wire.kalium.logic.feature.featureConfig.handler.ConsumableNotificationsConfigHandler
import com.wire.kalium.logic.feature.featureConfig.handler.E2EIConfigHandler
import com.wire.kalium.logic.feature.featureConfig.handler.FileSharingConfigHandler
import com.wire.kalium.logic.feature.featureConfig.handler.GuestRoomConfigHandler
import com.wire.kalium.logic.feature.featureConfig.handler.MLSConfigHandler
import com.wire.kalium.logic.feature.featureConfig.handler.MLSMigrationConfigHandler
import com.wire.kalium.logic.feature.keypackage.KeyPackageManager
import com.wire.kalium.logic.feature.featureConfig.handler.SecondFactorPasswordChallengeConfigHandler
import com.wire.kalium.logic.feature.featureConfig.handler.SelfDeletingMessagesConfigHandler
import com.wire.kalium.logic.feature.user.UpdateSupportedProtocolsAndResolveOneOnOnesUseCase
import com.wire.kalium.logic.featureFlags.BuildFileRestrictionState
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.framework.TestUser
import com.wire.kalium.logic.sync.receiver.handler.AllowedGlobalOperationsHandler
import com.wire.kalium.logic.sync.receiver.handler.AssetAuditLogConfigHandler
import com.wire.kalium.logic.sync.receiver.handler.CellsConfigHandler
import com.wire.kalium.logic.sync.receiver.handler.EnableUserProfileQRCodeConfigHandler
import com.wire.kalium.logic.sync.receiver.handler.MeetingsConfigHandler
import com.wire.kalium.logic.sync.receiver.handler.PreventAdminlessGroupsConfigHandler
import com.wire.kalium.logic.test_util.TestNetworkException
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangement
import com.wire.kalium.logic.util.arrangement.provider.CryptoTransactionProviderArrangementImpl
import com.wire.kalium.logic.util.shouldSucceed
import com.wire.kalium.persistence.TestUserDatabase
import com.wire.kalium.persistence.config.inMemoryUserConfigStorage
import com.wire.kalium.persistence.dao.SupportedProtocolEntity
import com.wire.kalium.persistence.dao.UserConfigDAO
import com.wire.kalium.util.DateTimeUtil
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.answering.throws
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.matcher.matches
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.DurationUnit
import kotlin.time.toDuration

class SyncFeatureConfigsUseCaseTest {

    private val dispatcher = StandardTestDispatcher()

    private fun runTest(testBody: suspend TestScope.() -> Unit) = runTest(dispatcher, testBody = testBody)

    // Registration must persist the actual server certificate policy before crypto resources exist.
    @Test
    fun registrationConfigurationPersistsE2eiWithoutARegisteredCryptoClient() = runTest {
        val config = FeatureConfigTest.newModel()
        val (arrangement, sync) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                config.copy(mlsModel = config.mlsModel.copy(
                    supportedProtocols = setOf(SupportedProtocol.PROTEUS, SupportedProtocol.MLS)
                ))
            )
            .withGetSupportedProtocolsReturning(null)
            .arrange()
        everySuspend {
            arrangement.cryptoTransactionProvider.transaction<Unit>(any(), any())
        } returns Either.Left(CoreFailure.MissingClientRegistration)

        assertEquals(Either.Right(Unit), sync.beforeClientRegistration())
        arrangement.userConfigRepository.getE2EISettings().shouldSucceed { assertTrue(it.isRequired) }
        verifySuspend(VerifyMode.not) { arrangement.cryptoTransactionProvider.transaction<Unit>(any(), any()) }
    }

    // A missing crypto client must not prevent independent server settings from being refreshed.
    @Test
    fun regularConfigurationSyncStillPropagatesMissingCryptoClient() = runTest {
        val config = FeatureConfigTest.newModel()
        val (arrangement, sync) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                config.copy(mlsModel = config.mlsModel.copy(
                    supportedProtocols = setOf(SupportedProtocol.PROTEUS, SupportedProtocol.MLS)
                ))
            )
            .withGetSupportedProtocolsReturning(null)
            .arrange()
        everySuspend {
            arrangement.cryptoTransactionProvider.transaction<Unit>(any(), any())
        } returns Either.Left(CoreFailure.MissingClientRegistration)

        assertEquals(Either.Left(CoreFailure.MissingClientRegistration), sync())
        arrangement.userConfigRepository.getE2EISettings().shouldSucceed { assertTrue(it.isRequired) }
    }

    @Test
    fun registrationConfigurationStillPropagatesStorageFailure() = runTest {
        val failure = IllegalStateException("Self-deletion settings cannot be read")
        val (arrangement, sync) = arrangement().arrange()
        everySuspend { arrangement.userConfigDAO.getTeamSettingsSelfDeletionStatus() } throws failure

        assertEquals(Either.Left(StorageFailure.Generic(failure)), sync.beforeClientRegistration())
        assertEquals(Either.Left(StorageFailure.DataNotFound), arrangement.userConfigRepository.getE2EISettings())
    }

    @Test
    fun previousConfigurationReadFailureDoesNotPreventRegularSyncFromApplyingServerSettings() = runTest {
        val failure = IllegalStateException("Self-deletion settings cannot be read")
        val (arrangement, sync) = arrangement().arrange()
        everySuspend { arrangement.userConfigDAO.getTeamSettingsSelfDeletionStatus() } throws failure

        assertEquals(Either.Right(Unit), sync())

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userConfigDAO.setTeamSettingsSelfDeletionStatus(any())
            arrangement.userConfigDAO.setAsyncNotificationsEnabled(true)
            arrangement.userConfigDAO.setMeetingsEnabled(true)
        }
    }

    @Test
    fun optionalConfigurationWriteFailureDoesNotStopRegularSyncAndCanBeRetried() = runTest {
        val failure = IllegalStateException("Consumable-notification settings cannot be saved")
        val (arrangement, sync) = arrangement().arrange()
        everySuspend { arrangement.userConfigDAO.setAsyncNotificationsEnabled(any()) } throws failure

        assertEquals(Either.Left(StorageFailure.Generic(failure)), sync())
        verifySuspend(VerifyMode.exactly(1)) { arrangement.userConfigDAO.setMeetingsEnabled(true) }

        everySuspend { arrangement.userConfigDAO.setAsyncNotificationsEnabled(any()) } returns Unit
        assertEquals(Either.Right(Unit), sync())
        verifySuspend(VerifyMode.exactly(1)) { arrangement.userConfigDAO.setMeetingsEnabled(true) }
    }

    @Test
    fun channelConfigurationWriteFailureIsPropagatedAfterLaterSettingsAreApplied() = runTest {
        val failure = StorageFailure.Generic(IllegalStateException("Channel settings cannot be saved"))
        val setup = arrangement()
        val storage = mock<ChannelsConfigurationStorage>()
        everySuspend { storage.persistChannelsConfiguration(any()) } returns Either.Left(failure)
        setup.channelsConfigurationStorage = storage
        val (arrangement, sync) = setup.arrange()

        assertEquals(Either.Left(failure), sync())

        verifySuspend(VerifyMode.exactly(1)) { arrangement.userConfigDAO.setAsyncNotificationsEnabled(true) }
        verifySuspend(VerifyMode.exactly(1)) { arrangement.userConfigDAO.setMeetingsEnabled(true) }
    }

    @Test
    fun regularSyncReturnsTheFirstFailureAfterAttemptingLaterSettings() = runTest {
        val firstFailure = IllegalStateException("Consumable-notification settings cannot be saved")
        val laterFailure = IllegalStateException("Meetings settings cannot be saved")
        val (arrangement, sync) = arrangement().arrange()
        everySuspend { arrangement.userConfigDAO.setAsyncNotificationsEnabled(any()) } throws firstFailure
        everySuspend { arrangement.userConfigDAO.setMeetingsEnabled(any()) } throws laterFailure

        assertEquals(Either.Left(StorageFailure.Generic(firstFailure)), sync())

        verifySuspend(VerifyMode.exactly(1)) { arrangement.userConfigDAO.setMeetingsEnabled(true) }
    }

    @Test
    fun optionalConfigurationWriteFailureStillStopsRegistrationSync() = runTest {
        val failure = IllegalStateException("Consumable-notification settings cannot be saved")
        val (arrangement, sync) = arrangement().arrange()
        everySuspend { arrangement.userConfigDAO.setAsyncNotificationsEnabled(any()) } throws failure

        assertEquals(Either.Left(StorageFailure.Generic(failure)), sync.beforeClientRegistration())

        verifySuspend(VerifyMode.not) { arrangement.userConfigDAO.setMeetingsEnabled(any()) }
    }

    @Test
    fun finalConfigurationWriteFailureIsPropagated() = runTest {
        val failure = IllegalStateException("Meetings settings cannot be saved")
        val (arrangement, sync) = arrangement().arrange()
        everySuspend { arrangement.userConfigDAO.setMeetingsEnabled(any()) } throws failure

        assertEquals(Either.Left(StorageFailure.Generic(failure)), sync())
    }

    @Test
    fun givenSecondFactorChallengeIsEnabled_whenSyncing_thenItShouldBeStoredAsRequired() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsReturning(
                Either.Right(
                    FeatureConfigTest.newModel(
                        secondFactorPasswordChallengeModel = ConfigsStatusModel(Status.ENABLED)
                    )
                )
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.isSecondFactorPasswordChallengeRequired().shouldSucceed {
            assertTrue(it)
        }
    }

    @Test
    fun givenSecondFactorChallengeIsDisabled_whenSyncing_thenItShouldBeStoredAsNotRequired() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsReturning(
                Either.Right(
                    FeatureConfigTest.newModel(
                        secondFactorPasswordChallengeModel = ConfigsStatusModel(Status.DISABLED)
                    )
                )
            )
            .withGetSupportedProtocolsReturning(null)
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.isSecondFactorPasswordChallengeRequired().shouldSucceed {
            assertFalse(it)
        }
    }

    @Test
    fun givenConferenceCallingIsEnabled_whenSyncing_thenItShouldBeStoredAsEnabled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(conferenceCallingModel = ConferenceCallingModel(Status.ENABLED, false))
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.isConferenceCallingEnabled().shouldSucceed {
            assertTrue(it)
        }
    }

    @Test
    fun givenConferenceCallingIsDisasbled_whenSyncing_thenItShouldBeStoredAsDisabled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(conferenceCallingModel = ConferenceCallingModel(Status.DISABLED, false))
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.isConferenceCallingEnabled().shouldSucceed {
            assertFalse(it)
        }
    }

    @Test
    fun givenFileSharingIsEnabled_whenSyncing_thenShouldStoreAsEnabled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(fileSharingModel = ConfigsStatusModel(Status.ENABLED))
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.isFileSharingEnabled().shouldSucceed {
            assertEquals(FileSharingStatus.Value.EnabledAll, it.state)
        }
    }

    @Test
    fun givenFileSharingIsEnabledWithoutChange_whenSyncing_thenShouldStoreAsDisabled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(fileSharingModel = ConfigsStatusModel(Status.ENABLED))
            )
            .withLocalSharingEnabledReturning(
                status = true,
                isStatusChanged = false
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.isFileSharingEnabled().shouldSucceed {
            assertFalse { it.isStatusChanged!! }
        }
    }

    @Test
    fun givenFileSharingIsDisabled_whenSyncing_thenShouldStoreAsDisabled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(fileSharingModel = ConfigsStatusModel(Status.DISABLED))
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.isFileSharingEnabled().shouldSucceed {
            assertEquals(FileSharingStatus.Value.Disabled, it.state)
        }
    }

    @Test
    fun givenFileSharingIsDisabledWithoutChange_whenSyncing_thenShouldStoreChangedAsFalse() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(fileSharingModel = ConfigsStatusModel(Status.DISABLED))
            )
            .withLocalSharingEnabledReturning(
                status = false,
                isStatusChanged = false
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.isFileSharingEnabled().shouldSucceed {
            assertFalse { it.isStatusChanged!! }
        }
    }

    @Test
    fun givenFileSharingChangedFromDisabledToEnabled_whenSyncing_thenShouldStoreChangedAsTrue() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(fileSharingModel = ConfigsStatusModel(Status.ENABLED))
            )
            .withLocalSharingEnabledReturning(
                status = false,
                isStatusChanged = false
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.isFileSharingEnabled().shouldSucceed {
            assertTrue { it.isStatusChanged!! }
            FileSharingStatus(
                state = FileSharingStatus.Value.EnabledAll,
                isStatusChanged = false
            )
        }
    }

    @Test
    fun givenFileSharingChangedFromEnabledToDisabled_whenSyncing_thenShouldStoreChangedAsTrue() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(fileSharingModel = ConfigsStatusModel(Status.DISABLED))
            )
            .withLocalSharingEnabledReturning(
                status = true,
                isStatusChanged = false
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.isFileSharingEnabled().shouldSucceed {
            assertTrue { it.isStatusChanged!! }
            assertEquals(FileSharingStatus.Value.Disabled, it.state)
        }
    }

    @Test
    fun givenGuestRoomLinkIsEnabledWithoutChange_whenSyncing_thenShouldStoreAsDisabled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(guestRoomLink = ConfigsStatusModel(Status.ENABLED))
            )
            .withGuestRoomLinkEnabledReturning(
                GuestRoomLinkStatus(
                    isGuestRoomLinkEnabled = true,
                    isStatusChanged = false
                )
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.getGuestRoomLinkStatus().shouldSucceed {
            assertFalse { it.isStatusChanged!! }
        }
    }

    @Test
    fun givenGuestRoomLinkIsDisabledWithoutChange_whenSyncing_thenShouldStoreChangedAsFalse() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(guestRoomLink = ConfigsStatusModel(Status.DISABLED))
            )
            .withGuestRoomLinkEnabledReturning(
                GuestRoomLinkStatus(
                    isGuestRoomLinkEnabled = false,
                    isStatusChanged = false
                )
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.getGuestRoomLinkStatus().shouldSucceed {
            assertFalse { it.isStatusChanged!! }
        }
    }

    @Test
    fun givenGuestLinkChangedFromEnabledToDisabled_whenSyncing_thenShouldStoreChangedAsTrue() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(guestRoomLink = ConfigsStatusModel(Status.DISABLED))
            )
            .withGuestRoomLinkEnabledReturning(
                GuestRoomLinkStatus(
                    isGuestRoomLinkEnabled = true,
                    isStatusChanged = false
                )
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.getGuestRoomLinkStatus().shouldSucceed {
            assertTrue { it.isStatusChanged!! }
            assertFalse { it.isGuestRoomLinkEnabled!! }
        }
    }

    @Test
    fun givenFileGuestLinkChangedFromDisabledToEnabled_whenSyncing_thenShouldStoreChangedAsTrue() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(guestRoomLink = ConfigsStatusModel(Status.ENABLED))
            )
            .withGuestRoomLinkEnabledReturning(
                GuestRoomLinkStatus(
                    isGuestRoomLinkEnabled = false,
                    isStatusChanged = false
                )
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.getGuestRoomLinkStatus().shouldSucceed {
            assertTrue { it.isStatusChanged!! }
            assertTrue { it.isGuestRoomLinkEnabled!! }
        }
    }

    @Test
    fun givenRepositoryCallFailWithInvalidCredentials_thenOperationDeniedIsReturned() = runTest {
        val operationDeniedException = TestNetworkException.operationDenied
        val (arrangement, getFileSharingStatusUseCase) = arrangement()
            .withRemoteFeatureConfigsReturning(Either.Left(NetworkFailure.ServerMiscommunication(operationDeniedException)))
            .arrange()

        getFileSharingStatusUseCase.invoke()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.featureConfigRepository.getFeatureConfigs()
        }
    }

    @Test
    fun givenRepositoryCallFailWithUserThatNotInTheTeam_thenNoTeamIsReturned() = runTest {
        val noTeamException = TestNetworkException.noTeam
        val (arrangement, getFileSharingStatusUseCase) = arrangement()
            .withRemoteFeatureConfigsReturning(Either.Left(NetworkFailure.ServerMiscommunication(noTeamException)))
            .arrange()

        getFileSharingStatusUseCase.invoke()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.featureConfigRepository.getFeatureConfigs()
        }
    }

    @Test
    fun givenRemoteConfigIsEnable_whenBuildConfigIsNoRestriction_thenStateIsEnableAll() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(fileSharingModel = ConfigsStatusModel(Status.ENABLED))
            )
            .withLocalSharingEnabledReturning(
                status = true,
                isStatusChanged = false
            )
            .withBuildConfigFileSharing(BuildFileRestrictionState.NoRestriction)
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.isFileSharingEnabled().shouldSucceed {
            assertEquals(FileSharingStatus.Value.EnabledAll, it.state)
        }
    }

    @Test
    fun givenRemoteConfigIsEnable_whenBuildConfigIsRestrictSome_thenStateIsRestrictSome() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(fileSharingModel = ConfigsStatusModel(Status.ENABLED))
            )
            .withLocalSharingEnabledReturning(
                status = true,
                isStatusChanged = false
            )
            .withBuildConfigFileSharing(BuildFileRestrictionState.AllowSome(listOf("png", "jpg")))
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.isFileSharingEnabled().shouldSucceed {
            assertEquals(FileSharingStatus.Value.EnabledSome(listOf("png", "jpg")), it.state)
        }
    }

    @Test
    fun givenRemoteConfigIsDisable_whenBuildConfigIsRestrictSome_thenStateIsDisable() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(fileSharingModel = ConfigsStatusModel(Status.DISABLED))
            )
            .withBuildConfigFileSharing(BuildFileRestrictionState.AllowSome(listOf("png", "jpg")))
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.isFileSharingEnabled().shouldSucceed {
            assertEquals(FileSharingStatus.Value.Disabled, it.state)
        }
    }

    @Test
    fun givenRemoteConfigIsDisable_whenBuildConfigIsNoRestriction_thenStateIsDisable() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(fileSharingModel = ConfigsStatusModel(Status.DISABLED))
            )
            .withBuildConfigFileSharing(BuildFileRestrictionState.NoRestriction)
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.isFileSharingEnabled().shouldSucceed {
            assertEquals(FileSharingStatus.Value.Disabled, it.state)
        }
    }

    @Test
    fun givenTeamSettingsSelfDeletionIsDisabledInKaliumConfigs_whenSyncing_thenItDisablesIt() = runTest {
        val (arrangement, getTeamSettingsSelfDeletionStatusUseCase) = arrangement()
            .withKaliumConfigs { it.copy(selfDeletingMessages = false) }
            .withSetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        getTeamSettingsSelfDeletionStatusUseCase.invoke()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userConfigDAO.setTeamSettingsSelfDeletionStatus(
                matches {
                    it.isStatusChanged == null && it.selfDeletionTimerEntity.toTeamSelfDeleteTimer() == TeamSelfDeleteTimer.Disabled
                }
            )
        }
    }

    @Test
    fun givenNewEnabledWithNullEnforcedTimeoutTeamSettingsSelfDeletionEvent_whenSyncing_thenItIsJustEnabled() = runTest {
        val expectedSelfDeletingMessagesModel = SelfDeletingMessagesModel(
            config = SelfDeletingMessagesConfigModel(null),
            status = Status.ENABLED
        )
        val (arrangement, getTeamSettingsSelfDeletionStatusUseCase) = arrangement()
            .withRemoteFeatureConfigsReturning(
                Either.Right(FeatureConfigTest.newModel(selfDeletingMessagesModel = expectedSelfDeletingMessagesModel))
            )
            .withSetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        getTeamSettingsSelfDeletionStatusUseCase.invoke()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userConfigDAO.setTeamSettingsSelfDeletionStatus(
                matches {
                    it.isStatusChanged == false && it.selfDeletionTimerEntity.toTeamSelfDeleteTimer() == TeamSelfDeleteTimer.Enabled
                }
            )
        }
    }

    @Test
    fun givenZeroEnforcedTeamSettingsSelfDeletionEvent_whenSyncing_thenItIsJustEnabled() = runTest {
        val expectedSelfDeletingMessagesModel = SelfDeletingMessagesModel(
            config = SelfDeletingMessagesConfigModel(0L),
            status = Status.ENABLED
        )
        val (arrangement, getTeamSettingsSelfDeletionStatusUseCase) = arrangement()
            .withRemoteFeatureConfigsReturning(
                Either.Right(FeatureConfigTest.newModel(selfDeletingMessagesModel = expectedSelfDeletingMessagesModel))
            )
            .withSetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        getTeamSettingsSelfDeletionStatusUseCase.invoke()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userConfigDAO.setTeamSettingsSelfDeletionStatus(
                matches {
                    it.isStatusChanged == false && it.selfDeletionTimerEntity.toTeamSelfDeleteTimer() == TeamSelfDeleteTimer.Enabled
                }
            )
        }
    }

    @Test
    fun givenNewEnforcedTeamSettingsSelfDeletionEvent_whenSyncing_thenItMapsToEnforced() = runTest {
        val enforcedTimeoutInMs = 3600000L
        val expectedSelfDeletingMessagesModel = SelfDeletingMessagesModel(
            config = SelfDeletingMessagesConfigModel(enforcedTimeoutInMs),
            status = Status.ENABLED
        )
        val (arrangement, getTeamSettingsSelfDeletionStatusUseCase) = arrangement()
            .withRemoteFeatureConfigsReturning(
                Either.Right(FeatureConfigTest.newModel(selfDeletingMessagesModel = expectedSelfDeletingMessagesModel))
            )
            .withSetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        getTeamSettingsSelfDeletionStatusUseCase.invoke()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userConfigDAO.setTeamSettingsSelfDeletionStatus(
                matches {
                    it.isStatusChanged == false && it.selfDeletionTimerEntity.toTeamSelfDeleteTimer() == TeamSelfDeleteTimer.Enforced(
                        enforcedTimeoutInMs.toDuration(
                            DurationUnit.SECONDS
                        )
                    )
                }
            )
        }
    }

    @Test
    fun givenE2EIIsDisabled_whenSyncing_thenItShouldBeStoredAsDisabled() = runTest {
        val e2EIModel = E2EIModel(E2EIConfigModel("url", 10_000L, false, null), Status.DISABLED)
        val expectedGracePeriodEnd = DateTimeUtil.currentInstant().plus(10_000.toDuration(DurationUnit.SECONDS))
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(e2EIModel = e2EIModel)
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.getE2EISettings().shouldSucceed {
            assertFalse(it.isRequired)
            assertEquals("url", it.discoverUrl)

            val gracePeriodsDiff = it.gracePeriodEnd?.minus(expectedGracePeriodEnd)?.inWholeMilliseconds ?: Long.MAX_VALUE
            assertTrue(gracePeriodsDiff > -1000 || gracePeriodsDiff < 1000)
        }
    }


    @Test
    fun givenE2EIIsEnabled_whenSyncing_thenItShouldBeStoredAsEnabled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel()
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.userConfigRepository.getE2EISettings().shouldSucceed {
            assertTrue(it.isRequired)
        }
    }

    @Test
    fun givenChannelsAreDisabled_whenSyncing_thenItShouldBeStoredAsDisabled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(channelFeatureConfiguration = ChannelFeatureConfiguration.Disabled)
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.channelsConfigurationStorage.observePersistedChannelsConfiguration().test {
            assertEquals(ChannelFeatureConfiguration.Disabled, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenChannelsAreEnabled_whenSyncing_thenItShouldBeStoredCorrectlyAsEnabled() = runTest {
        val expectedConfiguration = ChannelFeatureConfiguration.Enabled(
            ChannelFeatureConfiguration.TeamUserType.ADMINS_ONLY, ChannelFeatureConfiguration.TeamUserType.EVERYONE_IN_THE_TEAM
        )
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(channelFeatureConfiguration = expectedConfiguration)
            )
            .withGetTeamSettingsSelfDeletionStatusSuccessful()
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        arrangement.channelsConfigurationStorage.observePersistedChannelsConfiguration().test {
            assertEquals(expectedConfiguration, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun givenAsyncNotificationsAreEnabled_whenSyncing_thenItShouldBeStoredCorrectlyAsEnabled() = runTest {
        val expectedModel = ConfigsStatusModel(Status.ENABLED)
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(asyncNotificationsModel = expectedModel)
            )
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userConfigDAO.setAsyncNotificationsEnabled(true)
        }
    }

    @Test
    fun givenAsyncNotificationsAreDisabled_whenSyncing_thenItShouldBeStoredCorrectlyAsDisabled() = runTest {
        val expectedModel = ConfigsStatusModel(Status.DISABLED)
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(asyncNotificationsModel = expectedModel)
            )
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userConfigDAO.setAsyncNotificationsEnabled(false)
        }
    }

    @Test
    fun givenAsyncNotificationsNotPresent_whenSyncing_thenItShouldNotBeCalled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(asyncNotificationsModel = null)
            )
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        verifySuspend(VerifyMode.not) {
            arrangement.userConfigDAO.setAsyncNotificationsEnabled(any())
        }
    }

    @Test
    fun givenMlsConversationResetIsEnabled_whenSyncing_thenItShouldBeStoredCorrectlyAsEnabled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(
                    allowedGlobalOperationsModel = AllowedGlobalOperationsModel(
                        mlsConversationsReset = true,
                        status = Status.ENABLED,
                    )
                )
            )
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userConfigDAO.setMlsConversationsResetEnabled(true)
        }
    }

    @Test
    fun givenMlsConversationResetIsDisabled_whenSyncing_thenItShouldBeStoredCorrectlyAsDisabled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(
                    allowedGlobalOperationsModel = AllowedGlobalOperationsModel(
                        mlsConversationsReset = true,
                        status = Status.DISABLED,
                    )
                )
            )
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userConfigDAO.setMlsConversationsResetEnabled(false)
        }
    }

    @Test
    fun givenMlsConversationResetNotPresent_whenSyncing_thenItShouldNotBeCalled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(allowedGlobalOperationsModel = null)
            )
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        verifySuspend(VerifyMode.not) {
            arrangement.userConfigDAO.setMlsConversationsResetEnabled(any())
        }
    }

    @Test
    fun givenAppsFeatureIsEnabled_whenSyncing_thenHandlerIsCalledWithEnabled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(appsModel = ConfigsStatusModel(Status.ENABLED))
            )
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userConfigDAO.setAppsEnabled(true)
        }
    }

    @Test
    fun givenAppsFeatureIsDisabled_whenSyncing_thenHandlerIsCalledWithDisabled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(appsModel = ConfigsStatusModel(Status.DISABLED))
            )
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userConfigDAO.setAppsEnabled(false)
        }
    }

    @Test
    fun givenAppsFeatureNotPresent_whenSyncing_thenHandlerIsNotCalled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(
                FeatureConfigTest.newModel(appsModel = null)
            )
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        verifySuspend(VerifyMode.not) {
            arrangement.userConfigDAO.setAppsEnabled(any())
        }
    }

    @Test
    fun givenMeetingsFeatureIsEnabled_whenSyncing_thenSetMeetingsEnabled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(FeatureConfigTest.newModel(meetingsConfigModel = MeetingsConfigModel(Status.ENABLED)))
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userConfigDAO.setMeetingsEnabled(true)
        }
    }

    @Test
    fun givenMeetingsFeatureWasDisabledAndIsEnabled_whenSyncing_thenClearLastSlowSyncCompletionInstant() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(FeatureConfigTest.newModel(meetingsConfigModel = MeetingsConfigModel(Status.ENABLED)))
            .withGetSupportedProtocolsReturning(null)
            .withMeetingsEnabledReturning(false)
            .arrange()

        syncFeatureConfigsUseCase()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.slowSyncRepository.clearLastSlowSyncCompletionInstant()
        }
    }

    @Test
    fun givenMeetingsFeatureIsDisabled_whenSyncing_thenSetMeetingsDisabled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(FeatureConfigTest.newModel(meetingsConfigModel = MeetingsConfigModel(Status.DISABLED)))
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userConfigDAO.setMeetingsEnabled(false)
        }
    }

    @Test
    fun givenMeetingsFeatureNotPresent_whenSyncing_thenSetMeetingsDisabled() = runTest {
        val (arrangement, syncFeatureConfigsUseCase) = arrangement()
            .withRemoteFeatureConfigsSucceeding(FeatureConfigTest.newModel(meetingsConfigModel = null))
            .withGetSupportedProtocolsReturning(null)
            .arrange()

        syncFeatureConfigsUseCase()

        verifySuspend(VerifyMode.exactly(1)) {
            arrangement.userConfigDAO.setMeetingsEnabled(false)
        }
    }

    @Test
    fun givenPremiumFlagEnabledDisabledOrMissing_whenSyncing_thenPersistStatusWithDisabledDefault() = runTest {
        for (status in listOf(Status.ENABLED, Status.DISABLED, null)) {
            val (arrangement, useCase) = arrangement()
                .withRemoteFeatureConfigsSucceeding(
                    FeatureConfigTest.newModel().copy(meetingsPremiumConfigModel = status?.let { MeetingsConfigModel(it) })
                )
                .withGetSupportedProtocolsReturning(null)
                .arrange()
            useCase()
            verifySuspend(VerifyMode.exactly(1)) {
                arrangement.userConfigDAO.setMeetingsPremiumEnabled(status == Status.ENABLED)
            }
        }
    }

    @OptIn(ExperimentalStdlibApi::class)
    private fun TestScope.arrangement() = Arrangement(coroutineContext[CoroutineDispatcher]!! as TestDispatcher)

    private class Arrangement(dispatcher: TestDispatcher) :
        CryptoTransactionProviderArrangement by CryptoTransactionProviderArrangementImpl() {
        private val inMemoryStorage = inMemoryUserConfigStorage()
        private val userDatabase = TestUserDatabase(TestUser.ENTITY_ID, dispatcher)
        var channelsConfigurationStorage = ChannelsConfigurationStorage(userDatabase.builder.metadataDAO)
        var kaliumConfigs = KaliumConfigs()
        val userConfigDAO: UserConfigDAO = mock<UserConfigDAO>(mode = MockMode.autoUnit)
        val slowSyncRepository: SlowSyncRepository = mock(mode = MockMode.autoUnit)

        var userConfigRepository: UserConfigRepository = UserConfigDataSource(
            inMemoryStorage,
            userConfigDAO,
            kaliumConfigs.fileRestrictionState
        )
            private set
        val featureConfigRepository = mock<FeatureConfigRepository>(mode = MockMode.autoUnit)
        val updateSupportedProtocolsAndResolveOneOnOnes = mock<UpdateSupportedProtocolsAndResolveOneOnOnesUseCase>(mode = MockMode.autoUnit)

        private lateinit var syncFeatureConfigsUseCase: SyncFeatureConfigsUseCase

        init {
            runBlocking {
                withRemoteFeatureConfigsReturning(Either.Right(FeatureConfigTest.newModel()))
                withGuestRoomLinkEnabledReturning(
                    GuestRoomLinkStatus(
                        isGuestRoomLinkEnabled = true,
                        isStatusChanged = false
                    )
                )
                withMeetingsEnabledReturning(false)
                withGetSupportedProtocolsReturning(null)
                withGetTeamSettingsSelfDeletionStatusSuccessful()
            }
        }

        fun withBuildConfigFileSharing(
            state: BuildFileRestrictionState
        ) = apply {
            kaliumConfigs = kaliumConfigs.copy(fileRestrictionState = lazy { state })
            userConfigRepository = UserConfigDataSource(
                inMemoryStorage,
                userConfigDAO,
                kaliumConfigs.fileRestrictionState
            )
        }

        suspend fun withRemoteFeatureConfigsSucceeding(featureConfigModel: FeatureConfigModel) =
            withRemoteFeatureConfigsReturning(Either.Right(featureConfigModel))

        suspend fun withRemoteFeatureConfigsReturning(result: Either<NetworkFailure, FeatureConfigModel>) = apply {
            everySuspend {
                featureConfigRepository.getFeatureConfigs()
            } returns result
        }

        suspend fun withLocalSharingEnabledReturning(
            status: Boolean,
            isStatusChanged: Boolean?
        ) = apply {
            userConfigRepository.setFileSharingStatus(
                status,
                isStatusChanged
            )
        }

        suspend fun withGuestRoomLinkEnabledReturning(guestRoomLinkStatus: GuestRoomLinkStatus) = apply {
            inMemoryStorage.persistGuestRoomLinkFeatureFlag(
                guestRoomLinkStatus.isGuestRoomLinkEnabled ?: false,
                guestRoomLinkStatus.isStatusChanged
            )
        }

        suspend fun withGetTeamSettingsSelfDeletionStatusSuccessful() = apply {
            everySuspend {
                userConfigDAO.getTeamSettingsSelfDeletionStatus()
            } returns null
        }

        suspend fun withSetTeamSettingsSelfDeletionStatusSuccessful() = apply {
            everySuspend {
                userConfigDAO.setTeamSettingsSelfDeletionStatus(any())
            } returns Unit
        }

        suspend fun withGetSupportedProtocolsReturning(result: Set<SupportedProtocolEntity>?) = apply {
            everySuspend {
                userConfigDAO.getSupportedProtocols()
            } returns result
        }

        suspend fun withMeetingsEnabledReturning(enabled: Boolean) = apply {
            everySuspend {
                userConfigDAO.isMeetingsEnabled()
            } returns enabled
        }

        fun withKaliumConfigs(changeConfigs: (KaliumConfigs) -> KaliumConfigs) = apply {
            this.kaliumConfigs = changeConfigs(this.kaliumConfigs)
        }

        fun arrange(): Pair<Arrangement, SyncFeatureConfigsUseCase> {
            syncFeatureConfigsUseCase = SyncFeatureConfigsUseCaseImpl(
                featureConfigRepository,
                GuestRoomConfigHandler(userConfigRepository, kaliumConfigs.guestRoomLink),
                FileSharingConfigHandler(userConfigRepository),
                MLSConfigHandler(
                    userConfigRepository,
                    updateSupportedProtocolsAndResolveOneOnOnes,
                    cryptoTransactionProvider,
                    lazy { mock<MLSClientManager>(mode = MockMode.autoUnit) }
                ),
                MLSMigrationConfigHandler(
                    userConfigRepository,
                    updateSupportedProtocolsAndResolveOneOnOnes,
                    cryptoTransactionProvider,
                    lazy { mock<KeyPackageManager>(mode = MockMode.autoUnit) }
                ),
                ClassifiedDomainsConfigHandler(userConfigRepository),
                ConferenceCallingConfigHandler(userConfigRepository),
                SecondFactorPasswordChallengeConfigHandler(userConfigRepository),
                SelfDeletingMessagesConfigHandler(userConfigRepository, kaliumConfigs.selfDeletingMessages),
                E2EIConfigHandler(userConfigRepository),
                AppLockConfigHandler(userConfigRepository),
                ChannelsFeatureConfigurationHandler(channelsConfigurationStorage),
                ConsumableNotificationsConfigHandler(userConfigRepository),
                AllowedGlobalOperationsHandler(userConfigRepository),
                CellsConfigHandler(userConfigRepository),
                AppsFeatureHandler(userConfigRepository),
                EnableUserProfileQRCodeConfigHandler(userConfigRepository),
                AssetAuditLogConfigHandler(userConfigRepository),
                PreventAdminlessGroupsConfigHandler(userConfigRepository),
                MeetingsConfigHandler(userConfigRepository, slowSyncRepository),
            )
            return this to syncFeatureConfigsUseCase
        }

    }
}
