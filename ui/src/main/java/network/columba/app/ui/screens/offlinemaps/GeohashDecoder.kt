package network.columba.app.ui.screens.offlinemaps

/**
 * Geohash decoding for the offline-map download wizard's coordinate entry.
 *
 * The algorithm mirrors the base32 geohash spec (same cell-bisection the
 * download manager uses to encode); it lives here because the wizard's
 * geohash input field needs the center of a pasted cell and :ui cannot reach
 * :app's TileDownloadManager. TileDownloadManager delegates to this decoder
 * so the two implementations cannot drift.
 */
object GeohashDecoder {
    private const val BASE32 = "0123456789bcdefghjkmnpqrstuvwxyz"

    /** Decoded geohash cell: [west], [south], [east], [north] in degrees. */
    data class Bounds(
        val west: Double,
        val south: Double,
        val east: Double,
        val north: Double,
    )

    /**
     * Decode a geohash to its bounding box.
     *
     * @param geohash The geohash string
     * @return Bounds (south, west, north, east)
     */
    fun decodeBounds(geohash: String): Bounds {
        var minLat = -90.0
        var maxLat = 90.0
        var minLon = -180.0
        var maxLon = 180.0
        var isLon = true

        for (c in geohash.lowercase()) {
            val idx = BASE32.indexOf(c)
            if (idx < 0) continue

            for (bit in 4 downTo 0) {
                val bitValue = (idx shr bit) and 1
                if (isLon) {
                    val mid = (minLon + maxLon) / 2
                    if (bitValue == 1) minLon = mid else maxLon = mid
                } else {
                    val mid = (minLat + maxLat) / 2
                    if (bitValue == 1) minLat = mid else maxLat = mid
                }
                isLon = !isLon
            }
        }

        return Bounds(
            west = minLon,
            south = minLat,
            east = maxLon,
            north = maxLat,
        )
    }

    /**
     * Decode a geohash string to its center point.
     *
     * @param geohash The geohash string to decode
     * @return Pair of (latitude, longitude), or null if invalid/empty
     */
    fun decodeGeohashCenter(geohash: String): Pair<Double, Double>? {
        if (geohash.isEmpty()) return null
        val lower = geohash.lowercase()
        if (!lower.all { it in BASE32 }) return null
        val bounds = decodeBounds(lower)
        return Pair(
            (bounds.south + bounds.north) / 2,
            (bounds.west + bounds.east) / 2,
        )
    }
}
