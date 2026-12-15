package network.columba.app.map

import network.columba.app.data.repository.RmspServer

/**
 * Result of resolving which map style to use.
 */
sealed class MapStyleResult {
    /**
     * Use online HTTP tiles (default).
     */
    data class Online(
        val styleUrl: String,
    ) : MapStyleResult()

    /**
     * Use offline cached tiles (via MapLibre's OfflineManager).
     * Uses the same style URL as online - MapLibre serves cached tiles automatically.
     */
    data class Offline(
        val styleUrl: String,
    ) : MapStyleResult()

    /**
     * Use offline cached tiles with a locally stored style JSON file.
     * The style JSON was fetched and cached during the offline map download.
     * Uses fromJson() instead of fromUri() to avoid HTTP cache expiration.
     */
    data class OfflineWithLocalStyle(
        val localStylePath: String,
    ) : MapStyleResult()

    /**
     * Use RMSP server for tiles.
     */
    data class Rmsp(
        val server: RmspServer,
        val styleJson: String,
    ) : MapStyleResult()

    /**
     * No map source available.
     */
    data class Unavailable(
        val reason: String,
    ) : MapStyleResult()
}
