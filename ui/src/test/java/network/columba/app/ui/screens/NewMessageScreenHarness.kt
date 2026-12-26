package network.columba.app.ui.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import network.columba.app.data.repository.Announce
import network.columba.app.test.WithFontScale
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.NewMessageConnectedInterface
import network.columba.app.viewmodel.NewMessageHashKind
import network.columba.app.viewmodel.NewMessageQueryState
import network.columba.app.viewmodel.NewMessageUiState

internal class NewMessageScreenHarness(
    private val composeRule: ComposeContentTestRule,
) {
    val peerSelections = mutableListOf<Announce>()

    fun release() {
        peerSelections.clear()
    }

    fun renderNoMatches(windowHeightDp: Int) {
        val uiState =
            NewMessageUiState(
                query = "golden",
                queryState = NewMessageQueryState.NameMatches(emptyList()),
                connectedInterfaces = NEW_MESSAGE_CONNECTED_INTERFACES,
            )
        composeRule.setContent {
            MaterialTheme {
                WithFontScale(2f) {
                    withWindowHeightDp(windowHeightDp) {
                        NewMessageScreen(
                            uiState = uiState,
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

    fun renderResolved(windowHeightDp: Int) {
        val uiState =
            NewMessageUiState(
                query = NEW_MESSAGE_HASH,
                queryState = NewMessageQueryState.HashResolved(NewMessageHashKind.IDENTITY_HASH, NEW_MESSAGE_ANNOUNCE),
            )
        composeRule.setContent {
            MaterialTheme {
                WithFontScale(2f) {
                    withWindowHeightDp(windowHeightDp) {
                        NewMessageScreen(
                            uiState = uiState,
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

internal const val NEW_MESSAGE_HASH = "abababababababababababababababab"

internal val NEW_MESSAGE_CONNECTED_INTERFACES =
    listOf(
        NewMessageConnectedInterface("Local", "AutoInterface"),
        NewMessageConnectedInterface("Pixel", "AndroidBLEInterface"),
    )

internal val NEW_MESSAGE_ANNOUNCE =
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
