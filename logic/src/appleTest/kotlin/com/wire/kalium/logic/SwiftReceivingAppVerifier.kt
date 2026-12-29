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

@file:OptIn(com.wire.kalium.util.InternalKaliumApi::class, com.wire.kalium.util.DelicateKaliumApi::class, com.wire.kalium.util.DebugKaliumApi::class)

package com.wire.kalium.logic


import com.wire.kalium.common.functional.Either
import com.wire.kalium.logic.data.id.ConversationId
import com.wire.kalium.logic.data.id.toDao
import com.wire.kalium.logic.data.message.Message
import com.wire.kalium.logic.data.message.MessageContent
import com.wire.kalium.logic.data.user.UserId
import com.wire.kalium.logic.feature.message.GetMessageByIdUseCase
import com.wire.kalium.logic.featureFlags.KaliumConfigs
import com.wire.kalium.logic.util.databaseSecurityHelper
import com.wire.kalium.logic.sync.receiving.AccountRuntimeLease
import com.wire.kalium.logic.sync.receiving.AppleAccountRuntimeOwner
import com.wire.kalium.logic.sync.receiving.ApplePreparedAccountStore
import com.wire.kalium.network.tools.KtxSerializer
import com.wire.kalium.persistence.daokaliumdb.ServerConfigurationDAO
import com.wire.kalium.persistence.db.PlatformDatabaseData
import com.wire.kalium.persistence.db.StorageData
import com.wire.kalium.persistence.db.globalDatabaseProvider
import com.wire.kalium.persistence.kmmSettings.ApplePersistenceConfig
import com.wire.kalium.persistence.kmmSettings.GlobalPrefProvider
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.FileSystem
import okio.Path.Companion.toPath

/** Test-only executable: the app scope reads what the receiving process stored and continues from its crypto state. */
fun runSwiftReceivingAppVerifier(args: Array<String>) = runTest {
    withContext(Dispatchers.Default) {
        check(args.getOrNull(1) == "stress") { "Expected stress" }
        val account = KtxSerializer.json.parseToJsonElement(FileSystem.SYSTEM.read(args.first().toPath()) { readUtf8() }).jsonObject
        val root = account.getValue("root").jsonPrimitive.content
        val user = UserId(account.getValue("userValue").jsonPrimitive.content, account.getValue("userDomain").jsonPrimitive.content)
        val keychain = ApplePersistenceConfig(account.getValue("service").jsonPrimitive.content, keychainAccessibility = null)
        val logic = CoreLogic(
            rootPath = root, keychainConfig = keychain, userAgent = "Swift-handoff-app-fixture",
            kaliumConfigs = KaliumConfigs(enableCalling = false, mockedRequests = emptyList()),
            useInMemoryStorage = false,
        )
        try {
            // Bootstrap account metadata under ownership using the app's encrypted global store.
            // CoreLogic creates the key; close this bootstrap connection before opening the account.
            val lease = assertIs<Either.Right<AccountRuntimeLease>>(AppleAccountRuntimeOwner(root).tryAcquire(user)).value
            try {
                val prepared = checkNotNull(ApplePreparedAccountStore(root, user).read(lease))
                val configuration = prepared.serverConfig
                val links = configuration.links
                val key = checkNotNull(databaseSecurityHelper(GlobalPrefProvider(keychain).passphraseStorage).globalDBSecretOrNull())
                val database = globalDatabaseProvider(
                    PlatformDatabaseData(StorageData.FileBacked("$root/global-storage")), Dispatchers.Default, key, enableWAL = true)
                try {
                    database.serverConfigurationDAO.insert(ServerConfigurationDAO.InsertData(
                        id = configuration.id, apiBaseUrl = links.api, accountBaseUrl = links.accounts,
                        webSocketBaseUrl = links.webSocket, blackListUrl = links.blackList, teamsUrl = links.teams,
                        websiteUrl = links.website, title = links.title, isOnPremises = links.isOnPremises,
                        federation = configuration.metaData.federation, domain = user.domain, commonApiVersion = 8,
                        apiProxyHost = null, apiProxyNeedsAuthentication = null, apiProxyPort = null,
                    ))
                    database.accountsDAO.insertOrReplace(user.toDao(), null, null, configuration.id, false, null)
                } finally {
                    database.close()
                }
            } finally {
                lease.release()
            }
            var session = logic.openSessionScope(user)
            val gate = args[2]
            val resumed = args.getOrNull(3) == "app-resume"
            if (resumed) logic.releaseSessionScope(user)
            FileSystem.SYSTEM.write("$gate.ready".toPath()) { writeUtf8("ready") }
            withTimeout(60.seconds) {
                while (!FileSystem.SYSTEM.exists("$gate.release".toPath())) delay(10)
            }
            if (resumed) session = logic.openSessionScope(user)
            // In NSE-first mode, prove public app reads work before any replay/sync.
            if (args.getOrNull(3) == "nse-first" || resumed) {
                for (id in account.getValue("messageIds").jsonArray.map { it.jsonPrimitive.content }) {
                    val stored = assertIs<GetMessageByIdUseCase.Result.Success>(
                        session.messages.getMessageById(ConversationId("conversation", "example.com"), id)).message
                    assertEquals(id, assertIs<MessageContent.Text>(assertIs<Message.Regular>(stored).content).value)
                }
                println("MLS_STRESS_APP_VISIBLE_BEFORE_SYNC")
            }
            assertIs<com.wire.kalium.logic.feature.debug.SynchronizeExternalDataResult.Success>(
                session.debug.synchronizeExternalData(account.getValue("response").toString()))
            for (id in account.getValue("messageIds").jsonArray.map { it.jsonPrimitive.content }) {
                val message = assertIs<GetMessageByIdUseCase.Result.Success>(
                    session.messages.getMessageById(ConversationId("conversation", "example.com"), id)).message
                assertEquals(id, assertIs<MessageContent.Text>(assertIs<Message.Regular>(message).content).value)
            }
            println("MLS_STRESS_APP_RECEIVED")
        } finally {
            logic.getGlobalScope().coroutineContext.job.cancelAndJoin()
            logic.releaseSessionScope(user)
        }
    }
}
