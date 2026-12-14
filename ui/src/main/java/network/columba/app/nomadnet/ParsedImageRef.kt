package network.columba.app.nomadnet

/**
 * One image reference scanned out of a Micron page. Split out of the
 * (:app-resident) [PageImageLoader] file so the :ui module can render
 * [PageImageState]s without dragging the loader's network machinery along.
 */
data class ParsedImageRef(
    val url: String,
    val key: String,
    /** Filled by the scan pass from [resolveImageUrl]; null = unresolved. */
    val nodeHash: String? = null,
    val mediaPath: String = "",
)
