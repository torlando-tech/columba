package network.columba.app.navigation

import android.net.Uri
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import network.columba.app.ui.R
import network.columba.app.ui.components.RecentCallRows
import network.columba.app.ui.screens.PeerSearchScreen
import network.columba.app.ui.screens.PeerSearchStrings
import network.columba.app.viewmodel.NewCallPickerViewModel
import network.columba.app.viewmodel.NewCallViewModel

/** Wires [NewCallViewModel] and [NewCallPickerViewModel] to [PeerSearchScreen]. */
@Composable
internal fun NewCallBinding(navController: NavHostController) {
    val viewModel: NewCallViewModel = hiltViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pickerViewModel: NewCallPickerViewModel = hiltViewModel()
    val recentDestinations by pickerViewModel.recentDestinations.collectAsStateWithLifecycle()
    val callAnywayPrompt by viewModel.callAnywayPrompt.collectAsStateWithLifecycle()
    PeerSearchScreen(
        uiState = uiState,
        strings =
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
            ),
        onBackClick = { navController.popBackStack() },
        onQueryChange = viewModel::onQueryChange,
        onPeerSelected = { announce ->
            // Name search spans both aspects, so a delivery representative dials
            // through its identity-derived telephony destination.
            navController.navigate("voice_call/${Uri.encode(viewModel.telephonyDestinationFor(announce))}")
        },
        onSearchNetwork = viewModel::searchNetwork,
        onMatchSelected = viewModel::confirmPeer,
        onCallAnyway = viewModel::callAnyway,
        // The QR scanner adds contacts and opens conversations; it is not
        // call-aware yet, so New Call omits the action.
        onScanQrClick = null,
        recentsSlot = {
            RecentCallRows(
                destinations = recentDestinations,
                onSelect = { recent -> viewModel.onQueryChange(recent.hash) },
            )
        },
    )
    if (callAnywayPrompt) {
        AlertDialog(
            onDismissRequest = viewModel::dismissCallAnywayPrompt,
            title = { Text(stringResource(R.string.new_call_call_anyway)) },
            confirmButton = {
                TextButton(onClick = viewModel::callAnywayAsIdentity) {
                    Text(stringResource(R.string.new_call_badge_identity))
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::callAnywayAsDestination) {
                    Text(stringResource(R.string.new_call_badge_destination))
                }
            },
        )
    }
}
