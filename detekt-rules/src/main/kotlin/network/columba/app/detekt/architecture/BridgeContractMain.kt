package network.columba.app.detekt.architecture

import java.io.File
import kotlin.system.exitProcess

/**
 * Full-source Kotlin PSI inventory for the private Python/JVM callback bridge.
 *
 * Usage: `--root <repoRoot> --out <manifest.tsv>`
 *
 * Writes deterministic consumer/binding rows consumed by
 * `scripts/ci/check_bridge_hex_pairs.py`, prints findings and exits 1 if a
 * private callback handler still uses the hex-oriented `dictBytes` accessor.
 */
fun main(args: Array<String>) {
    var root = File(".").absoluteFile
    var out: File? = null
    var index = 0
    while (index < args.size) {
        when (args[index]) {
            "--root" -> {
                index++
                if (index >= args.size) {
                    System.err.println("--root requires a path")
                    exitProcess(2)
                }
                root = File(args[index]).absoluteFile
            }
            "--out" -> {
                index++
                if (index >= args.size) {
                    System.err.println("--out requires a path")
                    exitProcess(2)
                }
                out = File(args[index]).absoluteFile
            }
            else -> {
                System.err.println("Unknown argument: ${args[index]}")
                exitProcess(2)
            }
        }
        index++
    }

    val inventory = BridgeContractAnalyzer.scan(root)
    val manifest = buildString {
        appendLine(
            "record_type\tcallback\thandler_or_site\tfield_or_argument_index\tconsumer_kind\tfile\tline\townership_path",
        )
        inventory.consumers.forEach { row ->
            appendLine(
                listOf(
                    "consumer",
                    row.callbackProperty,
                    row.handler,
                    row.field,
                    row.consumerKind,
                    row.file,
                    row.line.toString(),
                    row.ownershipPath,
                ).joinToString("\t"),
            )
        }
        inventory.bindings.forEach { row ->
            appendLine(
                listOf(
                    "binding",
                    row.callbackProperty,
                    row.callSite,
                    row.argumentIndex.toString(),
                    "PY_BINDING",
                    row.file,
                    row.line.toString(),
                    row.ownershipPath,
                ).joinToString("\t"),
            )
        }
    }
    out?.let { target ->
        target.parentFile?.mkdirs()
        target.writeText(manifest)
        println("bridgeContractDump: wrote ${inventory.consumers.size} consumer(s), ${inventory.bindings.size} binding(s) to ${target.path}")
    } ?: print(manifest)

    inventory.findings.forEach { finding ->
        System.err.println(
            listOf(
                finding.ruleId,
                finding.file,
                finding.line.toString(),
                finding.enclosingSymbol ?: "<top-level>",
                finding.cause,
                finding.remediation,
            ).joinToString("\t"),
        )
    }
    if (inventory.findings.isNotEmpty()) {
        System.err.println("bridgeContractCheck: ${inventory.findings.size} Kotlin violation(s); failing.")
        exitProcess(1)
    }
    println("bridgeContractDump: 0 Kotlin callback contract violations.")
}
