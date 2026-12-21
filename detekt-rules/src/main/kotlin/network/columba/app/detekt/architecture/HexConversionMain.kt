package network.columba.app.detekt.architecture

import java.io.File
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    var root = File(".").absoluteFile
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
            else -> {
                System.err.println("Unknown argument: ${args[index]}")
                exitProcess(2)
            }
        }
        index++
    }

    val findings = HexConversionAnalyzer.scan(root)
    println("rule_id\tmodule\tsource_set\tfile\tline\tenclosing_symbol\tcause\townership_path\tremediation")
    findings.forEach { finding ->
        println(
            listOf(
                finding.ruleId,
                finding.module,
                finding.sourceSet,
                finding.file,
                finding.line.toString(),
                finding.enclosingSymbol ?: "<top-level>",
                finding.cause,
                finding.ownershipPath,
                finding.remediation,
            ).joinToString("\t"),
        )
    }
    if (findings.isNotEmpty()) {
        System.err.println("hexConversionCheck: ${findings.size} violation(s); failing.")
        exitProcess(1)
    }
    println("hexConversionCheck: 0 violations across production Kotlin sources.")
}
