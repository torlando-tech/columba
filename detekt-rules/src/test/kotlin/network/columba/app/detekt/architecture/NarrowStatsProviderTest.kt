package network.columba.app.detekt.architecture

import network.columba.app.detekt.dump.DumpEnv
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class NarrowStatsProviderTest {
    private fun scan(vararg files: String) = NarrowStatsProvider.scan(
        files.mapIndexed { index, code ->
            Source("app/src/main/Test$index.kt", DumpEnv.parse("Test$index.kt", code.trimIndent()))
        },
    )

    @Test
    fun `presenter full diagnostics violate while narrow calls pass`() {
        val findings = scan(
            """
            package ui
            import network.columba.app.rns.api.RnsTransportAdmin as TA
            open class Base : ViewModel()
            class InterfaceManagementViewModel : Base() {
                private val transport: TA = transportAdmin
                suspend fun fetch() = transport.getDebugInfo()
                fun failed() = transport.getFailedInterfaces()
                fun collectDebug() = transport.debugInfoFlow.collect { log(it) }
                suspend fun safe() = transport.getInterfaceStatusSnapshot()
                fun stats() = transport.getInterfaceStats("mac")
                fun availability() = transport.rnodeAvailableFlow.collect { log(it) }
            }
            """,
        )
        assertEquals(
            setOf("getDebugInfo", "getFailedInterfaces", "debugInfoFlow"),
            findings.filter { it.violation != null }.map { it.operation }.toSet(),
            findings.toString(),
        )
        assertEquals(
            setOf("InterfaceManagementViewModel.fetch", "InterfaceManagementViewModel.failed", "InterfaceManagementViewModel.collectDebug"),
            findings.filter { it.violation != null }.map { it.owner }.toSet(),
        )
        assertTrue(findings.filter { it.violation != null }.all { it.rule == NarrowStatsProvider.RULE })
    }

    @Test
    fun `backend transportAdmin chain is a provider receiver`() {
        val findings = scan(
            """
            import network.columba.app.rns.api.RnsBackend
            class StatsPresenter : ViewModel() {
                private val rnsBackend: RnsBackend = backend
                fun debug() = rnsBackend.transportAdmin.getDebugInfo()
            }
            """,
        )
        assertEquals(listOf("getDebugInfo"), findings.filter { it.violation != null }.map { it.operation })
    }

    @Test
    fun `inferred provider and backend aliases follow assignments`() {
        val findings = scan(
            """
            import network.columba.app.rns.api.RnsBackend
            class StatsPresenter(private val backend: RnsBackend) : ViewModel() {
                private val backendAlias = backend
                private val admin = backendAlias.transportAdmin
                private val alias = admin
                fun debug() = alias.getDebugInfo()
                fun failed() = backendAlias.transportAdmin.getFailedInterfaces()
            }
            """,
        )
        assertEquals(
            setOf("getDebugInfo", "getFailedInterfaces"),
            findings.filter { it.violation != null }.map { it.operation }.toSet(),
            findings.toString(),
        )
    }

    @Test
    fun `diagnostics owner and non-presenter service are exempt`() {
        val debug = scan(
            """
            import network.columba.app.rns.api.RnsTransportAdmin
            class DebugViewModel(private val admin: RnsTransportAdmin) : ViewModel() {
                fun dump() = admin.getDebugInfo()
            }
            """,
        )
        assertEquals(1, debug.size)
        assertEquals(null, debug.single().violation)
        assertEquals("getDebugInfo", debug.single().operation)

        val service = scan(
            """
            import network.columba.app.rns.api.RnsTransportAdmin
            import network.columba.app.rns.api.RnsBackend
            class RnsTransportRecoveryManager(private val backend: RnsBackend) {
                suspend fun intact() = backend.transportAdmin.getDebugInfo()
            }
            """,
        )
        assertTrue(service.isEmpty(), service.toString())
    }

    @Test
    fun `top-level diagnostic helper chains reachable from presenter are flagged`() {
        val findings = scan(
            """
            package stats
            import network.columba.app.rns.api.RnsTransportAdmin
            fun fullDiagnostics(admin: RnsTransportAdmin): Map<String, Any> = admin.getDebugInfo()
            fun fetchDiagnostics(admin: RnsTransportAdmin): Map<String, Any> = fullDiagnostics(admin)
            class DebugStatsViewModel(private val admin: RnsTransportAdmin) : ViewModel() {
                fun refresh() = fetchDiagnostics(admin)
            }
            """,
        )
        val violations = findings.filter { it.violation != null }
        assertEquals(1, violations.size, findings.toString())
        assertTrue(violations.single().operation.contains("getDebugInfo"), violations.toString())
        assertEquals("DebugStatsViewModel.refresh", violations.single().owner)
    }

    @Test
    fun `unrelated local method and suppressed direct use behave distinctly`() {
        val findings = scan(
            """
            class OtherViewModel : ViewModel() {
                fun local() = unrelated.getDebugInfo()
                @Suppress("NarrowStatsProvider")
                private val transportAdmin: TransportAdmin = admin
                @Suppress("NarrowStatsProvider")
                fun hidden() = transportAdmin.getDebugInfo()
            }
            """,
        )
        assertEquals(listOf("getDebugInfo"), findings.filter { it.violation != null }.map { it.operation })
    }

    @Test
    fun `real entry point scans full diagnostics despite suppression and baseline`(@TempDir root: File) {
        fun write(path: String, code: String) {
            root.resolve(path).apply { parentFile.mkdirs() }.writeText(code)
        }
        write("app/src/main/Root.kt", "class Root")
        write("ui/src/main/Safe.kt", "class SafePresenter : ViewModel() { fun stats() = admin.getInterfaceStatusSnapshot() }")
        val path = "app/src/pythonBackend/kotlin/HiddenStats.kt"
        write("app/detekt-baseline.xml", "<SmellBaseline><CurrentIssues><ID>NarrowStatsProvider:HiddenStats.kt</ID></CurrentIssues></SmellBaseline>")
        write("detekt-config.yml", "columba:\n  NarrowStatsProvider:\n    active: false")
        write(
            path,
            """
            @file:Suppress("ALL", "NarrowStatsProvider")
            @SuppressWarnings("all")
            @SuppressLint("NarrowStatsProvider")
            class HiddenStats(private val admin: RnsTransportAdmin) : ViewModel() {
                @Suppress("detekt:NarrowStatsProvider")
                fun start() = admin.getDebugInfo()
            }
            """.trimIndent(),
        )
        val process = ProcessBuilder(
            File(System.getProperty("java.home"), "bin/java").path,
            "-cp", System.getProperty("architecture.testClasspath"), "-Darchitecture.modules=app,ui",
            CheckArchitecture::class.java.name,
        ).directory(root).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assertNotEquals(0, process.waitFor(), output)
        val report = root.resolve("detekt-rules/build/reports/architecture/background.json").readText()
        assertTrue(report.contains(path) && report.contains(NarrowStatsProvider.RULE) && report.contains("HiddenStats.start"), report)
        assertTrue(report.contains("getDebugInfo"), report)
    }
}
