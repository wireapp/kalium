package com.wire.detekt.rules

import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Debt
import io.gitlab.arturbosch.detekt.api.Issue
import io.gitlab.arturbosch.detekt.api.Rule
import io.gitlab.arturbosch.detekt.api.Severity
import io.gitlab.arturbosch.detekt.api.config
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtQualifiedExpression

/**
 * Reports `observeX().first()` and `observeX().firstOrNull()` used to read one current value.
 *
 * `first()` stops collection by throwing `AbortFlowException`. On Kotlin/Native that exception
 * captures a full stack trace and unwinds through C++ on every successful read (the JVM skips the
 * stack trace). Use a suspend getter, or `StateFlow.value`, instead.
 *
 * Not reported: `first { predicate }` and chains with a waiting operator such as `filterNotNull()`,
 * which wait for a future value rather than read the current one.
 *
 * - Wrong: `observeLegalHoldStatus(id).first()`
 * - Wrong: `repository.observeUser(id).map { it.name }.firstOrNull()`
 * - Correct: `getLegalHoldStatus(id)`
 * - Correct: `observeCurrentClientId().filterNotNull().first()`
 */
class OneShotFlowReadRule(config: Config = Config.empty) : Rule(config) {

    override val issue: Issue = Issue(
        id = javaClass.simpleName,
        severity = Severity.Performance,
        description = "Reading one value with observe…().first() throws AbortFlowException; " +
            "on Kotlin/Native each throw captures a stack trace. Use a suspend getter or StateFlow.value.",
        debt = Debt.TEN_MINS,
    )

    private val flowSourcePrefixes: List<String> by config(listOf("observe"))

    private val waitingOperators: List<String> by config(
        listOf(
            "filter",
            "filterNot",
            "filterNotNull",
            "filterIsInstance",
            "drop",
            "dropWhile",
            "takeWhile",
            "transformWhile",
            "debounce",
            "sample",
        )
    )

    private val terminalOperators = setOf("first", "firstOrNull")

    override fun visitQualifiedExpression(expression: KtQualifiedExpression) {
        super.visitQualifiedExpression(expression)

        val terminal = expression.selectorExpression as? KtCallExpression ?: return
        val terminalName = terminal.calleeExpression?.text ?: return
        if (terminalName !in terminalOperators) return
        if (terminal.valueArguments.isNotEmpty() || terminal.lambdaArguments.isNotEmpty()) return

        val source = expression.receiverExpression.findObserveSource() ?: return
        report(
            expression,
            "$source(…).$terminalName() reads one value through a Flow and throws AbortFlowException " +
                "(a stack-trace capture on Kotlin/Native). Use a suspend getter or StateFlow.value instead.",
        )
    }

    private fun KtExpression.findObserveSource(): String? {
        var current: KtExpression? = this
        while (current != null) {
            val call = when (current) {
                is KtQualifiedExpression -> current.selectorExpression as? KtCallExpression
                is KtCallExpression -> current
                else -> null
            } ?: return null
            val name = call.calleeExpression?.text ?: return null
            if (name in waitingOperators) return null
            if (name.isObserveSource()) return name
            current = (current as? KtQualifiedExpression)?.receiverExpression
        }
        return null
    }

    private fun String.isObserveSource(): Boolean = flowSourcePrefixes.any { prefix ->
        startsWith(prefix) && (length == prefix.length || this[prefix.length].isUpperCase())
    }
}
