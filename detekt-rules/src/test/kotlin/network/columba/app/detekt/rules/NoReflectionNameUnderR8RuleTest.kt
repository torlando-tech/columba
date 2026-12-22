package network.columba.app.detekt.rules

import io.github.detekt.test.utils.compileContentForTest
import io.gitlab.arturbosch.detekt.api.Config
import io.gitlab.arturbosch.detekt.api.Finding
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NoReflectionNameUnderR8RuleTest {

    private val productionPath =
        "/repo/rns-backend-kt/src/main/kotlin/network/columba/app/rns/backend/kt/NativeRnsBackendImpl.kt"

    @Test
    fun `flags simpleName assigned into a semantic value`() {
        // The exact pre-fix shape from PR #1620 review: a class simple name flowed
        // straight into a status value; minified builds emitted obfuscated names.
        val source =
            """
            fun legacyStatus(callState: Any): String =
                callState::class.simpleName?.lowercase() ?: "idle"
            """.trimIndent()
        val findings = findingsFor(source)
        assertEquals(1, findings.size, "direct simpleName consumption must be flagged: $findings")
        assertTrue(
            findings[0].message.contains("simpleName"),
            "Message should name the selector: ${findings[0].message}",
        )
    }

    @Test
    fun `flags simpleName on a safe call`() {
        val findings = findingsFor("fun label(x: Any?): String = x?.simpleName.orEmpty()")
        assertEquals(1, findings.size)
    }

    @Test
    fun `flags canonicalName property`() {
        val findings = findingsFor("fun label(c: Any): String = c.javaClass.canonicalName ?: \"?\"")
        assertEquals(1, findings.size)
    }

    @Test
    fun `flags getSimpleName call`() {
        val findings = findingsFor("fun label(c: Class<*>): String = c.getSimpleName()")
        assertEquals(1, findings.size)
    }

    @Test
    fun `flags getDeclaredField member lookup`() {
        // The pre-fix probe shape: getDeclaredField against a member R8 renamed.
        val source =
            """
            fun probe(instance: Any, fieldName: String): Any? {
                val field = instance.javaClass.getDeclaredField(fieldName)
                field.isAccessible = true
                return field.get(instance)
            }
            """.trimIndent()
        val findings = findingsFor(source)
        assertEquals(1, findings.size, "getDeclaredField lookup must be flagged: $findings")
    }

    @Test
    fun `flags getField member lookup`() {
        val findings = findingsFor("fun probe(c: Class<*>, name: String): Any? = c.getField(name)")
        assertEquals(1, findings.size)
    }

    @Test
    fun `allows simpleName inside a log message template`() {
        val source =
            """
            fun log(x: Any) {
                android.util.Log.d("TAG", "state=${'$'}{x::class.simpleName}")
            }
            """.trimIndent()
        assertEquals(0, findingsFor(source).size, "template interpolation is diagnostic text")
    }

    @Test
    fun `allows simpleName inside an error message template`() {
        val source =
            """
            fun navigate(expectedValue: Any) {
                error("Unsupported navigation identity type: ${'$'}{expectedValue::class.simpleName}")
            }
            """.trimIndent()
        assertEquals(0, findingsFor(source).size)
    }

    @Test
    fun `does not flag unrelated property reads`() {
        val source =
            """
            fun label(x: Any): String = x.toString()
            val cls = android.util.Log::class.java
            """.trimIndent()
        assertEquals(0, findingsFor(source).size)
    }

    @Test
    fun `flags simpleName interpolated into an assigned semantic value`() {
        // The P1 escape: a template result assigned to a value is semantic, not a
        // diagnostic message — the exception must not swallow it.
        val source =
            """
            fun legacyStatus(callState: Any): String = "${'$'}{callState::class.simpleName}".lowercase() ?: "idle"
            """.trimIndent()
        assertEquals(1, findingsFor(source).size)
    }

    @Test
    fun `flags getDeclaredField inside a log message template`() {
        // Member lookups are never excused as cosmetic text: a stripped field
        // makes the lookup throw regardless of the surrounding message.
        val source =
            """
            import android.util.Log
            fun probe(instance: Any, name: String) {
                Log.d("TAG", "field=${'$'}{instance.javaClass.getDeclaredField(name)}")
            }
            """.trimIndent()
        assertEquals(1, findingsFor(source).size)
    }

    @Test
    fun `flags a template comparison method inside a log argument`() {
        // A qualified comparison (`.equals(...)`) consumes the template; the log
        // argument is the boolean result, not diagnostic message text.
        val source =
            """
            import android.util.Log
            fun f(x: Any) {
                Log.d("TAG", "${'$'}{x::class.simpleName}".equals("Foo"))
            }
            """.trimIndent()
        assertEquals(1, findingsFor(source).size)
    }

    @Test
    fun `flags a template compared inside a log argument`() {
        // The argument is a comparison, not a message template; the name is used
        // in a semantic comparison, so the cosmetic-message exception must not
        // swallow it.
        val source =
            """
            import android.util.Log
            fun f(x: Any) {
                Log.d("TAG", "${'$'}{x::class.simpleName}" == "Foo")
            }
            """.trimIndent()
        assertEquals(1, findingsFor(source).size)
    }

    @Test
    fun `flags a template compared and assigned`() {
        val source = "val same = \"${'$'}{x::class.simpleName}\" == \"Foo\""
        assertEquals(1, findingsFor(source).size)
    }

    @Test
    fun `allows a template concatenated into a log message`() {
        val source =
            """
            import android.util.Log
            fun f(x: Any) {
                Log.d("TAG", "state=" + "${'$'}{x::class.simpleName}")
            }
            """.trimIndent()
        assertEquals(0, findingsFor(source).size)
    }

    @Test
    fun `flags getSimpleName assigned inside a string template`() {
        val source =
            """
            fun legacyStatus(c: Any): String = "${'$'}{c.javaClass.getSimpleName()}.lowercase()"
            """.trimIndent()
        assertEquals(1, findingsFor(source).size)
    }

    @Test
    fun `allows getSimpleName inside a log message template`() {
        val source =
            """
            import android.util.Log
            fun describe(c: Any) {
                Log.d("TAG", "class=${'$'}{c.javaClass.getSimpleName()}")
            }
            """.trimIndent()
        assertEquals(0, findingsFor(source).size)
    }

    @Test
    fun `skips test sources`() {
        val source = "fun label(x: Any?): String = x?.simpleName.orEmpty()"
        val findings = findingsFor(source, "/repo/app/src/test/java/network/columba/app/LabelTest.kt")
        assertEquals(0, findings.size, "test sources are out of scope")
    }

    @Test
    fun `skips androidTest sources`() {
        val source = "fun label(x: Any?): String = x?.simpleName.orEmpty()"
        val findings = findingsFor(source, "/repo/app/src/androidTest/java/network/columba/app/LabelTest.kt")
        assertEquals(0, findings.size)
    }

    @Test
    fun `scans flavor source sets as production code`() {
        // src/kotlinBackend/ is a production source set — must not be skipped.
        val source = "fun label(x: Any?): String = x?.simpleName.orEmpty()"
        val findings =
            findingsFor(
                source,
                "/repo/rns-host/src/kotlinBackend/kotlin/network/columba/app/rns/host/BackendProbe.kt",
            )
        assertEquals(1, findings.size)
    }

    private fun findingsFor(
        source: String,
        path: String = productionPath,
    ): List<Finding> {
        val rule = NoReflectionNameUnderR8Rule(Config.empty)
        val ktFile = compileContentForTest(source, path)
        rule.visitFile(ktFile)
        return rule.findings
    }
}