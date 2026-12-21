package network.columba.app.data.util

import network.columba.app.data.util.HashUtils.toHexString
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Locks [HashUtils] canonical lowercase hex and the SHA-256 identity-hash prefix
 * fixture so the shared codec migration cannot change stored keys or byte order.
 */
class HashUtilsGoldenTest {
    private val expectedDigits = "0123456789abcdef"

    @Test
    fun `ByteArray toHexString covers all byte values`() {
        assertEquals("", byteArrayOf().toHexString())
        for (value in 0..255) {
            val byte = value.toByte()
            val expected =
                expectedDigits[value ushr 4].toString() +
                    expectedDigits[value and 0x0F].toString()
            assertEquals(expected, byteArrayOf(byte).toHexString())
        }
    }

    @Test
    fun `List toHexString covers all byte values`() {
        assertEquals("", emptyList<Byte>().toHexString())
        for (value in 0..255) {
            val byte = value.toByte()
            val expected =
                expectedDigits[value ushr 4].toString() +
                    expectedDigits[value and 0x0F].toString()
            assertEquals(expected, listOf(byte).toHexString())
        }
    }

    @Test
    fun `computeIdentityHash matches fixed SHA-256 prefix fixture`() {
        val publicKey =
            ByteArray(64) { index ->
                when (index) {
                    // Bytes containing 00, 80 and ff exercise unsigned nibbles.
                    0 -> 0x00
                    1 -> 0x80.toByte()
                    else -> (index * 17 + 3).toByte()
                }
            }
        assertEquals("1fbcdaf9a87ae134edba17ebf7b78f54", HashUtils.computeIdentityHash(publicKey))
    }
}
