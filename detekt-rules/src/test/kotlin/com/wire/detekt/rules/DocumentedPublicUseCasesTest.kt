package com.wire.detekt.rules

import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.rules.KotlinCoreEnvironmentTest
import io.gitlab.arturbosch.detekt.test.compileAndLintWithContext
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@KotlinCoreEnvironmentTest
class DocumentedPublicUseCasesTest(private val env: KotlinCoreEnvironment) {

    @Test
    fun `reports a public use case without documentation`() {
        val code = """
            package com.wire.kalium.logic.feature.user

            class GetSelfUserUseCase {
                operator fun invoke() = Unit
            }
        """.trimIndent()

        val findings = DocumentedPublicUseCases(Config.empty).compileAndLintWithContext(env, code)

        assertEquals(1, findings.size)
        assertTrue(findings[0].message.contains("GetSelfUserUseCase"))
    }

    @Test
    fun `does not report a use case documented on the class`() {
        val code = """
            package com.wire.kalium.logic.feature.user

            /** Returns the self user. */
            class GetSelfUserUseCase {
                operator fun invoke() = Unit
            }
        """.trimIndent()

        assertTrue(DocumentedPublicUseCases(Config.empty).compileAndLintWithContext(env, code).isEmpty())
    }

    @Test
    fun `does not report a use case documented on invoke`() {
        val code = """
            package com.wire.kalium.logic.feature.user

            class GetSelfUserUseCase {
                /** Returns the self user. */
                operator fun invoke() = Unit
            }
        """.trimIndent()

        assertTrue(DocumentedPublicUseCases(Config.empty).compileAndLintWithContext(env, code).isEmpty())
    }

    @Test
    fun `does not report an internal use case`() {
        val code = """
            package com.wire.kalium.logic.feature.user

            internal class GetSelfUserUseCase {
                operator fun invoke() = Unit
            }
        """.trimIndent()

        assertTrue(DocumentedPublicUseCases(Config.empty).compileAndLintWithContext(env, code).isEmpty())
    }

    @Test
    fun `does not report a use case outside the logic feature package`() {
        val code = """
            package com.wire.kalium.other

            class GetSelfUserUseCase {
                operator fun invoke() = Unit
            }
        """.trimIndent()

        assertTrue(DocumentedPublicUseCases(Config.empty).compileAndLintWithContext(env, code).isEmpty())
    }

    @Test
    fun `does not report a public class that is not a use case`() {
        val code = """
            package com.wire.kalium.logic.feature.user

            class UserRepository
        """.trimIndent()

        assertTrue(DocumentedPublicUseCases(Config.empty).compileAndLintWithContext(env, code).isEmpty())
    }
}
