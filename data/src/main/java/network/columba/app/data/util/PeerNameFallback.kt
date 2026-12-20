package network.columba.app.data.util

/**
 * Shared peer display-name validity and fallback rules used by persistence transactions.
 */
object PeerNameFallback {
    /**
     * Check if a peer name is valid (not a placeholder or fallback).
     */
    fun isValidPeerName(name: String?): Boolean =
        !name.isNullOrBlank() &&
            name != "Unknown" &&
            !name.startsWith("Peer ")

    /**
     * Format a peer hash as a fallback display name.
     */
    fun formatHashAsFallback(peerHash: String): String =
        if (peerHash.length >= 8) {
            "Peer ${peerHash.take(8).uppercase()}"
        } else {
            "Unknown Peer"
        }

    /**
     * Resolve persisted metadata against the latest committed row while keeping the
     * distinction between an incoming name and an absent one.
     */
    fun resolvePersistedName(
        incomingPeerName: String?,
        existingPeerName: String?,
        destinationHash: String,
    ): String =
        incomingPeerName?.takeIf(::isValidPeerName)
            ?: existingPeerName?.takeIf(::isValidPeerName)
            ?: formatHashAsFallback(destinationHash)
}
