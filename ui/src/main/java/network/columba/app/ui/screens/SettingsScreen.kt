package network.columba.app.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.PermissionChecker
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import network.columba.app.ui.R
import network.columba.app.ui.components.BackgroundLocationPermissionBottomSheet
import network.columba.app.ui.components.LocationPermissionBottomSheet
import network.columba.app.ui.components.NotificationPrivacyChooser
import network.columba.app.ui.components.ServiceRestartBanner
import network.columba.app.ui.components.findActivity
import network.columba.app.ui.components.openAppSettings
import network.columba.app.ui.screens.settings.cards.AboutCard
import network.columba.app.util.GITHUB_NEW_ISSUE_URL
import network.columba.app.util.safeOpenUrl
import network.columba.app.ui.screens.settings.cards.AdvancedCard
import network.columba.app.ui.screens.settings.cards.AutoAnnounceCard
import network.columba.app.ui.screens.settings.cards.BatteryOptimizationCard
import network.columba.app.ui.screens.settings.cards.VoiceCallPermissionsCardBinding
import network.columba.app.ui.screens.settings.cards.BottomNavigationCard
import network.columba.app.ui.screens.settings.cards.DataMigrationCard
import network.columba.app.ui.screens.settings.cards.IdentityCard
import network.columba.app.ui.screens.settings.cards.ImageCompressionCard
import network.columba.app.ui.screens.settings.cards.LocationSharingCard
import network.columba.app.ui.screens.settings.cards.MapSourcesCard
import network.columba.app.ui.screens.settings.cards.MessageDeliveryRetrievalCard
import network.columba.app.ui.screens.settings.cards.NetworkCard
import network.columba.app.ui.screens.settings.cards.NotificationSettingsCard
import network.columba.app.ui.screens.settings.cards.PrivacyCard
import network.columba.app.ui.screens.settings.cards.RNodeFlasherCard
import network.columba.app.ui.screens.settings.cards.ShareColumbaCard
import network.columba.app.ui.screens.settings.cards.SharedInstanceBannerCard
import network.columba.app.ui.screens.settings.cards.ThemeSelectionCard
import network.columba.app.ui.screens.settings.cards.shouldShowSharedInstanceBanner
import network.columba.app.ui.screens.settings.dialogs.CrashReportDialog
import network.columba.app.ui.screens.settings.dialogs.IdentityQrCodeDialog
import network.columba.app.ui.util.LifecycleGuard
import network.columba.app.util.CrashReport
import network.columba.app.util.SystemInfo
import network.columba.app.util.formatForClipboard
import network.columba.app.util.LocationPermissionManager
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.navigation.NavTab
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.ui.model.ImageCompressionPreset
import network.columba.app.ui.theme.AppTheme
import network.columba.app.ui.theme.ThemeMode
import network.columba.app.viewmodel.SettingsCardId
import network.columba.app.viewmodel.SettingsState
import network.columba.app.viewmodel.UiMessage
import network.columba.app.viewmodel.SharedInstanceAccessEvent
import network.columba.app.viewmodel.messageResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: SettingsState,
    systemInfo: SystemInfo,
    threadsEnabled: Boolean,
    appLockEnabled: Boolean,
    appLockRelockIntervalMinutes: Int,
    blockedPeerCount: Int,
    qrCodeData: String?,
    /** True while the identity QR load waits for the stack (dialog open, data not ready). */
    identityIsLoading: Boolean = false,
    /** Identity QR load failure; null when healthy. */
    identityError: UiMessage? = null,
    /** Re-runs the identity load (dialog Retry button). */
    onRetryIdentity: () -> Unit = {},
    pendingCrashReport: CrashReport?,
    onGenerateBugReport: suspend (SystemInfo, CrashReport?) -> String,
    onClearPendingCrashReport: () -> Unit,
    telemetryCollectorMessages: SharedFlow<UiMessage>,
    sharedInstanceAccessEvents: SharedFlow<SharedInstanceAccessEvent>,
    identityShareTextProvider: (String) -> String?,
    crashReportingAvailable: Boolean,
    copyrightYear: String,
    /** Device-credential check for the app-lock enable gate (:app owns BiometricManager). */
    onCanAuthenticateWithCredential: () -> Boolean,
    onSetBlockUnknownSenders: (Boolean) -> Unit,
    onSetAllowCallsFromContactsOnly: (Boolean) -> Unit,
    onSetNotificationPrivacyLevel: (NotificationPrivacyLevel) -> Deferred<Boolean>,
    onSetAppLockEnabled: (Boolean) -> Unit,
    onSetAppLockRelockInterval: (Int) -> Unit,
    onSetNotificationsEnabled: (Boolean) -> Unit,
    onSetNotificationReceivedMessage: (Boolean) -> Unit,
    onSetNotificationReceivedMessageFavorite: (Boolean) -> Unit,
    onSetNotificationHeardAnnounce: (Boolean) -> Unit,
    onSetNotificationAnnounceDirectOnly: (Boolean) -> Unit,
    onSetNotificationAnnounceExcludeTcp: (Boolean) -> Unit,
    onSetNotificationBleConnected: (Boolean) -> Unit,
    onSetNotificationBleDisconnected: (Boolean) -> Unit,
    onMarkNotificationPermissionRequested: () -> Unit,
    onSetAllowVoiceCalls: (Boolean) -> Unit,
    onToggleAutoAnnounce: (Boolean) -> Unit,
    onSetAnnounceInterval: (Int) -> Unit,
    onTriggerManualAnnounce: () -> Unit,
    onSetLocationSharingEnabled: (Boolean) -> Unit,
    onStopSharingWith: (String) -> Unit,
    onStopAllSharing: () -> Unit,
    onSetDefaultSharingDuration: (String) -> Unit,
    onSetLocationPrecisionRadius: (Int) -> Unit,
    onSetTelemetryCollectorEnabled: (Boolean) -> Unit,
    onSetTelemetryCollectorAddress: (String?) -> Unit,
    onSetTelemetrySendInterval: (Int) -> Unit,
    onSendTelemetryNow: () -> Unit,
    onSetTelemetryRequestEnabled: (Boolean) -> Unit,
    onSetTelemetryRequestInterval: (Int) -> Unit,
    onRequestTelemetryNow: () -> Unit,
    onSetTelemetryHostModeEnabled: (Boolean) -> Unit,
    onSetTelemetryAllowedRequesters: (Set<String>) -> Unit,
    onSetMapSourceHttpEnabled: (Boolean) -> Unit,
    onSetMapSourceRmspEnabled: (Boolean) -> Unit,
    onSetMapMarkerDeclutterEnabled: (Boolean) -> Unit,
    onSetDefaultDeliveryMethod: (String) -> Unit,
    onSetTryPropagationOnFail: (Boolean) -> Unit,
    onSetAutoSelectPropagationNode: (Boolean) -> Unit,
    onAddManualPropagationNode: (String, String?) -> Unit,
    onSetAutoRetrieveEnabled: (Boolean) -> Unit,
    onSetRetrievalIntervalSeconds: (Int) -> Unit,
    onSyncNow: () -> Unit,
    onSetIncomingMessageSizeLimit: (Int) -> Unit,
    onSetSortMessagesBySentTime: (Boolean) -> Unit,
    onSetImageCompressionPreset: (ImageCompressionPreset) -> Unit,
    onSetBottomNavTabs: (List<NavTab>) -> Unit,
    onSetTheme: (AppTheme) -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetBatteryProfile: (BatteryProfile) -> Unit,
    onSetTransportNodeEnabled: (Boolean) -> Unit,
    onSetShareInstanceHostingEnabled: (Boolean) -> Unit,
    onRestartReticulum: () -> Unit,
    onSetCrashReportingEnabled: (Boolean) -> Unit,
    onSetThreadsEnabled: (Boolean) -> Unit,
    onSetAnnounceFilterEnabled: (Boolean) -> Unit,
    onSetAutoStartOnBoot: (Boolean) -> Unit,
    onCheckForUpdates: () -> Unit,
    onSetIncludePrereleaseUpdates: (Boolean) -> Unit,
    onToggleCardExpanded: (SettingsCardId, Boolean) -> Unit,
    onToggleQrDialog: (Boolean) -> Unit,
    onToggleSharedInstanceBannerExpanded: (Boolean) -> Unit,
    onSaveRpcKey: (String?) -> Unit,
    onTogglePreferOwnInstance: (Boolean) -> Unit,
    onCopySharedInstanceAccessConfig: () -> Unit,
    onSwitchToSharedInstance: () -> Unit,
    onDismissSharedInstanceAvailable: () -> Unit,
    onNavigateToInterfaces: () -> Unit = {},
    onNavigateToBleConnections: () -> Unit = {},
    onNavigateToIdentity: () -> Unit = {},
    onNavigateToNetworkStatus: () -> Unit = {},
    onNavigateToIdentityManager: () -> Unit = {},
    onNavigateToCustomThemes: () -> Unit = {},
    onNavigateToPropagationNodes: () -> Unit = {},
    onNavigateToMigration: () -> Unit = {},
    onNavigateToAnnounces: (filterType: String?) -> Unit = {},
    onNavigateToFlasher: () -> Unit = {},
    onNavigateToPyxisUpdater: () -> Unit = {},
    onNavigateToApkSharing: () -> Unit = {},
    onNavigateToBlockedUsers: () -> Unit = {},
    onNavigateToAnnounceFilter: () -> Unit = {},
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val showCrashDialog = pendingCrashReport != null

    // Location permission state (for indicator in LocationSharingCard)
    var hasForegroundPermission by remember {
        mutableStateOf(LocationPermissionManager.hasPermission(context))
    }
    var hasBackgroundPermission by remember {
        mutableStateOf(LocationPermissionManager.hasBackgroundLocationPermission(context))
    }

    // Notification permission state (Android 13+). Enabling notifications without
    // POST_NOTIFICATIONS silently produces nothing, so the notifications toggle
    // routes through the permission request and this is re-read on resume (TOR-31).
    var hasNotificationPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PermissionChecker.PERMISSION_GRANTED,
        )
    }
    var notificationPermissionRequested by remember { mutableStateOf(false) }
    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission(),
        ) { granted ->
            hasNotificationPermission = granted
            notificationPermissionRequested = true
            onMarkNotificationPermissionRequested()
            if (granted) {
                // Persist enabled=true only once the permission is actually held.
                onSetNotificationsEnabled(true)
            } else {
                // Never leave enabled=true persisted without the permission, and record
                // the refusal so a later tap on the card's warning routes to system
                // settings instead of a dialog Android will no longer show.
                if (state.notificationsEnabled) {
                    onSetNotificationsEnabled(false)
                }
            }
        }
    var showAlertDisclosure by remember { mutableStateOf(false) }
    if (showAlertDisclosure) {
        var choice by remember { mutableStateOf(state.notificationPrivacyLevel) }
        var pending by remember { mutableStateOf<Deferred<Boolean>?>(null) }
        var failed by remember { mutableStateOf(false) }

        // Closing the dialog drops the permission request. The ViewModel still finishes the save.
        LaunchedEffect(pending) {
            val save = pending ?: return@LaunchedEffect
            val saved = save.await()
            if (!showAlertDisclosure) return@LaunchedEffect
            pending = null
            if (saved) {
                showAlertDisclosure = false
                if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.RESUMED) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            } else {
                failed = true
            }
        }
        network.columba.app.ui.components.ScrollableAlertDialog(
            onDismissRequest = { showAlertDisclosure = false },
            title = { Text(stringResource(R.string.message_privacy_title)) },
            text = {
                Text(stringResource(R.string.chat_alerts_body))
                NotificationPrivacyChooser(
                    selected = choice,
                    onSelect = { choice = it },
                    enabled = pending == null,
                )
                if (failed) Text(stringResource(R.string.chat_alerts_failed), color = MaterialTheme.colorScheme.error)
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    enabled = pending == null,
                    onClick = {
                        if (pending == null) {
                            failed = false
                            pending = onSetNotificationPrivacyLevel(choice)
                        }
                    },
                ) { Text(stringResource(R.string.chat_alerts_confirm)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { showAlertDisclosure = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
    val notificationPermissionDeniedForever =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasNotificationPermission &&
            (notificationPermissionRequested || state.hasRequestedNotificationPermission) &&
            !ActivityCompat.shouldShowRequestPermissionRationale(
                context.findActivity(),
                Manifest.permission.POST_NOTIFICATIONS,
            )
    // Saved state outruns the runtime permission: notifications are enabled but Android
    // will not deliver them. Surface the persistent, actionable warning in the card body.
    val notificationsBlockedByPermission =
        state.notificationsEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasNotificationPermission

    // Location permission state for telemetry collector
    var showTelemetryPermissionSheet by remember { mutableStateOf(false) }
    var showBackgroundLocationSheet by remember { mutableStateOf(false) }
    val telemetryPermissionSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val backgroundLocationSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // Track what action to take after permission is granted
    var pendingTelemetryAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    // Background permission launcher must be declared first (referenced by foreground launcher)
    val telemetryBackgroundPermissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission(),
        ) { granted ->
            hasBackgroundPermission = granted
            if (granted) {
                pendingTelemetryAction?.invoke()
            }
            pendingTelemetryAction = null
        }

    // Permission launcher for telemetry collector (foreground location)
    val telemetryPermissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions(),
        ) { permissions ->
            val granted = permissions.values.any { it }
            if (granted) {
                hasForegroundPermission = true
                // Foreground granted; check if background is also needed
                if (LocationPermissionManager.hasTelemetryBackgroundPermission(context)) {
                    pendingTelemetryAction?.invoke()
                    pendingTelemetryAction = null
                } else {
                    // Show the background disclosure before requesting background.
                    showBackgroundLocationSheet = true
                    // pendingTelemetryAction is preserved for the background launcher
                }
            } else {
                pendingTelemetryAction = null
            }
        }

    // Refresh background permission state on lifecycle resume (e.g. returning from system settings)
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    hasForegroundPermission = LocationPermissionManager.hasPermission(context)
                    hasBackgroundPermission = LocationPermissionManager.hasBackgroundLocationPermission(context)
                    hasNotificationPermission =
                        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.POST_NOTIFICATIONS,
                            ) == PermissionChecker.PERMISSION_GRANTED
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Observe master-gate refusals from TelemetryCollectorManager and
    // surface as a Snackbar. The "Share with group" toggle is also
    // preemptively disabled in the card UI when master is off; this is
    // belt-and-suspenders for any other path that hits the gate.
    LaunchedEffect(Unit) {
        telemetryCollectorMessages.collect { message ->
            snackbarHostState.showSnackbar(message.resolve(context))
        }
    }

    LaunchedEffect(Unit) {
        sharedInstanceAccessEvents.collect { event ->
            when (event) {
                is SharedInstanceAccessEvent.Copy -> {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = ClipData.newPlainText(context.getString(R.string.settings_shared_instance_clip_label), event.configuration)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        clip.description.extras = PersistableBundle().apply {
                            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                        }
                    }
                    clipboard.setPrimaryClip(clip)
                    snackbarHostState.showSnackbar(
                        message = context.getString(R.string.settings_access_config_copied),
                        duration = SnackbarDuration.Short,
                    )
                }
                SharedInstanceAccessEvent.Unavailable -> snackbarHostState.showSnackbar(
                    message = context.getString(R.string.settings_host_config_unavailable),
                    duration = SnackbarDuration.Short,
                )
            }
        }
    }

    // Show Snackbar when shared instance becomes available (ephemeral notification)
    LaunchedEffect(state.sharedInstanceAvailable) {
        if (state.sharedInstanceAvailable && !state.preferOwnInstance) {
            val result =
                snackbarHostState.showSnackbar(
                    message = context.getString(R.string.settings_shared_instance_available),
                    actionLabel = context.getString(R.string.settings_switch),
                    duration = SnackbarDuration.Indefinite,
                )
            when (result) {
                SnackbarResult.ActionPerformed -> onSwitchToSharedInstance()
                SnackbarResult.Dismissed -> onDismissSharedInstanceAvailable()
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
            )
        },
    ) { paddingValues ->
        if (state.isLoading) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .consumeWindowInsets(paddingValues)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val showSharedInstanceBanner =
                    shouldShowSharedInstanceBanner(
                        isSharedInstance = state.isSharedInstance,
                        sharedInstanceOnline = state.sharedInstanceOnline,
                        wasUsingSharedInstance = state.wasUsingSharedInstance,
                        isRestarting = state.isRestarting,
                        isHostingSharedInstance = state.isHostingSharedInstance,
                        isHostingShareInstanceConflict = state.isHostingShareInstanceConflict,
                    )
                if (showSharedInstanceBanner) {
                    SharedInstanceBannerCard(
                        isExpanded = state.isSharedInstanceBannerExpanded,
                        isUsingSharedInstance = state.isSharedInstance,
                        rpcKey = state.rpcKey,
                        wasUsingSharedInstance = state.wasUsingSharedInstance,
                        sharedInstanceOnline = state.sharedInstanceOnline,
                        isHostingSharedInstance = state.isHostingSharedInstance,
                        isHostingShareInstanceConflict = state.isHostingShareInstanceConflict,
                        onExpandToggle = { onToggleSharedInstanceBannerExpanded(it) },
                        onTogglePreferOwnInstance = { onTogglePreferOwnInstance(it) },
                        onRpcKeyChange = { onSaveRpcKey(it) },
                        onCopyAccessConfiguration = { onCopySharedInstanceAccessConfig() },
                    )
                }

                if (state.isRestarting) {
                    ServiceRestartBanner()
                }

                NetworkCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.NETWORK.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.NETWORK, it) },
                    onViewStatus = onNavigateToNetworkStatus,
                    onManageInterfaces = onNavigateToInterfaces,
                    onBleConnections = onNavigateToBleConnections,
                    isSharedInstance = state.isSharedInstance,
                    sharedInstanceOnline = state.sharedInstanceOnline,
                )

                IdentityCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.IDENTITY.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.IDENTITY, it) },
                    onViewIdentity = onNavigateToIdentity,
                    onManageIdentities = onNavigateToIdentityManager,
                )

                PrivacyCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.PRIVACY.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.PRIVACY, it) },
                    blockUnknownSenders = state.blockUnknownSenders,
                    onBlockUnknownSendersChange = { onSetBlockUnknownSenders(it) },
                    allowCallsFromContactsOnly = state.allowCallsFromContactsOnly,
                    onAllowCallsFromContactsOnlyChange = { onSetAllowCallsFromContactsOnly(it) },
                    blockedPeerCount = blockedPeerCount,
                    onNavigateToBlockedUsers = onNavigateToBlockedUsers,
                    notificationPrivacyLevel = state.notificationPrivacyLevel,
                    onNotificationPrivacyLevelChange = { level ->
                        onSetNotificationPrivacyLevel(level)
                    },
                    appLockEnabled = appLockEnabled,
                    onAppLockToggle = { enable ->
                        if (!enable) {
                            onSetAppLockEnabled(false)
                        } else {
                            // Refuse to enable without a usable screen lock — the
                            // lock screen's only non-password unlock path is the
                            // device credential prompt (the :app caller owns the
                            // BiometricManager check).
                            if (onCanAuthenticateWithCredential()) {
                                onSetAppLockEnabled(true)
                            } else {
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar(
                                        context.getString(R.string.app_lock_no_credential),
                                    )
                                }
                            }
                        }
                    },
                    appLockRelockIntervalMinutes = appLockRelockIntervalMinutes,
                    onAppLockRelockIntervalChange = { onSetAppLockRelockInterval(it) },
                )

                NotificationSettingsCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.NOTIFICATIONS.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.NOTIFICATIONS, it) },
                    notificationsEnabled = state.notificationsEnabled,
                    onNotificationsEnabledChange = { enabled ->
                        // Enabling without POST_NOTIFICATIONS would silently produce
                        // nothing, so route the toggle through the permission request
                        // (TOR-31). On denial the refusal is recorded and the setting
                        // stays off; enabled=true persists only after a grant.
                        if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
                            if (notificationPermissionDeniedForever) {
                                // Android no longer shows the dialog; settings is
                                // the only remaining way to grant it.
                                openAppSettings(context)
                            } else {
                                showAlertDisclosure = true
                            }
                        } else {
                            onSetNotificationsEnabled(enabled)
                        }
                    },
                    notificationPermissionBlocked = notificationsBlockedByPermission,
                    notificationPermissionPermanentlyDenied = notificationPermissionDeniedForever,
                    onNotificationPermissionAction = {
                        if (notificationPermissionDeniedForever) {
                            openAppSettings(context)
                        } else {
                            showAlertDisclosure = true
                        }
                    },
                    privacyLevel = state.notificationPrivacyLevel,
                    onPrivacyLevelChange = { level ->
                        onSetNotificationPrivacyLevel(level)
                    },
                    receivedMessage = state.notificationReceivedMessage,
                    onReceivedMessageToggle = onSetNotificationReceivedMessage,
                    receivedMessageFavorite = state.notificationReceivedMessageFavorite,
                    onReceivedMessageFavoriteToggle = onSetNotificationReceivedMessageFavorite,
                    heardAnnounce = state.notificationHeardAnnounce,
                    onHeardAnnounceToggle = onSetNotificationHeardAnnounce,
                    announceDirectOnly = state.notificationAnnounceDirectOnly,
                    onAnnounceDirectOnlyToggle = onSetNotificationAnnounceDirectOnly,
                    announceExcludeTcp = state.notificationAnnounceExcludeTcp,
                    onAnnounceExcludeTcpToggle = onSetNotificationAnnounceExcludeTcp,
                    bleConnected = state.notificationBleConnected,
                    onBleConnectedToggle = onSetNotificationBleConnected,
                    bleDisconnected = state.notificationBleDisconnected,
                    onBleDisconnectedToggle = onSetNotificationBleDisconnected,
                )

                VoiceCallPermissionsCardBinding(
                    isExpanded = state.cardExpansionStates[SettingsCardId.VOICE_CALL_PERMISSIONS.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.VOICE_CALL_PERMISSIONS, it) },
                    allowVoiceCalls = state.allowVoiceCalls,
                    onAllowVoiceCallsChange = { onSetAllowVoiceCalls(it) },
                )

                AutoAnnounceCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.AUTO_ANNOUNCE.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.AUTO_ANNOUNCE, it) },
                    enabled = state.autoAnnounceEnabled,
                    intervalHours = state.autoAnnounceIntervalHours,
                    lastAnnounceTime = state.lastAutoAnnounceTime,
                    nextAnnounceTime = state.nextAutoAnnounceTime,
                    isManualAnnouncing = state.isManualAnnouncing,
                    showManualAnnounceSuccess = state.showManualAnnounceSuccess,
                    manualAnnounceError =
                        state.manualAnnounceError?.let { it.detail ?: stringResource(it.reason.messageResource()) },
                    onToggle = { onToggleAutoAnnounce(it) },
                    onIntervalChange = { onSetAnnounceInterval(it) },
                    onManualAnnounce = { onTriggerManualAnnounce() },
                )

                LocationSharingCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.LOCATION_SHARING.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.LOCATION_SHARING, it) },
                    enabled = state.locationSharingEnabled,
                    onEnabledChange = { onSetLocationSharingEnabled(it) },
                    activeSessions = state.activeSharingSessions,
                    onStopSharing = { onStopSharingWith(it) },
                    onStopAllSharing = { onStopAllSharing() },
                    defaultDuration = state.defaultSharingDuration,
                    onDefaultDurationChange = { onSetDefaultSharingDuration(it) },
                    locationPrecisionRadius = state.locationPrecisionRadius,
                    onLocationPrecisionRadiusChange = { onSetLocationPrecisionRadius(it) },
                    // Telemetry collector props
                    telemetryCollectorEnabled = state.telemetryCollectorEnabled,
                    telemetryCollectorAddress = state.telemetryCollectorAddress,
                    telemetrySendIntervalSeconds = state.telemetrySendIntervalSeconds,
                    lastTelemetrySendTime = state.lastTelemetrySendTime,
                    isSendingTelemetry = state.isSendingTelemetry,
                    onTelemetryEnabledChange = { enabled ->
                        if (enabled) {
                            // Always show the Group Tracker disclosure before enabling.
                            // The confirm action routes to the foreground/background
                            // permission requests only if they are still missing.
                            pendingTelemetryAction = { onSetTelemetryCollectorEnabled(true) }
                            showTelemetryPermissionSheet = true
                        } else {
                            // Disabling doesn't need permission
                            onSetTelemetryCollectorEnabled(false)
                        }
                    },
                    onTelemetryCollectorAddressChange = { onSetTelemetryCollectorAddress(it) },
                    onTelemetrySendIntervalChange = { onSetTelemetrySendInterval(it) },
                    onTelemetrySendNow = {
                        // Check permission before sending
                        if (LocationPermissionManager.hasPermission(context)) {
                            onSendTelemetryNow()
                        } else {
                            pendingTelemetryAction = { onSendTelemetryNow() }
                            showTelemetryPermissionSheet = true
                        }
                    },
                    // Telemetry request props
                    telemetryRequestEnabled = state.telemetryRequestEnabled,
                    telemetryRequestIntervalSeconds = state.telemetryRequestIntervalSeconds,
                    lastTelemetryRequestTime = state.lastTelemetryRequestTime,
                    isRequestingTelemetry = state.isRequestingTelemetry,
                    onTelemetryRequestEnabledChange = { onSetTelemetryRequestEnabled(it) },
                    onTelemetryRequestIntervalChange = { onSetTelemetryRequestInterval(it) },
                    onRequestTelemetryNow = { onRequestTelemetryNow() },
                    // Telemetry host mode props
                    telemetryHostModeEnabled = state.telemetryHostModeEnabled,
                    onTelemetryHostModeEnabledChange = { onSetTelemetryHostModeEnabled(it) },
                    // Allowed requesters props
                    telemetryAllowedRequesters = state.telemetryAllowedRequesters,
                    contacts = state.contacts,
                    onTelemetryAllowedRequestersChange = { onSetTelemetryAllowedRequesters(it) },
                    // Local identity for "Myself" option in host picker
                    localDestinationHash = state.destinationHash,
                    localDisplayName = state.displayName.ifEmpty { state.defaultDisplayName },
                    localIconName = state.iconName,
                    localIconForegroundColor = state.iconForegroundColor,
                    localIconBackgroundColor = state.iconBackgroundColor,
                    // Background location permission indicator
                    hasForegroundLocationPermission = hasForegroundPermission,
                    hasBackgroundLocationPermission = hasBackgroundPermission,
                    onBackgroundPermissionClick = {
                        if (hasBackgroundPermission) {
                            // Already granted — open app info, guide user to Permissions > Location
                            Toast
                                .makeText(
                                    context,
                                    context.getString(R.string.settings_location_permission_toast),
                                    Toast.LENGTH_LONG,
                                ).show()
                            val intent =
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null),
                                )
                            context.startActivity(intent)
                        } else if (LocationPermissionManager.hasPermission(context)) {
                            // Foreground granted but not background — show our custom sheet
                            showBackgroundLocationSheet = true
                        } else {
                            // No foreground either — show foreground sheet first
                            pendingTelemetryAction = null
                            showTelemetryPermissionSheet = true
                        }
                    },
                )

                MapSourcesCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.MAP_SOURCES.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.MAP_SOURCES, it) },
                    httpEnabled = state.mapSourceHttpEnabled,
                    onHttpEnabledChange = { onSetMapSourceHttpEnabled(it) },
                    rmspEnabled = state.mapSourceRmspEnabled,
                    onRmspEnabledChange = { onSetMapSourceRmspEnabled(it) },
                    markerDeclutterEnabled = state.mapMarkerDeclutterEnabled,
                    onMarkerDeclutterEnabledChange = { onSetMapMarkerDeclutterEnabled(it) },
                    rmspServerCount = state.rmspServerCount,
                    hasOfflineMaps = state.hasOfflineMaps,
                )

                MessageDeliveryRetrievalCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.MESSAGE_DELIVERY.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.MESSAGE_DELIVERY, it) },
                    defaultMethod = state.defaultDeliveryMethod,
                    tryPropagationOnFail = state.tryPropagationOnFail,
                    currentRelayName = state.currentRelayName,
                    currentRelayHops = state.currentRelayHops,
                    isAutoSelect = state.autoSelectPropagationNode,
                    onMethodChange = { onSetDefaultDeliveryMethod(it) },
                    onTryPropagationToggle = { onSetTryPropagationOnFail(it) },
                    onAutoSelectToggle = { onSetAutoSelectPropagationNode(it) },
                    onAddManualRelay = { hash, nickname ->
                        onAddManualPropagationNode(hash, nickname)
                    },
                    // Retrieval settings
                    autoRetrieveEnabled = state.autoRetrieveEnabled,
                    retrievalIntervalSeconds = state.retrievalIntervalSeconds,
                    lastSyncTimestamp = state.lastSyncTimestamp,
                    isSyncing = state.isSyncing,
                    onAutoRetrieveToggle = { onSetAutoRetrieveEnabled(it) },
                    onIntervalChange = { onSetRetrievalIntervalSeconds(it) },
                    onSyncNow = { onSyncNow() },
                    onViewMoreRelays = { onNavigateToAnnounces("PROPAGATION_NODE") },
                    onManagePropagationNodes = { onNavigateToPropagationNodes() },
                    // Incoming message size limit
                    incomingMessageSizeLimitKb = state.incomingMessageSizeLimitKb,
                    onIncomingMessageSizeLimitChange = { onSetIncomingMessageSizeLimit(it) },
                    // Message sorting
                    sortMessagesBySentTime = state.sortMessagesBySentTime,
                    onSortMessagesBySentTimeToggle = { onSetSortMessagesBySentTime(it) },
                )

                ImageCompressionCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.IMAGE_COMPRESSION.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.IMAGE_COMPRESSION, it) },
                    selectedPreset = state.imageCompressionPreset,
                    detectedPreset = state.detectedCompressionPreset,
                    hasSlowInterface =
                        state.detectedCompressionPreset ==
                            network.columba.app.ui.model.ImageCompressionPreset.LOW,
                    onPresetChange = { onSetImageCompressionPreset(it) },
                )

                BottomNavigationCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.BOTTOM_NAVIGATION.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.BOTTOM_NAVIGATION, it) },
                    tabs = state.bottomNavTabs,
                    onTabsChange = { onSetBottomNavTabs(it) },
                )

                ThemeSelectionCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.THEME.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.THEME, it) },
                    selectedTheme = state.selectedTheme,
                    customThemes = state.customThemes,
                    themeMode = state.themeMode,
                    onThemeChange = { onSetTheme(it) },
                    onThemeModeChange = { onSetThemeMode(it) },
                    onNavigateToCustomThemes = onNavigateToCustomThemes,
                )

                BatteryOptimizationCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.BATTERY.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.BATTERY, it) },
                    batteryProfile = state.batteryProfile,
                    onBatteryProfileChange = { onSetBatteryProfile(it) },
                )

                DataMigrationCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.DATA_MIGRATION.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.DATA_MIGRATION, it) },
                    onNavigateToMigration = onNavigateToMigration,
                )

                ShareColumbaCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.SHARE_COLUMBA.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.SHARE_COLUMBA, it) },
                    onNavigateToApkSharing = onNavigateToApkSharing,
                )

                RNodeFlasherCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.RNODE_FLASHER.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.RNODE_FLASHER, it) },
                    onOpenFlasher = onNavigateToFlasher,
                    onOpenPyxisUpdater = onNavigateToPyxisUpdater,
                )

                AdvancedCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.ADVANCED.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.ADVANCED, it) },
                    transportNodeEnabled = state.transportNodeEnabled,
                    onTransportNodeToggle = { onSetTransportNodeEnabled(it) },
                    shareInstanceHostingEnabled = state.shareInstanceHostingEnabled,
                    onShareInstanceHostingToggle = { onSetShareInstanceHostingEnabled(it) },
                    shareInstanceHostingPending =
                        state.shareInstanceHostingEnabled != state.appliedShareInstanceHosting,
                    onRestartReticulum = { onRestartReticulum() },
                    isRestarting = state.isRestarting,
                    crashReportingAvailable = crashReportingAvailable,
                    crashReportingEnabled = state.crashReportingEnabled,
                    onCrashReportingToggle = { onSetCrashReportingEnabled(it) },
                    threadsEnabled = threadsEnabled,
                    onThreadsToggle = { onSetThreadsEnabled(it) },
                    announceFilterEnabled = state.announceFilterEnabled,
                    announceFilterPending = state.announceFilterPending,
                    onAnnounceFilterToggle = { onSetAnnounceFilterEnabled(it) },
                    onOpenAnnounceFilter = onNavigateToAnnounceFilter,
                    autoStartOnBoot = state.autoStartOnBoot,
                    onAutoStartOnBootChange = { onSetAutoStartOnBoot(it) },
                )

                // About section

                AboutCard(
                    isExpanded = state.cardExpansionStates[SettingsCardId.ABOUT.name] ?: false,
                    onExpandedChange = { onToggleCardExpanded(SettingsCardId.ABOUT, it) },
                    systemInfo = systemInfo,
                    copyrightYear = copyrightYear,
                    updateCheckResult = state.updateCheckResult,
                    includePrereleaseUpdates = state.includePrereleaseUpdates,
                    onCheckForUpdates = { onCheckForUpdates() },
                    onSetIncludePrereleaseUpdates = { onSetIncludePrereleaseUpdates(it) },
                    onCopySystemInfo = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = ClipData.newPlainText(context.getString(R.string.settings_system_info_clip_label), formatForClipboard(systemInfo))
                        clipboard.setPrimaryClip(clip)

                        // Show snackbar confirmation
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar(
                                message = context.getString(R.string.settings_system_info_copied),
                                duration = SnackbarDuration.Short,
                            )
                        }
                    },
                    onReportBug = {
                        coroutineScope.launch {
                            val report = onGenerateBugReport(systemInfo, null)
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = ClipData.newPlainText(context.getString(R.string.settings_bug_report_clip_label), report)
                            clipboard.setPrimaryClip(clip)

                            // Open GitHub Issues in browser (safe: device may have no web handler)
                            val opened = safeOpenUrl(context, GITHUB_NEW_ISSUE_URL)

                            snackbarHostState.showSnackbar(
                                message = if (opened) {
                                    context.getString(R.string.settings_bug_report_copied_browser)
                                } else {
                                    context.getString(R.string.settings_bug_report_copied_no_browser)
                                },
                                duration = SnackbarDuration.Short,
                            )
                        }
                    },
                )

                // Bottom spacing for navigation bar
                Spacer(modifier = Modifier.height(100.dp))
            }
        }

        // QR Code Dialog
        if (state.showQrDialog && state.identityHash != null) {
            IdentityQrCodeDialog(
                displayName = state.displayName,
                identityHash = state.identityHash,
                destinationHash = state.destinationHash,
                qrCodeData = qrCodeData,
                isLoading = identityIsLoading,
                error = identityError,
                onRetry = onRetryIdentity,
                onDismiss = { onToggleQrDialog(false) },
                onShareClick = {
                    val shareText = identityShareTextProvider(state.displayName)
                    if (shareText != null) {
                        val sendIntent =
                            Intent().apply {
                                action = Intent.ACTION_SEND
                                putExtra(Intent.EXTRA_TEXT, shareText)
                                type = "text/plain"
                            }
                        val shareIntent = Intent.createChooser(sendIntent, context.getString(R.string.identity_share_identity))
                        context.startActivity(shareIntent)
                    }
                },
            )
        }

        // (restart banner is shown inline in the Column above)

        // Crash Report Dialog
        // Only show if activity is at least STARTED to prevent BadTokenException
        val isLifecycleActive = LifecycleGuard.isActiveForWindows(lifecycleOwner)
        if (showCrashDialog && pendingCrashReport != null && isLifecycleActive) {
            CrashReportDialog(
                crashReport = pendingCrashReport!!,
                onDismiss = onClearPendingCrashReport,
                onReportBug = {
                    coroutineScope.launch {
                        val report = onGenerateBugReport(systemInfo, pendingCrashReport)
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = ClipData.newPlainText(context.getString(R.string.settings_bug_report_clip_label), report)
                        clipboard.setPrimaryClip(clip)

                        // Open GitHub Issues in browser (safe: device may have no web handler)
                        val opened = safeOpenUrl(context, GITHUB_NEW_ISSUE_URL)

                        onClearPendingCrashReport()

                        snackbarHostState.showSnackbar(
                            message = if (opened) {
                                context.getString(R.string.settings_bug_report_copied_browser)
                            } else {
                                context.getString(R.string.settings_bug_report_copied_no_browser)
                            },
                            duration = SnackbarDuration.Short,
                        )
                    }
                },
            )
        }

        // Background Location Permission Bottom Sheet (shared for Telemetry Collector and Location Sharing flows)
        if (showBackgroundLocationSheet && isLifecycleActive) {
            BackgroundLocationPermissionBottomSheet(
                onDismiss = {
                    showBackgroundLocationSheet = false
                    pendingTelemetryAction = null
                },
                onRequestPermission = {
                    showBackgroundLocationSheet = false
                    telemetryBackgroundPermissionLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                },
                sheetState = backgroundLocationSheetState,
            )
        }

        // Location Permission Bottom Sheet for Telemetry Collector
        // Only show if activity is at least STARTED to prevent BadTokenException
        if (showTelemetryPermissionSheet && isLifecycleActive) {
            LocationPermissionBottomSheet(
                onDismiss = {
                    showTelemetryPermissionSheet = false
                    pendingTelemetryAction = null
                },
                onRequestPermissions = {
                    showTelemetryPermissionSheet = false
                    when {
                        !LocationPermissionManager.hasPermission(context) -> {
                            telemetryPermissionLauncher.launch(
                                LocationPermissionManager.getRequiredPermissions().toTypedArray(),
                            )
                        }

                        !LocationPermissionManager.hasBackgroundLocationPermission(context) -> {
                            // The Group Tracker disclosure is the feature disclosure;
                            // the background sheet supplies the permission-specific
                            // disclosure and the "Allow all the time" guidance.
                            showBackgroundLocationSheet = true
                        }

                        else -> {
                            pendingTelemetryAction?.invoke()
                            pendingTelemetryAction = null
                        }
                    }
                },
                sheetState = telemetryPermissionSheetState,
                rationale = R.string.location_group_tracker_rationale,
                title = R.string.location_group_tracker_title,
                primaryActionLabel =
                    stringResource(
                        if (LocationPermissionManager.hasPermission(context) &&
                            LocationPermissionManager.hasBackgroundLocationPermission(context)
                        ) {
                            R.string.settings_enable_group_tracker
                        } else {
                            R.string.settings_grant_location_access
                        },
                    ),
            )
        }
    }
}
