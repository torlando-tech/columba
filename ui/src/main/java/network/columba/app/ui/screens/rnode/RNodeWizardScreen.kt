package network.columba.app.ui.screens.rnode

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import network.columba.app.ui.R
import network.columba.app.ui.components.ScrollableAlertDialog
import network.columba.app.ui.components.WizardBottomBar
import network.columba.app.viewmodel.RNodeWizardState
import network.columba.app.viewmodel.WizardStep

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RNodeWizardScreen(
    editingInterfaceId: Long? = null,
    repairPairing: Boolean = false,
    preselectedConnectionType: String? = null,
    preselectedUsbDeviceId: Int? = null,
    preselectedUsbVendorId: Int? = null,
    preselectedUsbProductId: Int? = null,
    preselectedUsbDeviceName: String? = null,
    preselectedLoraFrequency: Long? = null,
    preselectedLoraBandwidth: Int? = null,
    preselectedLoraSf: Int? = null,
    preselectedLoraCr: Int? = null,
    transportMode: Boolean = false,
    onNavigateBack: () -> Unit,
    onComplete: () -> Unit,
    state: RNodeWizardState,
    actions: RNodeWizardActions,
) {

    // Enable transport mode if requested
    LaunchedEffect(transportMode) {
        if (transportMode) {
            actions.enableTransportMode()
        }
    }

    // Handle system back button - go to previous step or exit wizard
    BackHandler {
        if (state.currentStep == WizardStep.DEVICE_DISCOVERY) {
            onNavigateBack()
        } else {
            actions.goToPreviousStep()
        }
    }

    // Load existing config if editing
    LaunchedEffect(editingInterfaceId, repairPairing) {
        if (editingInterfaceId != null && editingInterfaceId >= 0) {
            actions.loadExistingConfig(editingInterfaceId, repairPairing)
        }
    }

    if (repairPairing && (!state.isPairingRepairMode || state.pairingRepairDeviceName.isNullOrBlank())) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.rnode_wizard_repair_title)) },
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.rnode_wizard_cd_back))
                        }
                    },
                )
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier.fillMaxSize().padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        }
        return
    }

    // Apply USB pre-selection if provided
    LaunchedEffect(preselectedConnectionType, preselectedUsbDeviceId) {
        @Suppress("ComplexCondition") // All 5 parameters must be present for USB pre-selection
        if (preselectedConnectionType == "usb" &&
            preselectedUsbDeviceId != null &&
            preselectedUsbVendorId != null &&
            preselectedUsbProductId != null &&
            preselectedUsbDeviceName != null
        ) {
            actions.preselectUsbDevice(
                deviceId = preselectedUsbDeviceId,
                vendorId = preselectedUsbVendorId,
                productId = preselectedUsbProductId,
                deviceName = preselectedUsbDeviceName,
            )
        }
    }

    // Apply LoRa params pre-selection if provided (from discovered interfaces)
    LaunchedEffect(preselectedLoraFrequency, preselectedLoraBandwidth, preselectedLoraSf, preselectedLoraCr) {
        val hasLoraParams =
            listOfNotNull(
                preselectedLoraFrequency,
                preselectedLoraBandwidth,
                preselectedLoraSf,
                preselectedLoraCr,
            ).isNotEmpty()
        if (hasLoraParams) {
            actions.setInitialRadioParams(
                frequency = preselectedLoraFrequency,
                bandwidth = preselectedLoraBandwidth,
                spreadingFactor = preselectedLoraSf,
                codingRate = preselectedLoraCr,
            )
        }
    }

    // Handle save success
    LaunchedEffect(state.saveSuccess) {
        if (state.saveSuccess) {
            actions.consumeSaveSuccess()
            onComplete()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (state.currentStep) {
                            WizardStep.DEVICE_DISCOVERY ->
                                when {
                                    state.transportMode -> stringResource(R.string.rnode_wizard_title_configure_transport)
                                    state.isPairingRepairMode -> stringResource(R.string.rnode_wizard_repair_title)
                                    state.isEditMode -> stringResource(R.string.rnode_wizard_title_change_device)
                                    else -> stringResource(R.string.rnode_wizard_title_select_device)
                                }
                            WizardStep.REGION_SELECTION -> stringResource(R.string.rnode_wizard_title_choose_region)
                            WizardStep.MODEM_PRESET -> stringResource(R.string.rnode_wizard_modem_preset_title)
                            WizardStep.FREQUENCY_SLOT -> stringResource(R.string.rnode_wizard_slot_title)
                            WizardStep.REVIEW_CONFIGURE ->
                                if (state.transportMode) stringResource(R.string.rnode_wizard_title_review_transport) else stringResource(R.string.rnode_wizard_title_review)
                        },
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (state.currentStep == WizardStep.DEVICE_DISCOVERY) {
                                onNavigateBack()
                            } else {
                                actions.goToPreviousStep()
                            }
                        },
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.rnode_wizard_cd_back),
                        )
                    }
                },
            )
        },
        bottomBar = {
            WizardBottomBar(
                currentStepIndex = state.currentStep.ordinal,
                totalSteps = WizardStep.entries.size,
                buttonText =
                    when (state.currentStep) {
                        WizardStep.REVIEW_CONFIGURE ->
                            when {
                                state.transportMode -> stringResource(R.string.rnode_wizard_btn_enable_transport)
                                state.isEditMode -> stringResource(R.string.rnode_wizard_btn_update)
                                else -> stringResource(R.string.rnode_wizard_btn_save)
                            }
                        else -> stringResource(R.string.rnode_wizard_btn_next)
                    },
                canProceed = actions.canProceed(),
                isSaving = state.isSaving || state.transportConfiguring,
                onButtonClick = {
                    if (state.currentStep == WizardStep.REVIEW_CONFIGURE) {
                        if (state.transportMode) {
                            actions.applyTransportMode()
                        } else {
                            actions.saveConfiguration()
                        }
                    } else {
                        actions.goToNextStep()
                    }
                },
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
            label = "wizard_step",
        ) { step ->
            when (step) {
                WizardStep.DEVICE_DISCOVERY -> DeviceDiscoveryStep(state, actions)
                WizardStep.REGION_SELECTION -> RegionSelectionStep(state, actions)
                WizardStep.MODEM_PRESET -> ModemPresetStep(state, actions)
                WizardStep.FREQUENCY_SLOT -> FrequencySlotStep(state, actions)
                WizardStep.REVIEW_CONFIGURE -> ReviewConfigStep(state, actions)
            }
        }
    }

    // Error dialog
    state.saveError?.let { error ->
        ScrollableAlertDialog(
            onDismissRequest = { actions.clearSaveError() },
            title = { Text(stringResource(R.string.rnode_wizard_dialog_error_title)) },
            text = { Text(error.resolve(LocalContext.current)) },
            confirmButton = {
                TextButton(onClick = { actions.clearSaveError() }) {
                    Text(stringResource(R.string.rnode_wizard_ok))
                }
            },
        )
    }

    // Transport config error dialog
    state.transportConfigError?.let { error ->
        ScrollableAlertDialog(
            onDismissRequest = { actions.clearTransportConfigError() },
            title = { Text(stringResource(R.string.rnode_wizard_transport_failed_title)) },
            text = { Text(error.resolve(LocalContext.current)) },
            confirmButton = {
                TextButton(onClick = { actions.clearTransportConfigError() }) {
                    Text(stringResource(R.string.rnode_wizard_ok))
                }
            },
        )
    }
}
