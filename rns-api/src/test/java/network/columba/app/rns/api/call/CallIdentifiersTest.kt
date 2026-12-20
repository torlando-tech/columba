package network.columba.app.rns.api.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Constructor validation for the call-path ID value classes: valid values pass,
 * each violated invariant fails with [IllegalArgumentException].
 */
class CallIdentifiersTest {
    @Test
    fun `IdentityHash accepts a non-blank hash`() {
        assertEquals("abc123", IdentityHash("abc123").value)
    }

    @Test
    fun `IdentityHash rejects a blank hash`() {
        assertThrows(IllegalArgumentException::class.java) { IdentityHash("") }
        assertThrows(IllegalArgumentException::class.java) { IdentityHash("   ") }
    }

    @Test
    fun `IdentityHash normalized lowercases and preserves the value`() {
        assertEquals("abc123", IdentityHash("ABC123").normalized().value)
        assertEquals("abc123", IdentityHash("abc123").normalized().value)
    }

    @Test
    fun `CallAttemptId accepts a non-blank id`() {
        assertEquals("attempt-1", CallAttemptId("attempt-1").value)
    }

    @Test
    fun `CallAttemptId rejects a blank id`() {
        assertThrows(IllegalArgumentException::class.java) { CallAttemptId("") }
        assertThrows(IllegalArgumentException::class.java) { CallAttemptId("  ") }
    }
}
