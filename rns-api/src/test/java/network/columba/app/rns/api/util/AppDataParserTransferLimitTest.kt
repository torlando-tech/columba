package network.columba.app.rns.api.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.msgpack.core.MessagePack
import org.msgpack.core.MessagePacker
import org.robolectric.RobolectricTestRunner

/**
 * Transfer-limit parsing preserves LXMF propagation-node field 3 semantics across
 * both backends: msgpack integer or float values in KB, fail closed on malformed input.
 */
@RunWith(RobolectricTestRunner::class)
class AppDataParserTransferLimitTest {
    @Test
    fun `null empty short and non-array payloads return null`() {
        assertNull(PropagationTransferLimitParser.parsePropagationTransferLimitKb(null))
        assertNull(PropagationTransferLimitParser.parsePropagationTransferLimitKb(ByteArray(0)))

        val shortArray = packArray(3) {
            it.packInt(0)
            it.packInt(12345)
            it.packInt(256)
        }
        assertNull(PropagationTransferLimitParser.parsePropagationTransferLimitKb(shortArray))

        val nonArrayPacker = MessagePack.newDefaultBufferPacker()
        nonArrayPacker.packString("not-an-array")
        val nonArray = nonArrayPacker.toByteArray()
        nonArrayPacker.close()
        assertNull(PropagationTransferLimitParser.parsePropagationTransferLimitKb(nonArray))
    }

    @Test
    fun `integer and float field 3 values keep KB units`() {
        val integerPayload = propagationArray { it.packInt(256) }
        assertEquals(256, PropagationTransferLimitParser.parsePropagationTransferLimitKb(integerPayload))

        val floatPayload = propagationArray { it.packDouble(256.75) }
        assertEquals(256, PropagationTransferLimitParser.parsePropagationTransferLimitKb(floatPayload))

        val largerPayload = propagationArray { it.packDouble(25600.0) }
        assertEquals(25600, PropagationTransferLimitParser.parsePropagationTransferLimitKb(largerPayload))
    }

    @Test
    fun `wrong type and malformed msgpack fail closed`() {
        val wrongType = propagationArray { it.packString("256") }
        assertNull(PropagationTransferLimitParser.parsePropagationTransferLimitKb(wrongType))

        val malformed = byteArrayOf(0x93.toByte(), 0xc1.toByte())
        assertNull(PropagationTransferLimitParser.parsePropagationTransferLimitKb(malformed))
    }

    private fun propagationArray(packLimit: (MessagePacker) -> Unit): ByteArray =
        packArray(7) {
            it.packBoolean(false)
            it.packLong(12345L)
            it.packBoolean(true)
            packLimit(it)
            it.packInt(10240)
            it.packArrayHeader(0)
            it.packMapHeader(0)
        }

    private fun packArray(
        length: Int,
        pack: (MessagePacker) -> Unit,
    ): ByteArray {
        val packer = MessagePack.newDefaultBufferPacker()
        packer.packArrayHeader(length)
        pack(packer)
        val bytes = packer.toByteArray()
        packer.close()
        return bytes
    }
}
