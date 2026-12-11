package network.columba.app.domain.model

/**
 * State of a conversation link.
 *
 * Contains all metrics needed for connection quality assessment and
 * image transfer time estimation.
 */
data class LinkState(
    /** Whether link is currently active */
    val isActive: Boolean,
    /** Link establishment rate in bits/sec (if active) */
    val establishmentRateBps: Long? = null,
    /** Actual measured throughput from prior transfers (most accurate) */
    val expectedRateBps: Long? = null,
    /** First hop interface bitrate (for fast links like WiFi) */
    val nextHopBitrateBps: Long? = null,
    /** Round-trip time in seconds */
    val rttSeconds: Double? = null,
    /** Number of hops to destination */
    val hops: Int? = null,
    /** Link MTU in bytes (higher = faster connection) */
    val linkMtu: Int? = null,
    /** Whether link establishment is in progress */
    val isEstablishing: Boolean = false,
    /** Error message if establishment failed */
    val error: String? = null,
    /** Timestamp of last peer activity (link, message, proof, announce) */
    val lastActivityTimestamp: Long = 0L,
) {
    /**
     * Get the best available rate estimate in bits per second.
     *
     * Uses conservative estimation for mesh networks where slow intermediate
     * hops can bottleneck the path even if the first hop is fast.
     *
     * Preference order:
     * 1. expectedRateBps - Actual measured throughput (most accurate)
     * 2. establishmentRateBps - Measured during link handshake (path quality)
     * 3. nextHopBitrateBps - First hop only (least reliable for multi-hop)
     */
    val bestRateBps: Long?
        get() {
            val expected = expectedRateBps
            if (expected != null && expected > 0) {
                return expected
            }
            val establishment = establishmentRateBps?.takeIf { it > 0 }
            if (establishment != null) {
                return establishment
            }
            return nextHopBitrateBps?.takeIf { it > 0 }
        }

    /**
     * Calculate estimated transfer time for a given size in bytes.
     * Returns time in seconds, or null if no rate is available.
     */
    fun estimateTransferTimeSeconds(sizeBytes: Long): Double? {
        val rateBps = bestRateBps ?: return null
        if (rateBps <= 0) return null
        val sizeBits = sizeBytes * 8
        return sizeBits.toDouble() / rateBps
    }

    /**
     * Estimate transfer time formatted as human-readable string.
     */
    fun estimateTransferTimeFormatted(sizeBytes: Long): String? {
        val seconds = estimateTransferTimeSeconds(sizeBytes) ?: return null
        return formatTransferTime(seconds)
    }

    companion object {
        /**
         * Format transfer time in seconds to a human-readable string.
         */
        fun formatTransferTime(seconds: Double): String {
            if (seconds < 0) return "Unknown"
            val totalSeconds = seconds.toInt()
            return when {
                totalSeconds < 1 -> "< 1s"
                totalSeconds < 60 -> "~${totalSeconds}s"
                totalSeconds < 3600 -> {
                    val minutes = totalSeconds / 60
                    val remainingSeconds = totalSeconds % 60
                    if (remainingSeconds > 0) "~${minutes}m ${remainingSeconds}s" else "~${minutes}m"
                }
                else -> {
                    val hours = totalSeconds / 3600
                    val remainingMinutes = (totalSeconds % 3600) / 60
                    if (remainingMinutes > 0) "~${hours}h ${remainingMinutes}m" else "~${hours}h"
                }
            }
        }
    }
}
