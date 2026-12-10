package network.columba.app.viewmodel

/**
 * Sort mode for discovered interfaces list.
 */
enum class DiscoveredInterfacesSortMode {
    /** Sort by availability status and stamp quality (default from RNS) */
    AVAILABILITY_AND_QUALITY,

    /** Sort by proximity to user (nearest first). Requires user location. */
    PROXIMITY,
}
