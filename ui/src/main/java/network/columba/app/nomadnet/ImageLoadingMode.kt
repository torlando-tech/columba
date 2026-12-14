package network.columba.app.nomadnet

/**
 * Image loading modes, mirroring upstream NomadNet's
 * `[textui] image_loading` (config values lowercase in config, never/manual/
 * auto/always, default auto).
 */
enum class ImageLoadingMode {
    NEVER,
    MANUAL,
    AUTO,
    ALWAYS,
    ;

    companion object {
        fun fromName(name: String?): ImageLoadingMode =
            entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) } ?: AUTO
    }
}
