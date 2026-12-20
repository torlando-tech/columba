package network.columba.app.startup

import network.columba.app.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Explicit-input matrix tests so every flavor task exercises all policy branches,
 * independent of the compile-time BuildConfig value.
 */
class IdentityRestorationPolicyTest {
    @Test
    fun `python backend preserves startup contacts and peers and reconfiguration peers but skips announces`() {
        val policy = IdentityRestorationPolicy("python")

        assertTrue(policy.shouldStartStartupPeerRestoration)
        assertTrue(policy.restoreStartupContacts)
        assertTrue(policy.restoreStartupPeerPages)
        assertTrue(policy.restoreReconfigurationPeers)
        assertFalse(policy.restoreReconfigurationAnnounces)
    }

    @Test
    fun `kotlin backend skips every restoration path`() {
        val policy = IdentityRestorationPolicy("kotlin")

        assertFalse(policy.shouldStartStartupPeerRestoration)
        assertFalse(policy.restoreStartupContacts)
        assertFalse(policy.restoreStartupPeerPages)
        assertFalse(policy.restoreReconfigurationPeers)
        assertFalse(policy.restoreReconfigurationAnnounces)
    }

    @Test
    fun `unknown or future backend preserves every existing restoration path`() {
        for (value in listOf("future", "rust", "", "Python", "Kotlin")) {
            val policy = IdentityRestorationPolicy(value)

            assertTrue("startup for $value", policy.shouldStartStartupPeerRestoration)
            assertTrue("startup contacts for $value", policy.restoreStartupContacts)
            assertTrue("startup peers for $value", policy.restoreStartupPeerPages)
            assertTrue("reconfiguration peers for $value", policy.restoreReconfigurationPeers)
            assertTrue("reconfiguration announces for $value", policy.restoreReconfigurationAnnounces)
        }
    }

    @Test
    fun `default policy uses the app build flavor`() {
        val policy = IdentityRestorationPolicy()
        val expected = when (BuildConfig.RNS_IMPL) {
            "python" -> Matrix(
                startup = true,
                startupContacts = true,
                startupPeers = true,
                reconfigurePeers = true,
                reconfigureAnnounces = false,
            )
            "kotlin" -> Matrix(
                startup = false,
                startupContacts = false,
                startupPeers = false,
                reconfigurePeers = false,
                reconfigureAnnounces = false,
            )
            else -> error("Unexpected BuildConfig.RNS_IMPL=${BuildConfig.RNS_IMPL}")
        }

        assertEquals(expected.startup, policy.shouldStartStartupPeerRestoration)
        assertEquals(expected.startupContacts, policy.restoreStartupContacts)
        assertEquals(expected.startupPeers, policy.restoreStartupPeerPages)
        assertEquals(expected.reconfigurePeers, policy.restoreReconfigurationPeers)
        assertEquals(expected.reconfigureAnnounces, policy.restoreReconfigurationAnnounces)
    }

    private data class Matrix(
        val startup: Boolean,
        val startupContacts: Boolean,
        val startupPeers: Boolean,
        val reconfigurePeers: Boolean,
        val reconfigureAnnounces: Boolean,
    )
}
