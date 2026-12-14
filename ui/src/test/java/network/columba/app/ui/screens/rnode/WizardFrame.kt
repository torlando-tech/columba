package network.columba.app.ui.screens.rnode

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import network.columba.app.ui.components.WizardBottomBar
import network.columba.app.viewmodel.RNodeWizardState

/**
 * The frame [RNodeWizardScreen] gives the wizard's steps, for use by tests that render a step on
 * its own.
 *
 * The screen wraps each step in a `Scaffold` whose title bar and [WizardBottomBar] are subtracted
 * from the window through `paddingValues` (`app/src/main/java/network/columba/app/ui/screens/rnode/RNodeWizardScreen.kt:149-224`).
 * A test that renders a step bare therefore measures it against space the user never has, which is
 * exactly the wrong direction for a reachability assertion: an action pushed below the real
 * bottom-bar line would still pass.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WizardFrame(
    state: RNodeWizardState,
    actions: RNodeWizardActions,
) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Select RNode Device") })
        },
        bottomBar = {
            WizardBottomBar(
                currentStepIndex = 0,
                totalSteps = 4,
                buttonText = "Next",
                canProceed = true,
                isSaving = false,
                onButtonClick = {},
            )
        },
    ) { innerPadding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
        ) {
            DeviceDiscoveryStep(state = state, actions = actions)
        }
    }
}
