package com.wire.detekt.rules

import io.gitlab.arturbosch.detekt.test.TestConfig
import io.gitlab.arturbosch.detekt.test.lint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OneShotFlowReadRuleTest {

    private fun findings(body: String, rule: OneShotFlowReadRule = OneShotFlowReadRule()) =
        rule.lint("suspend fun read() {\n$body\n}")

    @Test
    fun `reports first and firstOrNull on observe sources`() {
        val result = findings(
            """
            observeLegalHoldStatus(id).first()
            repository.observeUser(id).firstOrNull()
            dao?.observe()?.first()
            """.trimIndent()
        )
        assertEquals(3, result.size)
        assertTrue(result[0].message.contains("observeLegalHoldStatus(…).first()"))
    }

    @Test
    fun `reports through pass-through operators`() {
        val result = findings(
            """
            observeConversation(id)
                .map { it.name }
                .distinctUntilChanged()
                .first()
            """.trimIndent()
        )
        assertEquals(1, result.size)
    }

    @Test
    fun `does not report reads that wait for a future value`() {
        val result = findings(
            """
            observeCurrentClientId().filterNotNull().first()
            observeSyncState().first { it is SyncState.Live }
            observeCalls().filter { it.isNotEmpty() }.map { it.first() }.first()
            """.trimIndent()
        )
        assertTrue(result.isEmpty())
    }

    @Test
    fun `does not report other sources`() {
        val result = findings(
            """
            items.first()
            getUsers().first()
            observers().first()
            stateFlow.first()
            """.trimIndent()
        )
        assertTrue(result.isEmpty())
    }

    @Test
    fun `uses configured prefixes and waiting operators`() {
        val rule = OneShotFlowReadRule(
            TestConfig("flowSourcePrefixes" to listOf("watch"), "waitingOperators" to listOf("onlyLive"))
        )
        val result = findings(
            """
            watchUser(id).first()
            watchUser(id).onlyLive().first()
            observeUser(id).first()
            """.trimIndent(),
            rule,
        )
        assertEquals(1, result.size)
    }
}
