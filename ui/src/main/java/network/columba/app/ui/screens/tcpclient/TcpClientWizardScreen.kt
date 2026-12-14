package network.columba.app.ui.screens.tcpclient

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import network.columba.app.ui.components.ScrollableAlertDialog
import network.columba.app.ui.R
import network.columba.app.ui.components.WizardBottomBar
import network.columba.app.data.model.TcpCommunityServer
import network.columba.app.viewmodel.TcpClientWizardState
import network.columba.app.viewmodel.TcpClientWizardStep

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TcpClientWizardScreen(
    state: TcpClientWizardState,
    communityServers: List<TcpCommunityServer>,
    onNavigateBack: () -> Unit,
    onComplete: () -> Unit,
    interfaceId: Long? = null,
    // Initial values for creating from discovered interface
    initialHost: String? = null,
    initialPort: Int? = null,
    initialName: String? = null,
    // IFAC fields auto-filled when launched from a discovered interface that
    // announced its IFAC network.
    initialIfacNetname: String? = null,
    initialIfacNetkey: String? = null,
    onLoadExistingInterface: (Long) -> Unit,
    onSetInitialValues: (host: String, port: Int, name: String, ifacNetname: String?, ifacNetkey: String?) -> Unit,
    onGoToPreviousStep: () -> Unit,
    onGoToNextStep: () -> Unit,
    onSaveConfiguration: () -> Unit,
    onConsumeSaveSuccess: () -> Unit,
    onClearSaveError: () -> Unit,
    canProceed: () -> Boolean,
    onSelectServer: (TcpCommunityServer) -> Unit,
    onEnableCustomMode: () -> Unit,
    onInterfaceNameChange: (String) -> Unit,
    onTargetHostChange: (String) -> Unit,
    onTargetPortChange: (String) -> Unit,
    onNetworkNameChange: (String) -> Unit,
    onPassphraseChange: (String) -> Unit,
    onPassphraseVisibilityToggle: () -> Unit,
    onNetworkRestrictionChange: (String) -> Unit,
    onInterfaceModeChange: (String) -> Unit,
    onBootstrapOnlyToggle: (Boolean) -> Unit,
    onSocksProxyToggle: (Boolean) -> Unit,
    onSocksProxyHostChange: (String) -> Unit,
    onSocksProxyPortChange: (String) -> Unit,
    onKissFramingToggle: (Boolean) -> Unit,
    onFixedMtuChange: (String) -> Unit,
) {
    val context = LocalContext.current

    // Load existing interface for editing, or set initial values from discovered interface
    LaunchedEffect(interfaceId, initialHost) {
        if (interfaceId != null) {
            onLoadExistingInterface(interfaceId)
        } else if (initialHost != null) {
            onSetInitialValues(
                initialHost,
                initialPort ?: 4242,
                initialName ?: context.getString(R.string.tcp_wizard_default_name),
                initialIfacNetname,
                initialIfacNetkey,
            )
        }
    }

    // Handle system back button - go to previous step or exit wizard
    BackHandler {
        if (state.currentStep == TcpClientWizardStep.SERVER_SELECTION) {
            onNavigateBack()
        } else {
            onGoToPreviousStep()
        }
    }

    // Handle save success
    LaunchedEffect(state.saveSuccess) {
        if (state.saveSuccess) {
            onConsumeSaveSuccess()
            onComplete()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (state.currentStep) {
                            TcpClientWizardStep.SERVER_SELECTION -> stringResource(R.string.tcp_wizard_choose_server)
                            TcpClientWizardStep.REVIEW_CONFIGURE -> stringResource(R.string.tcp_wizard_title_review)
                        },
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (state.currentStep == TcpClientWizardStep.SERVER_SELECTION) {
                                onNavigateBack()
                            } else {
                                onGoToPreviousStep()
                            }
                        },
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.tcp_wizard_cd_back),
                        )
                    }
                },
            )
        },
        bottomBar = {
            WizardBottomBar(
                currentStepIndex = state.currentStep.ordinal,
                totalSteps = TcpClientWizardStep.entries.size,
                buttonText =
                    when (state.currentStep) {
                        TcpClientWizardStep.SERVER_SELECTION -> stringResource(R.string.tcp_wizard_next)
                        TcpClientWizardStep.REVIEW_CONFIGURE -> stringResource(R.string.tcp_wizard_save)
                    },
                canProceed = canProceed(),
                isSaving = state.isSaving,
                onButtonClick = {
                    if (state.currentStep == TcpClientWizardStep.REVIEW_CONFIGURE) {
                        onSaveConfiguration()
                    } else {
                        onGoToNextStep()
                    }
                },
                // IME padding is owned by MainActivity's NavHost inset; the
                // strip padding still applies when the keyboard is down.
                modifier = Modifier.navigationBarsPadding(),
            )
        },
    ) { paddingValues ->
        AnimatedContent(
            targetState = state.currentStep,
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
            transitionSpec = {
                if (targetState.ordinal > initialState.ordinal) {
                    slideInHorizontally { it } togetherWith slideOutHorizontally { -it }
                } else {
                    slideInHorizontally { -it } togetherWith slideOutHorizontally { it }
                }
            },
            label = "tcp_wizard_step",
        ) { step ->
            when (step) {
                TcpClientWizardStep.SERVER_SELECTION ->
                    ServerSelectionStep(
                        state = state,
                        servers = communityServers,
                        onSelectServer = onSelectServer,
                        onEnableCustomMode = onEnableCustomMode,
                    )
                TcpClientWizardStep.REVIEW_CONFIGURE ->
                    ReviewConfigureStep(
                        state = state,
                        onInterfaceNameChange = onInterfaceNameChange,
                        onTargetHostChange = onTargetHostChange,
                        onTargetPortChange = onTargetPortChange,
                        onNetworkNameChange = onNetworkNameChange,
                        onPassphraseChange = onPassphraseChange,
                        onPassphraseVisibilityToggle = onPassphraseVisibilityToggle,
                        onNetworkRestrictionChange = onNetworkRestrictionChange,
                        onInterfaceModeChange = onInterfaceModeChange,
                        onBootstrapOnlyToggle = onBootstrapOnlyToggle,
                        onSocksProxyToggle = onSocksProxyToggle,
                        onSocksProxyHostChange = onSocksProxyHostChange,
                        onSocksProxyPortChange = onSocksProxyPortChange,
                        onKissFramingToggle = onKissFramingToggle,
                        onFixedMtuChange = onFixedMtuChange,
                    )
            }
        }
    }

    // Error dialog
    state.saveError?.let { error ->
        ScrollableAlertDialog(
            onDismissRequest = onClearSaveError,
            title = { Text(stringResource(R.string.tcp_wizard_error_title)) },
            text = { Text(error.resolve(LocalContext.current)) },
            confirmButton = {
                TextButton(onClick = onClearSaveError) {
                    Text(stringResource(R.string.tcp_wizard_ok))
                }
            },
        )
    }
}
