package network.columba.app.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import network.columba.app.ui.screens.NewMessageScreen
import network.columba.app.viewmodel.NewMessageViewModel

/** Wires [NewMessageViewModel] to [NewMessageScreen]. */
@Composable
internal fun NewMessageBinding(navController: NavHostController) {
    val viewModel: NewMessageViewModel = hiltViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    NewMessageScreen(
        uiState = uiState,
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
