package network.columba.app.viewmodel

import network.columba.app.data.repository.Announce

/** Which lookup resolved a 32-char hex input. */
enum class NewMessageHashKind {
    IDENTITY_HASH,
    DESTINATION_HASH,
}

/** What the smart field currently resolves to. */
sealed interface NewMessageQueryState {
    data object Idle : NewMessageQueryState

    /** Type-ahead preview rows for a name query; empty list means no matches. */
    data class NameMatches(
        val announces: List<Announce>,
    ) : NewMessageQueryState

    /** A 32-char hex input resolved against the local announce database. */
    data class HashResolved(
        val kind: NewMessageHashKind,
        val announce: Announce,
    ) : NewMessageQueryState

    /** A 32-char hex input with no local announce. */
    data class HashNotFound(
        val hash: String,
        val networkSearched: Boolean,
    ) : NewMessageQueryState

    /** Bounded network path request in flight. */
    data object NetworkRequesting : NewMessageQueryState

    /**
     * Network path request failed.
     *
     * @param message the transport error message, or null; the UI supplies a localized fallback when absent.
     */
    data class NetworkRequestFailed(
        val hash: String,
        val message: String?,
    ) : NewMessageQueryState
}

/** A connected transport interface reported by Reticulum. */
data class NewMessageConnectedInterface(
    val name: String,
    val type: String,
)

/** Rendering state of the New message screen; connected interfaces are null when unavailable. */
data class NewMessageUiState(
    val query: String = "",
    val queryState: NewMessageQueryState = NewMessageQueryState.Idle,
    val connectedInterfaces: List<NewMessageConnectedInterface>? = null,
)
