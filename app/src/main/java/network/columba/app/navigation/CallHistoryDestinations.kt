package network.columba.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import network.columba.app.ui.screens.CallDetailsScreen
import network.columba.app.viewmodel.CallDetailsViewModel

internal fun NavGraphBuilder.callDetailsDestination(
    navController: NavHostController,
    content: @Composable (
        onBack: () -> Unit,
        onCallAgain: (String, Int, String) -> Unit,
        onViewPeer: (String) -> Unit,
    ) -> Unit = { onBack, onCallAgain, onViewPeer ->
        val viewModel: CallDetailsViewModel = hiltViewModel()
        val state by viewModel.state.collectAsState()
        val callAgainFailureName by viewModel.callAgainFailure.collectAsState()
        LaunchedEffect(viewModel) {
            viewModel.deleted.collect { onBack() }
        }
        CallDetailsScreen(
            state = state,
            callAgainFailureName = callAgainFailureName,
            onBack = onBack,
            onCallAgain = onCallAgain,
            onViewPeer = onViewPeer,
            onToggleBlocked = viewModel::toggleBlocked,
            onDelete = viewModel::deleteRecord,
            onConsumeCallAgainFailure = viewModel::consumeCallAgainFailure,
            onResolveCurrentPeerDestination = viewModel::resolveCurrentPeerDestination,
            onGetRecommendedCodecProfile = viewModel::getRecommendedCodecProfile,
        )
    },
) {
    appComposable(
        AppDestination.CALL_DETAILS,
        arguments = listOf(navArgument("callAttemptId") { type = NavType.StringType }),
    ) {
        content(
            { navController.popBackStack() },
            { remoteIdentityHash, profileCode, localIdentityHash ->
                navController.navigate(callAgainRoute(remoteIdentityHash, profileCode, localIdentityHash))
            },
            { destinationHash -> navController.navigate("announce_detail/${android.net.Uri.encode(destinationHash)}") },
        )
    }
}
