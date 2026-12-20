package network.columba.app.ui.screens

import network.columba.app.ui.model.ContactMarker

/**
 * Outcome of resolving a one-shot "Locate on Map" request against marker state.
 */
internal sealed interface PendingFocusOutcome {
    data object Wait : PendingFocusOutcome

    data object ConsumeMissing : PendingFocusOutcome

    data class Focus(
        val marker: ContactMarker,
    ) : PendingFocusOutcome
}

/**
 * Resolve a pending focus only after the current resumed map session emitted
 * a fresh marker result. Old markers and a pre-resume empty list never drive
 * or consume focus.
 */
internal fun resolvePendingFocus(
    destinationHash: String,
    markersReady: Boolean,
    markers: List<ContactMarker>,
): PendingFocusOutcome {
    if (!markersReady) return PendingFocusOutcome.Wait
    val marker =
        markers.find {
            it.destinationHash.equals(destinationHash, ignoreCase = true)
        }
    return marker?.let(PendingFocusOutcome::Focus) ?: PendingFocusOutcome.ConsumeMissing
}
