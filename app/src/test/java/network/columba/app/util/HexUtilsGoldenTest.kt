package network.columba.app.util

import network.columba.app.util.HexUtils.hexStringToByteArray
import network.columba.app.util.HexUtils.toHexString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Locks every distinct pre-codec contract in [HexUtils]:
 * - `toHexString`: canonical lowercase.
 * - `hexStringToByteArray`: chunked `toInt(16)`; an odd trailing character is
 *   parsed as a standalone low byte value (legacy acceptance).
 * - `hexToBytes`: literal spaces stripped, mixed case accepted, even length
 *   required after stripping, chunked `toInt(16)` errors.
 */
class HexUtilsGoldenTest {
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
    fun `toHexString covers all byte values and payload lengths`() {
        assertEquals("", byteArrayOf().toHexString())
        for (value in 0..255) {
            assertEquals(value.toString(16).padStart(2, '0'), byteArrayOf(value.toByte()).toHexString())
        }
        for (length in listOf(16, 32, 64, 256)) {
            val bytes = ByteArray(length) { index -> (index * 53 + length).toByte() }
            assertEquals(expectedHex(bytes), bytes.toHexString())
        }
    }

    @Test
    fun `hexStringToByteArray preserves chunked behavior including odd trailing chunk`() {
        assertArrayEquals(byteArrayOf(), "".hexStringToByteArray())
        assertArrayEquals(byteArrayOf(0x00, 0xFF.toByte(), 0x0A), "00ff0a".hexStringToByteArray())
        assertArrayEquals(byteArrayOf(0xAB.toByte(), 0xCD.toByte()), "AbCd".hexStringToByteArray())
        assertArrayEquals(byteArrayOf(0xAB.toByte(), 0x0C), "abc".hexStringToByteArray())
        assertArrayEquals(byteArrayOf(0x01), "1".hexStringToByteArray())
        assertArrayEquals(byteArrayOf(0x01), "+1".hexStringToByteArray())
        assertArrayEquals(byteArrayOf(0xFF.toByte()), "-1".hexStringToByteArray())
        assertArrayEquals(byteArrayOf(0x0F), "+f".hexStringToByteArray())
        assertArrayEquals(byteArrayOf(0x12), "\u0661\u0662".hexStringToByteArray())
    }

    @Test(expected = NumberFormatException::class)
    fun `hexStringToByteArray rejects bad digits`() {
        "12gh".hexStringToByteArray()
    }

    @Test(expected = NumberFormatException::class)
    fun `hexStringToByteArray rejects whitespace and non-ASCII non-digits`() {
        "1 ".hexStringToByteArray()
    }

    @Test(expected = NumberFormatException::class)
    fun `hexStringToByteArray rejects non-ASCII non-digit pair`() {
        "éa".hexStringToByteArray()
    }

    @Test(expected = NumberFormatException::class)
    fun `hexStringToByteArray rejects lone sign chunk`() {
        "+".hexStringToByteArray()
    }

    @Test
    fun `hexToBytes strips literal spaces and accepts mixed case`() {
        assertArrayEquals(byteArrayOf(), HexUtils.hexToBytes(""))
        assertArrayEquals(byteArrayOf(), HexUtils.hexToBytes("   "))
        assertArrayEquals(byteArrayOf(0xAB.toByte(), 0xCD.toByte()), HexUtils.hexToBytes("aB cD"))
        assertArrayEquals(byteArrayOf(0x01), HexUtils.hexToBytes("0 1"))
        assertArrayEquals(byteArrayOf(0x12), HexUtils.hexToBytes("\u0661\u0662"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `hexToBytes rejects odd length after stripping spaces`() {
        HexUtils.hexToBytes("a b c")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `hexToBytes does not strip tabs so odd tab input fails length check`() {
        HexUtils.hexToBytes("0\t1")
    }

    @Test(expected = NumberFormatException::class)
    fun `hexToBytes rejects bad ASCII pair`() {
        HexUtils.hexToBytes("zz")
    }

    @Test
    fun `hexToBytes preserves chunked toInt sign and Unicode-digit acceptance`() {
        assertArrayEquals(byteArrayOf(0x01), HexUtils.hexToBytes("+1"))
        assertArrayEquals(byteArrayOf(0xFF.toByte()), HexUtils.hexToBytes("-1"))
        assertArrayEquals(byteArrayOf(0x12), HexUtils.hexToBytes("\u0661\uFF12"))
    }
}
