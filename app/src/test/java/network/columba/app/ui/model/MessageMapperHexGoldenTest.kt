package network.columba.app.ui.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Locks the legacy Character.digit decoder used by [parseReplyQuoteFromFields]:
 * odd trailing characters are ignored by the floor-sized output loop, and an
 * invalid low nibble contributes -1 to the byte arithmetic instead of failing
 * closed.
 */
class MessageMapperHexGoldenTest {
    @Test
    fun `parseReplyQuoteFromFields ignores odd trailing character`() {
        assertEquals("Hello", parseReplyQuoteFromFields("""{"49":"48656c6c6f2"}"""))
    }

    @Test
    fun `parseReplyQuoteFromFields preserves legacy invalid low-nibble arithmetic`() {
        assertEquals("?ello!", parseReplyQuoteFromFields("""{"49":"4?656c6c6f21"}"""))
    }

    @Test
    fun `parseReplyQuoteFromFields still fails closed on invalid JSON`() {
        assertNull(parseReplyQuoteFromFields("""{"49":"48656c6c6f21""""))
    }
}
