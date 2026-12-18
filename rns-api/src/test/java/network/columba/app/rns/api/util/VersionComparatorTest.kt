package network.columba.app.rns.api.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionComparatorTest {
    @Test
    fun `minimum propagation node version constant is 1_3_0`() {
        assertEquals("1.3.0", VersionComparator.MIN_PROPAGATION_NODE_VERSION)
    }

    @Test
    fun `numeric components compare as integers`() {
        assertTrue(VersionComparator.compare("1.3.10", "1.3.2")!! > 0)
        assertTrue(VersionComparator.compare("1.10.0", "1.3.0")!! > 0)
        assertEquals(0, VersionComparator.compare("1.3.2", "1.3.2"))
        assertTrue(VersionComparator.compare("1.3.2", "1.3.10")!! < 0)
    }

    @Test
    fun `prerelease ranks below release and build metadata is ignored`() {
        assertTrue(VersionComparator.compare("1.3.0-rc1", "1.3.0")!! < 0)
        assertTrue(VersionComparator.compare("1.3.0", "1.3.0-rc1")!! > 0)
        assertTrue(VersionComparator.compare("1.3.0-rc1", "1.3.0-rc2")!! < 0)
        assertTrue(VersionComparator.compare("1.3.0-alpha", "1.3.0-alpha.1")!! < 0)
        assertTrue(VersionComparator.compare("1.3.0-beta.2", "1.3.0-beta.11")!! < 0)
        assertTrue(VersionComparator.compare("1.3.0-1", "1.3.0-alpha")!! < 0)
        assertEquals(0, VersionComparator.compare("1.3.2+build1", "1.3.2+build2"))
        assertEquals(0, VersionComparator.compare("1.3.2", "1.3.2+build9"))
    }

    @Test
    fun `malformed and overflowing versions are rejected`() {
        val malformed =
            listOf(
                "",
                "not-a-version",
                "1.3",
                "1.3.x",
                "1.3.0-",
                "1.3.0+",
                "1.3.0.4",
                "-1.3.0",
                "2147483648.0.0",
                "1.2147483648.0",
            )
        for (version in malformed) {
            assertNull(
                "expected $version to be rejected",
                VersionComparator.compare(version, "1.3.0"),
            )
            assertFalse(
                "expected $version not to meet minimum",
                VersionComparator.isAtLeast(version),
            )
        }
        assertNull(VersionComparator.compare(null, "1.3.0"))
        assertNull(VersionComparator.compare("1.3.0", null))
    }

    @Test
    fun `isAtLeast applies the minimum threshold`() {
        assertTrue(VersionComparator.isAtLeast("1.3.0"))
        assertTrue(VersionComparator.isAtLeast("1.3.2"))
        assertTrue(VersionComparator.isAtLeast("2.0.0-rc1"))
        assertFalse(VersionComparator.isAtLeast("1.3.0-rc1"))
        assertFalse(VersionComparator.isAtLeast("1.2.99"))
        assertFalse(VersionComparator.isAtLeast("malformed"))
        assertFalse(VersionComparator.isAtLeast(null))
    }
}
