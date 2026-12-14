package network.columba.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import network.columba.app.ui.screens.CallDetailsScreen
import network.columba.app.viewmodel.CallDetailsViewModel

/**
 * :app-only wiring for [CallDetailsScreen]: collects the [CallDetailsViewModel] and hands the
 * screen pure state + callbacks, so the screen itself can live in :ui (see
 * `.scratch/ui-extraction-harness/plan-migration.md` §2 commit 1).
 */
@Composable
fun CallDetailsScreenBinding(
    onBack: () -> Unit,
    onCallAgain: (remoteIdentityHash: String, profileCode: Int, localIdentityHash: String) -> Unit,
    onViewPeer: (destinationHash: String) -> Unit,
    viewModel: CallDetailsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()

    CallDetailsScreen(
        state = state,
        deleted = viewModel.deleted,
        callAgainFailureName = viewModel.callAgainFailure,
        onConsumeCallAgainFailure = viewModel::consumeCallAgainFailure,
        onDeleteRecord = viewModel::deleteRecord,
        onToggleBlocked = viewModel::toggleBlocked,
        getRecommendedCodecProfile = viewModel::getRecommendedCodecProfile,
        resolveCurrentPeerDestination = viewModel::resolveCurrentPeerDestination,
        onBack = onBack,
        onCallAgain = onCallAgain,
        onViewPeer = onViewPeer,
    )
}
