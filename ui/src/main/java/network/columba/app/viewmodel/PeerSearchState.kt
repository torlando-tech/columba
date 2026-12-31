package network.columba.app.viewmodel

import network.columba.app.data.repository.Announce

/** Which lookup resolved a 32-char hex input. */
enum class PeerSearchHashKind {
    IDENTITY_HASH,
    DESTINATION_HASH,
}

/** What the smart field currently resolves to. */
sealed interface PeerSearchQueryState {
    data object Idle : PeerSearchQueryState

    /** Type-ahead preview rows for a name query; empty list means no matches. */
    data class NameMatches(
        val announces: List<Announce>,
    ) : PeerSearchQueryState

    /** A 32-char hex input resolved against the local announce database. */
    data class HashResolved(
        val kind: PeerSearchHashKind,
        val announce: Announce,
        /** The searched identity hash; only set when [kind] is [PeerSearchHashKind.IDENTITY_HASH]. */
        val identityHash: String? = null,
        /**
         * The identity's lxmf.delivery announce when it differs from [announce]. Peer icons and
         * display names are usually announced on the LXMF announce, so identity cards take icon
         * and name from here; null when [announce] is already the LXMF representative or the
         * identity has not announced LXMF.
         */
        val lxmfAnnounce: Announce? = null,
    ) : PeerSearchQueryState

    /** A 32-char hex input with no local announce. */
    data class HashNotFound(
        val hash: String,
        val networkSearched: Boolean,
        val timedOut: Boolean = false,
    ) : PeerSearchQueryState

    /** Bounded network path request in flight. */
    data object NetworkRequesting : PeerSearchQueryState

    /**
     * Network path request failed.
     *
     * @param message the transport error message, or null; the UI supplies a localized fallback when absent.
     */
    data class NetworkRequestFailed(
        val hash: String,
        val message: String?,
        val timedOut: Boolean = false,
    ) : PeerSearchQueryState
}

/** A connected transport interface reported by Reticulum. */
data class PeerSearchConnectedInterface(
    val name: String,
    val type: String,
)

/** Rendering state of the peer-search screen (New message / New call); connected interfaces are null when unavailable. */
data class PeerSearchUiState(
    val query: String = "",
    val queryState: PeerSearchQueryState = PeerSearchQueryState.Idle,
    val connectedInterfaces: List<PeerSearchConnectedInterface>? = null,
)
