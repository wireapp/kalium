package com.wire.detekt.rules

import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.rules.KotlinCoreEnvironmentTest
import io.gitlab.arturbosch.detekt.test.compileAndLintWithContext
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@KotlinCoreEnvironmentTest
class EnforceSerializableFieldsTest(private val env: KotlinCoreEnvironment) {

    private val prelude = """
        annotation class Serializable
        annotation class SerialName(val value: String)
        annotation class Transient

    """.trimIndent()

    private fun lint(code: String) = EnforceSerializableFields(Config.empty)
        .compileAndLintWithContext(env, prelude + "\n" + code.trimIndent())

    @Test
    fun `reports a field without a serialization annotation`() {
        val findings = lint(
            """
            @Serializable
            data class UserDTO(val id: String)
            """
        )

        assertEquals(1, findings.size)
        assertTrue(findings[0].message.contains("'id'"))
    }

    @Test
    fun `reports each unannotated field`() {
        val findings = lint(
            """
            @Serializable
            data class UserDTO(
                @SerialName("id") val id: String,
                val name: String,
                val email: String
            )
            """
        )

        assertEquals(2, findings.size)
    }

    @Test
    fun `does not report fields annotated with SerialName`() {
        val findings = lint(
            """
            @Serializable
            data class UserDTO(@SerialName("id") val id: String)
            """
        )

        assertTrue(findings.isEmpty())
    }

    @Test
    fun `does not report fields annotated with Transient`() {
        val findings = lint(
            """
            @Serializable
            data class UserDTO(@Transient val id: String = "")
            """
        )

        assertTrue(findings.isEmpty())
    }

    @Test
    fun `does not report a class whose Serializable annotation has arguments`() {
        val findings = lint(
            """
            @Serializable(with = Any::class)
            data class UserDTO(val id: String)
            """
        )

        assertTrue(findings.isEmpty())
    }

    @Test
    fun `does not report a class that is not Serializable`() {
        val findings = lint(
            """
            data class UserDTO(val id: String)
            """
        )

        assertTrue(findings.isEmpty())
    }

    @Test
    fun `reports an enum entry without a serialization annotation`() {
        val findings = lint(
            """
            @Serializable
            enum class Kind {
                @SerialName("a") A,
                B
            }
            """
        )

        assertEquals(1, findings.size)
        assertTrue(findings[0].message.contains("'B'"))
    }
}
