@file:Suppress("konsist.useCasesShouldNotAccessNetworkLayerDirectly")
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

package com.wire.kalium.logic.feature.debug

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.logic.data.client.CryptoTransactionProvider
import com.wire.kalium.logic.data.conversation.ClientId
import com.wire.kalium.logic.data.event.EventGenerator
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.CurrentClientIdProvider
import com.wire.kalium.logic.data.id.QualifiedClientID
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.di.account.SelfUserId
import com.wire.kalium.logic.feature.backup.CreateObfuscatedCopyUseCase
import com.wire.kalium.logic.feature.conversation.RecoverMLSConversationsForUserUseCase
import com.wire.kalium.logic.feature.keypackage.RefillKeyPackagesResult
import com.wire.kalium.logic.feature.keypackage.RefillKeyPackagesUseCase
import com.wire.kalium.logic.feature.keypackage.ResetMLSKeyPackagesUseCase
import com.wire.kalium.logic.feature.notificationToken.SendFCMTokenUseCase
import com.wire.kalium.network.api.authenticated.notification.EventResponse
import com.wire.kalium.util.DebugKaliumApi
import com.wire.kalium.util.DelicateKaliumApi
import com.wire.kalium.util.InternalKaliumApi
import kotlinx.coroutines.flow.Flow

/*
 * This scope can be used to test client behaviour. Debug functions are not needed for normal client activity.
 */
@DebugKaliumApi("Debug-only scope for developer tooling, QA, and profiling APIs.")
public class DebugScope internal constructor(private val account: DebugAccessors) {
    public val resetMLSKeyPackages: ResetMLSKeyPackagesUseCase get() = account.resetMLSKeyPackages
    public val recoverMLSConversations: RecoverMLSConversationsForUserUseCase get() = account.recoverMLSConversationsWithPendingWelcomes

    @DebugKaliumApi("Debug-only API for inspecting the active SQLCipher version.")
    public val getSqlCipherVersion: GetSqlCipherVersionUseCase get() = account.getSqlCipherVersion

    /** Exports a copy of the user's database with its private content replaced by random data, to share for debugging. */
    @DelicateKaliumApi("this is NOT a backup feature, but a feature to create an unencrypted and obfuscated copy of the database")
    public val createObfuscatedCopy: CreateObfuscatedCopyUseCase get() = account.createObfuscatedCopy

    @OptIn(InternalKaliumApi::class)
    public val establishSession: EstablishSessionUseCase get() = account.establishSession

    public val breakSession: BreakSessionUseCase get() = account.breakSession

    @OptIn(InternalKaliumApi::class)
    public val sendBrokenAssetMessage: SendBrokenAssetMessageUseCase get() = account.sendBrokenAssetMessage

    @OptIn(InternalKaliumApi::class)
    public val sendConfirmation: SendConfirmationUseCase get() = account.sendDebugConfirmation
    public val disableEventProcessing: DisableEventProcessingUseCase get() = account.disableEventProcessing
    public val getConversationEpochFromCC: GetConversationEpochFromCCUseCase get() = account.getConversationEpochFromCC
    public val synchronizeExternalData: SynchronizeExternalDataUseCase get() = account.synchronizeExternalData
    public val sendFCMTokenToServer: SendFCMTokenUseCase get() = account.sendFCMTokenToServer
    public val changeProfiling: ChangeProfilingUseCase get() = account.changeProfiling
    public val observeDatabaseLoggerState: ObserveDatabaseLoggerStateUseCase get() = account.observeDatabaseLoggerState
    public val optimizeDatabase: OptimizeDatabaseUseCase get() = account.optimizeDatabase
    public val debugFeedConversationUseCase: DebugFeedConversationUseCase get() = account.debugFeedConversationUseCase
    public val getFeatureConfig: GetFeatureConfigUseCase get() = account.getFeatureConfig
    public val getCryptoServiceReport: GetCryptoServiceReportUseCase get() = account.getCryptoServiceReport
    public val getDebugE2EICertificateExpiration: GetDebugE2EICertificateExpirationUseCase get() = account.getDebugE2EICertificateExpiration
    public val setDebugE2EICertificateExpiration: SetDebugE2EICertificateExpirationUseCase get() = account.setDebugE2EICertificateExpiration
    public val observeDebugCRLExpirationAfterOneMinute: ObserveDebugCRLExpirationAfterOneMinuteUseCase
        get() = account.observeDebugCRLExpirationAfterOneMinute
    public val setDebugCRLExpirationAfterOneMinute: SetDebugCRLExpirationAfterOneMinuteUseCase
        get() = account.setDebugCRLExpirationAfterOneMinute
    public val repairFaultyRemovalKeysUseCase: RepairFaultyRemovalKeysUseCase get() = account.repairFaultyRemovalKeysUseCase
    public val getConversationCryptoStats: GetConversationCryptoStatsUseCase get() = account.getConversationCryptoStats

    /**
     * Refills MLS key packages on the backend.
     * This is a debug utility that wraps the internal crypto transaction logic.
     */
    @OptIn(InternalKaliumApi::class)
    @Suppress("konsist.kaliumLogicModuleShouldNotExposeEitherTypesInPublicAPI")
    public suspend fun refillKeyPackages(): Either<CoreFailure, Unit> =
        when (val result = account.refillKeyPackages()) {
            is RefillKeyPackagesResult.Success -> Either.Right(Unit)
            is RefillKeyPackagesResult.Failure -> Either.Left(result.failure)
        }

    /**
     * Generates test events for debugging purposes.
     * This is a debug utility that creates encrypted events between two clients.
     *
     * @param targetUserId The user ID to generate events for
     * @param targetClientId The client ID to generate events for
     * @param conversationId The conversation where events will be sent
     * @param limit The number of events to generate
     * @return A flow of generated event responses
     */
    @InternalKaliumApi
    @Suppress("TooGenericExceptionThrown")
    public suspend fun generateEvents(
        targetUserId: UserId,
        targetClientId: ClientId,
        conversationId: ConversationId,
        limit: Int
    ): Flow<EventResponse> {
        val selfClientId = account.clientIdProvider().getOrNull() ?: throw RuntimeException("No current client ID available")
        val generator = EventGenerator(
            selfClient = QualifiedClientID(
                clientId = selfClientId,
                userId = account.selfUserId
            ),
            targetClient = QualifiedClientID(
                clientId = targetClientId,
                userId = targetUserId
            )
        )
        return generator.generateEvents(account.cryptoTransactionProvider, limit, conversationId)
    }
}

/** What [DebugScope] reads from the account graph. */
@OptIn(DebugKaliumApi::class, DelicateKaliumApi::class, InternalKaliumApi::class)
internal interface DebugAccessors {
    @SelfUserId val selfUserId: UserId
    val clientIdProvider: CurrentClientIdProvider
    val cryptoTransactionProvider: CryptoTransactionProvider
    val refillKeyPackages: RefillKeyPackagesUseCase
    val resetMLSKeyPackages: ResetMLSKeyPackagesUseCase
    val recoverMLSConversationsWithPendingWelcomes: RecoverMLSConversationsWithPendingWelcomes
    val getSqlCipherVersion: GetSqlCipherVersionUseCase
    val createObfuscatedCopy: CreateObfuscatedCopyUseCase
    val establishSession: EstablishSessionUseCase
    val breakSession: BreakSessionUseCase
    val sendBrokenAssetMessage: SendBrokenAssetMessageUseCase
    val sendDebugConfirmation: SendConfirmationUseCase
    val disableEventProcessing: DisableEventProcessingUseCase
    val getConversationEpochFromCC: GetConversationEpochFromCCUseCase
    val synchronizeExternalData: SynchronizeExternalDataUseCase
    val sendFCMTokenToServer: SendFCMTokenUseCase
    val changeProfiling: ChangeProfilingUseCase
    val observeDatabaseLoggerState: ObserveDatabaseLoggerStateUseCase
    val optimizeDatabase: OptimizeDatabaseUseCase
    val debugFeedConversationUseCase: DebugFeedConversationUseCase
    val getFeatureConfig: GetFeatureConfigUseCase
    val getCryptoServiceReport: GetCryptoServiceReportUseCase
    val getDebugE2EICertificateExpiration: GetDebugE2EICertificateExpirationUseCase
    val setDebugE2EICertificateExpiration: SetDebugE2EICertificateExpirationUseCase
    val observeDebugCRLExpirationAfterOneMinute: ObserveDebugCRLExpirationAfterOneMinuteUseCase
    val setDebugCRLExpirationAfterOneMinute: SetDebugCRLExpirationAfterOneMinuteUseCase
    val repairFaultyRemovalKeysUseCase: RepairFaultyRemovalKeysUseCase
    val getConversationCryptoStats: GetConversationCryptoStatsUseCase
}
