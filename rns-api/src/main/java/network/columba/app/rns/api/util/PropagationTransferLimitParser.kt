package network.columba.app.rns.api.util

import android.util.Log
import org.msgpack.core.MessagePack

/**
 * Parses the LXMF propagation-node announce transfer limit.
 *
 * Field index 3 carries KB for per-message transfers; values may be msgpack
 * integers or floats and malformed payloads fail closed to null.
 */
object PropagationTransferLimitParser {
    private const val TAG = "NativeReticulumProtocol"
    private const val TRANSFER_LIMIT_INDEX = 3

    fun parsePropagationTransferLimitKb(appData: ByteArray?): Int? {
        if (appData == null || appData.isEmpty()) return null
        return try {
            parseLimitFromPayload(appData)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse propagation transfer limit: ${e.message}")
            null
        }
    }

    private fun parseLimitFromPayload(appData: ByteArray): Int? {
        val topLevel = MessagePack.newDefaultUnpacker(appData).use { it.unpackValue() }
        val array = topLevel.takeIf { it.isArrayValue }?.asArrayValue() ?: return null
        if (array.size() <= TRANSFER_LIMIT_INDEX) return null
        val limitValue = array.get(TRANSFER_LIMIT_INDEX)
        return when {
            limitValue.isIntegerValue -> limitValue.asIntegerValue().toInt()
            limitValue.isFloatValue -> limitValue.asFloatValue().toDouble().toInt()
            else -> null
        }
    }
}
