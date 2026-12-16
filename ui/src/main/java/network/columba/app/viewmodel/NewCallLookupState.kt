package network.columba.app.viewmodel

import network.columba.app.data.repository.Announce

/**
 * Input mode for the "New call" flow.
 */
enum class NewCallInputMode {
    /** User enters a Reticulum identity hash; the lxst.telephony destination is derived. */
    IDENTITY_HASH,

    /** User enters the lxst.telephony destination hash directly. */
    LXST_DESTINATION_HASH,
}

/** Why the entered hash could not be used; the UI resolves these to string resources. */
enum class NewCallInvalidReason {
    INVALID_IDENTITY_HASH,
    INVALID_DESTINATION_HASH,
}

/**
 * Resolution state for the entered hash.
 */
sealed interface NewCallLookupState {
    data object Idle : NewCallLookupState

    /** Looking up matching announces in the local database. */
    data object Searching : NewCallLookupState

    /** The input could not be parsed as a hash for the selected mode. */
    data class InvalidInput(val reason: NewCallInvalidReason) : NewCallLookupState

    /**
     * Lookup finished.
     *
     * @param telephonyDestinationHash the resolved lxst.telephony destination hash
     * @param announce the locally known announce for that destination, or null if
     *                 we have never seen it announced.
     */
    data class Resolved(
        val telephonyDestinationHash: String,
        val announce: Announce?,
    ) : NewCallLookupState

    /** Network path request in flight. */
    data class RequestingNetwork(val telephonyDestinationHash: String) : NewCallLookupState

    /**
     * Network path request failed.
     *
     * @param message the transport error message, or null; the UI supplies a
     *                localized fallback when absent.
     */
    data class NetworkRequestFailed(
        val telephonyDestinationHash: String,
        val message: String?,
    ) : NewCallLookupState
}
