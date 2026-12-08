package network.columba.app.arch

import org.junit.Test
import java.io.File

/**
 * Module import-boundary architecture tests.
 *
 * These rules lock boundaries that Gradle's module graph cannot express,
 * primarily *within* `:app` (the huge module) where layering is unchecked:
 *
 * 1. UI (`ui/`, `viewmodel/`) must not import `network.columba.app.data.db`
 *    (Room entities/DAOs) directly — it must go through repositories.
 * 2. Only `:app` (the composition root) and `:rns-host` itself may import
 *    `network.columba.app.rns.host` — no other Gradle module reaches the
 *    service host's internals. (:app is the sanctioned consumer; the ticket's
 *    stricter "nothing outside rns-host" reading does not match reality,
 *    where ~30 `:app` files legitimately consume the host's public types.)
 * 3. `:data` must not import UI code (`ui/`, `viewmodel/`).
 * 4. `:domain` is a leaf: it imports no other Columba module's code.
 * 5. No `rns_*.py` facade files in the Python backend — belt-and-braces with
 *    detekt's `NoRnsFacadeInPythonBackend` rule, which owns the rationale.
 *
 * A hand-rolled source-tree scanner instead of Konsist: zero new dependencies
 * and it runs in milliseconds over the source files (no compilation of the
 * scanned modules — this suite lives in the pure-JVM `:domain` module).
 */
class ModuleBoundaryArchTest {

    private val repoRoot: File = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
        .firstOrNull { File(it, "settings.gradle.kts").isFile }
        ?: error("Could not locate repo root (no settings.gradle.kts ancestor)")

    /** module dir name -> whether its Kotlin lives under src/(set)/java (app) vs src/(set)/kotlin. */
    private val modules = listOf("app", "data", "domain", "micron", "rns-api", "rns-ipc", "rns-host", "rns-backend-kt", "rns-stats")

    private data class SourceFile(val module: String, val path: String, val file: File) {
        val isTest: Boolean get() = path.startsWith("src/test/") || path.startsWith("src/androidTest/")
        val isUi: Boolean get() = "/ui/" in path || "/viewmodel/" in path
    }

    private fun sourceFiles(): List<SourceFile> =
        modules.flatMap { module ->
            val moduleDir = repoRoot.resolve(module)
            moduleDir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" && "/build/" !in it.path }
                .map { SourceFile(module, it.relativeTo(moduleDir).path, it) }
                .toList()
        }

    private fun SourceFile.imports(): List<Pair<Int, String>> =
        file.readLines()
            .withIndex()
            .filter { it.value.startsWith("import ") }
            .map { it.index + 1 to it.value.removePrefix("import ").trim().substringBefore(" //") }

    private fun violations(
        files: List<SourceFile>,
        forbiddenPrefix: String,
        allowed: Map<String, String> = emptyMap(),
    ): List<String> =
        files.filter { it.file.name !in allowed }.flatMap { sf ->
            sf.imports()
                .filter { it.second.startsWith(forbiddenPrefix) }
                .map { (line, imp) -> "${sf.module}/${sf.path}:$line imports $imp" }
        }

    private fun assertEmpty(rule: String, findings: List<String>) {
        assert(findings.isEmpty()) {
            "Import boundary violated ($rule):\n  " + findings.joinToString("\n  ")
        }
    }

    @Test
    fun `ui does not import Room database layer directly`() {
        // Boundary: Compose UI and viewmodels talk to repositories, never to
        // `network.columba.app.data.db` (entities/DAOs) — keeps Room types out
        // of the UI layer so storage schema changes stay behind repositories.
        val allowed = mapOf(
            "ThreadUiModels.kt" to "known violation: maps Room DAO projection types (ThreadFirst/Last/Count) it receives from the repository; fixing means DTO mirroring, tracked as follow-up",
            "BlockedUsersScreen.kt" to "known violation: holds BlockedPeerEntity passed through from viewmodel state; unblock flow refactor needed",
            "ContactsScreen.kt" to "known violation: reads ContactStatus enum straight from the DAO layer",
            "IdentityManagerScreen.kt" to "known violation: holds LocalIdentityEntity as dialog state; identity UI state refactor needed",
            "AnnounceStreamViewModel.kt" to "known violation: exposes AnnounceArrivalMarker DAO projection in state",
            "BlockedUsersViewModel.kt" to "known violation: StateFlow<List<BlockedPeerEntity>> is its public state; needs an unblock-flow DTO refactor",
            "IdentityManagerViewModel.kt" to "known violation: StateFlows expose LocalIdentityEntity; needs identity UI-state DTOs",
            "IdentityUnlockViewModel.kt" to "known violation: StateFlow exposes LocalIdentityEntity; needs identity UI-state DTOs",
            "MapViewModel.kt" to "known violation: injects AnnounceDao/ReceivedLocationDao directly instead of a repository",
            "MessagingViewModel.kt" to "known violation: consumes ThreadEntity + Thread*Count/Last DAO projections from repository flows",
        )
        assertEmpty(
            "UI -> data.db; go through repositories (allowlisted files: $allowed)",
            violations(sourceFiles().filter { it.module == "app" && !it.isTest && it.isUi }, "network.columba.app.data.db", allowed),
        )
    }

    @Test
    fun `rns-host internals are imported only by app and rns-host`() {
        // Boundary: `network.columba.app.rns.host` is the service host; only
        // the composition root (:app) and :rns-host itself may import it.
        val files = sourceFiles().filter { it.module !in setOf("app", "rns-host") }
        assertEmpty("module -> rns-host internals", violations(files, "network.columba.app.rns.host"))
    }

    @Test
    fun `data does not import ui or viewmodels`() {
        // Boundary: data depends on nothing above it; UI types must never leak
        // down into the storage layer.
        val files = sourceFiles().filter { it.module == "data" && !it.isTest }
        assertEmpty(
            "data -> ui/viewmodel",
            violations(files, "network.columba.app.ui") + violations(files, "network.columba.app.viewmodel"),
        )
    }

    @Test
    fun `domain is a leaf module`() {
        // Boundary: :domain holds shared value types and imports no sibling
        // module (data currently depends on domain, never the reverse).
        val forbidden = listOf("network.columba.app.data", "network.columba.app.ui", "network.columba.app.viewmodel", "network.columba.app.micron", "network.columba.app.rns")
        val files = sourceFiles().filter { it.module == "domain" && !it.isTest }
        assertEmpty("domain -> other modules", files.flatMap { sf -> forbidden.flatMap { prefix -> violations(listOf(sf), prefix) } })
    }

    @Test
    fun `no rns facade python files in the python backend`() {
        // Belt-and-braces with detekt's NoRnsFacadeInPythonBackend rule (which
        // owns the slim-Python rationale): no `rns_*.py` file may exist under
        // the Python backend's shipped python tree.
        val offenders = repoRoot.resolve("rns-backend-py/src/main/python").walkTopDown()
            .filter { it.isFile && it.name.startsWith("rns_") && it.extension == "py" }
            .map { it.relativeTo(repoRoot).path }
            .toList()
        assert(offenders.isEmpty()) {
            "rns_*.py facade file(s) reintroduced (see detekt rule NoRnsFacadeInPythonBackend):\n  " + offenders.joinToString("\n  ")
        }
    }
}
