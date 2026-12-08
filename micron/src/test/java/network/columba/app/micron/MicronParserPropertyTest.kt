package network.columba.app.micron

import net.jqwik.api.Arbitraries
import net.jqwik.api.Arbitrary
import net.jqwik.api.Assume
import net.jqwik.api.ForAll
import net.jqwik.api.Property
import net.jqwik.api.Provide
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue

/**
 * Property-based tests for the Micron parser (jqwik engine).
 *
 * Invariants (repo-hardening-audit ticket 02):
 * - Parsing never throws an uncaught exception: every input yields a document.
 * - Parsing is deterministic: parse(s) == parse(s).
 * - Literal mode (`=`) surfaces everything as plain text lines.
 */
class MicronParserPropertyTest {
    /**
     * Markup-relevant alphabet plus arbitrary text, biased toward the
     * characters the parser branches on (backticks, block prefixes, digits,
     * newlines) so interesting paths are hit far above chance.
     */
    @Provide
    fun markupBiased(): Arbitrary<String> {
        val biasedChars = "`#>-*_=!FBcfbral0123456789\n \t[]().:/\\\"'abcXYZ"
        return Arbitraries.oneOf(
            Arbitraries.strings().withChars(biasedChars).ofMinLength(0).ofMaxLength(200),
            Arbitraries.strings().ofMinLength(0).ofMaxLength(50),
        )
    }

    @Property
    fun `parser never throws and is deterministic`(@ForAll("markupBiased") markup: String) {
        val first = MicronParser.parse(markup)
        assertEquals(first, MicronParser.parse(markup))
    }

    @Property
    fun `literal mode output is plain text only`(@ForAll("markupBiased") markup: String) {
        // Everything inside a literal block must surface as Text lines, never
        // structured elements — even when the content looks like markup.
        //
        // Samples are restricted to inputs with no line exactly equal to "`=":
        // a toggle line inside the sample closes literal mode, after which the
        // parser is *correctly* allowed to emit structured elements (a divider
        // from "-"), which this property does not model. Tracking mode changes
        // in the assertion would just duplicate the parser's own state machine;
        // the toggle path is covered by MicronParser's unit tests.
        Assume.that(markup.lines().none { it == "`=" })
        val doc = MicronParser.parse("`=\n$markup")
        doc.lines.forEach { line ->
            assertTrue(
                line.elements.all { it is MicronElement.Text || it is MicronElement.LineBreak },
                "structured element in literal mode: $line for input ${markup.take(80)}",
            )
        }
    }

    @Property
    fun `arbitrary UTF-16 including unpaired surrogates never throws`(@ForAll("fuzzUtf16") markup: String) {
        MicronParser.parse(markup)
    }

    @Provide
    fun fuzzUtf16(): Arbitrary<String> =
        Arbitraries.integers().between(0, 0x10FFFF) // Character.toChars accepts unpaired surrogates
            .map { cp -> String(Character.toChars(cp)) }
            .list().ofMinSize(0).ofMaxSize(200)
            .map { it.joinToString("") }
}
