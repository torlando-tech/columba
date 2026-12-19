package network.columba.app.detekt.dump

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * End-to-end dump output for the sink-equivalence gate: the inventory must
 * reflect displayed text only — never file presence, file boundaries, source
 * order, or parameter indirection — so ordinary UI refactorings diff empty and
 * only real rendered-string changes fail the gate.
 */
class DumpMainTest {
    @TempDir
    lateinit var root: File

    private fun dumpMain(vararg files: String): String {
        val out = root.resolve("dump.txt")
        main(arrayOf("--root", root.path, "--out", out.path, "--files", files.joinToString(",")))
        return out.readText()
    }

    @Test
    fun `moving a marker fallback from init to a helper preserves the inventory`() {
        val path = "a/src/main/Map.kt"
        val file = root.resolve(path)
        file.parentFile.mkdirs()
        val body =
            """
            val fallbackName = if (known) "Peer" else "Unknown Peer"
            val displayName = name ?: fallbackName
            ContactMarker(displayName = displayName)
            """.trimIndent()
        file.writeText("class MapModel { init { $body } }")
        val base = dumpMain(path)
        org.junit.jupiter.api.Assertions
            .assertTrue(base.contains("Unknown Peer"))
        file.writeText("class MapModel { init { buildMarkers() }; fun buildMarkers() { $body } }")
        assertEquals(base, dumpMain(path))
        file.writeText(file.readText().replace("Unknown Peer", "Missing Peer"))
        org.junit.jupiter.api.Assertions
            .assertNotEquals(base, dumpMain(path))
    }

    @Test
    fun `object initializer preserves changes to a captured label`() {
        val path = "a/src/main/Captured.kt"
        val file = root.resolve(path)
        file.parentFile.mkdirs()
        file.writeText(
            """
            fun screen() {
                val label = "Old"
                val view = object : View(context) {
                    init { contentDescription = label }
                }
            }
            """.trimIndent(),
        )
        assertEquals("Old\n", dumpMain(path))
        file.writeText(file.readText().replace("Old", "New"))
        assertEquals("New\n", dumpMain(path))
    }

    @Test
    fun `superclass arguments see captured labels and constructor parameters before body members`() {
        val path = "a/src/main/Super.kt"
        val file = root.resolve(path)
        file.parentFile.mkdirs()
        file.writeText(
            """
            fun screen() {
                val label = "Outer"
                val view = object : Base(TextView(context).apply { contentDescription = label }) {
                    val label = "Member"
                    init { contentDescription = label }
                }
                class V(label: String) : Base(TextView(context).apply { contentDescription = label })
            }
            """.trimIndent(),
        )
        assertEquals("Member\nOuter\n", dumpMain(path))
        file.writeText(file.readText().replace("Outer", "Changed"))
        assertEquals("Changed\nMember\n", dumpMain(path))
    }

    @Test
    fun `constructor parameters and member getters hide unused outer labels`() {
        val path = "a/src/main/Hidden.kt"
        val file = root.resolve(path)
        file.parentFile.mkdirs()
        file.writeText(
            """
            fun screen() {
                val label = "Unused"
                class V(label: String) : View(context) {
                    init { contentDescription = label }
                }
                class W(val label: String) : View(context) {
                    init { contentDescription = label }
                }
                val view = object : View(context) {
                    init { contentDescription = label }
                    val label: String get() = dynamicLabel()
                }
            }
            """.trimIndent(),
        )
        assertEquals("", dumpMain(path))
        file.writeText(file.readText().replace("Unused", "Changed"))
        assertEquals("", dumpMain(path))
    }

    @Test
    fun `literal members stay separate from labels captured by sibling objects`() {
        val path = "a/src/main/Members.kt"
        val file = root.resolve(path)
        file.parentFile.mkdirs()
        file.writeText(
            """
            fun screen() {
                val label = "Outer"
                val first = object : View(context) {
                    val label = "Member"
                    init { contentDescription = label }
                }
                val second = object : View(context) {
                    init { contentDescription = label }
                }
            }
            """.trimIndent(),
        )
        assertEquals("Member\nOuter\n", dumpMain(path))
    }

    @Test
    fun `initializer shadowing is local even when the inner label is opaque`() {
        val path = "a/src/main/Shadow.kt"
        val file = root.resolve(path)
        file.parentFile.mkdirs()
        file.writeText(
            """
            fun screen() {
                val label = "Outer"
                val view = object : View(context) {
                    init { val label = "Inner"; contentDescription = label }
                    init { val label = dynamicLabel(); contentDescription = label }
                    init { contentDescription = label }
                }
            }
            """.trimIndent(),
        )
        assertEquals("Inner\nOuter\n", dumpMain(path))
    }

    @Test
    fun `separate init blocks keep same-name bindings isolated`() {
        val path = "a/src/main/Scoped.kt"
        val file = root.resolve(path)
        file.parentFile.mkdirs()
        file.writeText(
            """
            class Model {
                init { val label = "One"; Text(label) }
                init { val label = "Two"; Text(label) }
            }
            """.trimIndent(),
        )
        assertEquals("One\nTwo\n", dumpMain(path))
    }

    @Test
    fun `canonical inventory escapes NUL without conflating literal escape sequences`() {
        assertEquals("a\\u0000b\n", renderCanonical(listOf("a\u0000b"), emptyList()))
        assertEquals("a\\\\u0000b\n", renderCanonical(listOf("a\\u0000b"), emptyList()))
    }

    @Test
    fun `missing file emits nothing`() {
        assertEquals("", dumpMain("a/src/main/Missing.kt"))
    }

    @Test
    fun `file without text emits empty inventory`() {
        val src = root.resolve("a/src/main").apply { mkdirs() }
        src.resolve("Plain.kt").writeText("package p\n\nfun plain() = 1")
        assertEquals("", dumpMain("a/src/main/Plain.kt"))
    }

    @Test
    fun `entries are bare sorted values without file headers`() {
        val src = root.resolve("a/src/main").apply { mkdirs() }
        src.resolve("Ui.kt").writeText("package p\n\nfun ui() {\n    Text(\"zzz\")\n    Text(\"aaa\")\n}")
        assertEquals("aaa\nzzz\n", dumpMain("a/src/main/Ui.kt"))
    }

    @Test
    fun `extracting a shared composable dumps identically`() {
        val src = root.resolve("a/src/main").apply { mkdirs() }
        // Base: the text is inline at the sink.
        src.resolve("Screen.kt").writeText("package p\n\nfun s() {\n    Text(\"Hello\")\n}")
        val base = dumpMain("a/src/main/Screen.kt", "a/src/main/PermSheet.kt")
        // Head: the sink moved into a shared composable; the forwarding site
        // passes the value through a named parameter.
        src.resolve("Screen.kt").writeText("package p\n\nfun s() {\n    PermSheet(title = \"Hello\")\n}")
        src.resolve("PermSheet.kt").writeText(
            "package p\n\nfun PermSheet(title: String) {\n    Text(title)\n}",
        )
        val head = dumpMain("a/src/main/Screen.kt", "a/src/main/PermSheet.kt")
        assertEquals(base, head)
    }

    @Test
    fun `reordered sinks dump identically`() {
        val src = root.resolve("a/src/main").apply { mkdirs() }
        src.resolve("Ui.kt").writeText("package p\n\nfun ui() {\n    Text(\"one\")\n    Text(\"two\")\n}")
        val base = dumpMain("a/src/main/Ui.kt")
        src.resolve("Ui.kt").writeText("package p\n\nfun ui() {\n    Text(\"two\")\n    Text(\"one\")\n}")
        assertEquals(base, dumpMain("a/src/main/Ui.kt"))
    }

    @Test
    fun `changed string value changes the inventory`() {
        val src = root.resolve("a/src/main").apply { mkdirs() }
        src.resolve("Ui.kt").writeText("package p\n\nfun ui() {\n    Text(\"Hello\")\n}")
        val base = dumpMain("a/src/main/Ui.kt")
        src.resolve("Ui.kt").writeText("package p\n\nfun ui() {\n    Text(\"Goodbye\")\n}")
        val head = dumpMain("a/src/main/Ui.kt")
        assertEquals("Goodbye\n", head)
        org.junit.jupiter.api.Assertions
            .assertNotEquals(base, head)
    }

    @Test
    fun `opaque slots are dropped and resolvable duplicates stay counted`() {
        val src = root.resolve("a/src/main").apply { mkdirs() }
        // `x` is a function parameter (unresolvable for the dumper), the
        // literal renders twice.
        src.resolve("Ui.kt").writeText(
            "package p\n\nfun ui(x: String) {\n    Text(x)\n    Text(\"dup\")\n    Text(\"dup\")\n}",
        )
        assertEquals("dup\ndup\n", dumpMain("a/src/main/Ui.kt"))
    }

    @Test
    fun `shared composable counts one entry per use site`() {
        val src = root.resolve("a/src/main").apply { mkdirs() }
        // Base: two inline sinks render "Hello" twice.
        src.resolve("Screen.kt").writeText(
            "package p\n\nfun s1() {\n    Text(\"Hello\")\n}\n\nfun s2() {\n    Text(\"Hello\")\n}",
        )
        val base = dumpMain("a/src/main/Screen.kt", "a/src/main/Greeting.kt")
        // Head: both call sites forward to one shared composable whose body
        // holds the sink once — the inventory must expand to one entry per use.
        src.resolve("Screen.kt").writeText(
            "package p\n\nfun s1() {\n    Greeting()\n}\n\nfun s2() {\n    Greeting()\n}",
        )
        src.resolve("Greeting.kt").writeText("package p\n\nfun Greeting() {\n    Text(\"Hello\")\n}")
        val head = dumpMain("a/src/main/Screen.kt", "a/src/main/Greeting.kt")
        assertEquals("Hello\nHello\n", head)
        assertEquals(base, head)
    }

    @Test
    fun `same-name helpers count per definition`() {
        val srcA = root.resolve("a/src/main").apply { mkdirs() }
        val srcB = root.resolve("b/src/main").apply { mkdirs() }
        srcA.resolve("AGreeting.kt").writeText(
            "package p\n\nfun Greeting() {\n    Text(\"Hello\")\n}\n\nfun ca() {\n    Greeting()\n}",
        )
        srcB.resolve("BGreeting.kt").writeText(
            "package p\n\nfun Greeting() {\n    Text(\"Hi\")\n}\n\nfun cb() {\n    Greeting()\n}",
        )
        val base = dumpMain("a/src/main/AGreeting.kt", "b/src/main/BGreeting.kt")
        // Renaming one definition and its call is text-neutral: counts are
        // resolved per definition, not shared across same-name helpers.
        srcA.resolve("AGreeting.kt").writeText(
            "package p\n\nfun Welcome() {\n    Text(\"Hello\")\n}\n\nfun ca() {\n    Welcome()\n}",
        )
        val head = dumpMain("a/src/main/AGreeting.kt", "b/src/main/BGreeting.kt")
        assertEquals("Hello\nHi\n", head)
        assertEquals(base, head)
    }

    @Test
    fun `nested shared composables carry the caller count`() {
        val src = root.resolve("a/src/main").apply { mkdirs() }
        src.resolve("Screen.kt").writeText(
            "package p\n\nfun screen() {\n    Text(\"Hello\")\n    Text(\"Hello\")\n}",
        )
        val base = dumpMain("a/src/main/Screen.kt", "a/src/main/Wrapper.kt", "a/src/main/Greeting.kt")
        // Two-level extraction: screen renders the shared text twice through
        // Wrapper -> Greeting; the use count flows through the chain.
        src.resolve("Screen.kt").writeText(
            "package p\n\nfun screen() {\n    Wrapper()\n    Wrapper()\n}",
        )
        src.resolve("Wrapper.kt").writeText("package p\n\nfun Wrapper() {\n    Greeting()\n}")
        src.resolve("Greeting.kt").writeText("package p\n\nfun Greeting() {\n    Text(\"Hello\")\n}")
        val head = dumpMain("a/src/main/Screen.kt", "a/src/main/Wrapper.kt", "a/src/main/Greeting.kt")
        assertEquals("Hello\nHello\n", head)
        assertEquals(base, head)
    }

    @Test
    fun `extracting a sink out of a shared helper is count-neutral`() {
        val src = root.resolve("a/src/main").apply { mkdirs() }
        src.resolve("Screen.kt").writeText("package p\n\nfun screen() {\n    Wrapper()\n    Wrapper()\n}")
        src.resolve("Wrapper.kt").writeText("package p\n\nfun Wrapper() {\n    Text(\"Hello\")\n}")
        val base = dumpMain("a/src/main/Screen.kt", "a/src/main/Wrapper.kt", "a/src/main/Greeting.kt")
        src.resolve("Wrapper.kt").writeText("package p\n\nfun Wrapper() {\n    Greeting()\n}")
        src.resolve("Greeting.kt").writeText("package p\n\nfun Greeting() {\n    Text(\"Hello\")\n}")
        val head = dumpMain("a/src/main/Screen.kt", "a/src/main/Wrapper.kt", "a/src/main/Greeting.kt")
        assertEquals("Hello\nHello\n", head)
        assertEquals(base, head)
    }

    @Test
    fun `added text-free file dumps identically on both trees`() {
        // base tree: only A.kt; head tree: A.kt + New.kt, neither with text.
        val src = root.resolve("a/src/main").apply { mkdirs() }
        src.resolve("A.kt").writeText("package p\n\nfun a() = 1")
        val base = dumpMain("a/src/main/A.kt", "a/src/main/New.kt")
        src.resolve("New.kt").writeText("package p\n\nfun b() = 2")
        val head = dumpMain("a/src/main/A.kt", "a/src/main/New.kt")
        assertEquals(base, head)
    }
}
