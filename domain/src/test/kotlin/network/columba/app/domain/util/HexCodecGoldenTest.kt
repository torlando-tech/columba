package network.columba.app.domain.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Golden contract suite for [HexCodec]: encoding byte order/width, every legacy
 * decoder acceptance rule (odd lengths, signs, Unicode digits, separators,
 * malformed nibbles) and the explicit adapters used during migration.
 */
class HexCodecGoldenTest {
    private val lowerDigits = "0123456789abcdef"

    private fun expectedEncode(
        bytes: ByteArray,
        digits: String = lowerDigits,
    ): String =
        buildString(bytes.size * 2) {
            for (byte in bytes) {
                val value = byte.toInt() and 0xFF
                append(digits[value ushr 4])
                append(digits[value and 0x0F])
            }
        }

    @Test
    fun `encode covers all byte values plus lengths and leading zeroes`() {
        assertEquals("", HexCodec.encode(byteArrayOf()))
        for (value in 0..255) {
            assertEquals(value.toString(16).padStart(2, '0'), HexCodec.encode(byteArrayOf(value.toByte())))
        }
        assertEquals("0080ff", HexCodec.encode(byteArrayOf(0x00, 0x80.toByte(), 0xFF.toByte())))
        for (length in listOf(16, 32, 64, 128, 4096)) {
            val bytes = ByteArray(length) { index -> (index * 71 + length).toByte() }
            assertEquals(expectedEncode(bytes), HexCodec.encode(bytes))
            assertEquals(expectedEncode(bytes).uppercase(), HexCodec.encodeUpper(bytes))
        }
    }

    @Test
    fun `encode slice, list, delimited prefix and streaming preserve output`() {
        val bytes = byteArrayOf(0x00, 0x0A, 0x80.toByte(), 0xFF.toByte())
        assertEquals("0a80", HexCodec.encode(bytes, 1, 2))
        assertEquals("0A80", HexCodec.encodeUpper(bytes, 1, 2))
        assertEquals("000a80ff", HexCodec.encodeList(bytes.toList()))
        assertEquals("pre:00 0A 80 FF", HexCodec.encodeDelimited(bytes, 0, 4, " ", true, "pre:"))
        assertEquals("0A", HexCodec.encodeUpperByte(0x0A.toByte()))
        assertEquals("FF", HexCodec.encodeUpperByte(0xFF.toByte()))
        val streamed = StringBuilder()
        HexCodec.writeHex(bytes, streamed)
        assertEquals("000a80ff", streamed.toString())
    }

    @Test
    fun `strict decode accepts mixed case, empty and all byte values`() {
        assertEquals(0, HexCodec.decodeStrict("").size)
        assertArrayEquals(byteArrayOf(0x00, 0xFF.toByte()), HexCodec.decodeStrict("00fF"))
        for (value in 0..255) {
            val hex = value.toString(16).padStart(2, '0').uppercase()
            assertArrayEquals(byteArrayOf(value.toByte()), HexCodec.decodeStrict(hex))
            assertArrayEquals(byteArrayOf(value.toByte()), HexCodec.decodeStrictOrNull(hex))
        }
        assertNull(HexCodec.decodeStrictOrNull("abc"))
        assertNull(HexCodec.decodeStrictOrNull("zz"))
        assertNull(HexCodec.decodeStrictOrNull(" 1"))
    }

    @Test
    fun `strict decode keeps chunked toInt signs and Unicode digits`() {
        assertArrayEquals(byteArrayOf(0x01), HexCodec.decodeStrict("+1"))
        assertArrayEquals(byteArrayOf(0xFF.toByte()), HexCodec.decodeStrict("-1"))
        assertArrayEquals(byteArrayOf(0x0F), HexCodec.decodeStrict("+f"))
        assertArrayEquals(byteArrayOf(0xF1.toByte()), HexCodec.decodeStrict("-f"))
        assertArrayEquals(byteArrayOf(0x12), HexCodec.decodeStrict("\u0661\u0662"))
        assertArrayEquals(byteArrayOf(0x12), HexCodec.decodeStrict("\uFF11\uFF12"))
        assertArrayEquals(byteArrayOf(0x12), HexCodec.decodeStrictOrNull("\u0661\u0662"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `strict decode rejects odd length`() {
        HexCodec.decodeStrict("abc")
    }

    @Test(expected = NumberFormatException::class)
    fun `strict decode rejects bad digit`() {
        HexCodec.decodeStrict("zz")
    }

    @Test(expected = NumberFormatException::class)
    fun `strict decode rejects whitespace`() {
        HexCodec.decodeStrict(" 1")
    }

    @Test
    fun `chunked padded adapter preserves odd trailing chunk`() {
        assertArrayEquals(byteArrayOf(0xAB.toByte(), 0x0C), HexCodec.decodeChunkedPadded("abc"))
        assertArrayEquals(byteArrayOf(0x01), HexCodec.decodeChunkedPadded("1"))
        assertArrayEquals(byteArrayOf(0x01), HexCodec.decodeChunkedPadded("+1"))
        assertArrayEquals(byteArrayOf(0xFF.toByte()), HexCodec.decodeChunkedPadded("-1"))
        assertArrayEquals(byteArrayOf(0xAB.toByte()), HexCodec.decodeChunkedPadded("ab"))
    }

    @Test(expected = NumberFormatException::class)
    fun `chunked padded adapter rejects invalid pair`() {
        HexCodec.decodeChunkedPadded("12gh")
    }

    @Test
    fun `truncated pair adapter ignores odd trailing character completely`() {
        assertArrayEquals(byteArrayOf(), HexCodec.decodeTruncatedPairs("a"))
        assertArrayEquals(byteArrayOf(0xAB.toByte()), HexCodec.decodeTruncatedPairs("abc"))
        assertArrayEquals(byteArrayOf(0x12, 0x34), HexCodec.decodeTruncatedPairs("12345"))
        assertArrayEquals(byteArrayOf(0x01), HexCodec.decodeTruncatedPairs("+1"))
        assertArrayEquals(byteArrayOf(0x12), HexCodec.decodeTruncatedPairs("\u0661\u0662"))
    }

    @Test
    fun `spaces tolerant strict adapter strips literal spaces and checks even length`() {
        assertArrayEquals(byteArrayOf(), HexCodec.decodeIgnoringSpacesStrict(""))
        assertArrayEquals(byteArrayOf(), HexCodec.decodeIgnoringSpacesStrict("   "))
        assertArrayEquals(byteArrayOf(0xAB.toByte(), 0xCD.toByte()), HexCodec.decodeIgnoringSpacesStrict("aB cD"))
        assertArrayEquals(byteArrayOf(0x01), HexCodec.decodeIgnoringSpacesStrict("0 1"))
        assertArrayEquals(byteArrayOf(0x12), HexCodec.decodeIgnoringSpacesStrict("\u0661\u0662"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `spaces tolerant strict adapter rejects odd after stripping`() {
        HexCodec.decodeIgnoringSpacesStrict("a b c")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `spaces tolerant strict adapter does not strip tabs`() {
        HexCodec.decodeIgnoringSpacesStrict("0\t1")
    }

    @Test(expected = NumberFormatException::class)
    fun `spaces tolerant strict adapter rejects invalid pair`() {
        HexCodec.decodeIgnoringSpacesStrict("zz")
    }

    @Test
    fun `best effort adapter skips invalid chunks and keeps odd trailing nibble`() {
        assertArrayEquals(byteArrayOf(0xAB.toByte(), 0x0C), HexCodec.decodeChunkedBestEffort("abc"))
        assertArrayEquals(byteArrayOf(0x01), HexCodec.decodeChunkedBestEffort("+1"))
        assertArrayEquals(byteArrayOf(0x12), HexCodec.decodeChunkedBestEffort("\u0661\u0662"))
        assertArrayEquals(byteArrayOf(0xAB.toByte()), HexCodec.decodeChunkedBestEffort("abgh"))
        assertArrayEquals(byteArrayOf(0xAB.toByte(), 0xCD.toByte()), HexCodec.decodeChunkedBestEffort("abghcd"))
        assertArrayEquals(byteArrayOf(), HexCodec.decodeChunkedBestEffort(""))
    }

    @Test
    fun `character digit adapters preserve legacy malformed arithmetic and odd rules`() {
        assertArrayEquals(byteArrayOf(0xAB.toByte()), HexCodec.decodeCharacterDigitTruncated("abc"))
        assertArrayEquals(byteArrayOf(0x3F), HexCodec.decodeCharacterDigitTruncated("4?"))
        assertArrayEquals(byteArrayOf(0xAB.toByte()), HexCodec.decodeCharacterDigitStrictEven("ab"))

        assertEquals(0, HexCodec.decodeIgnoringSpaceColonOrEmpty("a:b:c").size)
        assertEquals(0, HexCodec.decodeIgnoringSpaceColonOrEmpty("").size)
        assertArrayEquals(byteArrayOf(0xAB.toByte(), 0xCD.toByte()), HexCodec.decodeIgnoringSpaceColonOrEmpty("aB:cD"))
        assertArrayEquals(byteArrayOf(0x3F), HexCodec.decodeIgnoringSpaceColonOrEmpty("4?"))
        assertArrayEquals(byteArrayOf(0xAB.toByte(), 0xCD.toByte()), HexCodec.decodeIgnoringSpaceColon("aB:cD"))
    }

    @Test(expected = StringIndexOutOfBoundsException::class)
    fun `location manager adapter preserves odd-length index failure`() {
        HexCodec.decodeIgnoringSpaceColon("a:b:c")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `character digit strict adapter rejects signs`() {
        HexCodec.decodeCharacterDigitStrictEven("+1")
    }

    @Test
    fun `character digit strict adapter accepts Unicode digits and all byte values`() {
        assertArrayEquals(byteArrayOf(0x00, 0xFF.toByte()), HexCodec.decodeCharacterDigitStrict("00fF"))
        assertArrayEquals(byteArrayOf(0x12), HexCodec.decodeCharacterDigitStrict("\u0661\u0662"))
        assertArrayEquals(byteArrayOf(0x12), HexCodec.decodeCharacterDigitStrictEven("\uFF11\uFF12"))
        for (value in 0..255) {
            val hex = value.toString(16).padStart(2, '0')
            assertArrayEquals(byteArrayOf(value.toByte()), HexCodec.decodeCharacterDigitStrict(hex))
        }
    }

    @Test
    fun `character digit strict nullable adapter returns null on odd or invalid pairs`() {
        assertNull(HexCodec.decodeCharacterDigitStrictOrNull("abc"))
        assertNull(HexCodec.decodeCharacterDigitStrictOrNull("zz"))
        assertArrayEquals(byteArrayOf(0xAB.toByte(), 0xCD.toByte()), HexCodec.decodeCharacterDigitStrictOrNull("aBcD"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `character digit strict adapter rejects odd length`() {
        HexCodec.decodeCharacterDigitStrict("abc")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `character digit strict adapter rejects invalid character position`() {
        HexCodec.decodeCharacterDigitStrict("12zz")
    }

    @Test
    fun `delimited encoding preserves prefix on empty slice`() {
        assertEquals("pre:", HexCodec.encodeDelimited(byteArrayOf(1, 2), 0, 0, " ", prefix = "pre:"))
        assertEquals("", HexCodec.encodeDelimited(byteArrayOf(1, 2), 0, 0, " "))
    }
}
