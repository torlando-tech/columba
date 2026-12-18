package network.columba.app.rns.api.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.msgpack.core.MessagePack
import org.msgpack.core.MessagePacker
import org.robolectric.RobolectricTestRunner

/**
 * Eligibility parsing for the LXMF 1.3.0+ propagation-node metadata contract.
 *
 * Robolectric is required because malformed payloads log via `android.util.Log.w` in the
 * fail-closed catch path.
 */
@RunWith(RobolectricTestRunner::class)
class AppDataParserEligibilityTest {
    @Test
    fun `eligible versions expose parsed details regardless of metadata key order`() {
        val versions = listOf("1.3.0", "1.3.2", "1.10.0", "2.0.0-rc1", "1.3.0+build1")
        for (version in versions) {
            val eligibility =
                AppDataParser.parsePropagationNodeEligibility(
                    packPropagationAppData(metadata = metadataWithVersion(version)),
                )
            assertEquals("legacy flag for $version", false, eligibility.legacyFlag)
            assertEquals("implementation for $version", "lxmd", eligibility.implementationName)
            assertEquals("version for $version", version, eligibility.version)
            assertTrue("$version should be auto-selectable", eligibility.autoSelectable)
            assertTrue(
                "$version should pass the auto-selectable helper",
                AppDataParser.isPropagationNodeAutoSelectable(
                    packPropagationAppData(metadata = metadataWithVersion(version)),
                ),
            )
        }

        // Implementation key first, version key second: inspection must not assume key order.
        val implementationFirst =
            packPropagationAppData(
                metadata = { packer ->
                    packer.packMapHeader(2)
                    packer.packInt(0xFE)
                    packer.packString("lxmd")
                    packer.packInt(0x00)
                    packer.packString("1.3.2")
                },
            )
        assertTrue(
            AppDataParser.parsePropagationNodeEligibility(implementationFirst).autoSelectable,
        )
    }

    @Test
    fun `versions below 1_3_0 are rejected while preserving details`() {
        val versions = listOf("1.2.99", "1.2.0", "1.3.0-rc1")
        for (version in versions) {
            val eligibility =
                AppDataParser.parsePropagationNodeEligibility(
                    packPropagationAppData(metadata = metadataWithVersion(version)),
                )
            assertEquals(false, eligibility.legacyFlag)
            assertEquals("lxmd", eligibility.implementationName)
            assertEquals(version, eligibility.version)
            assertFalse("$version must not be auto-selectable", eligibility.autoSelectable)
        }
    }

    @Test
    fun `malformed and overflowing versions are rejected`() {
        val versions =
            listOf(
                "not-a-version",
                "1.3",
                "1.3.0-",
                "1.3.x",
                "1.2.3.4",
                "99999999999.0.0",
            )
        for (version in versions) {
            val eligibility =
                AppDataParser.parsePropagationNodeEligibility(
                    packPropagationAppData(metadata = metadataWithVersion(version)),
                )
            assertEquals(version, eligibility.version)
            assertFalse("$version must be rejected", eligibility.autoSelectable)
        }
    }

    @Test
    fun `missing metadata keys are rejected`() {
        val missingImplementation =
            AppDataParser.parsePropagationNodeEligibility(
                packPropagationAppData(
                    metadata = { packer ->
                        packer.packMapHeader(1)
                        packer.packInt(0x00)
                        packer.packString("1.3.2")
                    },
                ),
            )
        assertNull(missingImplementation.implementationName)
        assertEquals("1.3.2", missingImplementation.version)
        assertFalse(missingImplementation.autoSelectable)

        val missingVersion =
            AppDataParser.parsePropagationNodeEligibility(
                packPropagationAppData(
                    metadata = { packer ->
                        packer.packMapHeader(1)
                        packer.packInt(0xFE)
                        packer.packString("lxmd")
                    },
                ),
            )
        assertEquals("lxmd", missingVersion.implementationName)
        assertNull(missingVersion.version)
        assertFalse(missingVersion.autoSelectable)

        val emptyMetadata =
            AppDataParser.parsePropagationNodeEligibility(
                packPropagationAppData(metadata = { it.packMapHeader(0) }),
            )
        assertNull(emptyMetadata.implementationName)
        assertNull(emptyMetadata.version)
        assertFalse(emptyMetadata.autoSelectable)
    }

    @Test
    fun `non lxmd implementation is rejected`() {
        val appData =
            packPropagationAppData(
                metadata = { packer ->
                    packer.packMapHeader(2)
                    packer.packInt(0x00)
                    packer.packString("1.3.2")
                    packer.packInt(0xFE)
                    packer.packString("lxmf")
                },
            )
        val eligibility = AppDataParser.parsePropagationNodeEligibility(appData)
        assertEquals(false, eligibility.legacyFlag)
        assertEquals("lxmf", eligibility.implementationName)
        assertEquals("1.3.2", eligibility.version)
        assertFalse(eligibility.autoSelectable)
    }

    @Test
    fun `legacy flag true is rejected`() {
        val appData = packPropagationAppData(legacyFlag = { it.packBoolean(true) })
        val eligibility = AppDataParser.parsePropagationNodeEligibility(appData)
        assertEquals(true, eligibility.legacyFlag)
        assertEquals("lxmd", eligibility.implementationName)
        assertEquals("1.3.2", eligibility.version)
        assertFalse(eligibility.autoSelectable)
    }

    @Test
    fun `legacy layout with metadata at index zero is rejected`() {
        val packer = MessagePack.newDefaultBufferPacker()
        packer.packArrayHeader(7)
        packer.packMapHeader(2)
        packer.packInt(0xFE)
        packer.packString("lxmd")
        packer.packInt(0x00)
        packer.packString("1.3.2")
        packer.packLong(0L)
        packer.packBoolean(false)
        packer.packInt(1)
        packer.packInt(1)
        packer.packArrayHeader(3)
        packer.packInt(10)
        packer.packInt(2)
        packer.packInt(11)
        packer.packMapHeader(0)

        val eligibility = AppDataParser.parsePropagationNodeEligibility(packer.toByteArray())
        assertNull(eligibility.legacyFlag)
        assertNull(eligibility.implementationName)
        assertNull(eligibility.version)
        assertFalse(eligibility.autoSelectable)
    }

    @Test
    fun `wrong value types and non integer keys fail closed`() {
        val legacyFlagAsInt =
            AppDataParser.parsePropagationNodeEligibility(
                packPropagationAppData(legacyFlag = { it.packInt(0) }),
            )
        assertNull(legacyFlagAsInt.legacyFlag)
        assertEquals("lxmd", legacyFlagAsInt.implementationName)
        assertFalse(legacyFlagAsInt.autoSelectable)

        val metadataNotMap =
            AppDataParser.parsePropagationNodeEligibility(
                packPropagationAppData(metadata = { it.packString("lxmd") }),
            )
        assertNull(metadataNotMap.implementationName)
        assertNull(metadataNotMap.version)
        assertFalse(metadataNotMap.autoSelectable)

        val implementationAsBinary =
            AppDataParser.parsePropagationNodeEligibility(
                packPropagationAppData(
                    metadata = { packer ->
                        packer.packMapHeader(2)
                        packer.packInt(0xFE)
                        packer.packBinaryHeader(4)
                        packer.writePayload("lxmd".toByteArray(Charsets.UTF_8))
                        packer.packInt(0x00)
                        packer.packString("1.3.2")
                    },
                ),
            )
        assertNull(implementationAsBinary.implementationName)
        assertEquals("1.3.2", implementationAsBinary.version)
        assertFalse(implementationAsBinary.autoSelectable)

        val versionAsInt =
            AppDataParser.parsePropagationNodeEligibility(
                packPropagationAppData(
                    metadata = { packer ->
                        packer.packMapHeader(2)
                        packer.packInt(0xFE)
                        packer.packString("lxmd")
                        packer.packInt(0x00)
                        packer.packInt(132)
                    },
                ),
            )
        assertEquals("lxmd", versionAsInt.implementationName)
        assertNull(versionAsInt.version)
        assertFalse(versionAsInt.autoSelectable)

        val stringKeys =
            AppDataParser.parsePropagationNodeEligibility(
                packPropagationAppData(
                    metadata = { packer ->
                        packer.packMapHeader(2)
                        packer.packString("implementation")
                        packer.packString("lxmd")
                        packer.packString("version")
                        packer.packString("1.3.2")
                    },
                ),
            )
        assertNull(stringKeys.implementationName)
        assertNull(stringKeys.version)
        assertFalse(stringKeys.autoSelectable)
    }

    @Test
    fun `null empty short truncated and non array payloads fail closed`() {
        assertFalse(AppDataParser.parsePropagationNodeEligibility(null).autoSelectable)
        assertFalse(AppDataParser.parsePropagationNodeEligibility(byteArrayOf()).autoSelectable)
        assertFalse(
            AppDataParser.isPropagationNodeAutoSelectable(byteArrayOf(0x97.toByte())),
        )

        val mapTopLevel = MessagePack.newDefaultBufferPacker()
        mapTopLevel.packMapHeader(2)
        mapTopLevel.packInt(0xFE)
        mapTopLevel.packString("lxmd")
        mapTopLevel.packInt(0x00)
        mapTopLevel.packString("1.3.2")
        val nonArray = AppDataParser.parsePropagationNodeEligibility(mapTopLevel.toByteArray())
        assertNull(nonArray.implementationName)
        assertFalse(nonArray.autoSelectable)

        val shortArray = MessagePack.newDefaultBufferPacker()
        shortArray.packArrayHeader(6)
        repeat(6) { shortArray.packNil() }
        assertFalse(
            AppDataParser.parsePropagationNodeEligibility(shortArray.toByteArray()).autoSelectable,
        )
    }

    private fun metadataWithVersion(version: String): (MessagePacker) -> Unit =
        { packer ->
            packer.packMapHeader(2)
            packer.packInt(0x00)
            packer.packString(version)
            packer.packInt(0xFE)
            packer.packString("lxmd")
        }

    private fun packPropagationAppData(
        legacyFlag: (MessagePacker) -> Unit = { it.packBoolean(false) },
        metadata: (MessagePacker) -> Unit = {
            it.packMapHeader(2)
            it.packInt(0x00)
            it.packString("1.3.2")
            it.packInt(0xFE)
            it.packString("lxmd")
        },
    ): ByteArray {
        val packer = MessagePack.newDefaultBufferPacker()
        packer.packArrayHeader(7)
        legacyFlag(packer)
        packer.packLong(0L)
        packer.packBoolean(false)
        packer.packInt(1)
        packer.packInt(1)
        packer.packArrayHeader(3)
        packer.packInt(10)
        packer.packInt(2)
        packer.packInt(11)
        metadata(packer)
        return packer.toByteArray()
    }
}
