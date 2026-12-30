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

package com.wire.kalium.persistence.dao.event

import app.cash.sqldelight.db.QueryResult
import com.wire.kalium.persistence.BaseDatabaseTest
import com.wire.kalium.persistence.db.UserDatabaseBuilder
import com.wire.kalium.persistence.utils.stubs.newUserEntity
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** Guards the queries that run for every incoming event, because their cost is paid in the background too. */
class IncomingEventQueryTest : BaseDatabaseTest() {

    private val self = newUserEntity("incoming-event-query-self")
    private lateinit var db: UserDatabaseBuilder

    @BeforeTest
    fun setUp() {
        deleteDatabase(self.id)
        db = createDatabase(self.id, null, false)
    }

    @AfterTest
    fun tearDown() {
        db.sqlDriver.close()
        deleteDatabase(self.id)
    }

    @Test
    fun givenProcessedEventsAreKept_whenSelectingUnprocessedEvents_thenTheyAreNotScanned() {
        val plan = explain(query("Events.sq", "selectUnprocessedEvents"))

        assertTrue(plan.any { it.contains("events_unprocessed_index") }, plan.toString())
    }

    @Test
    fun givenManyUnreadEvents_whenSelectingNotifications_thenOnlyNotNotifiedOnesAreRead() {
        val plan = explain(query("Notification.sq", "getNotificationsMessages"))

        assertTrue(plan.any { it.startsWith("SEARCH ue USING INDEX unread_event_conv_date (conversation_id=? AND creation_date>?)") }, plan.toString())
        assertTrue(plan.none { it.startsWith("SCAN ue") || it.startsWith("SCAN m") }, plan.toString())
    }

    @Test
    fun givenQueriesRunForEveryMessage_thenTheyStartWithSelectSoThatAndroidCachesThem() {
        val queries = listOf(
            query("Events.sq", "selectUnprocessedEvents"),
            query("Messages.sq", "needsToBeNotified"),
            query("Notification.sq", "getNotificationsMessages"),
        )

        queries.forEach { assertTrue(it.startsWith("SELECT"), it) }
    }

    private fun query(file: String, name: String): String =
        File("src/commonMain/db_user/com/wire/kalium/persistence/$file").readLines()
            .dropWhile { it != "$name:" }
            .drop(1)
            .map { it.substringBefore("--") }
            .joinToString("\n")
            .substringBefore(';')
            .trim()

    private fun explain(sql: String): List<String> =
        db.sqlDriver.executeQuery(null, "EXPLAIN QUERY PLAN $sql", { cursor ->
            val details = mutableListOf<String>()
            while (cursor.next().value) details += cursor.getString(3)!!
            QueryResult.Value(details)
        }, 0).value
}
