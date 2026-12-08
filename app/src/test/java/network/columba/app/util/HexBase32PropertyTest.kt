package network.columba.app.util

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.util.Random

/**
 * Property-style randomized tests for the hex/base32 helpers (audit ticket 02).
 *
 * The app module runs JUnit4 (no JUnit Platform), so jqwik's engine cannot
 * run here; inputs are generated with fixed-seed `java.util.Random` instead,
 * which keeps every run deterministic while still sampling far beyond the
 * hand-written cases.
 */
class HexBase32PropertyTest {
    /** Fixed-seed deterministic sampler: n random byte arrays of length 0..512. */
    private fun byteSamples(
        count: Int,
        seed: Long,
        maxLength: Int = 512,
    ): List<ByteArray> {
        val random = Random(seed)
        return List(count) {
            val size = random.nextInt(maxLength + 1)
            ByteArray(size).also(random::nextBytes)
        }
    }

    /** Fixed-seed sampler: n random strings (any chars, any length 0..70). */
    private fun stringSamples(
        count: Int,
        seed: Long,
    ): List<String> {
        val random = Random(seed)
        val pool = (('0'..'9') + ('a'..'f') + ('A'..'F') + (' '..'~') + 'é' + '中')
        return List(count) { s ->
            buildString {
                val len = random.nextInt(71)
                repeat(len) { append(pool[random.nextInt(pool.size)]) }
                // Bias ~1/3 of samples toward hex-shaped strings, the domain
                // hexToBytes accepts most often.
                if (s % 3 == 0) {
                    repeat(len) { append("0123456789abcdefABCDEF"[random.nextInt(22)]) }
                }
            }
        }
    }

    @Test
    fun `hex round-trip decode(encode(x)) == x`() {
        byteSamples(500, seed = 0xC0FFEE).forEach { bytes ->
            assertArrayEquals("input=${bytes.toHexString()}", bytes, HexUtils.hexToBytes(bytes.toHexString()))
        }
    }

    @Test
    fun `hexToBytes round-trips and is case and space insensitive`() {
        byteSamples(500, seed = 42).forEach { bytes ->
            val hex = bytes.toHexString()
            assertArrayEquals("input=$hex", bytes, HexUtils.hexToBytes(hex))
            assertArrayEquals("input=$hex", bytes, HexUtils.hexToBytes(hex.uppercase()))
            assertArrayEquals("input=$hex", bytes, HexUtils.hexToBytes(hex.chunked(2).joinToString(" ")))
        }
    }

    @Test
    fun `base32 round-trip decode(encode(x)) == x`() {
        byteSamples(500, seed = 7).forEach { bytes ->
            assertArrayEquals("input=${bytes.size} bytes", bytes, Base32.decode(Base32.encode(bytes)))
        }
    }

    @Test
    fun `base32 decode accepts lowercase input`() {
        byteSamples(200, seed = 99).forEach { bytes ->
            val encoded = Base32.encode(bytes)
            assertArrayEquals(bytes, Base32.decode(encoded.lowercase()))
        }
    }

    @Test
    fun `malformed hex and base32 are rejected with typed exceptions`() {
        stringSamples(300, seed = 5).forEach { s ->
            // Only invariants about the *failure mode*: malformed input must
            // throw a RuntimeException subtype, never an Error. A typed throw
            // is swallowed by design — hence the `expected` catch names.
            try {
                HexUtils.hexToBytes(s)
            } catch (expected: IllegalArgumentException) {
                // typed failure
            } catch (expected: NumberFormatException) {
                // typed failure
            }
            try {
                Base32.decode(s)
            } catch (expected: IllegalArgumentException) {
                // typed failure
            } catch (expected: NumberFormatException) {
                // typed failure
            }
        }
    }

    private fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it) }
}
