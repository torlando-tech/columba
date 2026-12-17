package network.columba.app.map

/**
 * OpenFreeMap style URLs shared by [MapTileSourceManager], the offline
 * downloader and the migrated [network.columba.app.ui.screens.MapScreen].
 */
const val DEFAULT_STYLE_URL_LIGHT = "https://tiles.openfreemap.org/styles/liberty"
const val DEFAULT_STYLE_URL_DARK = "https://tiles.openfreemap.org/styles/dark"

// Preserved for callers that don't care about dark/light (e.g. offline downloader).
// OpenFreeMap serves the same vector tiles under both styles, so an offline region
// downloaded against the light URL renders correctly under either style.
const val DEFAULT_STYLE_URL = DEFAULT_STYLE_URL_LIGHT
