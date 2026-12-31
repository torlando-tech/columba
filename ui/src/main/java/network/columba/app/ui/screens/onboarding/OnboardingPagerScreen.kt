package network.columba.app.ui.screens.onboarding

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import network.columba.app.ui.R
import network.columba.app.ui.components.BlePermissionBottomSheet
import network.columba.app.ui.components.ScrollableAlertDialog
import network.columba.app.ui.screens.onboarding.pages.CompletePage
import network.columba.app.ui.screens.onboarding.pages.ConnectivityPage
import network.columba.app.ui.screens.onboarding.pages.CrashReportingPage
import network.columba.app.ui.screens.onboarding.pages.IdentityPage
import network.columba.app.ui.screens.onboarding.pages.PermissionsPage
import network.columba.app.ui.screens.onboarding.pages.WelcomePage

/**
 * Main onboarding screen with horizontal pager for multi-step setup.
 * Guides users through identity setup, connectivity options, and permissions.
 *
 * The screen takes state + callbacks only: its ViewModels ([OnboardingViewModel],
 * [network.columba.app.viewmodel.DebugViewModel]) stay in `:app` and are wired at the
 * navigation call site. The crash-reporting opt-in page is present only when
 * [crashReportingAvailable] is set — `BuildConfig.CRASH_REPORTING_AVAILABLE` is read by
 * the caller, never here.
 *
 * @param onOnboardingComplete Callback when onboarding finishes. Parameter indicates whether to
 *                             navigate to RNode wizard (true if LoRa Radio was selected).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingPagerScreen(
    onOnboardingComplete: (navigateToRNodeWizard: Boolean) -> Unit,
    onImportData: () -> Unit,
    crashReportingAvailable: Boolean,
    currentPage: Int,
    isLoading: Boolean,
    isSaving: Boolean,
    displayName: String,
    selectedInterfaces: Set<OnboardingInterfaceType>,
    blePermissionsGranted: Boolean,
    blePermissionsDenied: Boolean,
    notificationsGranted: Boolean,
    batteryOptimizationExempt: Boolean,
    crashReportingEnabled: Boolean,
    identityHash: String?,
    destinationHash: String?,
    qrCodeData: String?,
    identityQrDialog: @Composable (onDismiss: () -> Unit) -> Unit,
    notificationPrivacyChooser: @Composable () -> Unit,
    onSkip: () -> Unit,
    onCheckInitialBatteryState: () -> Unit,
    onRefreshPermissionState: () -> Unit,
    onCurrentPageChange: (Int) -> Unit,
    onDisplayNameChange: (String) -> Unit,
    onInterfaceToggle: (OnboardingInterfaceType) -> Unit,
    onRequestBlePermissions: () -> Unit,
    onNotificationPermissionResult: (Boolean) -> Unit,
    onEnableBatteryOptimization: () -> Unit,
    onCrashReportingToggle: (Boolean) -> Unit,
    onStartMessaging: (hasLoRaSelected: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    checkingEndpoint: String? = null,
    connectionPrompt: ConnectionPrompt? = null,
    onConnectionChoice: (Boolean) -> Unit = {},
    tcpEndpoint: String? = null,
    interfacesReadOnly: Boolean = false,
    verification: OnboardingVerificationStatus? = null,
    onConfigureRNode: () -> Unit = {},
    onConfigureTcp: () -> Unit = {},
    onRetryVerification: () -> Unit = {},
    onEditConnections: () -> Unit = {},
    onAnnounce: () -> Unit = {},
) {
    connectionPrompt?.let { ConnectionDialog(it, onConnectionChoice) }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var showBlePermissionSheet by remember { mutableStateOf(false) }
    val blePermissionSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Ordered pages for this flavor. The crash-reporting opt-in page is only present when
    // crash reporting is available (sentry flavor). Navigation below is relative
    // (page + 1 / page - 1) so a missing page never breaks indices.
    val pages = remember(crashReportingAvailable) { onboardingPages(crashReportingAvailable) }
    val pagerState =
        rememberPagerState(
            initialPage = currentPage.coerceIn(0, pages.lastIndex),
            pageCount = { pages.size },
        )

    // Notification permission launcher (Android 13+)
    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            onNotificationPermissionResult(granted)
        }

    // Check initial battery status
    LaunchedEffect(Unit) {
        onCheckInitialBatteryState()
    }

    // Refresh permission state on every ON_RESUME so cards reflect grants made
    // via the system Settings UI (e.g. battery optimization exemption, which
    // launches a Settings activity with no result callback into the app).
    DisposableEffect(lifecycleOwner, context) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    onRefreshPermissionState()
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Sync pager state with the caller's current page
    LaunchedEffect(currentPage) {
        if (pagerState.currentPage != currentPage) {
            pagerState.animateScrollToPage(currentPage)
        }
    }

    // Report pager page changes to the caller
    LaunchedEffect(pagerState.currentPage) {
        onCurrentPageChange(pagerState.currentPage)
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        if (isLoading) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.statusBars),
            ) {
                // Top bar with Skip button
                TopBar(
                    currentPage = pagerState.currentPage,
                    pageCount = pages.size,
                    onSkip = onSkip,
                    enabled = !isSaving,
                )

                // Main pager content
                // Note: Navigation controlled by buttons, not user swipes
                HorizontalPager(
                    state = pagerState,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    userScrollEnabled = false,
                ) { page ->
                    // Relative navigation: pages are in fixed order, so the next/previous
                    // page is always page +/- 1 regardless of which pages this flavor includes.
                    val goNext = { scope.launch { pagerState.animateScrollToPage(page + 1) } }
                    val goBack = { scope.launch { pagerState.animateScrollToPage(page - 1) } }
                    when (pages[page]) {
                        OnboardingPage.WELCOME ->
                            WelcomePage(
                                onGetStarted = { goNext() },
                                onRestoreFromBackup = onImportData,
                            )
                        OnboardingPage.IDENTITY ->
                            IdentityPage(
                                displayName = displayName,
                                onDisplayNameChange = onDisplayNameChange,
                                onBack = { goBack() },
                                onContinue = { goNext() },
                            )
                        OnboardingPage.CONNECTIVITY ->
                            ConnectivityPage(
                                selectedInterfaces = selectedInterfaces,
                                onInterfaceToggle = { interfaceType ->
                                    if (interfaceType == OnboardingInterfaceType.BLE &&
                                        !selectedInterfaces.contains(OnboardingInterfaceType.BLE)
                                    ) {
                                        // Request BLE permissions after the disclosure. On Android 11
                                        // and older this also explains the Location permission
                                        // required to scan for Bluetooth devices.
                                        showBlePermissionSheet = true
                                    } else {
                                        // For other interfaces or disabling BLE, toggle immediately
                                        onInterfaceToggle(interfaceType)
                                    }
                                },
                                blePermissionsGranted = blePermissionsGranted,
                                blePermissionsDenied = blePermissionsDenied,
                                onBack = { goBack() },
                                onContinue = { goNext() },
                                tcpEndpoint = tcpEndpoint,
                                interfacesReadOnly = interfacesReadOnly,
                                isSaving = isSaving,
                                onConfigureRNode = onConfigureRNode,
                                onConfigureTcp = onConfigureTcp,
                            )
                        OnboardingPage.PERMISSIONS ->
                            PermissionsPage(
                                notificationsGranted = notificationsGranted,
                                batteryOptimizationExempt = batteryOptimizationExempt,
                                onEnableNotifications = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notificationPermissionLauncher.launch(
                                            Manifest.permission.POST_NOTIFICATIONS,
                                        )
                                    } else {
                                        // Pre-Android 13, notifications are enabled by default
                                        onNotificationPermissionResult(true)
                                    }
                                },
                                onEnableBatteryOptimization = onEnableBatteryOptimization,
                                notificationPrivacyChooser = notificationPrivacyChooser,
                                onBack = { goBack() },
                                onContinue = { goNext() },
                            )
                        OnboardingPage.CRASH_REPORTING ->
                            CrashReportingPage(
                                crashReportingEnabled = crashReportingEnabled,
                                onCrashReportingToggle = onCrashReportingToggle,
                                onBack = { goBack() },
                                onContinue = { goNext() },
                            )
                        OnboardingPage.COMPLETE ->
                            CompletePage(
                                displayName = displayName,
                                selectedInterfaces = selectedInterfaces,
                                notificationsEnabled = notificationsGranted,
                                batteryOptimizationExempt = batteryOptimizationExempt,
                                isSaving = isSaving,
                                checkingEndpoint = checkingEndpoint,
                                verification = verification,
                                onStartMessaging = {
                                    onStartMessaging(selectedInterfaces.contains(OnboardingInterfaceType.RNODE))
                                },
                                onFinishOnboarding = {
                                    onOnboardingComplete(selectedInterfaces.contains(OnboardingInterfaceType.RNODE))
                                },
                                onEditConnections = {
                                    onEditConnections()
                                    scope.launch {
                                        pagerState.animateScrollToPage(pages.indexOf(OnboardingPage.CONNECTIVITY))
                                    }
                                },
                                onRetryVerification = onRetryVerification,
                                onAnnounce = onAnnounce,
                                identityHash = identityHash,
                                destinationHash = destinationHash,
                                qrCodeData = qrCodeData,
                                identityQrDialog = identityQrDialog,
                            )
                    }
                }

                // Page indicators
                PageIndicator(
                    pageCount = pages.size,
                    currentPage = pagerState.currentPage,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 24.dp)
                            .windowInsetsPadding(WindowInsets.navigationBars),
                )
            }
        }
    }

    if (showBlePermissionSheet) {
        BlePermissionBottomSheet(
            onDismiss = { showBlePermissionSheet = false },
            onRequestPermissions = {
                showBlePermissionSheet = false
                onRequestBlePermissions()
            },
            sheetState = blePermissionSheetState,
        )
    }
}

@Composable
private fun TopBar(
    currentPage: Int,
    pageCount: Int,
    onSkip: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
    ) {
        // Skip button (not shown on last page)
        if (currentPage < pageCount - 1) {
            TextButton(
                onClick = onSkip,
                enabled = enabled,
                modifier = Modifier.align(Alignment.CenterEnd),
            ) {
                Text(
                    text = stringResource(R.string.onboarding_skip),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PageIndicator(
    pageCount: Int,
    currentPage: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(pageCount) { index ->
            val isSelected = index == currentPage
            val color by animateColorAsState(
                targetValue =
                    if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                    },
                label = "pageIndicatorColor",
            )

            Box(
                modifier =
                    Modifier
                        .padding(horizontal = 4.dp)
                        .size(if (isSelected) 10.dp else 8.dp)
                        .clip(CircleShape)
                        .background(color),
            )
        }
    }
}

@Composable
internal fun ConnectionDialog(
    prompt: ConnectionPrompt,
    answer: (Boolean) -> Unit,
) {
    val next = prompt.alternative
    ScrollableAlertDialog(
        onDismissRequest = { answer(false) },
        title = {
            Text(stringResource(if (prompt.endpoint == null) R.string.onboarding_apply_warning else R.string.onboarding_tcp_unconfirmed))
        },
        text = {
            Text(
                when {
                    prompt.endpoint == null -> stringResource(R.string.onboarding_apply_warning_detail)
                    next == null -> stringResource(R.string.onboarding_tcp_continue, prompt.endpoint)
                    else -> stringResource(R.string.onboarding_tcp_offer, prompt.endpoint, next)
                },
            )
        },
        confirmButton = {
            TextButton(onClick = { answer(next != null) }) {
                Text(stringResource(if (next == null) R.string.onboarding_continue else R.string.onboarding_try_next))
            }
        },
        dismissButton = {
            if (next != null) {
                TextButton(onClick = { answer(false) }) { Text(stringResource(R.string.onboarding_continue)) }
            }
        },
    )
}
