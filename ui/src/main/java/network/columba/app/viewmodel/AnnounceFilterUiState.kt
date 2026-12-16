package network.columba.app.viewmodel

/**
 * Pure UI state for the announce-filtering detail screen (Settings → Advanced →
 * Filter Options), the fields of [SettingsState] that screen renders. Extracted
 * to `:ui` so the screen can take state + callbacks only.
 *
 * `announceFilterPending` is computed upstream from the persisted-vs-applied
 * filter config ([network.columba.app.viewmodel.SettingsState.announceFilterPending]),
 * so consumers of this type never re-derive the "restart required" affordance.
 */
data class AnnounceFilterUiState(
    val announceFilterEnabled: Boolean = true,
    val announceFilterWhileHosting: Boolean = false,
    val announceFilterAllowNodes: Boolean = true,
    val announceFilterAllowCalls: Boolean = true,
    val announceFilterAllowDiscovery: Boolean = true,
    val announceFilterCustomAspects: List<String> = emptyList(),
    val announceFilterMaxHops: Int = 0,
    val announceFilterPending: Boolean = false,
    val isRestarting: Boolean = false,
    val isHostingSharedInstance: Boolean = false,
    val discoverInterfacesEnabled: Boolean = false,
)
