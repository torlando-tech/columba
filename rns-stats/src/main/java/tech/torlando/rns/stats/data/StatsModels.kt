package tech.torlando.rns.stats.data

/**
 * A timestamped snapshot of cumulative byte counters for an interface.
 * Speed is computed from consecutive points: (rxBytes[i] - rxBytes[i-1]) / dt.
 */
data class InterfaceHistoryPoint(
    val timestamp: Long,
    val rxBytes: Long,
    val txBytes: Long,
    /** Direct RNS bytes/s, or null when the producer cannot supply a rate. */
    val rxBytesPerSec: Float? = null,
    /** Direct RNS bytes/s, or null when the producer cannot supply a rate. */
    val txBytesPerSec: Float? = null,
)

/**
 * A computed speed sample (bytes/sec) at a point in time.
 */
data class SpeedSample(
    val timestamp: Long,
    val rxBytesPerSec: Float,
    val txBytesPerSec: Float,
    /** True when at least one direction came from a direct RNS measurement. */
    val isDirectRate: Boolean = false,
)

/**
 * Ring buffer for interface history. Thread-safe via synchronized access.
 * Each app feeds data from its own polling source.
 */
class HistoryBuffer(private val maxSize: Int = 120) {
    private val buffer = ArrayDeque<InterfaceHistoryPoint>()

    @Synchronized
    fun add(point: InterfaceHistoryPoint) {
        buffer.addLast(point)
        while (buffer.size > maxSize) buffer.removeFirst()
    }

    @Synchronized
    fun toList(): List<InterfaceHistoryPoint> = buffer.toList()

    @Synchronized
    fun clear() = buffer.clear()

    val size: Int get() = buffer.size
}

/**
 * Compute speed samples from history points. Direct RNS rates are already
 * measurements and are never differentiated again. Counter deltas remain the
 * legacy fallback for producers without direct rates.
 */
fun List<InterfaceHistoryPoint>.toSpeedSamples(): List<SpeedSample> {
    if (isEmpty()) return emptyList()
    val result = mutableListOf<SpeedSample>()
    var previous: InterfaceHistoryPoint? = null
    for (point in this) {
        val previousPoint = previous
        val dt = previousPoint?.let { (point.timestamp - it.timestamp) / 1000f }
        val canUseCounterDelta = previousPoint != null && dt != null && dt > 0f
        val rxSpeed =
            point.rxBytesPerSec
                ?: if (canUseCounterDelta) {
                    ((point.rxBytes - previousPoint.rxBytes) / dt).coerceAtLeast(0f)
                } else {
                    null
                }
        val txSpeed =
            point.txBytesPerSec
                ?: if (canUseCounterDelta) {
                    ((point.txBytes - previousPoint.txBytes) / dt).coerceAtLeast(0f)
                } else {
                    null
                }
        if (rxSpeed != null && txSpeed != null) {
            result.add(
                SpeedSample(
                    timestamp = point.timestamp,
                    rxBytesPerSec = rxSpeed,
                    txBytesPerSec = txSpeed,
                    isDirectRate = point.rxBytesPerSec != null || point.txBytesPerSec != null,
                ),
            )
        }
        previous = point
    }
    return result
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

fun formatSpeed(bytesPerSec: Float): String = when {
    bytesPerSec >= 1_048_576 -> "%.1f MB/s".format(bytesPerSec / 1_048_576.0)
    bytesPerSec >= 1024 -> "%.1f KB/s".format(bytesPerSec / 1024.0)
    else -> "%.0f B/s".format(bytesPerSec)
}
