package network.columba.app.detekt.dump

import java.io.File
import org.jetbrains.kotlin.cli.common.CLIConfigurationKeys
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.config.CommonConfigurationKeys
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtPsiFactory

/** Standalone PSI parser; the dumper needs no classpath, only syntax. */
object DumpEnv {
    private val disposable = Disposer.newDisposable("UiTextDump")

    private val env: KotlinCoreEnvironment by lazy {
        val config =
            CompilerConfiguration().apply {
                put(CommonConfigurationKeys.MODULE_NAME, "ui-text-dump")
                put(CLIConfigurationKeys.MESSAGE_COLLECTOR_KEY, MessageCollector.NONE)
            }
        KotlinCoreEnvironment.createForProduction(disposable, config, EnvironmentConfigFiles.JVM_CONFIG_FILES)
    }

    fun parse(
        name: String,
        text: String,
    ): KtFile = KtPsiFactory(env.project).createFile(name, text)
}

/**
 * Sink-equivalence dumper CLI (i18n ticket 23).
 *
 * Usage: `--root <repoRoot> --out <file> [--files <rel,rel,…>]`
 *
 * Dumps the canonical UI-text inventory (see [renderCanonical]) of the given
 * files, or all `src/main` Kotlin under each module. Output is deterministic
 * and diff-friendly; see [UiTextDumper] for normalization rules.
 */
fun main(args: Array<String>) {
    val opts = parseArgs(args)
    val root = File(opts.getValue("root")).absoluteFile
    val out = File(opts.getValue("out"))
    val res = ResResolver(root)

    val files: List<File> =
        opts["files"]?.split(',')?.filter { it.isNotBlank() }?.map { File(root, it.trim()) }
            ?: root.listFiles { f -> f.isDirectory }
                .orEmpty()
                .flatMap { module ->
                    module.resolve("src/main")
                        .walkTopDown()
                        .filter { it.isFile && it.extension == "kt" }
                        .toList()
                }
                .sortedBy { it.relativeTo(root).path }

    val dumps = ArrayList<UiFileDump>()
    val failures = ArrayList<String>()
    for (file in files) {
        val rel = file.relativeTo(root).path
        // A file missing from this tree (added or deleted between the compared
        // trees) simply has no text entries here. Emitting a presence marker
        // would diff every file add/delete even when no displayed text
        // changes, so compare entries only.
        if (!file.isFile) continue
        val module = rel.substringBefore('/')
        val dumper = UiTextDumper(res, module)
        val parsed = DumpEnv.parse(file.name, file.readText())
        val entries =
            try {
                dumper.dump(parsed)
            } catch (e: Exception) {
                failures += "$rel: ${e.message}"
                continue
            }
        dumps += UiFileDump(rel, entries, dumper.forwardingCalls(parsed), dumper.declaredFunctions(parsed))
    }

    // Resolve each forwarding call to the definition it binds to: a
    // same-file declaration wins, then a uniquely named declaration in the
    // dumped set; ambiguous names do not expand (both sides of the diff
    // count one, so the blind spot is symmetric).
    val declaredIn = HashMap<String, MutableSet<String>>() // name -> declaring rel paths
    dumps.forEach { dump ->
        dump.declaredFunctions.forEach { name -> declaredIn.getOrPut(name) { HashSet() }.add(dump.rel) }
    }
    val edges = ArrayList<CallEdge>()
    dumps.forEach { dump ->
        dump.forwardingCalls.forEach { (name, byOwner) ->
            val declFiles = declaredIn[name] ?: return@forEach
            val target =
                when {
                    dump.rel in declFiles -> "${dump.rel}:$name"
                    declFiles.size == 1 -> "${declFiles.single()}:$name"
                    else -> return@forEach
                }
            byOwner.forEach { (fn, count) ->
                edges += CallEdge(fn?.let { "${dump.rel}:$it" }, target, count)
            }
        }
    }
    // Transitive use counts: a shared composable renders once per use, and a
    // use inside another shared composable renders with its host. Bounded
    // iteration covers nesting depth 3; deeper chains under-count symmetric
    // on both sides of the diff.
    val uses = HashMap<String, Int>()
    repeat(3) {
        val next = HashMap<String, Int>()
        for (edge in edges) {
            val weight = edge.count * (edge.source?.let { uses[it] } ?: 1)
            next[edge.target] = (next[edge.target] ?: 0) + weight
        }
        uses.putAll(next)
    }
    val values = ArrayList<String>()
    dumps.forEach { dump ->
        dump.entries.forEach { entry ->
            if (entry.skeleton == "{}") return@forEach
            val key = entry.owner?.let { "${dump.rel}:${it}" }
            val times = if (key != null) uses[key] ?: 1 else 1
            repeat(times) { values += entry.skeleton }
        }
    }
    out.writeText(renderCanonical(values, failures))
    println("dumped ${files.size} files -> ${out.path}")
}

/**
 * Canonical gate inventory: the sorted multiset of resolvable rendered strings,
 * one per line, with no file attribution.
 *
 * Deliberately structural-detail-free so that refactors which move text sinks
 * between files, extract them into a shared composable, or pass them through
 * parameters diff empty when the rendered strings are unchanged:
 *  - entries are sorted, so source/file order never diffs (a pure reordering
 *    of distinct strings is not detected — accepted, documented trade-off);
 *  - `"{}"` opaque slots are dropped: they mean "statically unresolvable text",
 *    and counting them would fail parameter extractions that change nothing;
 *  - duplicate lines are significant (a string rendered twice that becomes
 *    rendered once is a UI change).
 *
 * Dump failures are kept as `!! <file>: <reason>` lines so a broken dump fails
 * the gate instead of silently comparing partial inventories.
 */
internal fun renderCanonical(
    values: List<String>,
    failures: List<String>,
): String {
    val lines = failures.map { "!! $it" } +
        values
            .filter { it != "{}" }
            .map { it.replace('\n', ' ') }
            .sorted()
    if (lines.isEmpty()) return ""
    // Keep diff in text mode. Escape backslashes first so a literal "\u0000"
    // remains distinguishable from an embedded NUL in a rendered string.
    return lines.joinToString(separator = "\n", postfix = "\n") { line ->
        line.replace("\\", "\\\\").replace("\u0000", "\\u0000")
    }
}

private fun parseArgs(args: Array<String>): Map<String, String> {
    val map = HashMap<String, String>()
    var i = 0
    while (i < args.size) {
        require(args[i].startsWith("--")) { "unexpected argument: ${args[i]}" }
        map[args[i].removePrefix("--")] = args.getOrNull(i + 1) ?: error("missing value for ${args[i]}")
        i += 2
    }
    return map
}

private data class UiFileDump(
    val rel: String,
    val entries: List<UiTextDumper.Entry>,
    val forwardingCalls: Map<String, Map<String?, Int>>,
    val declaredFunctions: Set<String>,
)

private data class CallEdge(
    val source: String?,
    val target: String,
    val count: Int,
)
