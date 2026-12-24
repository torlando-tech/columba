package network.columba.app.ui.screens

import androidx.annotation.StringRes

/**
 * Flow-specific copy for [PeerSearchScreen]; every flow owns its own string
 * resources so the shared screen carries no built-in text.
 */
data class PeerSearchStrings(
    @StringRes val title: Int,
    @StringRes val fieldPlaceholder: Int,
    @StringRes val fieldHint: Int,
    @StringRes val matchesLabel: Int,
    @StringRes val noMatchesTitle: Int,
    @StringRes val badgeIdentity: Int,
    @StringRes val badgeDestination: Int,
    @StringRes val notFoundTitle: Int,
    @StringRes val notFoundAfterNetwork: Int,
    @StringRes val searchNetwork: Int,
    @StringRes val searchingNetwork: Int,
    @StringRes val networkFailedTitle: Int,
    @StringRes val tryAgain: Int,
    @StringRes val primaryAction: Int,
    @StringRes val reachabilityHelp: Int,
    @StringRes val connectedInterfaces: Int,
    @StringRes val noConnectedInterfaces: Int,
    @StringRes val connectedInterfacesUnavailable: Int,

    /**
     * Format string applied to the hash excerpt when an announce carries no display
     * name on the resolved card (the call flow uses the call-history peer fallback
     * convention); null keeps the bare hash excerpt.
     */
    @StringRes val peerNameFallback: Int? = null,

    /** Label of the not-found card's call-anyway action; null renders no such action. */
    @StringRes val callAnyway: Int? = null,
)
