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
package com.wire.kalium.logic.feature.mlsmigration

import com.wire.kalium.common.error.CoreFailure
import com.wire.kalium.logic.configuration.UserConfigRepository
import com.wire.kalium.logic.data.conversation.Conversation
import com.wire.kalium.logic.data.conversation.Conversation.ProtocolInfo.MLSCapable.GroupState
import com.wire.kalium.logic.data.conversation.ConversationRepository
import com.wire.kalium.logic.data.featureConfig.FeatureConfigRepository
import com.wire.kalium.logic.feature.featureConfig.handler.MLSConfigHandler
import com.wire.kalium.logic.feature.featureConfig.handler.MLSMigrationConfigHandler
import com.wire.kalium.common.functional.Either
import com.wire.kalium.common.functional.flatMap
import com.wire.kalium.common.functional.getOrNull
import com.wire.kalium.common.functional.onFailure
import com.wire.kalium.common.logger.kaliumLogger
import io.mockative.Mockable

@Mockable
internal interface MLSMigrationWorker {
    suspend fun runMigration(): Either<CoreFailure, Unit>
}

internal class MLSMigrationWorkerImpl(
    private val userConfigRepository: UserConfigRepository,
    private val featureConfigRepository: FeatureConfigRepository,
    private val mlsConfigHandler: MLSConfigHandler,
    private val mlsMigrationConfigHandler: MLSMigrationConfigHandler,
    private val mlsMigrator: MLSMigrator,
    private val conversationRepository: ConversationRepository,
) : MLSMigrationWorker {

    override suspend fun runMigration() =
        syncMigrationConfigurations().flatMap {
            requestJoinOfGroupsStuckWaitingForWelcome()
            userConfigRepository.getMigrationConfiguration().getOrNull()?.let { configuration ->
                if (configuration.status.toBoolean() && configuration.hasMigrationStarted()) {
                    kaliumLogger.i("Running proteus to MLS migration")
                    mlsMigrator.migrateProteusConversations().flatMap {
                        if (configuration.hasMigrationEnded()) {
                            mlsMigrator.finaliseAllProteusConversations()
                        } else {
                            mlsMigrator.finaliseProteusConversations()
                        }
                    }
                } else {
                    kaliumLogger.i("MLS migration is not enabled")
                    Either.Right(Unit)
                }
            } ?: Either.Right(Unit)
        }

    private suspend fun syncMigrationConfigurations(): Either<CoreFailure, Unit> =
        featureConfigRepository.getFeatureConfigs().flatMap { configurations ->
            mlsConfigHandler.handle(configurations.mlsModel, duringSlowSync = false)
                .flatMap {
                    configurations.mlsMigrationModel?.let { migrationModel ->
                        mlsMigrationConfigHandler.handle(migrationModel, duringSlowSync = false)
                    } ?: Either.Right(Unit)
                }
        }

    /**
     * A migration killed after a conversation switched protocol, but before its new MLS group was saved, leaves the
     * conversation waiting for a Welcome that never comes: this device was the one creating the group, and the
     * migration skips conversations that are no longer Proteus. Ask for those groups to be joined once sync is live.
     * A killed migration doesn't count as a successful check, so this runs again on the next start.
     */
    private suspend fun requestJoinOfGroupsStuckWaitingForWelcome() {
        val stuckGroups = conversationRepository.getConversationsByGroupState(GroupState.PENDING_WELCOME_MESSAGE)
            .getOrNull().orEmpty()
            .filter { it.type is Conversation.Type.Group && it.protocol is Conversation.ProtocolInfo.MLSCapable }
        if (stuckGroups.isEmpty()) return
        kaliumLogger.i("Found ${stuckGroups.size} MLS group(s) waiting for a Welcome, requesting to join them")
        userConfigRepository.setShouldJoinPendingMLSConversations(true)
            .onFailure { kaliumLogger.w("Failed to request joining MLS groups waiting for a Welcome: $it") }
    }
}
