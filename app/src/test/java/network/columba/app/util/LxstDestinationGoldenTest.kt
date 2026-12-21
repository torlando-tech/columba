package network.columba.app.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Locks [LxstDestination.hexToBytes] and the derivation outputs. The legacy
 * decoder allocates `length / 2` bytes and reads only floor-length pairs, so
 * an odd trailing character is ignored rather than rejected.
 */
class LxstDestinationGoldenTest {
    @Test
    fun `hexToBytes covers canonical bytes and ignores an odd trailing character`() {
        assertArrayEquals(byteArrayOf(), LxstDestination.hexToBytes(""))
        assertArrayEquals(byteArrayOf(0x00, 0x80.toByte(), 0xFF.toByte()), LxstDestination.hexToBytes("0080ff"))
        assertArrayEquals(byteArrayOf(0xAB.toByte(), 0xCD.toByte()), LxstDestination.hexToBytes("aBcD"))
        assertArrayEquals(byteArrayOf(), LxstDestination.hexToBytes("a"))
        assertArrayEquals(byteArrayOf(0xAB.toByte()), LxstDestination.hexToBytes("abc"))
        assertArrayEquals(byteArrayOf(0x12, 0x34), LxstDestination.hexToBytes("12345"))
        assertArrayEquals(byteArrayOf(0x01), LxstDestination.hexToBytes("+1"))
        assertArrayEquals(byteArrayOf(0xFF.toByte()), LxstDestination.hexToBytes("-1"))
        assertArrayEquals(byteArrayOf(0x12), LxstDestination.hexToBytes("\u0661\u0662"))
    }

    @Test(expected = NumberFormatException::class)
    fun `hexToBytes rejects bad ASCII pair`() {
        LxstDestination.hexToBytes("zz")
    }

    @Test(expected = NumberFormatException::class)
    fun `hexToBytes rejects non-ASCII non-digit pair`() {
        LxstDestination.hexToBytes("éa")
    }

    @Test(expected = NumberFormatException::class)
    fun `hexToBytes rejects whitespace pair`() {
        LxstDestination.hexToBytes(" 1")
    }

    @Test
    fun `destination derivation fixtures remain byte-for-byte stable`() {
        val identity = "00112233445566778899aabbccddeeff"
        assertEquals("ef135c8dca696ab6d0281cf006eeee9b", LxstDestination.telephonyDestinationHashFromIdentity(identity))
        assertEquals("82de33c3aa80110d9e5af20b6b7eda4f", LxstDestination.deliveryDestinationHashFromIdentity(identity))
    }
}
