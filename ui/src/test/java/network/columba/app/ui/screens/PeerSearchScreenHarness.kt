package network.columba.app.ui.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import network.columba.app.data.repository.Announce
import network.columba.app.test.WithFontScale
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.R
import network.columba.app.viewmodel.PeerSearchConnectedInterface
import network.columba.app.viewmodel.PeerSearchHashKind
import network.columba.app.viewmodel.PeerSearchQueryState
import network.columba.app.viewmodel.PeerSearchUiState

internal class PeerSearchScreenHarness(
    private val composeRule: ComposeContentTestRule,
) {
    val peerSelections = mutableListOf<Announce>()

    fun release() {
        peerSelections.clear()
    }

    fun renderNoMatches(windowHeightDp: Int) {
        val uiState =
            PeerSearchUiState(
                query = "golden",
                queryState = PeerSearchQueryState.NameMatches(emptyList()),
                connectedInterfaces = PEER_SEARCH_CONNECTED_INTERFACES,
            )
        composeRule.setContent {
            MaterialTheme {
                WithFontScale(2f) {
                    withWindowHeightDp(windowHeightDp) {
                        PeerSearchScreen(
                            uiState = uiState,
                            strings = PEER_SEARCH_MESSAGE_STRINGS,
                            messageActions = MessageSearchActions({}, {}, {}),
                            onBackClick = { },
                            onQueryChange = { },
                            onPeerSelected = { },
                            onSearchNetwork = { },
                            onScanQrClick = { },
                        )
                    }
                }
            }
        }
    }

    fun renderCallNotFound(windowHeightDp: Int) {
        val uiState =
            PeerSearchUiState(
                query = PEER_SEARCH_HASH,
                queryState = PeerSearchQueryState.HashNotFound(PEER_SEARCH_HASH, networkSearched = false),
            )
        composeRule.setContent {
            MaterialTheme {
                WithFontScale(2f) {
                    withWindowHeightDp(windowHeightDp) {
                        PeerSearchScreen(
                            uiState = uiState,
                            strings = PEER_SEARCH_CALL_STRINGS,
                            onBackClick = { },
                            onQueryChange = { },
                            onPeerSelected = { },
                            onSearchNetwork = { },
                            onScanQrClick = null,
                            onCallAnyway = { },
                        )
                    }
                }
            }
        }
    }

    fun renderResolved(windowHeightDp: Int) {
        val uiState =
            PeerSearchUiState(
                query = PEER_SEARCH_HASH,
                queryState = PeerSearchQueryState.HashResolved(PeerSearchHashKind.IDENTITY_HASH, PEER_SEARCH_ANNOUNCE),
            )
        composeRule.setContent {
            MaterialTheme {
                WithFontScale(2f) {
                    withWindowHeightDp(windowHeightDp) {
                        PeerSearchScreen(
                            uiState = uiState,
                            strings = PEER_SEARCH_MESSAGE_STRINGS,
                            messageActions = MessageSearchActions({}, {}, {}),
                            onBackClick = { },
                            onQueryChange = { },
                            onPeerSelected = { peerSelections += it },
                            onSearchNetwork = { },
                            onScanQrClick = { },
                        )
                    }
                }
            }
        }
    }
}

internal const val PEER_SEARCH_HASH = "abababababababababababababababab"

internal val PEER_SEARCH_CONNECTED_INTERFACES =
    listOf(
        PeerSearchConnectedInterface("Local", "AutoInterface"),
        PeerSearchConnectedInterface("Pixel", "AndroidBLEInterface"),
    )

internal val PEER_SEARCH_ANNOUNCE =
    Announce(
        destinationHash = "00aded1f2e3d4c5b6a79887766554433",
        peerName = "Relay Alpha",
        publicKey = ByteArray(16),
        appData = null,
        hops = 2,
        lastSeenTimestamp = 1_700_000_000_000L,
        nodeType = "node",
        aspect = "lxmf.delivery",
    )

internal val PEER_SEARCH_MESSAGE_STRINGS =
    PeerSearchStrings(
        title = R.string.new_message_title,
        fieldPlaceholder = R.string.new_message_field_placeholder,
        fieldHint = R.string.new_message_address_hint,
        matchesLabel = R.string.new_message_announces_matches,
        noMatchesTitle = R.string.new_message_no_announces,
        badgeIdentity = R.string.new_message_badge_identity,
        badgeDestination = R.string.new_message_badge_destination,
        notFoundTitle = R.string.new_message_not_found,
        notFoundAfterNetwork = R.string.new_message_not_found_network,
        searchNetwork = R.string.new_message_search_network,
        searchingNetwork = R.string.new_message_searching_network,
        networkFailedTitle = R.string.new_message_network_failed,
        tryAgain = R.string.new_message_try_again,
        primaryAction = R.string.new_message_start_conversation,
        reachabilityHelp = R.string.new_message_reachability_help,
        connectedInterfaces = R.string.new_message_connected_interfaces,
        noConnectedInterfaces = R.string.new_message_no_connected_interfaces,
        connectedInterfacesUnavailable = R.string.new_message_connected_interfaces_unavailable,
    )

internal val PEER_SEARCH_CALL_STRINGS =
    PeerSearchStrings(
        title = R.string.new_call_title,
        fieldPlaceholder = R.string.new_call_field_placeholder,
        fieldHint = R.string.peer_search_field_hint,
        matchesLabel = R.string.new_call_announces_matches,
        noMatchesTitle = R.string.new_call_no_announces,
        badgeIdentity = R.string.new_call_badge_identity,
        badgeDestination = R.string.new_call_badge_destination,
        notFoundTitle = R.string.new_call_announce_not_found,
        notFoundAfterNetwork = R.string.new_call_not_found_network,
        searchNetwork = R.string.new_call_search_network,
        searchingNetwork = R.string.new_call_searching_network,
        networkFailedTitle = R.string.new_call_network_request_failed,
        tryAgain = R.string.new_call_try_again,
        primaryAction = R.string.new_call_start_call,
        reachabilityHelp = R.string.new_message_reachability_help,
        connectedInterfaces = R.string.new_message_connected_interfaces,
        noConnectedInterfaces = R.string.new_message_no_connected_interfaces,
        connectedInterfacesUnavailable = R.string.new_message_connected_interfaces_unavailable,
        peerNameFallback = R.string.call_peer_fallback,
        callAnyway = R.string.new_call_call_anyway,
    )
