package network.columba.app.detekt.architecture

import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class HexConversionAnalyzerTest {
    private fun analyze(text: String): List<HexConversionFinding> =
        HexConversionAnalyzer.analyzeSource(
            module = "app",
            sourceSet = "main",
            relPath = "app/src/main/java/network/columba/app/HexFixture.kt",
            text = text,
        )

    private fun assertRuleCount(
        text: String,
        ruleId: String,
        expected: Int,
    ) {
        val findings = analyze(text)
        assertEquals(expected, findings.count { it.ruleId == ruleId }, findings.toString())
    }

    @Test
    fun `per-byte format catches joinToString, aliases, loops, receiver forms and qualified calls`() {
        val fixtures =
            listOf(
                """
                fun slowJoin(bytes: ByteArray): String =
                    bytes.joinToString("") { "%02x".format(it) }
                """,
                """
                fun slowLoop(source: ByteArray): String {
                    val bytes = source
                    val out = StringBuilder()
                    for (b in bytes) {
                        out.append("%02X".format(b))
                    }
                    return out.toString()
                }
                """,
                """
                fun slowNestedCaptured(bytes: ByteArray): String {
                    val out = StringBuilder()
                    bytes.forEach { outer ->
                        bytes.forEach { inner ->
                            out.append("%02x".format(outer))
                            out.append(inner.toInt())
                        }
                    }
                    return out.toString()
                }
                """,
                """
                fun slowNestedBeforeShadow(bytes: ByteArray): String {
                    val out = StringBuilder()
                    bytes.forEach { outer ->
                        run {
                            out.append("%02x".format(outer))
                            val outer = 123
                        }
                    }
                    return out.toString()
                }
                """,
                """
                fun ByteArray.slowThis(): String =
                    this.joinToString("") { String.format(java.util.Locale.ROOT, "%02x", it.toInt() and 0xFF) }
                fun ByteArray.slowBare(): String =
                    joinToString("") { "%02x".format(it) }
                """,
                """
                fun slowQualified(source: ByteArray): String {
                    val out = StringBuilder()
                    val value = source[0]
                    out.append(java.lang.String.format(java.util.Locale.ROOT, "%02x", value))
                    formatter.format("%02X", value)
                    return out.toString()
                }
                """,
                """
                fun slowAlias(source: ByteArray): String {
                    val fmt = "%02x"
                    val out = StringBuilder()
                    source.forEach { b -> out.append(fmt.format(b)) }
                    return out.toString()
                }
                """,
                """
                fun slowTake(source: ByteArray): String =
                    source.take(8).joinToString(" ") { "%02X".format(it) }
                """,
            )
        fixtures.forEach { fixture ->
            val findings = analyze(fixture)
            assertTrue(findings.any { it.ruleId == HexConversionAnalyzer.PER_BYTE_FORMAT_RULE }, fixture)
        }
    }

    @Test
    fun `chunked decode catches direct chains, loops, aliases, named args and qualified calls`() {
        val fixtures =
            listOf(
                """
                fun decodeDirect(raw: String): ByteArray =
                    raw.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                """,
                """
                fun decodeQualified(raw: String): ByteArray =
                    raw.chunked(size = 2).mapNotNull { java.lang.Integer.parseInt(it, 16).toByte() }.toByteArray()
                """,
                """
                fun decodeLoop(raw: String, count: Int): ByteArray {
                    val out = ByteArray(count)
                    var index = 0
                    for (chunk in raw.chunked(2)) {
                        out[index++] = chunk.toInt(16).toByte()
                    }
                    return out
                }
                """,
                """
                fun decodeAlias(raw: String): ByteArray {
                    val pairs = raw.chunked(2)
                    val alias = pairs
                    return alias.map { pair -> pair.toInt(16).toByte() }.toByteArray()
                }
                """,
                """
                fun String.decodeThis(): ByteArray =
                    this.chunked(2).map { it.toIntOrNull(16)?.toByte() }.filterNotNull().toByteArray()
                """,
                """
                fun splitPairs(raw: String): List<String> = raw.chunked(2)
                fun decodeViaHelper(raw: String): ByteArray =
                    splitPairs(raw).map { it.toInt(16).toByte() }.toByteArray()
                """,
            )
        fixtures.forEach { fixture ->
            val findings = analyze(fixture)
            assertTrue(findings.any { it.ruleId == HexConversionAnalyzer.CHUNKED_DECODE_RULE }, fixture)
        }
    }

    @Test
    fun `legitimate numeric formatting, colors and nonhex chunking stay green`() {
        val fixture =
            """
            fun legitimate(bytes: ByteArray, text: String, port: Int, count: Int): List<String> {
                val label = String.format(java.util.Locale.ROOT, "%02d", count)
                val vendor = String.format(java.util.Locale.ROOT, "%04X:%02X", port, port)
                val numeric = String.format(java.util.Locale.ROOT, "%02x", port)
                val color = "aabbcc".chunked(2).map { it.toIntOrNull(16)?.toInt() ?: 0 }
                val words = text.chunked(3)
                val plain = text.chunked(2)
                val id = port.toString(16)
                val preview = bytes.joinToString { "%02d".format(it.toInt()) }
                val capturedLoop = StringBuilder()
                bytes.forEach { b ->
                    capturedLoop.append("%04x".format(port))
                    capturedLoop.append(b.toInt())
                }
                val capturedJoin = bytes.joinToString { "%04x".format(port) }
                val shadowedFormat = StringBuilder()
                bytes.forEach { outer ->
                    run {
                        val outer = 123
                        shadowedFormat.append("%04x".format(outer))
                    }
                }
                return listOf(
                    label,
                    vendor,
                    numeric,
                    color.toString(),
                    words.toString(),
                    plain.toString(),
                    id,
                    preview,
                    capturedLoop.toString(),
                    capturedJoin,
                    shadowedFormat.toString(),
                )
            }
            """.trimIndent()
        val findings = analyze(fixture)
        assertEquals(emptyList<HexConversionFinding>(), findings, findings.toString())
    }

    @Test
    fun `suppression annotations do not hide findings`() {
        val fixture =
            """
            @Suppress("HexPerByteFormat", "HexChunkedDecode", "UNUSED")
            fun suppressed(raw: String): ByteArray =
                raw.chunked(2).map { "%02x".format(it.toInt(16).toByte()) }.toByteArray()
            """.trimIndent()
        val findings = analyze(fixture)
        assertTrue(findings.any { it.ruleId == HexConversionAnalyzer.PER_BYTE_FORMAT_RULE }, findings.toString())
        assertTrue(findings.any { it.ruleId == HexConversionAnalyzer.CHUNKED_DECODE_RULE }, findings.toString())
    }

    @Test
    fun `production fixture scan reports zero test-oracle findings`(@TempDir root: Path) {
        val app = root.resolve("app")
        Files.createDirectories(app.resolve("src/main/java/network/columba/app"))
        Files.createDirectories(app.resolve("src/test/java/network/columba/app"))
        Files.writeString(app.resolve("build.gradle.kts"), "")
        Files.writeString(
            app.resolve("src/main/java/network/columba/app/Slow.kt"),
            """
            fun slow(raw: String): ByteArray =
                raw.chunked(2).map { "%02x".format(it.toInt(16).toByte()) }.toByteArray()
            """.trimIndent(),
        )
        Files.writeString(
            app.resolve("src/test/java/network/columba/app/Oracle.kt"),
            """
            fun oracle(raw: String): ByteArray =
                raw.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            """.trimIndent(),
        )

        val findings = HexConversionAnalyzer.scan(root.toFile())
        assertTrue(findings.any { it.file.endsWith("Slow.kt") })
        assertFalse(findings.any { it.file.contains("/test/") || it.file.endsWith("Oracle.kt") })
        assertTrue(findings.all { it.module == "app" && it.sourceSet == "main" })
    }
}
