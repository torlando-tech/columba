package network.columba.app.rns.host.manager

/**
 * The Android transport class the device's currently-active default network reports.
 * `ETHERNET` is bucketed with `WIFI_LIKE` because the user-facing "is this Wi-Fi or
 * cellular?" question collapses both to non-cellular.
 *
 * Lives in :rns-api (contract module) rather than :rns-host so the UI process (:app,
 * :ui — which cannot declare an `rnsImpl`-flavored dependency) reads the same
 * transport classification the runtime filter applies. Package kept
 * `network.columba.app.rns.host.manager` so every existing import resolves unchanged.
 */
enum class CurrentTransport {
    /** Wi-Fi or Ethernet — the local link is non-cellular. */
    WIFI_LIKE,

    /** Cellular (mobile data). */
    CELLULAR,

    /**
     * A live default network exists, but Android's callback-visible capabilities do not
     * identify a Wi-Fi / Ethernet / cellular underlay. VPN-only defaults land here.
     */
    UNKNOWN,

    /** No active default network. */
    NONE,
}
