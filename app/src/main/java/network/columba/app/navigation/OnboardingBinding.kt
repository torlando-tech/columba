package network.columba.app.navigation

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import kotlinx.coroutines.flow.receiveAsFlow
import network.columba.app.R
import network.columba.app.Screen
import network.columba.app.ui.components.ScrollableAlertDialog
import network.columba.app.ui.screens.onboarding.OnboardingInterfaceType
import network.columba.app.ui.screens.onboarding.OnboardingPagerScreen
import network.columba.app.ui.screens.settings.dialogs.IdentityQrCodeDialog
import network.columba.app.util.getBlePermissions
import network.columba.app.viewmodel.IdentityUiState
import network.columba.app.viewmodel.IdentityViewModel
import network.columba.app.viewmodel.OnboardingViewModel

/**
 * :app-resident binding for the Welcome (onboarding) destination: collects
 * [OnboardingViewModel] state and the identity QR data and wires
 * [OnboardingPagerScreen]'s full seam, including the identity-QR and
 * notification-privacy chooser slots, exposing one bundled call.
 */
@Composable
internal fun OnboardingBinding(navController: NavHostController) {
    val onboardingViewModel: OnboardingViewModel = hiltViewModel()
    val identityViewModel: IdentityViewModel = hiltViewModel()
    val onboardingState by onboardingViewModel.state.collectAsStateWithLifecycle()
    onboardingViewModel.presentation.Bind()
    val identityUiState by identityViewModel.uiState.collectAsStateWithLifecycle()
    val readyIdentity = identityUiState as? IdentityUiState.Ready
    val identityHash = readyIdentity?.identityHash
    val destinationHash = readyIdentity?.destinationHash
    val qrCodeData = readyIdentity?.qrCodeData
    val context = LocalContext.current
    val handleOnboardingComplete = { navigateToRNodeWizard: Boolean ->
        navController.navigate(Screen.Chats.route) {
            popUpTo(Screen.Welcome.route) { inclusive = true }
        }
        // Navigate to RNode wizard if LoRa Radio was selected
        if (navigateToRNodeWizard) {
            navController.navigate("rnode_wizard")
        }
    }
    LaunchedEffect(onboardingViewModel, navController) {
        onboardingViewModel.completed.receiveAsFlow().collect { handleOnboardingComplete(it) }
    }
    val blePermissionsLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions(),
        ) { permissions ->
            val allGranted = permissions.values.all { it }
            val anyDenied = permissions.values.any { !it }
            onboardingViewModel.onBlePermissionsResult(allGranted, anyDenied)
            // Toggle BLE on only if all permissions were granted
            if (allGranted) {
                onboardingViewModel.toggleInterface(OnboardingInterfaceType.BLE)
            }
        }
    val skip = {
        onboardingViewModel.skipOnboarding { onboardingViewModel.completed.trySend(false) }
    }
    if (!onboardingState.verificationPending) {
        if (onboardingState.isSaving) {
            ScrollableAlertDialog(
                onDismissRequest = {},
                icon = { CircularProgressIndicator() },
                title = { Text(stringResource(R.string.onboarding_skip_starting)) },
                confirmButton = {},
            )
        } else {
            onboardingState.error?.let { error ->
                ScrollableAlertDialog(
                    onDismissRequest = onboardingViewModel::dismissSkipError,
                    text = { Text(error.resolve(context)) },
                    confirmButton = {
                        TextButton(onClick = skip) { Text(stringResource(R.string.onboarding_skip_retry)) }
                    },
                    dismissButton = {
                        TextButton(onClick = onboardingViewModel::dismissSkipError) { Text(stringResource(R.string.cancel)) }
                    },
                )
            }
        }
    }
    OnboardingPagerScreen(
        currentPage = onboardingState.currentPage,
        isLoading = onboardingState.isLoading,
        isSaving = onboardingState.isSaving,
        checkingEndpoint = onboardingState.checkingEndpoint,
        connectionPrompt = onboardingState.connectionPrompt,
        onConnectionChoice = onboardingViewModel::answerConnectionPrompt,
        tcpEndpoint = onboardingState.tcpEndpoint,
        interfacesReadOnly = onboardingState.interfacesReadOnly,
        verification = onboardingState.verification,
        onConfigureRNode = {
            onboardingViewModel.editConnections()
            navController.navigate("rnode_wizard?fromOnboarding=true")
        },
        onConfigureTcp = {
            onboardingViewModel.editConnections()
            val interfaceId = onboardingState.tcpInterfaceId
            val route =
                if (interfaceId == null) {
                    "tcp_client_wizard?fromOnboarding=true"
                } else {
                    "tcp_client_wizard?interfaceId=$interfaceId&fromOnboarding=true"
                }
            navController.navigate(route)
        },
        onRetryVerification = onboardingViewModel::retryConnectionVerification,
        onEditConnections = onboardingViewModel::editConnections,
        onAnnounce = onboardingViewModel::announceNow,
        displayName = onboardingState.displayName,
        selectedInterfaces = onboardingState.selectedInterfaces,
        blePermissionsGranted = onboardingState.blePermissionsGranted,
        blePermissionsDenied = onboardingState.blePermissionsDenied,
        notificationsGranted = onboardingState.notificationsGranted,
        batteryOptimizationExempt = onboardingState.batteryOptimizationExempt,
        identityHash = identityHash,
        destinationHash = destinationHash,
        qrCodeData = qrCodeData,
        identityQrDialog = { onDismiss ->
            val anonymousPeer = stringResource(R.string.onboarding_anonymous_peer)
            IdentityQrCodeDialog(
                displayName = onboardingState.displayName.ifEmpty { anonymousPeer },
                identityHash = identityHash,
                destinationHash = destinationHash,
                qrCodeData = qrCodeData,
                isLoading = identityUiState is IdentityUiState.Loading,
                error = (identityUiState as? IdentityUiState.Error)?.message,
                onRetry = identityViewModel::retry,
                onDismiss = onDismiss,
                onShareClick = {
                    val shareText =
                        context.getString(
                            R.string.onboarding_complete_share_text,
                            onboardingState.displayName.ifEmpty { anonymousPeer },
                            qrCodeData,
                        )
                    val sendIntent =
                        Intent().apply {
                            action = Intent.ACTION_SEND
                            putExtra(Intent.EXTRA_TEXT, shareText)
                            type = "text/plain"
                        }
                    context.startActivity(
                        Intent.createChooser(
                            sendIntent,
                            context.getString(R.string.onboarding_complete_share_chooser),
                        ),
                    )
                },
            )
        },
        onSkip = skip,
        onCheckInitialBatteryState = {
            onboardingViewModel.checkBatteryOptimizationStatus(context)
        },
        onRefreshPermissionState = {
            onboardingViewModel.checkBatteryOptimizationStatus(context)
            onboardingViewModel.checkNotificationPermissionStatus(context)
            onboardingViewModel.checkBlePermissionsStatus(context)
            onboardingViewModel.refreshInterfaceChoices()
        },
        onCurrentPageChange = { page ->
            onboardingViewModel.setCurrentPage(page)
        },
        onDisplayNameChange = onboardingViewModel::updateDisplayName,
        onInterfaceToggle = onboardingViewModel::toggleInterface,
        onRequestBlePermissions = {
            blePermissionsLauncher.launch(getBlePermissions())
        },
        onStartMessaging = {
            onboardingViewModel.completeOnboarding { }
        },
        onOnboardingComplete = {
            onboardingViewModel.finishOnboarding {
                handleOnboardingComplete(false)
            }
        },
        onImportData = {
            navController.navigate("migration")
        },
    )
}
