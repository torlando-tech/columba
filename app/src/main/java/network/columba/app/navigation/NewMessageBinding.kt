package network.columba.app.navigation

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import network.columba.app.ui.R
import network.columba.app.ui.screens.MessageSearchActions
import network.columba.app.ui.screens.PeerSearchScreen
import network.columba.app.ui.screens.PeerSearchStrings
import network.columba.app.viewmodel.NewMessageViewModel

/** Wires [NewMessageViewModel] to [PeerSearchScreen]. */
@Composable
internal fun NewMessageBinding(navController: NavHostController) {
    val viewModel: NewMessageViewModel = hiltViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val address by viewModel.address.collectAsStateWithLifecycle()
    val context = LocalContext.current
    PeerSearchScreen(
        messageActions =
            MessageSearchActions(
                onContacts = { navController.navigate(AppDestination.CONTACTS.routePattern) },
                onConnections = { navController.navigate(AppDestination.INTERFACE_MANAGEMENT.routePattern) },
                onShare =
                    address?.let { destination ->
                        {
                            val intent =
                                Intent(Intent.ACTION_SEND)
                                    .setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, destination)
                            context.startActivity(Intent.createChooser(intent, context.getString(R.string.first_chat_share_address)))
                        }
                    },
            ),
        uiState = uiState,
        strings =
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
            ),
        onBackClick = { navController.popBackStack() },
        onQueryChange = viewModel::onQueryChange,
        onPeerSelected = { announce ->
            val peerName = announce.peerName.ifBlank { announce.destinationHash.take(8) }
            navController.navigate("messaging/${Uri.encode(announce.destinationHash)}/${Uri.encode(peerName)}")
        },
        onSearchNetwork = viewModel::searchNetwork,
        onScanQrClick = { navController.navigate("qr_scanner") },
    )
}
