package network.columba.app.detekt.architecture

import network.columba.app.detekt.dump.DumpEnv
import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import java.io.File

internal data class Source(val path: String, val file: KtFile)

internal data class Finding(
    val path: String,
    val line: Int,
    val owner: String,
    val operation: String,
    val ownership: String,
    val violation: String? = null,
    val rule: String = "PresentationWork",
) {
    private fun quote(value: String): String = buildString {
        append('"')
        value.forEach {
            when {
                it == '"' || it == '\\' -> append('\\').append(it)
                it < ' ' -> append("\\u").append(it.code.toString(16).padStart(4, '0'))
                else -> append(it)
            }
        }
        append('"')
    }

    fun json(): String =
        listOf(
            "rule" to rule,
            "module" to path.substringBefore("/src/"),
            "sourceSet" to path.substringAfter("/src/").substringBefore("/"),
            "path" to path,
            "owner" to owner,
            "operation" to operation,
            "ownership" to ownership,
            "violation" to violation,
        ).joinToString(",", "{\"line\":$line,", "}") { (key, value) ->
            "\"$key\":" + (value?.let(::quote) ?: "null")
        }
}

internal object Architecture {
    // Deliberately do not match arbitrary prefixes such as "testingBackend".
    private val testSet = Regex("(?:androidTest|test|testFixtures)(?:[A-Z].*)?")

    fun sources(root: File, modules: List<String>): List<Source> {
        require(modules.isNotEmpty() && modules.none { it.isBlank() })
        return modules.flatMap { module ->
            val directory = root.resolve("$module/src")
            val sets = requireNotNull(directory.listFiles()) { "Missing source directory $directory" }
            val files = sets.filter { it.isDirectory && !testSet.matches(it.name) }
                .flatMap { set ->
                    set.walkTopDown().onFail { _, error -> throw error }
                        .filter { it.isFile && it.extension == "kt" }.toList()
                }.sorted()
            require(files.isNotEmpty()) { "No production Kotlin files in $module" }
            println("$module: ${files.size} Kotlin files")
            files.map { file ->
                val path = file.relativeTo(root).invariantSeparatorsPath
                val psi = DumpEnv.parse(file.name, file.readText())
                val error = psi.collectDescendantsOfType<PsiErrorElement>().firstOrNull()
                check(error == null) { "$path: cannot analyze Kotlin at ${error?.textOffset}: ${error?.errorDescription}" }
                Source(path, psi)
            }
        }
    }

    fun run(enforce: Boolean) {
        val root = File(".")
        val sources = sources(root, System.getProperty("architecture.modules").split(","))
        val verifiedFieldNames = ReflectionNameUnderR8.releaseVerifiedFieldNames(root)
        val findings = (
            PresentationWork.scan(sources) +
                AnnounceNotificationPolicy.scan(sources) +
                NarrowStatsProvider.scan(sources) +
                NullableBackendFlow.scan(sources) +
                RecurringDeadlineBoundary.scan(sources) +
                ReflectionNameUnderR8.scan(sources, verifiedFieldNames)
            )
            .sortedWith(compareBy(Finding::path, Finding::line, Finding::rule, Finding::operation))
        val report = root.resolve("detekt-rules/build/reports/architecture/background.json")
        report.parentFile.mkdirs()
        report.writeText(findings.joinToString(",\n", "[\n", "\n]\n") { it.json() })
        val failures = findings.filter { it.violation != null }
        println("${findings.size} sites, ${failures.size} violations. Inventory: $report")
        failures.forEach {
            System.err.println("${it.path}:${it.line}: [${it.rule}] ${it.owner} / ${it.operation} — ${it.violation}")
        }
        check(!enforce || failures.isEmpty()) { "Background architecture violations. See $report for details." }
    }
}

object CheckArchitecture {
    @JvmStatic fun main(args: Array<String>) {
        require(args.isEmpty())
        Architecture.run(enforce = true)
    }
}

object InventoryArchitecture {
    @JvmStatic fun main(args: Array<String>) = Architecture.run(enforce = false)
}
