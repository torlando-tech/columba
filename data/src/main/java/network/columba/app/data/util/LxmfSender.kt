package network.columba.app.data.util

import network.columba.app.domain.util.HexCodec
import java.security.MessageDigest

/** LXMF delivery address for a persisted public key, independent of its storage alias. */
internal object LxmfSender {
    private val nameHash = MessageDigest.getInstance("SHA-256").digest("lxmf.delivery".toByteArray()).copyOf(10)

    fun fromKey(key: ByteArray): String? {
        if (key.size != 64) return null
        val digest = MessageDigest.getInstance("SHA-256")
        val identity = digest.digest(key)
        digest.update(nameHash)
        digest.update(identity, 0, 16)
        return HexCodec.encode(digest.digest(), 0, 16)
    }
}
