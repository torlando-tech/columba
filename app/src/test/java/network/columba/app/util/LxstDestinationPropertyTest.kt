package network.columba.app.util

import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Property-style tests for LxstDestination derivation (fixed-seed random
 * generators under JUnit 4 — same setup note as HexBase32PropertyTest).
 *
 * The ground-truth vectors in LxstDestinationTest own the exact crypto values.
 * These properties assert the structural invariants around them:
 * - Derivation is deterministic (pure function of the identity hash).
 * - Output is length-bounded: always exactly 32 lowercase hex chars.
 * - Derivation is sensitive to every input byte: flipping any single bit of
 *   the identity hash changes the destination hash.
 * - normalizeHash is idempotent on its own output, and accepts its documented
 *   formatting variants (case, embedded spaces).
 * - Malformed input never derives — it returns null.
 */
class LxstDestinationPropertyTest {
    /** Fixed-seed sampler: n random 16-byte identity hashes as canonical 32-hex strings. */
    private fun identityHashSamples(count: Int, seed: Long): List<String> {
        val random = Random(seed)
        val bytes = ByteArray(16)
        return List(count) {
            random.nextBytes(bytes)
            bytes.toHexString()
        }
    }

    /** Fixed-seed sampler: n arbitrary strings (any chars, length 0..70). */
    private fun stringSamples(count: Int, seed: Long): List<String> {
        val random = Random(seed)
        val pool = (('0'..'9') + ('a'..'f') + ('A'..'F') + (' '..'~') + 'é' + '中')
        return List(count) {
            buildString { repeat(random.nextInt(71)) { append(pool[random.nextInt(pool.size)]) } }
        }
    }

    @Test
    fun `derivation is deterministic and length-bounded for every aspect`() {
        identityHashSamples(300, seed = 11).forEach { hash ->
            val tel = LxstDestination.telephonyDestinationHashFromNormalizedIdentity(hash)
            val dlvr = LxstDestination.deliveryDestinationHashFromNormalizedIdentity(hash)
            assertEquals(tel, LxstDestination.telephonyDestinationHashFromNormalizedIdentity(hash))
            assertEquals(dlvr, LxstDestination.deliveryDestinationHashFromNormalizedIdentity(hash))
            for (out in listOf(tel, dlvr)) {
                assertEquals(32, out.length)
                assertTrue("non-lowercase-hex output: $out", out.all { it in "0123456789abcdef" })
            }
        }
    }

    @Test
    fun `output is sensitive to every input byte`() {
        identityHashSamples(100, seed = 23).forEach { hash ->
            val baseline = LxstDestination.telephonyDestinationHashFromNormalizedIdentity(hash)
            val bytes = HexUtils.hexToBytes(hash)
            for (i in bytes.indices) {
                for (bit in 0 until 8) {
                    val flipped = bytes.copyOf()
                    flipped[i] = (flipped[i].toInt() xor (1 shl bit)).toByte()
                    val derived =
                        LxstDestination.telephonyDestinationHashFromNormalizedIdentity(flipped.toHexString())
                    assertFalse(
                        "flipping byte $i bit $bit left dest hash unchanged for $hash",
                        derived == baseline,
                    )
                }
            }
        }
    }

    @Test
    fun `normalizeHash is idempotent and tolerates formatting variants`() {
        identityHashSamples(300, seed = 31).forEach { hash ->
            assertEquals(hash, LxstDestination.normalizeHash(hash))
            // Uppercase and space-injected variants normalize to the same value.
            assertEquals(hash, LxstDestination.normalizeHash(hash.uppercase()))
            assertEquals(
                hash,
                LxstDestination.normalizeHash(hash.chunked(2).joinToString(" ")),
            )
        }
    }

    @Test
    fun `malformed hashes never derive`() {
        stringSamples(300, seed = 77).forEach { raw ->
            val normalized = LxstDestination.normalizeHash(raw)
            if (normalized != null) {
                // If it "normalized", it must be exactly the canonical form.
                assertEquals(32, normalized.length)
                assertTrue(normalized.all { it in "0123456789abcdef" })
                assertNotNull(LxstDestination.telephonyDestinationHashFromIdentity(raw))
            } else {
                assertNull(LxstDestination.telephonyDestinationHashFromIdentity(raw))
                assertNull(LxstDestination.deliveryDestinationHashFromIdentity(raw))
            }
        }
    }

    private fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it) }
}
