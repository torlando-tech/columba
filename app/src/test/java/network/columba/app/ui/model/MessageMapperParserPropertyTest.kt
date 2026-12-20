package network.columba.app.ui.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Property-style tests for MessageMapper field parsing (fixed-seed random
 * generators under JUnit 4 — same setup note as HexBase32PropertyTest).
 *
 * Invariants (audit ticket 02):
 * - Field parsers never throw on arbitrary input; they fail closed to
 *   typed/absent results.
 * - Reactions blobs round-trip for arbitrary emoji/sender lists.
 * - Canonical reply fields round-trip.
 * - The message renderer parser degrades to PLAIN, never throws.
 */
class MessageMapperParserPropertyTest {
    /** Fixed-seed sampler: n arbitrary strings, length 0..300. */
    private fun stringSamples(
        count: Int,
        seed: Long,
        maxLength: Int = 300,
    ): List<String> {
        val random = Random(seed)
        val pool = (('0'..'9') + ('a'..'z') + ('A'..'Z') + (' '..'~') + 'é' + '中' + '"' + '\\')
        return List(count) {
            buildString { repeat(random.nextInt(maxLength + 1)) { append(pool[random.nextInt(pool.size)]) } }
        }
    }

    /** Fixed-seed sampler: n random 16/32-byte hashes as lowercase hex. */
    private fun hexHashSamples(
        count: Int,
        seed: Long,
        byteSize: Int,
    ): List<String> {
        val random = Random(seed)
        val bytes = ByteArray(byteSize)
        return List(count) {
            random.nextBytes(bytes)
            bytes.joinToString("") { "%02x".format(it) }
        }
    }

    /** Fixed-seed sampler: n emoji strings (1..4 emoji from a fixed palette). */
    private fun emojiSamples(count: Int, seed: Long): List<String> {
        val random = Random(seed)
        val palette = listOf("❤", "👍", "🔥", "😀", "🥳", "🎉", "x", "0", " ")
        return List(count) {
            val len = 1 + random.nextInt(4)
            List(len) { palette[random.nextInt(palette.size)] }.joinToString("")
        }
    }

    @Test
    fun `field parsers never throw on arbitrary input`() {
        stringSamples(300, seed = 101).forEach { s ->
            // No throw anywhere: every parser must fail closed.
            parseMessageRenderer(s)
            parseReplyToFromFields(s)
            parseReplyQuoteFromFields(s)
            parseReactionsJson(s)
        }
        // null input: no throw anywhere.
        assertEquals(MessageRenderer.PLAIN, parseMessageRenderer(null))
        assertNull(parseReplyToFromFields(null))
        assertNull(parseReplyQuoteFromFields(null))
        assertEquals(emptyList<ReactionUi>(), parseReactionsJson(null))
    }

    @Test
    fun `reactions blob round-trips for arbitrary emoji and sender lists`() {
        val emojiList = emojiSamples(60, seed = 202)
        val senderList = hexHashSamples(60, seed = 303, byteSize = 32)

        emojiList.zip(senderList).forEach { (emoji, sender) ->
            val blob = """{"${jsonEscape(emoji)}": ["$sender", "$sender"]}"""
            val parsed = parseReactionsJson(blob)
            assertEquals(1, parsed.size)
            assertEquals(emoji, parsed[0].emoji)
            assertEquals(listOf(sender, sender), parsed[0].senderHashes)
        }
    }

    @Test
    fun `canonical reply fields round-trip`() {
        val textList = stringSamples(200, seed = 404, maxLength = 200)
        val hashList = hexHashSamples(200, seed = 505, byteSize = 16)

        textList.zip(hashList).forEach { (text, hash) ->
            // Canonical wire shape written by event_bridge.py:
            // fields[0x30] = reply-to hash (hex string), fields[0x31] =
            // reply-quote text (hex-encoded UTF-8).
            val quoteHex = text.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }
            val fields = org.json.JSONObject().apply {
                put("48", hash)
                put("49", quoteHex)
            }.toString()
            assertEquals(hash.lowercase(), parseReplyToFromFields(fields))
            assertEquals(text, parseReplyQuoteFromFields(fields))
        }
    }

    @Test
    fun `renderer parser fails closed to plain text`() {
        stringSamples(200, seed = 606).forEach { s ->
            val result = parseMessageRenderer(s)
            assertTrue(
                "renderer must resolve to a known mode, got $result for ${s.take(60)}",
                result == MessageRenderer.PLAIN || result == MessageRenderer.MARKDOWN,
            )
        }
    }

    private fun jsonEscape(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
}
