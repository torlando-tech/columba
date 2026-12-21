package network.columba.app.rns.api.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Locks [toHex] / [hexToBytes] to the exact acceptance and error behavior of the
 * pre-codec implementation. The decoder delegates to Kotlin's chunked
 * `toInt(16)` parser, which accepts leading chunk signs and Unicode digits;
 * those legacy cases are pinned alongside canonical hex so the migration
 * cannot silently narrow or broaden accepted input.
 */
class HexExtGoldenTest {
    private val digits = "0123456789abcdef".toCharArray()

    private fun expectedHex(bytes: ByteArray): String =
        buildString(bytes.size * 2) {
            for (byte in bytes) {
                val value = byte.toInt() and 0xFF
                append(digits[value ushr 4])
                append(digits[value and 0x0F])
            }
        }

    @Test
    fun `toHex covers all byte values`() {
        for (value in 0..255) {
            val byte = value.toByte()
            assertEquals(value.toString(16).padStart(2, '0'), byteArrayOf(byte).toHex())
        }
        assertEquals("", byteArrayOf().toHex())
    }

    @Test
    fun `toHex and hexToBytes round trip fixed and payload lengths`() {
        val lengths = listOf(16, 32, 64, 128, 1024)
        for (length in lengths) {
            val bytes = ByteArray(length) { index -> (index * 37 + length).toByte() }
            val hex = bytes.toHex()
            assertEquals(expectedHex(bytes), hex)
            assertArrayEquals(bytes, hex.hexToBytes())
        }
    }

    @Test
    fun `hexToBytes accepts mixed case, leading zeroes and high bits`() {
        assertArrayEquals(byteArrayOf(0x00, 0x0F, 0xAB.toByte(), 0xFF.toByte()), "000fabff".hexToBytes())
        assertArrayEquals(byteArrayOf(0xAB.toByte(), 0xCD.toByte()), "aBcD".hexToBytes())
        assertArrayEquals(byteArrayOf(), "".hexToBytes())
    }

    @Test
    fun `hexToBytes preserves chunked toInt sign and Unicode-digit acceptance`() {
        assertArrayEquals(byteArrayOf(0x01), "+1".hexToBytes())
        assertArrayEquals(byteArrayOf(0xFF.toByte()), "-1".hexToBytes())
        assertArrayEquals(byteArrayOf(0x0F), "+f".hexToBytes())
        assertArrayEquals(byteArrayOf(0xF1.toByte()), "-f".hexToBytes())
        assertArrayEquals(byteArrayOf(0x12), "\u0661\u0662".hexToBytes()) // Arabic-Indic ١٢
        assertArrayEquals(byteArrayOf(0x12), "\uFF11\uFF12".hexToBytes()) // full-width １２
    }

    @Test(expected = IllegalArgumentException::class)
    fun `hexToBytes rejects odd length`() {
        "abc".hexToBytes()
    }

    @Test(expected = NumberFormatException::class)
    fun `hexToBytes rejects bad ASCII digits`() {
        "zz".hexToBytes()
    }

    @Test(expected = NumberFormatException::class)
    fun `hexToBytes rejects non-ASCII non-digits`() {
        "éa".hexToBytes()
    }

    @Test(expected = NumberFormatException::class)
    fun `hexToBytes rejects whitespace`() {
        " 1".hexToBytes()
    }

    @Test(expected = NumberFormatException::class)
    fun `hexToBytes rejects repeated sign chunk`() {
        "++".hexToBytes()
    }
}
