package network.columba.app.detekt.architecture

import network.columba.app.detekt.dump.DumpEnv
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ReflectionNameUnderR8Test {
    private fun findings(
        code: String,
        verifiedFieldNames: Set<String> = emptySet(),
    ): List<Finding> =
        ReflectionNameUnderR8.scan(
            listOf(Source("app/src/main/Test.kt", DumpEnv.parse("Test.kt", code.trimIndent()))),
            verifiedFieldNames,
        )

    private fun violations(
        code: String,
        verifiedFieldNames: Set<String> = emptySet(),
    ): List<Finding> = findings(code, verifiedFieldNames).filter { it.violation != null }

    @Test
    fun allowsDiagnosticLogTemplatesAndConcatenation() {
        val code =
            """
            import android.util.Log
            fun describe(x: Any) {
                Log.d("TAG", "state=${'$'}{x::class.simpleName}")
                Log.w("TAG", "class=" + "${'$'}{x.javaClass.getSimpleName()}")
                error("unsupported ${'$'}{x::class.simpleName}")
            }
            """.trimIndent()
        val result = findings(code)
        assertTrue(result.filter { it.violation != null }.isEmpty(), result.joinToString { it.violation ?: "" })
        assertTrue(result.all { it.ownership == "diagnostic-message" })
    }

    @Test
    fun flagsAssignedTemplatesDirectNamesAndGetSimpleName() {
        val code =
            """
            fun legacyStatus(x: Any): String = "${'$'}{x::class.simpleName}".lowercase()
            fun direct(x: Any): String = x::class.simpleName ?: "?"
            fun call(c: Class<*>): String = c.getSimpleName()
            """.trimIndent()
        val result = violations(code)
        assertEquals(3, result.size)
        assertEquals(2, result.count { it.operation == "simpleName" })
        assertEquals(1, result.count { it.operation == "getSimpleName" })
        assertTrue(result.all { it.violation?.contains("reflection-derived name") == true })
    }

    @Test
    fun flagsMemberLookupsEvenInsideDiagnosticTemplates() {
        val code =
            """
            import android.util.Log
            fun probe(instance: Any) {
                Log.d("TAG", "field=${'$'}{instance.javaClass.getDeclaredField("pendingInbound")}")
                instance.javaClass.getField("directLinks")
            }
            """.trimIndent()
        val result = violations(code)
        assertEquals(2, result.size)
        assertEquals(setOf("getDeclaredField", "getField"), result.map { it.operation }.toSet())
        assertTrue(result.all { it.ownership == "reflection-lookup" })
    }

    @Test
    fun recognizesExactCosmeticFallbackLabelShape() {
        val code =
            """
            fun Throwable.fallbackLabel(): String = message ?: this.javaClass.simpleName
            """.trimIndent()
        assertTrue(violations(code).isEmpty())
        assertEquals(listOf("cosmetic-fallback-label"), findings(code).map { it.ownership })
    }

    @Test
    fun flagsFallbackLabelWithTransformedReflectionValue() {
        val code =
            """
            fun Throwable.fallbackLabel(): String = message ?: this.javaClass.simpleName.lowercase()
            """.trimIndent()
        assertEquals(listOf("simpleName"), violations(code).map { it.operation })
    }

    @Test
    fun flagsOtherLabelHelpers() {
        val code =
            """
            fun Throwable.label(): String = message ?: this.javaClass.simpleName
            """.trimIndent()
        assertEquals(1, violations(code).size)
    }

    private val verifiedProbe =
        """
        package network.columba.app.rns.backend.kt
        class NativeRnsBackendImpl {
            private fun privateFieldValue(instance: Any, fieldName: String): Any? {
                val field = instance.javaClass.getDeclaredField(fieldName)
                field.isAccessible = true
                return field.get(instance)
            }
            fun hasActive(instance: Any): Boolean {
                val pendingInbound = privateFieldValue(instance, "pendingInbound")
                return pendingInbound != null
            }
        }
        """.trimIndent()

    @Test
    fun recognizesReleaseVerifiedProbeCallSites() {
        val result = findings(verifiedProbe, setOf("pendingInbound"))
        assertTrue(result.filter { it.violation != null }.isEmpty())
        assertEquals(listOf("release-verified-field-lookup"), result.map { it.ownership })
    }

    @Test
    fun flagsReleaseProbeWithUnverifiedFieldCallSite() {
        val code = verifiedProbe.replace("\"pendingInbound\"", "\"notVerified\"")
        val result = violations(code, setOf("pendingInbound"))
        assertEquals(listOf("getDeclaredField"), result.map { it.operation })
        assertTrue(result.single().violation?.contains("\"notVerified\"") == true)
        assertTrue(result.single().violation?.contains("REFLECTION_FIELD_KEEPS") == true)
    }

    @Test
    fun flagsReleaseProbeWithDynamicFieldCallSite() {
        val code =
            """
            package network.columba.app.rns.backend.kt
            class NativeRnsBackendImpl {
                private fun privateFieldValue(instance: Any, fieldName: String): Any? =
                    instance.javaClass.getDeclaredField(fieldName)
                fun probe(instance: Any, field: String): Any? = privateFieldValue(instance, field)
            }
            """.trimIndent()
        val result = violations(code, setOf("pendingInbound"))
        assertEquals(listOf("getDeclaredField"), result.map { it.operation })
        assertTrue(result.single().violation?.contains("field") == true)
    }

    @Test
    fun flagsReleaseProbeWithNoCallSitesOrVerificationEntries() {
        val code =
            """
            package network.columba.app.rns.backend.kt
            class NativeRnsBackendImpl {
                private fun privateFieldValue(instance: Any, fieldName: String): Any? =
                    instance.javaClass.getDeclaredField(fieldName)
            }
            """.trimIndent()
        assertEquals(1, violations(code, setOf("pendingInbound")).size)
        assertEquals(1, violations(verifiedProbe, emptySet()).size)
    }

    @Test
    fun flagsCopiedProbeOutsideRecognizedContext() {
        val code =
            """
            package network.columba.app.rns.backend.kt
            class OtherBackendImpl {
                private fun privateFieldValue(instance: Any, fieldName: String): Any? =
                    instance.javaClass.getDeclaredField(fieldName)
            }
            """.trimIndent()
        assertTrue(violations(code, setOf("pendingInbound")).isNotEmpty())
    }

    @Test
    fun releaseVerifiedFieldNamesReadsGateEntries(@TempDir root: File) {
        val script = root.resolve("scripts/assert_bridges_kept.py").apply { parentFile.mkdirs() }
        script.writeText(
            """
            REFLECTION_FIELD_KEEPS = {
                "network.reticulum.lxmf.LXMRouter": [
                    "pendingInbound",
                    "directLinks",
                ],
                "network.reticulum.link.Link": [
                    "incomingResources",
                ],
            }
            """.trimIndent(),
        )
        assertEquals(
            setOf("pendingInbound", "directLinks", "incomingResources"),
            ReflectionNameUnderR8.releaseVerifiedFieldNames(root),
        )
        script.delete()
        assertEquals(emptySet<String>(), ReflectionNameUnderR8.releaseVerifiedFieldNames(root))
    }

    @Test
    fun architectureEntrypointIgnoresSuppressionsConfigAndBaseline(@TempDir root: File) {
        fun write(path: String, code: String) {
            root.resolve(path).apply { parentFile.mkdirs() }.writeText(code)
        }
        write(
            "app/src/main/Bad.kt",
            """
            @file:Suppress("ALL", "ReflectionNameUnderR8", "detekt:ReflectionNameUnderR8")
            @SuppressWarnings("all")
            @SuppressLint("ReflectionNameUnderR8")
            fun suppressed(x: Any): String = x::class.simpleName ?: "?"
            """.trimIndent(),
        )
        write(
            "app/detekt-baseline.xml",
            "<SmellBaseline><CurrentIssues><ID>NoReflectionNameUnderR8:Bad.kt</ID></CurrentIssues></SmellBaseline>",
        )
        write("detekt-config.yml", "columba:\n  NoReflectionNameUnderR8:\n    active: false")
        val process =
            ProcessBuilder(
                File(System.getProperty("java.home"), "bin/java").path,
                "-cp",
                System.getProperty("architecture.testClasspath"),
                "-Darchitecture.modules=app",
                CheckArchitecture::class.java.name,
            )
                .directory(root)
                .redirectErrorStream(true)
                .start()
        val output = process.inputStream.bufferedReader().readText()
        assertNotEquals(0, process.waitFor(), output)
        val report = root.resolve("detekt-rules/build/reports/architecture/background.json").readText()
        assertTrue(report.contains("app/src/main/Bad.kt"), report)
        assertTrue(report.contains("\"rule\":\"ReflectionNameUnderR8\""), report)
        assertTrue(report.contains("suppressed"), report)
        assertTrue(report.contains("reflection-derived name"), report)
    }
}
