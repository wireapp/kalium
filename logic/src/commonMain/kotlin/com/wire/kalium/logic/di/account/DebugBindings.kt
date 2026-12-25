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

package com.wire.kalium.logic.di.account

import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.sync.SlowSyncRepository
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.data.user.UserRepository
import com.wire.kalium.logic.feature.backup.CreateObfuscatedCopyUseCase
import com.wire.kalium.logic.feature.backup.legacy.LegacyBackupArchiveWriter
import com.wire.kalium.logic.feature.debug.BreakSessionUseCase
import com.wire.kalium.logic.feature.debug.BreakSessionUseCaseImpl
import com.wire.kalium.logic.feature.debug.ChangeProfilingUseCase
import com.wire.kalium.logic.feature.debug.DebugFeedConversationUseCase
import com.wire.kalium.logic.feature.debug.DebugFeedConversationUseCaseImpl
import com.wire.kalium.logic.feature.debug.DisableEventProcessingUseCase
import com.wire.kalium.logic.feature.debug.DisableEventProcessingUseCaseImpl
import com.wire.kalium.logic.feature.debug.EstablishSessionUseCase
import com.wire.kalium.logic.feature.debug.EstablishSessionUseCaseImpl
import com.wire.kalium.logic.feature.debug.GetConversationCryptoStatsUseCase
import com.wire.kalium.logic.feature.debug.GetConversationCryptoStatsUseCaseImpl
import com.wire.kalium.logic.feature.debug.GetConversationEpochFromCCUseCase
import com.wire.kalium.logic.feature.debug.GetConversationEpochFromCCUseCaseImpl
import com.wire.kalium.logic.feature.debug.GetCryptoServiceReportUseCase
import com.wire.kalium.logic.feature.debug.GetCryptoServiceReportUseCaseImpl
import com.wire.kalium.logic.feature.debug.GetDebugE2EICertificateExpirationUseCase
import com.wire.kalium.logic.feature.debug.GetDebugE2EICertificateExpirationUseCaseImpl
import com.wire.kalium.logic.feature.debug.GetFeatureConfigUseCase
import com.wire.kalium.logic.feature.debug.GetFeatureConfigUseCaseImpl
import com.wire.kalium.logic.feature.debug.GetSqlCipherVersionUseCase
import com.wire.kalium.logic.feature.debug.ObserveDatabaseLoggerStateUseCase
import com.wire.kalium.logic.feature.debug.ObserveDebugCRLExpirationAfterOneMinuteUseCase
import com.wire.kalium.logic.feature.debug.ObserveDebugCRLExpirationAfterOneMinuteUseCaseImpl
import com.wire.kalium.logic.feature.debug.SendBrokenAssetMessageUseCase
import com.wire.kalium.logic.feature.debug.SendBrokenAssetMessageUseCaseImpl
import com.wire.kalium.logic.feature.debug.SendConfirmationUseCase
import com.wire.kalium.logic.feature.debug.SetDebugCRLExpirationAfterOneMinuteUseCase
import com.wire.kalium.logic.feature.debug.SetDebugCRLExpirationAfterOneMinuteUseCaseImpl
import com.wire.kalium.logic.feature.debug.SetDebugE2EICertificateExpirationUseCase
import com.wire.kalium.logic.feature.debug.SetDebugE2EICertificateExpirationUseCaseImpl
import com.wire.kalium.logic.feature.debug.SynchronizeExternalDataUseCase
import com.wire.kalium.logic.feature.debug.SynchronizeExternalDataUseCaseImpl
import com.wire.kalium.logic.feature.keypackage.ResetMLSKeyPackagesUseCase
import com.wire.kalium.logic.feature.keypackage.ResetMLSKeyPackagesUseCaseImpl
import com.wire.kalium.logic.feature.notificationToken.SendFCMTokenToAPIUseCaseImpl
import com.wire.kalium.logic.feature.notificationToken.SendFCMTokenUseCase
import com.wire.kalium.messaging.sending.MessageSender
import com.wire.kalium.persistence.backup.ObfuscatedCopyExporter
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import com.wire.kalium.userstorage.di.UserStorage
import com.wire.kalium.util.DebugKaliumApi
import com.wire.kalium.util.DelicateKaliumApi
import com.wire.kalium.util.InternalKaliumApi
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.Provides

/** The use cases of `DebugScope`. */
@OptIn(DebugKaliumApi::class, DelicateKaliumApi::class, InternalKaliumApi::class)
@BindingContainer
internal interface DebugBindings {
    @Binds val EstablishSessionUseCaseImpl.bind: EstablishSessionUseCase
    @Binds val BreakSessionUseCaseImpl.bind: BreakSessionUseCase
    @Binds val SendBrokenAssetMessageUseCaseImpl.bind: SendBrokenAssetMessageUseCase
    @Binds val DisableEventProcessingUseCaseImpl.bind: DisableEventProcessingUseCase
    @Binds val GetConversationEpochFromCCUseCaseImpl.bind: GetConversationEpochFromCCUseCase
    @Binds val SynchronizeExternalDataUseCaseImpl.bind: SynchronizeExternalDataUseCase
    @Binds val SendFCMTokenToAPIUseCaseImpl.bind: SendFCMTokenUseCase
    @Binds val GetFeatureConfigUseCaseImpl.bind: GetFeatureConfigUseCase
    @Binds val GetCryptoServiceReportUseCaseImpl.bind: GetCryptoServiceReportUseCase
    @Binds val GetDebugE2EICertificateExpirationUseCaseImpl.bind: GetDebugE2EICertificateExpirationUseCase
    @Binds val SetDebugE2EICertificateExpirationUseCaseImpl.bind: SetDebugE2EICertificateExpirationUseCase
    @Binds val ObserveDebugCRLExpirationAfterOneMinuteUseCaseImpl.bind: ObserveDebugCRLExpirationAfterOneMinuteUseCase
    @Binds val SetDebugCRLExpirationAfterOneMinuteUseCaseImpl.bind: SetDebugCRLExpirationAfterOneMinuteUseCase
    @Binds val GetConversationCryptoStatsUseCaseImpl.bind: GetConversationCryptoStatsUseCase
    @Binds val ResetMLSKeyPackagesUseCaseImpl.bind: ResetMLSKeyPackagesUseCase

    companion object {
        @Provides
        fun getSqlCipherVersion(userStorage: UserStorage): GetSqlCipherVersionUseCase = GetSqlCipherVersionUseCase(userStorage)

        @Provides
        fun createObfuscatedCopy(
            userRepository: UserRepository,
            obfuscatedCopyExporter: ObfuscatedCopyExporter,
            archiveWriter: LegacyBackupArchiveWriter,
        ): CreateObfuscatedCopyUseCase = CreateObfuscatedCopyUseCase(userRepository, obfuscatedCopyExporter, archiveWriter)

        @Provides
        fun sendConfirmation(
            currentClientIdProvider: CurrentClientIdProvider,
            slowSyncRepository: SlowSyncRepository,
            messageSender: MessageSender,
            @SelfUserId selfUserId: UserId,
        ): SendConfirmationUseCase = SendConfirmationUseCase(currentClientIdProvider, slowSyncRepository, messageSender, selfUserId)

        @Provides
        fun changeProfiling(userStorage: UserStorage): ChangeProfilingUseCase = ChangeProfilingUseCase(userStorage)

        @Provides
        fun observeDatabaseLoggerState(userStorage: UserStorage): ObserveDatabaseLoggerStateUseCase =
            ObserveDatabaseLoggerStateUseCase(userStorage)

        @Provides
        fun debugFeedConversation(database: UserDatabaseBuilder): DebugFeedConversationUseCase = DebugFeedConversationUseCaseImpl(
            database.messagesFeeder,
            database.reactionFeeder,
            database.unreadEventsFeeder,
            database.mentionsFeeder,
        )
    }
}
