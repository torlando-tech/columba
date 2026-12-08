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
    private val repoRoot: File =
        generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("Could not locate repo root (no settings.gradle.kts ancestor)")

    /** module dir name -> whether its Kotlin lives under src/(set)/java (app) vs src/(set)/kotlin. */
    private val modules = listOf(
        "app", "data", "domain", "micron", "rns-api", "rns-ipc",
        "rns-host", "rns-backend-kt", "rns-backend-py", "rns-stats",
    )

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

    /**
     * A recorded exemption: the exact (module-relative path, import) pairs the
     * rule currently tolerates, plus the reviewer-facing reason. A new data.db
     * import in the same file, or the same basename in another file, is NOT
     * covered — and a pinned import that disappears makes the entry stale so
     * the ledger shrinks as violations are fixed.
     */
    private data class AllowEntry(val imports: Set<String>, val reason: String)

    private fun violations(
        files: List<SourceFile>,
        forbiddenPrefix: String,
        allowed: Map<String, AllowEntry> = emptyMap(),
    ): List<String> =
        files.flatMap { sf ->
            val entry = allowed[sf.path]
            val findings = sf.imports()
                .filter { it.second.startsWith(forbiddenPrefix) }
                .filter { (_, imp) -> entry == null || imp !in entry.imports }
                .map { (line, imp) -> "${sf.module}/${sf.path}:$line imports $imp" }
            // Stale ledger entries: the pinned import is gone, prune the row.
            val stale = entry?.imports
                ?.filter { pinned -> pinned !in sf.imports().map { it.second } }
                ?.map { pinned -> "STALE allowlist entry ${sf.module}/${sf.path} no longer imports $pinned — prune it" }
                ?: emptyList()
            findings + stale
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
        val db = "network.columba.app.data.db."
        val allowed = mapOf(
            "src/main/java/network/columba/app/ui/model/ThreadUiModels.kt" to AllowEntry(
                setOf(
                    db + "dao.ThreadFirstMessage", db + "dao.ThreadLastMessage",
                    db + "dao.ThreadMessageCount", db + "dao.ThreadUnreadCount",
                    db + "entity.MessageEntity", db + "entity.ThreadEntity",
                ),
                "maps Room DAO projection types (ThreadFirst/Last/Count) it receives from the repository; fixing means DTO mirroring, tracked as follow-up",
            ),
            "src/main/java/network/columba/app/ui/screens/BlockedUsersScreen.kt" to AllowEntry(
                setOf(db + "entity.BlockedPeerEntity"),
                "holds BlockedPeerEntity passed through from viewmodel state; unblock flow refactor needed",
            ),
            "src/main/java/network/columba/app/ui/screens/ContactsScreen.kt" to AllowEntry(
                setOf(db + "entity.ContactStatus"),
                "reads ContactStatus enum straight from the DAO layer",
            ),
            "src/main/java/network/columba/app/ui/screens/IdentityManagerScreen.kt" to AllowEntry(
                setOf(db + "entity.LocalIdentityEntity"),
                "holds LocalIdentityEntity as dialog state; identity UI state refactor needed",
            ),
            "src/main/java/network/columba/app/viewmodel/AnnounceStreamViewModel.kt" to AllowEntry(
                setOf(db + "dao.AnnounceArrivalMarker"),
                "exposes AnnounceArrivalMarker DAO projection in state",
            ),
            "src/main/java/network/columba/app/viewmodel/BlockedUsersViewModel.kt" to AllowEntry(
                setOf(db + "entity.BlockedPeerEntity"),
                "StateFlow<List<BlockedPeerEntity>> is its public state; needs an unblock-flow DTO refactor",
            ),
            "src/main/java/network/columba/app/viewmodel/IdentityManagerViewModel.kt" to AllowEntry(
                setOf(db + "entity.LocalIdentityEntity"),
                "StateFlows expose LocalIdentityEntity; needs identity UI-state DTOs",
            ),
            "src/main/java/network/columba/app/viewmodel/IdentityUnlockViewModel.kt" to AllowEntry(
                setOf(db + "entity.LocalIdentityEntity"),
                "StateFlow exposes LocalIdentityEntity; needs identity UI-state DTOs",
            ),
            "src/main/java/network/columba/app/viewmodel/MapViewModel.kt" to AllowEntry(
                setOf(db + "dao.AnnounceDao", db + "dao.ReceivedLocationDao"),
                "injects AnnounceDao/ReceivedLocationDao directly instead of a repository",
            ),
            "src/main/java/network/columba/app/viewmodel/MessagingViewModel.kt" to AllowEntry(
                (listOf("dao.ThreadFirstMessage", "dao.ThreadLastMessage", "dao.ThreadMessageCount", "dao.ThreadUnreadCount", "entity.ThreadEntity")).map { db + it }.toSet(),
                "consumes ThreadEntity + Thread*Count/Last DAO projections from repository flows",
            ),
        )
        assertEmpty(
            "UI -> data.db; go through repositories (allowlisted path+import pairs: ${allowed.keys.size})",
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
        // module code (data currently depends on domain, never the reverse).
        // Ownership is decided per import by which OTHER module's source tree
        // actually declares that file — not by a package-prefix list, which
        // any new sibling package outside the list would slip past. Domain's
        // own files are excluded from the map: an import domain resolves from
        // itself is definitionally fine.
        val owner = sourceFiles()
            .filter { !it.isTest && it.module != "domain" }
            .associateBy { fileFqcnPath(it) }
        val files = sourceFiles().filter { it.module == "domain" && !it.isTest }
        val findings = files.flatMap { sf ->
            sf.imports().mapNotNull { (line, imp) ->
                val imported = owner[fileFqcnPath(imp)] ?: return@mapNotNull null
                "${sf.module}/${sf.path}:$line imports $imp (owned by :${imported.module})"
            }
        }
        assertEmpty("domain -> other modules", findings)
    }

    /** 'network/columba/app/x/Y' key for a source file or an import FQCN. */
    private fun fileFqcnPath(item: SourceFile): String {
        // item.path is module-relative: "src/<set>/(java|kotlin)/network/...".
        val afterSrc = item.path.substringAfter("src/")
        return afterSrc.split('/').drop(2).joinToString("/").removeSuffix(".kt")
    }

    private fun fileFqcnPath(import: String): String = import.replace('.', '/')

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
