package network.columba.app

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.di.RnsTelephonyEntryPoint
import network.columba.app.navigation.activeCallRoute
import network.columba.app.navigation.callDetailsDestination
import network.columba.app.navigation.callDetailsRoute
import network.columba.app.navigation.AppDestination
import network.columba.app.navigation.ConversationNavigation
import network.columba.app.navigation.ChatsBinding
import network.columba.app.navigation.NewMessageBinding
import network.columba.app.navigation.ContactsBinding
import network.columba.app.navigation.MapBinding
import network.columba.app.navigation.MessagingBinding
import network.columba.app.navigation.OnboardingBinding
import network.columba.app.navigation.SettingsContactsState
import network.columba.app.navigation.appComposable
import network.columba.app.navigation.completeCurrentFlow
import network.columba.app.navigation.navigateToAnsweredCall
import network.columba.app.navigation.navigateToEntity
import network.columba.app.navigation.navigateToIncomingCall
import network.columba.app.navigation.navigateToTab
import network.columba.app.navigation.openNomadNetPage
import network.columba.app.navigation.shouldPresentIncomingCall
import network.columba.app.navigation.NavTab
import network.columba.app.BuildConfig
import network.columba.app.notifications.CallNotificationHelper
import network.columba.app.repository.InterfaceRepository
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.host.ble.util.BlePermissionManager
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.host.ReticulumService
import network.columba.app.ui.components.BlePermissionBottomSheet
import network.columba.app.ui.components.LocalCapabilities
import network.columba.app.ui.components.LocalWindowSize
import network.columba.app.ui.components.rememberBluetoothPermissionController
import network.columba.app.ui.components.OfflineModeBanner
import network.columba.app.ui.screens.AnnounceDetailScreen
import network.columba.app.ui.screens.AnnounceFilterScreen
import network.columba.app.ui.screens.AnnounceStreamScreen
import network.columba.app.ui.screens.ApkSharingScreen
import network.columba.app.ui.screens.BleConnectionStatusScreen
import network.columba.app.ui.screens.BlockedUsersScreen
import network.columba.app.ui.screens.DiscoveredInterfacesScreen
import network.columba.app.ui.screens.IdentityManagerScreen
import network.columba.app.ui.screens.IdentityUnlockScreen
import network.columba.app.ui.screens.IdentityScreen
import network.columba.app.ui.screens.IncomingCallScreen
import network.columba.app.ui.screens.VoiceCallScreenBinding
import network.columba.app.ui.screens.InterfaceManagementScreen
import network.columba.app.ui.screens.MessageDetailScreen
import network.columba.app.ui.screens.MigrationScreen
import network.columba.app.ui.screens.NewCallHashEntryScreen
import network.columba.app.ui.screens.NewCallScreen
import network.columba.app.ui.screens.MyIdentityScreen
import network.columba.app.ui.screens.NomadNetBrowserScreen
import network.columba.app.ui.screens.NomadNetHomeScreen
import network.columba.app.ui.screens.NotificationSettingsScreen
import network.columba.app.ui.screens.PropagationNodesScreen
import network.columba.app.ui.screens.QrScannerScreen
import network.columba.app.ui.screens.SettingsScreen
import network.columba.app.ui.screens.ThemeEditorScreen
import network.columba.app.ui.screens.ThemeManagementScreen
import network.columba.app.ui.screens.bottomBarClearance
import network.columba.app.ui.screens.buildFocusInterfaceDetails
import network.columba.app.ui.screens.flasher.PyxisUpdaterScreen
import network.columba.app.ui.screens.flasher.RNodeFlasherScreen
import network.columba.app.ui.screens.offlinemaps.OfflineMapDownloadScreen
import network.columba.app.ui.screens.offlinemaps.OfflineMapsScreen
import network.columba.app.ui.screens.tcpclient.TcpClientWizardScreen
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.ui.theme.ThemeMode
import network.columba.app.ui.theme.enableTransparentEdgeToEdge
import network.columba.app.ui.util.LifecycleGuard
import network.columba.app.util.CrashReportManager
import network.columba.app.util.InterfaceReconnectSignal
import network.columba.app.nomadnet.NomadNetShortcutPinner
import network.columba.app.viewmodel.AnnounceStreamViewModel
import network.columba.app.viewmodel.FlasherViewModel
import network.columba.app.viewmodel.PyxisUpdaterViewModel
import network.columba.app.viewmodel.RNodeWizardViewModel
import network.columba.app.ui.model.InterfaceConfigState
import network.columba.app.viewmodel.InterfaceImportViewModel
import network.columba.app.viewmodel.InterfaceManagementActions
import network.columba.app.viewmodel.InterfaceManagementViewModel
import network.columba.app.viewmodel.AppUnlockViewModel
import network.columba.app.viewmodel.BlockedUsersViewModel
import network.columba.app.viewmodel.CallViewModel
import network.columba.app.viewmodel.NewCallViewModel
import network.columba.app.viewmodel.NomadNetAutoIdentifyViewModel
import network.columba.app.viewmodel.NomadNetBrowserViewModel
import network.columba.app.viewmodel.NomadNetSitesViewModel
import network.columba.app.viewmodel.TcpClientWizardViewModel
import network.columba.app.viewmodel.MessagingViewModel
import network.columba.app.viewmodel.ChatsViewModel
import network.columba.app.viewmodel.ContactsViewModel
import network.columba.app.util.CrashReport
import network.columba.app.util.DeviceInfoUtil
import network.columba.app.util.SystemInfo
import network.columba.app.viewmodel.DebugViewModel
import network.columba.app.viewmodel.IdentityUiState
import network.columba.app.viewmodel.IdentityViewModel
import network.columba.app.viewmodel.IdentityUnlockViewModel
import network.columba.app.viewmodel.MapViewModel
import network.columba.app.service.LocalHotspotManager
import network.columba.app.util.CameraPermissionManager
import network.columba.app.util.safeOpenUrl
import network.columba.app.viewmodel.AnnounceFilterUiState
import network.columba.app.viewmodel.AnnounceRowEdit
import network.columba.app.viewmodel.ApkSharingViewModel
import network.columba.app.viewmodel.IdentityManagerViewModel
import network.columba.app.viewmodel.ManagedIdentity
import network.columba.app.viewmodel.MigrationViewModel
import network.columba.app.viewmodel.MyIdentityState
import network.columba.app.viewmodel.NewCallPickerViewModel
import network.columba.app.viewmodel.NotificationSettingsViewModel
import network.columba.app.viewmodel.OfflineMapDownloadActions
import network.columba.app.viewmodel.OfflineMapDownloadViewModel
import network.columba.app.viewmodel.OnboardingViewModel
import network.columba.app.viewmodel.PropagationNodesViewModel
import network.columba.app.viewmodel.ThemeEditorViewModel
import network.columba.app.viewmodel.ThemeManagementViewModel
import network.columba.app.viewmodel.SettingsViewModel
import network.columba.app.viewmodel.SharedImageViewModel
import network.columba.app.viewmodel.SharedTextViewModel
import network.columba.app.viewmodel.BleConnectionsViewModel
import network.columba.app.viewmodel.DiscoveredInterfacesViewModel
import network.columba.app.viewmodel.InterfaceStatsViewModel
import network.columba.app.viewmodel.MessageDetailViewModel
import network.columba.app.viewmodel.OfflineMapsViewModel
import network.columba.app.rns.api.model.CallState
import network.columba.app.security.AppLockController
import network.columba.app.ui.screens.LockScreen
import javax.inject.Inject

// Collects the :app-resident IdentityUnlockViewModel and wires the hoisted
// screen's state+callbacks seam.
@Composable
private fun IdentityUnlockDestination(
    onResolved: () -> Unit,
    onCancel: (() -> Unit)?,
    unlockViewModel: IdentityUnlockViewModel,
) {
    val uiState by unlockViewModel.uiState.collectAsStateWithLifecycle()
    val activeIdentity by unlockViewModel.activeIdentity.collectAsStateWithLifecycle()
    val startFreshRequiresPassword by unlockViewModel.startFreshRequiresPassword.collectAsStateWithLifecycle()
    IdentityUnlockScreen(
        onResolved = onResolved,
        onCancel = onCancel,
        uiState = uiState,
        activeIdentityName = activeIdentity?.displayName,
        activeIdentityHash = activeIdentity?.identityHash,
        startFreshRequiresPassword = startFreshRequiresPassword,
        onImportIdentityFile = unlockViewModel::importIdentityFile,
        onDismissError = unlockViewModel::dismissError,
        onCancelHashMismatch = unlockViewModel::cancelHashMismatch,
        onContinuePortableImport = unlockViewModel::continuePortableImport,
        onStartFresh = unlockViewModel::startFresh,
        onConfirmStartFresh = unlockViewModel::confirmStartFresh,
    )
}

/**
 * Main activity for the Columba LXMF Messenger application.
 */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    companion object {
        private const val TAG = "MainActivity"

        /**
         * When true, USB auto-navigation is disabled to allow bootloader flashing.
         * Set this before connecting a device in bootloader mode to prevent
         * the app from communicating with it and kicking it out of bootloader.
         */
        @Volatile
        var bootloaderFlashModeActive: Boolean = false
    }

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var interfaceRepository: InterfaceRepository

    @Inject
    lateinit var crashReportManager: CrashReportManager

    @Inject
    lateinit var transportAdmin: RnsTransportAdmin

    @Inject
    lateinit var mainActivityVisibility: MainActivityVisibility

    @Inject
    lateinit var appLockController: AppLockController

    // State to hold pending navigation from intent
    private val pendingNavigation = mutableStateOf<PendingNavigation?>(null)

    // Track last handled USB device to avoid double-processing
    private var lastHandledUsbDeviceId: Int = -1
    private var lastHandledUsbTimestamp: Long = 0
    private var lastUsbReconnectAttempted: Boolean = false // Track if reconnect was actually attempted
    private var usbClassificationJob: Job? = null
    private var usbClassificationDeviceId: Int = -1
    private val detachedUsbDeviceIds = Channel<Int>(Channel.UNLIMITED)
    private val detachedUsbDeviceEvents = detachedUsbDeviceIds.receiveAsFlow()

    @Suppress("VariableNaming") // Constant value uses SCREAMING_SNAKE_CASE by convention
    private val USB_DEBOUNCE_MS = 5000L // 5 second window to ignore duplicate USB events

    // USB device attached/detached receiver
    private val usbReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                Log.d(TAG, "🔌 USB BroadcastReceiver onReceive: action=${intent.action}")
                when (intent.action) {
                    UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                        @Suppress("DEPRECATION")
                        val usbDevice: UsbDevice? =
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                            } else {
                                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                            }
                        if (usbDevice != null) {
                            Log.d(TAG, "🔌 USB device attached via receiver: ${usbDevice.deviceName} (${usbDevice.deviceId})")
                            handleUsbDeviceAttached(usbDevice)
                        }
                    }
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                        @Suppress("DEPRECATION")
                        val usbDevice: UsbDevice? =
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                            } else {
                                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                            }
                        if (usbDevice != null) {
                            Log.d(TAG, "🔌 USB device detached: ${usbDevice.deviceName} (${usbDevice.deviceId})")
                            val pendingUsbAction = pendingNavigation.value as? PendingNavigation.UsbDeviceAction
                            if (pendingUsbAction?.usbDeviceId == usbDevice.deviceId) {
                                pendingNavigation.value = null
                            }
                            detachedUsbDeviceIds.trySend(usbDevice.deviceId)
                            if (usbDevice.deviceId == usbClassificationDeviceId) {
                                usbClassificationJob?.cancel()
                            }
                            // Clear debounce state for this device so re-plug will be handled
                            if (usbDevice.deviceId == lastHandledUsbDeviceId) {
                                Log.d(TAG, "🔌 Clearing debounce state for detached device")
                                lastHandledUsbDeviceId = -1
                                lastHandledUsbTimestamp = 0
                                lastUsbReconnectAttempted = false
                            }
                        }
                    }
                }
            }
        }

    override fun onStart() {
        super.onStart()
        // Issue #1079: while the main UI is visible it owns incoming-call
        // presentation (in-app call screen); the background presenter stays
        // quiet so it can never duplicate or resurrect the notification. The
        // flag flip and this cancel run as one main-thread sequence (atomic
        // claim), so a background post can never land after this cancel and
        // survive it.
        mainActivityVisibility.claimForeground {
            CallNotificationHelper(this).cancelIncomingCallNotification()
        }
    }

    override fun onStop() {
        // Rotation keeps the foreground claim (isChangingConfigurations) so the
        // background presenter never gets a post window mid-rotation; a real
        // backgrounding releases ownership, which lets the presenter take the
        // call back if it is still ringing (see IncomingCallPresenter).
        mainActivityVisibility.releaseForeground(isChangingConfigurations)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Install splash screen before super.onCreate()
        // Splash screen will be displayed until theme is loaded, preventing flash
        val splashScreen = installSplashScreen()
        var isThemeReady = false
        var isOnboardingReady = false
        splashScreen.setKeepOnScreenCondition { !isThemeReady || !isOnboardingReady }

        super.onCreate(savedInstanceState)

        // Enable edge-to-edge mode for proper IME insets handling
        enableTransparentEdgeToEdge()

        // Reset location permission sheet dismissal on fresh app launch
        // This ensures users see the permission prompt again when the app is relaunched
        if (savedInstanceState == null) {
            lifecycleScope.launch {
                settingsRepository.resetLocationPermissionSheetDismissal()
            }
        }

        // Process the intent that launched the activity
        processIntent(intent)

        // Register USB receiver to catch USB device attachments while app is running
        val usbFilter =
            IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(usbReceiver, usbFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(usbReceiver, usbFilter)
        }
        Log.d(TAG, "🔌 USB BroadcastReceiver registered for attach/detach")

        setContent {
            // Signal splash screen dismissal once theme loads
            val settingsViewModel: network.columba.app.viewmodel.SettingsViewModel = hiltViewModel()
            val settingsState by settingsViewModel.state.collectAsStateWithLifecycle()

            // Dismiss splash screen once theme is loaded (non-default theme or after timeout)
            LaunchedEffect(settingsState.selectedTheme, settingsState.isLoading) {
                if (!settingsState.isLoading) {
                    isThemeReady = true
                    Log.d(TAG, "Theme loaded: ${settingsState.selectedTheme.getIdentifier()} - dismissing splash")
                }
            }

            // Wait for onboarding status to resolve before dismissing splash.
            // startDestination is memoised via remember{}, so it captures the first
            // composed value. The LaunchedEffect in ColumbaNavigation redirects
            // upgraders to Chats once onboardingState resolves; the extended splash
            // screen hides that redirect, preventing the wizard from flashing.
            val onboardingViewModel: OnboardingViewModel = hiltViewModel()
            LaunchedEffect(Unit) {
                val resolved = onboardingViewModel.state.first { !it.isLoading }
                isOnboardingReady = true
                Log.d(TAG, "Onboarding status resolved: completed=${resolved.hasCompletedOnboarding}")
            }

            // Provide the active backend's capabilities into LocalCapabilities
            // above the whole UI tree so any screen can capability-gate without
            // prop-drilling (Phase D). settingsViewModel is the Activity-scoped
            // instance, so this is the same StateFlow the gated screens read.
            val capabilities by settingsViewModel.capabilities.collectAsStateWithLifecycle()
            // WindowSizeClass exposes width/height buckets (Compact/Medium/Expanded)
            // so screens can collapse chrome on landscape phones (compact-height)
            // and eventually adopt list-detail layouts on tablets/foldables
            // (expanded-width). Computed once at the activity root; consumers read
            // via LocalWindowSize.
            @OptIn(androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi::class)
            val windowSizeClass =
                androidx.compose.material3.windowsizeclass.calculateWindowSizeClass(this)
            CompositionLocalProvider(
                LocalCapabilities provides capabilities,
                LocalWindowSize provides windowSizeClass,
            ) {
                // Lock replaces (not overlays) the nav content: screens must not
                // compose while locked, or their dialogs/sheets (separate popup
                // windows) would render above the lock screen. The NavController
                // is hoisted OUTSIDE the swap so unlocking does not rebuild the
                // graph and drop the user back at the start screen; while the
                // lock decision is still loading, render nothing — an unlocked
                // default would flash private content before the first
                // recompute finishes.
                val isLocked by appLockController.isLocked.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.CREATED)
                val lockDecided by appLockController.decided.collectAsStateWithLifecycle(minActiveState = androidx.lifecycle.Lifecycle.State.CREATED)
                val navController = rememberNavController()
                // Identity recovery hosted on the lock surface: a restored
                // password-protected identity can never open with its password
                // (the Keystore key that wrapped it stayed on the old device),
                // and the lock swap hides the in-nav recovery screen. Rendered
                // instead of — never beside — the lock screen so nothing
                // private composes while locked; the app stays locked when
                // recovery resolves.
                var showingLockRecovery by rememberSaveable { mutableStateOf(false) }
                // Lock branches render outside ColumbaNavigation (which applies the
                // app theme itself): unwrapped, the lock surface falls back to
                // Material 3's default light scheme.
                ColumbaTheme(
                    darkTheme = settingsState.themeMode.resolveDark(isSystemInDarkTheme()),
                    selectedTheme = settingsState.selectedTheme,
                ) {
                    when {
                        !lockDecided -> Box(modifier = Modifier.fillMaxSize())
                        isLocked -> LockSurface()
                        else ->
                            ColumbaNavigation(
                                pendingNavigation = pendingNavigation,
                                interfaceRepository = interfaceRepository,
                                crashReportManager = crashReportManager,
                                detachedUsbDeviceEvents = detachedUsbDeviceEvents,
                                navController = navController,
                            )
                    }
                }
            }
        }
    }

    /**
     * The locked surface: App Lock, or the identity-recovery flow hosted on
     * the lock surface. Identity recovery is rendered instead of — never
     * beside — the lock screen so nothing private composes while locked; the
     * app stays locked when recovery resolves.
     */
    @Composable
    private fun LockSurface() {
        var showingLockRecovery by rememberSaveable { mutableStateOf(false) }
        if (showingLockRecovery) {
            val appUnlockViewModel: AppUnlockViewModel = hiltViewModel()
            val unlockViewModel: IdentityUnlockViewModel = hiltViewModel()
            IdentityUnlockDestination(
                onResolved = {
                    showingLockRecovery = false
                    appUnlockViewModel.onRecoveryResolved()
                },
                onCancel = { showingLockRecovery = false },
                unlockViewModel = unlockViewModel,
            )
        } else {
            val appUnlockViewModel: AppUnlockViewModel = hiltViewModel()
            val protection by appUnlockViewModel.protection.collectAsStateWithLifecycle()
            LockScreen(
                protection = protection,
                onRefreshProtection = { appUnlockViewModel.refreshProtection() },
                onCredentialUnlocked = { appUnlockViewModel.onCredentialUnlocked() },
                unlockWithPassword = { appUnlockViewModel.unlockWithPassword(it) },
                onRecover = { showingLockRecovery = true },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        // Reinforce foreground notification: on Android 13+ users can swipe it away,
        // and only Service.startForeground() can restore it. Sending ACTION_START
        // triggers onStartCommand which calls startForeground(this).
        try {
            val serviceIntent =
                Intent(this, ReticulumService::class.java).apply {
                    action = ReticulumService.ACTION_START
                }
            ContextCompat.startForegroundService(this, serviceIntent)
        } catch (e: Exception) {
            Log.w(TAG, "Could not reinforce foreground notification", e)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        processIntent(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(usbReceiver)
            Log.d(TAG, "🔌 USB BroadcastReceiver unregistered")
        } catch (e: Exception) {
            Log.w(TAG, "🔌 Failed to unregister USB receiver", e)
        }
    }

    private val intentHandler by lazy {
        MainActivityIntentHandler(
            activity = this,
            pendingNavigation = pendingNavigation,
            logTag = TAG,
            onUsbDeviceAttached = { usbDevice -> handleUsbDeviceAttached(usbDevice) },
        )
    }

    private fun processIntent(intent: Intent?) {
        if (intent == null) return

        Log.w(TAG, "📞 processIntent() - action=${intent.action}, extras=${intent.extras?.keySet()}")
        Log.d(TAG, "🔌 USB action check: action='${intent.action}' vs expected='${UsbManager.ACTION_USB_DEVICE_ATTACHED}'")

        intentHandler.handle(intent)
    }

    private fun isEsp32S3Candidate(usbDevice: UsbDevice): Boolean =
        network.columba.app.rns.host.flasher.ESPToolFlasher.isNativeUsbDevice(
            usbDevice.vendorId,
            usbDevice.productId,
        )

    private suspend fun detectConnectedPyxis(
        usbDevice: UsbDevice,
    ): network.columba.app.rns.host.flasher.PyxisDeviceIdentity? {
        if (!isEsp32S3Candidate(usbDevice)) return null
        return network.columba.app.rns.host.flasher.RNodeFlasher(this)
            .detectPyxisDevice(usbDevice.deviceId)
    }

    private suspend fun detectConnectedRNode(usbDevice: UsbDevice): Boolean {
        val flasher = network.columba.app.rns.host.flasher.RNodeFlasher(this)
        if (!flasher.hasPermission(usbDevice.deviceId)) return false
        return flasher.isRNodeDevice(usbDevice.deviceId)
    }

    private data class UsbAttachmentClassification(
        val pyxisIdentity: network.columba.app.rns.host.flasher.PyxisDeviceIdentity?,
        val configuredRNode: InterfaceEntity?,
    )

    private suspend fun classifyAttachedUsbDevice(usbDevice: UsbDevice): UsbAttachmentClassification {
        val pyxisIdentity = detectConnectedPyxis(usbDevice)
        val isEsp32S3 = isEsp32S3Candidate(usbDevice)
        val savedInterface = interfaceRepository.findRNodeByUsbVidPid(usbDevice.vendorId, usbDevice.productId)
        val shouldProbeRNode = isEsp32S3 && pyxisIdentity == null
        val confirmedRNode =
            shouldProbeRNode && savedInterface != null && detectConnectedRNode(usbDevice)
        val firmwareClassification =
            classifySharedEsp32S3Firmware(
                pyxisDetected = pyxisIdentity != null,
                rnodeDetected = confirmedRNode,
            )
        val configuredRNode =
            savedInterface?.takeIf {
                !isEsp32S3 || firmwareClassification == SharedEsp32S3FirmwareClassification.RNODE
            }
        return UsbAttachmentClassification(pyxisIdentity, configuredRNode)
    }

    private fun isUsbDeviceAttached(deviceId: Int): Boolean =
        getSystemService(UsbManager::class.java).deviceList.values.any { it.deviceId == deviceId }

    private fun shouldIgnoreDuplicateUsbEvent(
        deviceId: Int,
        now: Long,
    ): Boolean {
        if (deviceId != lastHandledUsbDeviceId) return false
        if ((now - lastHandledUsbTimestamp) >= USB_DEBOUNCE_MS) return false
        return lastUsbReconnectAttempted || usbClassificationJob?.isActive == true
    }

    private fun beginUsbClassification(
        deviceId: Int,
        now: Long,
    ): Job? {
        lastHandledUsbDeviceId = deviceId
        lastHandledUsbTimestamp = now
        lastUsbReconnectAttempted = false
        usbClassificationDeviceId = deviceId
        return usbClassificationJob
    }

    /**
     * Handle USB device attachment - check if it's already configured as an RNode interface.
     */
    private fun handleUsbDeviceAttached(usbDevice: UsbDevice) {
        Log.d(TAG, "🔌 handleUsbDeviceAttached called for device: ${usbDevice.deviceName}")

        // Check if bootloader flash mode is active - skip all auto-navigation
        // This prevents us from communicating with a device that's in bootloader mode
        if (bootloaderFlashModeActive) {
            Log.d(TAG, "🔌 Bootloader flash mode active - skipping auto-navigation")
            return
        }

        // Check if we've already handled this device recently (debounce)
        // But allow retry if previous attempt didn't reconnect due to missing permission
        val now = System.currentTimeMillis()
        if (shouldIgnoreDuplicateUsbEvent(usbDevice.deviceId, now)) {
            Log.d(TAG, "🔌 Ignoring duplicate USB event for device ${usbDevice.deviceId} (debounce)")
            return
        }

        val previousClassificationJob = beginUsbClassification(usbDevice.deviceId, now)
        usbClassificationJob = lifecycleScope.launch {
            try {
                previousClassificationJob?.cancelAndJoin()
                Log.d(
                    TAG,
                    "🔌 Looking up USB device: VID=${usbDevice.vendorId} (0x${usbDevice.vendorId.toString(
                        16,
                    )}), PID=${usbDevice.productId} (0x${usbDevice.productId.toString(16)})",
                )
                val classification = classifyAttachedUsbDevice(usbDevice)
                val pyxisIdentity = classification.pyxisIdentity
                val existingInterface = classification.configuredRNode
                Log.d(
                    TAG,
                    "🔌 USB classification: pyxis=${pyxisIdentity?.version ?: "no"}, " +
                        "configuredRNode=${existingInterface?.name ?: "no"}",
                )

                if (!isUsbDeviceAttached(usbDevice.deviceId)) {
                    Log.d(TAG, "🔌 Device detached during classification; skipping navigation")
                    return@launch
                }

                if (existingInterface != null) {
                    // Device is already configured - trigger reconnect and navigate to stats screen
                    Log.d(TAG, "🔌 USB device is configured interface: ${existingInterface.name} (id=${existingInterface.id})")

                    // Signal that a reconnection is starting (ViewModel will show connecting spinner)
                    InterfaceReconnectSignal.triggerReconnect()

                    // Navigate to stats screen immediately
                    pendingNavigation.value = PendingNavigation.InterfaceStats(existingInterface.id)

                    // Check if we have USB permission before attempting reconnect
                    val usbManager = getSystemService(UsbManager::class.java)
                    if (usbManager.hasPermission(usbDevice)) {
                        // We have permission - reconnect immediately
                        Log.d(TAG, "🔌 USB permission already granted, triggering reconnect")
                        lastUsbReconnectAttempted = true
                        try {
                            transportAdmin.reconnectRNodeInterface()
                        } catch (e: Exception) {
                            Log.e(TAG, "🔌 Error triggering RNode reconnect", e)
                        }
                    } else {
                        // No permission yet - the Activity intent (via processIntent) will handle
                        // reconnection after Android grants permission through UsbResolverActivity
                        Log.d(TAG, "🔌 No USB permission yet, skipping reconnect (will retry via Activity intent)")
                        // lastUsbReconnectAttempted stays false, allowing retry after permission granted
                    }
                    Log.d(TAG, "🔌 pendingNavigation set to InterfaceStats(${existingInterface.id})")
                } else {
                    // Device is not configured - navigate to action screen to choose flash or configure
                    Log.d(TAG, "🔌 USB device is not configured - launching action screen")
                    pendingNavigation.value =
                        PendingNavigation.UsbDeviceAction(
                            usbDeviceId = usbDevice.deviceId,
                            vendorId = usbDevice.vendorId,
                            productId = usbDevice.productId,
                            deviceName = usbDevice.deviceName,
                            pyxisVersion = pyxisIdentity?.version,
                        )
                    Log.d(TAG, "🔌 pendingNavigation set to UsbDeviceAction")
                }
                Log.d(TAG, "🔌 pendingNavigation.value is now: ${pendingNavigation.value}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "🔌 Error handling USB device attachment", e)
            } finally {
                if (usbClassificationDeviceId == usbDevice.deviceId) {
                    usbClassificationJob = null
                    usbClassificationDeviceId = -1
                }
            }
        }
    }
}

/**
 * Represents a pending navigation action from an intent.
 */
sealed class PendingNavigation {
    data class AnnounceDetail(
        val destinationHash: String,
    ) : PendingNavigation()

    data class Conversation(
        val destinationHash: String,
        val peerName: String,
        val fromNotification: Boolean = false,
        val notificationEventId: Long = 0L,
        /** Thread the notification's message belongs to; null = Main. */
        val threadIdHex: String? = null,
    ) : PendingNavigation()

    data class AddContact(
        val lxmaUrl: String,
    ) : PendingNavigation()

    data class SharedText(
        val text: String,
    ) : PendingNavigation()

    data class SharedImage(
        val uris: List<Uri>,
    ) : PendingNavigation()

    data class IncomingCall(
        val identityHash: String,
    ) : PendingNavigation()

    data class AnswerCall(
        val identityHash: String,
    ) : PendingNavigation()

    /** Navigate to Identity Manager with a pre-filled Base32 identity key (from Sideband share) */
    data class ImportIdentityFromText(
        val base32Text: String,
    ) : PendingNavigation()

    /** Navigate to interface stats screen for an existing configured interface */
    data class InterfaceStats(
        val interfaceId: Long,
    ) : PendingNavigation()

    /** Navigate to USB device action screen to choose between flash or configure */
    data class UsbDeviceAction(
        val usbDeviceId: Int,
        val vendorId: Int,
        val productId: Int,
        val deviceName: String,
        val pyxisVersion: String? = null,
    ) : PendingNavigation()

    /** Navigate to RNode wizard with USB device pre-selected */
    data class RNodeWizardWithUsb(
        val usbDeviceId: Int,
        val vendorId: Int,
        val productId: Int,
        val deviceName: String,
    ) : PendingNavigation()

    /** Navigate directly to flasher with skip-detection mode for bootloader flashing */
    data class DirectFlash(
        val usbDeviceId: Int,
        val vendorId: Int,
        val productId: Int,
        val deviceName: String,
    ) : PendingNavigation()

    /** Navigate to NomadNet browser with a specific node and path */
    data class NomadNetBrowser(
        val nodeHash: String,
        val path: String,
        /** Request data (JSON) saved with a pinned shortcut's page; null for plain pages. */
        val requestData: String? = null,
    ) : PendingNavigation()
}

sealed class Screen(
    val route: String,
    val title: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
) {
    object Welcome : Screen(AppDestination.WELCOME.routePattern, "Welcome", Icons.Default.Sensors)

    object IdentityUnlock : Screen(AppDestination.IDENTITY_UNLOCK.routePattern, "Restore Identity", Icons.Default.Sensors)

    object Chats : Screen(AppDestination.CHATS.routePattern, "Chats", Icons.Default.Chat)

    object Announces : Screen("announce_stream", "Announces", Icons.Default.Sensors)

    object Contacts : Screen(AppDestination.CONTACTS.routePattern, "Contacts", Icons.Default.People)

    object Map : Screen(AppDestination.MAP.routePattern, "Map", Icons.Default.Map)

    object Identity : Screen(AppDestination.IDENTITY.routePattern, "Network Status", Icons.Default.Info)

    object Settings : Screen(AppDestination.SETTINGS.routePattern, "Settings", Icons.Default.Settings)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ColumbaNavigation(
    pendingNavigation: MutableState<PendingNavigation?>,
    interfaceRepository: InterfaceRepository,
    crashReportManager: CrashReportManager,
    detachedUsbDeviceEvents: Flow<Int>,
    navController: NavHostController,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(detachedUsbDeviceEvents, navController) {
        detachedUsbDeviceEvents.collect { deviceId ->
            val currentEntry = navController.currentBackStackEntry
            if (shouldDismissUsbAction(
                    route = currentEntry?.destination?.route,
                    activeDeviceId = currentEntry?.arguments?.getInt("usbDeviceId"),
                    detachedDeviceId = deviceId,
                )
            ) {
                navController.popBackStack()
            }
        }
    }

    val sharedTextViewModel: SharedTextViewModel = viewModel(viewModelStoreOwner = context as FragmentActivity)
    val sharedImageViewModel: SharedImageViewModel = viewModel(viewModelStoreOwner = context as FragmentActivity)

    // Clear pending shared text/images deterministically if the user leaves Chats/Contacts
    // without selecting a destination.
    var lastRoute by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(navController) {
        navController.currentBackStackEntryFlow.collect { entry ->
            val route = entry.destination.route
            val wasInPickDestinationFlow = lastRoute == Screen.Chats.route || lastRoute == Screen.Contacts.route
            val isInPickDestinationFlow = route == Screen.Chats.route || route == Screen.Contacts.route

            if (wasInPickDestinationFlow && !isInPickDestinationFlow) {
                sharedTextViewModel.clearIfUnassigned()
                sharedImageViewModel.clearIfUnassigned()
            }

            lastRoute = route
        }
    }

    // Track if we're currently navigating to answer a call (prevents race with callState observer)
    var isAnsweringCall by remember { mutableStateOf(false) }

    // Track if the Map screen's location permission UI has been dismissed this session.
    // Managed here (at MainActivity level) so it survives tab switches. Issue #342.
    var mapPermissionSheetDismissed by remember { mutableStateOf(false) }
    var mapPermissionCardDismissed by remember { mutableStateOf(false) }

    // Access SettingsViewModel to get theme preference
    val settingsViewModel: network.columba.app.viewmodel.SettingsViewModel =
        androidx.hilt.navigation.compose
            .hiltViewModel()

    // Collect settings state (includes theme preference)
    settingsViewModel.presentation.Bind()
    val settingsState by settingsViewModel.state.collectAsStateWithLifecycle()

    // One-time anonymous crash-reporting opt-in prompt for existing users (sentry flavor).
    val showCrashReportingOptIn by settingsViewModel.shouldShowCrashReportingPrompt.collectAsStateWithLifecycle()

    // Access MapViewModel at navigation level so "Locate on Map" can set pending focus
    val mapViewModel: MapViewModel = hiltViewModel()

    // Access OnboardingViewModel to check onboarding status
    val onboardingViewModel: OnboardingViewModel = hiltViewModel()
    val onboardingState by onboardingViewModel.state.collectAsStateWithLifecycle()
    val needsIdentityUnlock by onboardingViewModel.needsIdentityUnlock.collectAsStateWithLifecycle()

    // Determine start destination based on onboarding + unlock status.
    // Held null until onboardingState finishes loading from DataStore, then
    // latched to the resolved route. The NavHost isn't rendered until this
    // is non-null, so the splash screen covers the async load and the user
    // never sees the Welcome wizard flash for a frame before the redirect.
    var startDestination by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(onboardingState.isLoading, onboardingState.hasCompletedOnboarding, needsIdentityUnlock) {
        if (onboardingState.isLoading || startDestination != null) return@LaunchedEffect
        startDestination =
            when {
                onboardingState.hasCompletedOnboarding && needsIdentityUnlock -> Screen.IdentityUnlock.route
                onboardingState.hasCompletedOnboarding -> Screen.Chats.route
                else -> Screen.Welcome.route
            }
    }

    // If `needsIdentityUnlock` flips after the NavHost has already started (e.g.
    // a later identity decryption failure), redirect to the unlock screen. The
    // currentDestination null-check gates on the NavHost actually having called
    // setGraph() — without it we can fire in the recomposition window between
    // `startDestination` resolving and the NavHost branch materializing, and
    // `navController.graph` throws IllegalStateException. In that window the
    // first LaunchedEffect has already picked IdentityUnlock as the start
    // destination, so no redirect is needed here.
    LaunchedEffect(onboardingState.hasCompletedOnboarding, needsIdentityUnlock) {
        if (startDestination == null) return@LaunchedEffect
        val currentDestination = navController.currentDestination ?: return@LaunchedEffect
        if (!onboardingState.hasCompletedOnboarding) return@LaunchedEffect
        if (needsIdentityUnlock && currentDestination.route != Screen.IdentityUnlock.route) {
            Log.d("ColumbaNavigation", "Redirecting to IdentityUnlock (key decryption failed)")
            navController.navigate(Screen.IdentityUnlock.route) {
                popUpTo(navController.graph.startDestinationId) { inclusive = true }
            }
        }
    }

    // Notification permission is now handled in OnboardingPagerScreen

    // State for pending contact add from deep link
    var pendingContactAdd by remember { mutableStateOf<String?>(null) }

    val exitCallFlow: () -> Unit = {
        val previousRoute = navController.previousBackStackEntry?.destination?.route
        val currentRoute = navController.currentDestination?.route
        val popped = navController.popBackStack()

        if ((!popped || previousRoute == Screen.Welcome.route) && onboardingState.hasCompletedOnboarding) {
            Log.d("ColumbaNavigation", "Call flow finished without valid return destination, navigating to Chats")
            navController.navigate(Screen.Chats.route) {
                if (!popped && currentRoute != null) {
                    popUpTo(currentRoute) { inclusive = true }
                } else {
                    popUpTo(Screen.Welcome.route) { inclusive = true }
                }
                launchSingleTop = true
            }
        }
    }

    // Cold start (launcher shortcut or nomadnetwork:// VIEW intent) can set
    // pendingNavigation before the NavHost attaches its graph, where navigating
    // throws (COLUMBA-8Y). Re-running the effect when the back stack appears lets
    // the failed navigation be retried instead of silently dropped.
    val pendingNavBackStackEntry by navController.currentBackStackEntryAsState()

    // Handle pending navigation from intents.
    //
    // The request can arrive before the NavHost attaches its graph (a cold start
    // from a launcher shortcut or a notification), where navigating enters the
    // graph-less window behind COLUMBA-8Y. It must also not be consumed while an
    // entry gate is showing: a shortcut would skip onboarding or cover the
    // identity recovery screen with a page that cannot load until the key is
    // restored. Both cases keep the request pending — the effect re-runs on every
    // destination change, so it is retried once a real screen is showing.
    LaunchedEffect(pendingNavigation.value, pendingNavBackStackEntry) {
        if (pendingNavigation.value == null) return@LaunchedEffect
        val pendingNavRoute = pendingNavBackStackEntry?.destination?.route
        if (pendingNavRoute == null ||
            pendingNavRoute == AppDestination.WELCOME.routePattern ||
            pendingNavRoute == AppDestination.IDENTITY_UNLOCK.routePattern
        ) {
            return@LaunchedEffect
        }
        pendingNavigation.value?.let { navigation ->
            try {
                when (navigation) {
                    is PendingNavigation.AnnounceDetail -> {
                        val encodedHash = Uri.encode(navigation.destinationHash)
                        navController.navigateToEntity(
                            destination = AppDestination.ANNOUNCE_DETAIL,
                            route = "announce_detail/$encodedHash",
                            identityArguments = mapOf("destinationHash" to navigation.destinationHash),
                        )
                        Log.d("ColumbaNavigation", "Navigated to announce detail: ${navigation.destinationHash}")
                    }
                    is PendingNavigation.Conversation -> {
                        // Idempotency: skip navigation if the user is already viewing this
                        // conversation. Without this check, clicking a notification for the
                        // current conversation pushes a duplicate back-stack entry, so one
                        // Back press reveals the same conversation again (visible flash).
                        val backStackRoute = navController.currentBackStackEntry?.destination?.route
                        val backStackHash = navController.currentBackStackEntry?.arguments
                            ?.getString("destinationHash")
                        val navigationAction = ConversationNavigation.actionFor(
                            currentRoute = backStackRoute,
                            currentDestinationHash = backStackHash,
                            targetDestinationHash = navigation.destinationHash,
                            fromNotification = navigation.fromNotification,
                        )
                        val encodedHash = Uri.encode(navigation.destinationHash)
                        val encodedName = Uri.encode(navigation.peerName)
                        val conversationRoute = ConversationNavigation.routeFor(
                            encodedDestinationHash = encodedHash,
                            encodedPeerName = encodedName,
                            fromNotification = navigation.fromNotification,
                            notificationEventId = navigation.notificationEventId,
                            threadId = navigation.threadIdHex,
                        )

                        if (navigationAction == ConversationNavigation.Action.REUSE_CURRENT) {
                            // Reuse the current conversation entry so notification provenance
                            // reaches the screen without creating a duplicate Back destination.
                            navController.navigate(conversationRoute) {
                                launchSingleTop = true
                            }
                            Log.d(
                                "ColumbaNavigation",
                                "Reused current conversation for notification entry: ${navigation.peerName}",
                            )
                        } else if (navigationAction == ConversationNavigation.Action.SKIP) {
                            Log.d(
                                "ColumbaNavigation",
                                "Already viewing conversation ${navigation.peerName} — skipping duplicate navigation",
                            )
                        } else {
                            navController.navigate(conversationRoute)
                            Log.d(
                                "ColumbaNavigation",
                                "Navigated to conversation: ${navigation.peerName} (fromNotification=${navigation.fromNotification})",
                            )
                        }
                    }
                    is PendingNavigation.AddContact -> {
                        // Navigate to contacts tab and trigger add contact dialog
                        navController.navigate(Screen.Contacts.route) {
                            popUpTo(navController.graph.startDestinationId) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                        pendingContactAdd = navigation.lxmaUrl
                        Log.d("ColumbaNavigation", "Navigated to contacts for deep link: ${navigation.lxmaUrl}")
                    }
                    is PendingNavigation.ImportIdentityFromText -> {
                        // Navigate to Identity Manager with pre-filled Base32 key
                        val encodedKey = Uri.encode(navigation.base32Text)
                        navController.navigateToEntity(
                            destination = AppDestination.IDENTITY_MANAGER,
                            route = "identity_manager?base32Key=$encodedKey",
                            identityArguments = mapOf("base32Key" to navigation.base32Text),
                        )
                        Log.d("ColumbaNavigation", "Navigated to identity import from shared text")
                    }
                    is PendingNavigation.SharedText -> {
                        sharedTextViewModel.setText(navigation.text)

                        val poppedToChats = navController.popBackStack(Screen.Chats.route, inclusive = false)
                        if (!poppedToChats) {
                            navController.navigate(Screen.Chats.route) {
                                popUpTo(navController.graph.startDestinationId) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                        Log.d("ColumbaNavigation", "Handled shared text intent")
                    }
                    is PendingNavigation.SharedImage -> {
                        sharedImageViewModel.setImages(navigation.uris)

                        val poppedToChats = navController.popBackStack(Screen.Chats.route, inclusive = false)
                        if (!poppedToChats) {
                            navController.navigate(Screen.Chats.route) {
                                popUpTo(navController.graph.startDestinationId) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                        Log.d("ColumbaNavigation", "Handled shared image intent (${navigation.uris.size} images)")
                    }
                    is PendingNavigation.IncomingCall -> {
                        // Navigate to incoming call screen
                        val encodedHash = Uri.encode(navigation.identityHash)
                        navController.navigateToIncomingCall("incoming_call/$encodedHash")
                        Log.d("ColumbaNavigation", "Navigated to incoming call: ${navigation.identityHash.take(16)}...")
                    }
                    is PendingNavigation.AnswerCall -> {
                        // Set flag to prevent callState observer from overriding navigation
                        isAnsweringCall = true
                        // Navigate to voice call screen with auto-answer flag
                        val encodedHash = Uri.encode(navigation.identityHash)
                        val route = "voice_call/$encodedHash?autoAnswer=true"
                        Log.w("ColumbaNavigation", "📞 AnswerCall handler - navigating to $route")
                        Log.w("ColumbaNavigation", "📞 Current backstack: ${navController.currentBackStackEntry?.destination?.route}")
                        navController.navigateToAnsweredCall(route)
                        Log.w("ColumbaNavigation", "📞 After navigation, current: ${navController.currentBackStackEntry?.destination?.route}")
                    }
                    is PendingNavigation.InterfaceStats -> {
                        // Navigate to interface stats screen
                        val targetRoute = "interface_stats/${navigation.interfaceId}"
                        val currentRoute = navController.currentBackStackEntry?.destination?.route
                        val currentArgs = navController.currentBackStackEntry?.arguments
                        val currentInterfaceId = currentArgs?.getLong("interfaceId")

                        if (currentRoute == "interface_stats/{interfaceId}" && currentInterfaceId == navigation.interfaceId) {
                            // Already on the SAME interface's stats screen - just signal reconnect
                            Log.d("ColumbaNavigation", "Already on stats screen for interface ${navigation.interfaceId}, skipping navigation")
                        } else {
                            // Navigate to the (different) interface's stats screen
                            navController.navigate(targetRoute) {
                                // Pop the current stats screen if we're switching between interfaces
                                if (currentRoute == "interface_stats/{interfaceId}") {
                                    popUpTo("interface_stats/{interfaceId}") { inclusive = true }
                                }
                                launchSingleTop = true
                            }
                            Log.d("ColumbaNavigation", "Navigated to interface stats: ${navigation.interfaceId}")
                        }
                    }
                    is PendingNavigation.UsbDeviceAction -> {
                        val usbManager = context.getSystemService(UsbManager::class.java)
                        val isAttached = usbManager.deviceList.values.any { it.deviceId == navigation.usbDeviceId }
                        if (isAttached) {
                            val route =
                                "usb_device_action" +
                                    "?usbDeviceId=${navigation.usbDeviceId}" +
                                    "&usbVendorId=${navigation.vendorId}" +
                                    "&usbProductId=${navigation.productId}" +
                                    "&usbDeviceName=${Uri.encode(navigation.deviceName)}" +
                                    "&pyxisVersion=${Uri.encode(navigation.pyxisVersion ?: "")}"
                            navController.navigateToEntity(
                                destination = AppDestination.USB_DEVICE_ACTION,
                                route = route,
                                identityArguments = mapOf("usbDeviceId" to navigation.usbDeviceId),
                            )
                            Log.d("ColumbaNavigation", "Navigated to USB device action: ${navigation.usbDeviceId}")
                        } else {
                            Log.d("ColumbaNavigation", "Skipped detached USB device: ${navigation.usbDeviceId}")
                        }
                    }
                    is PendingNavigation.RNodeWizardWithUsb -> {
                        // Navigate to RNode wizard with USB pre-selected
                        val route =
                            "rnode_wizard?connectionType=usb" +
                                "&usbDeviceId=${navigation.usbDeviceId}" +
                                "&usbVendorId=${navigation.vendorId}" +
                                "&usbProductId=${navigation.productId}" +
                                "&usbDeviceName=${Uri.encode(navigation.deviceName)}"
                        navController.navigateToEntity(
                            destination = AppDestination.RNODE_WIZARD,
                            route = route,
                            identityArguments = mapOf("usbDeviceId" to navigation.usbDeviceId),
                        )
                        Log.d("ColumbaNavigation", "Navigated to RNode wizard with USB: ${navigation.usbDeviceId}")
                    }
                    is PendingNavigation.DirectFlash -> {
                        // Navigate directly to flasher with skip-detection mode
                        val route =
                            "rnode_flasher?skipDetection=true" +
                                "&usbDeviceId=${navigation.usbDeviceId}" +
                                "&usbVendorId=${navigation.vendorId}" +
                                "&usbProductId=${navigation.productId}" +
                                "&usbDeviceName=${Uri.encode(navigation.deviceName)}"
                        navController.navigateToEntity(
                            destination = AppDestination.RNODE_FLASHER,
                            route = route,
                            identityArguments = mapOf("usbDeviceId" to navigation.usbDeviceId),
                        )
                        Log.d("ColumbaNavigation", "Navigated to flasher (direct): ${navigation.usbDeviceId}")
                    }
                    is PendingNavigation.NomadNetBrowser -> {
                        // False when the graph is still attaching: keep the
                        // request pending; the effect re-runs once the back
                        // stack exists.
                        if (!navController.openNomadNetPage(
                                navigation.nodeHash,
                                navigation.path,
                                requestData = navigation.requestData,
                            )
                        ) {
                            return@LaunchedEffect
                        }
                        Log.d("ColumbaNavigation", "Navigated to NomadNet browser: ${navigation.nodeHash}")
                    }
                }
                // Only clear on success so a failed navigation can be retried
                pendingNavigation.value = null
            } catch (e: Exception) {
                Log.e("ColumbaNavigation", "Failed to navigate from pending intent: $navigation", e)
            }
        }
    }

    // Bluetooth permission state
    var showPermissionBottomSheet by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Shared flag with BluetoothPermissionController to know if we've already
    // triggered a runtime permission request in a previous run.
    val bluetoothPrefs =
        remember(context) {
            context.getSharedPreferences("bluetooth_permission_prefs", Context.MODE_PRIVATE)
        }
    var hasRequestedBluetoothOnce by remember {
        mutableStateOf(
            bluetoothPrefs.getBoolean("hasRequestedBluetoothPermissions", false),
        )
    }

    // Permission launcher
    val permissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions(),
        ) { permissions ->
            // Check if any BLE permissions were granted
            val blePermissions =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    listOf(
                        Manifest.permission.BLUETOOTH_SCAN,
                        Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.BLUETOOTH_ADVERTISE,
                    )
                } else {
                    emptyList()
                }

            val blePermissionsGranted =
                permissions.filter { (permission, granted) ->
                    permission in blePermissions && granted
                }

            // If any BLE permissions were just granted, restart BLE interface
            if (blePermissionsGranted.isNotEmpty()) {
                Log.d("ColumbaNavigation", "BLE permissions granted, restarting BLE interface")
                val restartIntent =
                    Intent(context, ReticulumService::class.java).apply {
                        action = "network.columba.app.RESTART_BLE"
                    }
                context.startService(restartIntent)
            }

            val allGranted = permissions.values.all { it }
            if (!allGranted) {
                // User denied some permissions - they can still use the app,
                // but BLE features won't work
                Log.d("ColumbaNavigation", "Some permissions denied")
                hasRequestedBluetoothOnce = true
                bluetoothPrefs.edit().putBoolean("hasRequestedBluetoothPermissions", true).apply()
            }
        }

    // Check BLE permissions after onboarding is completed.
    // Only show if a Bluetooth-requiring interface (AndroidBLE or RNode) is enabled.
    // Don't show during onboarding - it's handled in OnboardingPagerScreen.
    val hasEnabledBluetoothInterface by interfaceRepository.hasEnabledBluetoothInterface.collectAsStateWithLifecycle(
        initialValue = false,
    )
    LaunchedEffect(onboardingState.hasCompletedOnboarding, hasEnabledBluetoothInterface) {
        // Only show permission sheet if activity is still active (at least STARTED)
        // to prevent BadTokenException when showing ModalBottomSheet
        if (!LifecycleGuard.isActiveForWindows(lifecycleOwner)) return@LaunchedEffect
        if (!onboardingState.hasCompletedOnboarding) return@LaunchedEffect
        if (!hasEnabledBluetoothInterface) return@LaunchedEffect
        if (BlePermissionManager.hasAllPermissions(context)) return@LaunchedEffect

        showPermissionBottomSheet = true
    }

    // Track current navigation state
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    // Tab highlight follows the owning tab of the topmost back-stack entry:
    // tab-less detail screens (e.g. announce_detail) keep the tab they were
    // opened from highlighted, and the browser entry - which always lives on
    // the NomadNet tab's stack via openNomadNetPage - lights the NomadNet tab
    // no matter which flow opened the site.
    val backStackEntries by navController.currentBackStack.collectAsStateWithLifecycle()
    val selectedTab = NavTab.selectedFor(backStackEntries?.map { entry -> entry.destination.route })

    // Observe call state for incoming calls and navigate to IncomingCallScreen.
    // Composable functions can't @Inject, so the RnsTelephony seam singleton is
    // reached through Hilt's RnsTelephonyEntryPoint. Replaces the A.9-era
    // CallCoordinatorEntryPoint now that the call observable surface lives on
    // RnsTelephony and survives the AIDL boundary.
    val telephony = remember(context) {
        EntryPointAccessors
            .fromApplication(context.applicationContext, RnsTelephonyEntryPoint::class.java)
            .telephony()
    }
    // Lifecycle-gated collection (issue #1079): a plain collectAsState() keeps
    // updating while the activity is STOPPED, so the effect below would fire
    // for a backgrounded app, navigate to the (invisible) IncomingCallScreen,
    // and cancel the presenter's full-screen-intent notification before the
    // system can show it. With collectAsStateWithLifecycle the observation
    // pauses while the activity is not visible, leaving background
    // presentation to IncomingCallPresenter; when the app is brought to the
    // front mid-call, collection resumes on the current state and this effect
    // takes over normally.
    val callState by telephony.callState.collectAsStateWithLifecycle()

    LaunchedEffect(callState) {
        when (val state = callState) {
            is CallState.Incoming -> {
                val identityHash = state.identityHash
                Log.i("MainActivity", "📞 Incoming call detected, currentRoute=$currentRoute, isAnsweringCall=$isAnsweringCall")
                val encodedHash = Uri.encode(identityHash)
                if (shouldPresentIncomingCall(state, currentRoute, isAnsweringCall)) {
                    Log.i("MainActivity", "📞 Navigating to IncomingCallScreen: $identityHash")
                    // Dismiss the notification — the user is now looking at the call screen
                    CallNotificationHelper(context).cancelIncomingCallNotification()
                    navController.navigateToIncomingCall("incoming_call/$encodedHash")
                } else {
                    Log.i("MainActivity", "📞 Skipping navigation (isAnsweringCall=$isAnsweringCall)")
                }
            }
            else -> {
                // Reset the answering flag when call state changes from Incoming
                if (isAnsweringCall) {
                    isAnsweringCall = false
                }
            }
        }
    }

    // Cold-start race (COLUMBA-8Y): LaunchedEffect(callState) can observe an
    // already-Incoming call before the NavHost attaches its navigation graph. In that
    // window navigateToIncomingCall no-ops (its no-throw contract), and because the
    // Incoming StateFlow value does not change, the callState effect does NOT re-fire
    // once the graph is live — so the incoming call would continue without ever showing
    // the incoming-call screen. Latch graph readiness and retrigger the incoming-call
    // navigation exactly once the start destination commits.
    var graphReady by remember { mutableStateOf(false) }
    LaunchedEffect(currentRoute) {
        if (currentRoute != null) {
            graphReady = true
        }
    }
    LaunchedEffect(graphReady) {
        if (!graphReady) return@LaunchedEffect
        val state = telephony.callState.value
        if (state is CallState.Incoming && shouldPresentIncomingCall(state, currentRoute, isAnsweringCall)) {
            val identityHash = state.identityHash
            val encodedHash = Uri.encode(identityHash)
            Log.i("MainActivity", "📞 Retriggering incoming-call navigation after graph attach: $identityHash")
            CallNotificationHelper(context).cancelIncomingCallNotification()
            navController.navigateToIncomingCall("incoming_call/$encodedHash")
        }
    }

    // Screens that should hide the bottom navigation bar
    val hideBottomNavScreens =
        listOf(
            Screen.Welcome.route,
            "interface_management",
            "ble_connection_status",
            "theme_management",
            "offline_maps",
        )
    val hideBottomNavPrefixes =
        listOf(
            "offline_map_download",
            "messaging/",
            // announce_detail (Node Details) intentionally keeps the nav bar:
            // it sits one tap from the tabs, and hiding the bar made returning
            // from NomadNet flows feel jarring.
            "message_detail/",
            "theme_editor",
            "rnode_wizard",
            "tcp_client_wizard",
            "rnode_flasher",
            "pyxis_updater",
            "usb_device_action",
            "voice_call/",
            "incoming_call/",
            "interface_stats/",
        )
    val shouldShowBottomNav =
        currentRoute != null &&
            currentRoute !in hideBottomNavScreens &&
            hideBottomNavPrefixes.none { currentRoute.startsWith(it) }

    // Single owner of the bottom edge: the NavHost below pads by this inset,
    // so screens must not reserve their own bottom clearance. When the IME is
    // up the keyboard paints the reserved region; otherwise the NavigationBar
    // does. Screens that hide the bar keep their own system nav-strip padding
    // (the Scaffold's inset consumption is a no-op when the bar is absent).
    val rootDensity = LocalDensity.current
    val imeBottom = with(rootDensity) { WindowInsets.ime.getBottom(rootDensity).toDp() }
    val navClearance = if (shouldShowBottomNav) bottomBarClearance() else 0.dp
    val bottomInset = maxOf(imeBottom, navClearance)

    // User-configurable bottom bar tabs (Settings pinned last, max NavTab.MAX_TABS).
    // The NomadNet tab is a normal tab: the bar stays visible while browsing pages.
    val bottomNavTabs = settingsState.bottomNavTabs

    // Double-back-to-exit state: first back press on a root tab shows a toast,
    // second press within 2 seconds finishes the activity.
    // The BackHandler is placed inside each root tab's appComposable() so it takes
    // priority over NavHost's internal back-stack popping between tabs.
    var backPressedOnce by remember(currentRoute) { mutableStateOf(false) }

    // Auto-reset the flag after 2 seconds
    LaunchedEffect(backPressedOnce) {
        if (backPressedOnce) {
            kotlinx.coroutines.delay(2000)
            backPressedOnce = false
        }
    }

    @Composable
    fun DoubleBackToExitHandler(route: String) {
        BackHandler(enabled = currentRoute == route) {
            if (backPressedOnce) {
                (context as? FragmentActivity)?.finish()
            } else {
                backPressedOnce = true
                Toast.makeText(context, context.getString(R.string.toast_press_back_to_exit), Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Shared body of the two chats-family bottom-nav destinations: the regular
    // Chats tab (Text|Voice selector) and the dedicated Voice phone tab
    // (voiceOnly). Navigation callbacks are identical; only the screen mode
    // differs, so both entries stay in lockstep automatically.
    @Composable
    fun ChatsDestination(voiceOnly: Boolean) {
        val identityViewModel: IdentityViewModel = hiltViewModel()
        ChatsBinding(
            voiceOnly = voiceOnly,
            navController = navController,
            mapViewModel = mapViewModel,
            displayName = settingsState.displayName,
            identityViewModel = identityViewModel,
        )
    }

    // The Identity/Network Status tab's navigation destination: collects the
    // :app-resident ViewModels and wires IdentityScreen's state+callbacks seam.
    @Composable
    fun IdentityNetworkStatusDestination(onBackClick: () -> Unit) {
        val debugViewModel: DebugViewModel = hiltViewModel()
        val bleConnectionsViewModel: network.columba.app.viewmodel.BleConnectionsViewModel =
            hiltViewModel()
        val debugInfo by debugViewModel.debugInfo.collectAsStateWithLifecycle()
        val networkStatus by debugViewModel.networkStatus.collectAsStateWithLifecycle()
        val testResult by debugViewModel.testAnnounceResult.collectAsStateWithLifecycle()
        val isRestarting by debugViewModel.isRestarting.collectAsStateWithLifecycle()
        val bleConnectionsState by bleConnectionsViewModel.uiState.collectAsStateWithLifecycle()
        // The Bluetooth permission controller stays :app-resident (it needs
        // :rns-host's BlePermissionManager); the moved IdentityScreen consumes
        // its two outcomes as plain callbacks.
        val btEnableLauncher =
            rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartActivityForResult(),
            ) { result ->
                // Bluetooth state will be updated automatically via flow
                Log.d("IdentityScreen", "Bluetooth enable result: ${result.resultCode}")
            }
        val btController = rememberBluetoothPermissionController(
            onEnableRequested = { _ ->
                bleConnectionsViewModel.getEnableBluetoothIntent()?.let { intent ->
                    btEnableLauncher.launch(intent)
                }
            },
            onOpenSettingsRequested = { ctx ->
                ctx.startActivity(bleConnectionsViewModel.getBluetoothSettingsIntent())
            },
        )
        IdentityScreen(
            onBackClick = onBackClick,
            debugInfo = debugInfo,
            networkStatus = networkStatus,
            testResult = testResult,
            isRestarting = isRestarting,
            isSharedInstance = settingsState.isSharedInstance,
            sharedInstanceOnline = settingsState.sharedInstanceOnline,
            bleConnectionsState = bleConnectionsState,
            onRefreshDebugInfo = debugViewModel::refreshDebugInfo,
            onShutdownService = debugViewModel::shutdownService,
            onRestartService = debugViewModel::restartService,
            onCreateTestAnnounce = debugViewModel::createTestAnnounce,
            onClearTestResult = debugViewModel::clearTestResult,
            onFindInterfaceId = { debugViewModel.findInterfaceIdByName(it) },
            onEnableBluetooth = btController.onEnableClick,
            onOpenBluetoothSettings = btController.onOpenSettingsClick,
            onNavigateToBleStatus = {
                navController.navigate("ble_connection_status")
            },
            onNavigateToInterfaceStats = { interfaceId ->
                navController.navigate("interface_stats/$interfaceId")
            },
            onNavigateToInterfaceManagement = {
                navController.navigate("interface_management")
            },
        )
    }

    // The Contacts tab's navigation destination: collects the :app-resident
    // ViewModels and wires ContactsScreen's state+callbacks seam. The Network
    // tab's announce stream stays :app-resident (AnnounceStreamViewModel +
    // paging), supplied as the screen's composable slot.
    @Composable
    fun ContactsDestination(
        pendingDeepLinkContact: String?,
        onDeepLinkContactProcessed: () -> Unit,
    ) {
        ContactsBinding(
            pendingDeepLinkContact = pendingDeepLinkContact,
            onDeepLinkContactProcessed = onDeepLinkContactProcessed,
            navController = navController,
            mapViewModel = mapViewModel,
        )
    }

    ColumbaTheme(
        darkTheme = settingsState.themeMode.resolveDark(isSystemInDarkTheme()),
        selectedTheme = settingsState.selectedTheme,
    ) {
        // Prompt for precise location when the user has enabled location sharing
        // and chosen precise precision but only approximate access is granted.
        // Fires on app start, after a settings import, and when sharing/precision
        // changes — all surface as the persisted settings (issues #855, #991).
        // Gated on locationSharingEnabled so users who never opted into sharing
        // aren't nagged (issue #991). Hosted inside ColumbaTheme so the sheet
        // matches the app's light/dark theme.
        network.columba.app.ui.components.PreciseLocationPermissionPrompt(
            locationSharingEnabled = settingsState.locationSharingEnabled,
            locationPrecisionRadius = settingsState.locationPrecisionRadius,
            enabled = !settingsState.isLoading && onboardingState.hasCompletedOnboarding,
            dismissed = settingsState.preciseLocationPromptDismissed,
            onDismiss = { settingsViewModel.dismissPreciseLocationPrompt() },
        )
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            @Suppress("UnusedMaterial3ScaffoldPaddingParameter")
            Scaffold(
                bottomBar = {
                    if (shouldShowBottomNav) {
                        NavigationBar {
                            bottomNavTabs.forEach { tab ->
                                NavigationBarItem(
                                    icon = { Icon(tab.icon, contentDescription = null) },
                                    label = { Text(stringResource(tab.labelRes)) },
                                    selected = selectedTab == tab,
                                    onClick = {
                                        navController.navigateToTab(tab)
                                    },
                                )
                            }
                        }
                    }
                },
            ) { _ ->
                // Inner screens have their own Scaffolds with TopAppBars that handle content padding
                Column(
                    modifier = Modifier.fillMaxSize(),
                ) {
                    OfflineModeBanner(
                        networkStatus = settingsState.networkStatus,
                        isRestarting = settingsState.isRestarting,
                        onReconnect = { settingsViewModel.restartService() },
                        hasCompletedOnboarding = onboardingState.hasCompletedOnboarding,
                    )
                    val resolvedStartDestination = startDestination
                    if (resolvedStartDestination == null) {
                        Box(modifier = Modifier.weight(1f))
                    } else {
                        NavHost(
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .padding(bottom = bottomInset)
                                    .consumeWindowInsets(PaddingValues(bottom = bottomInset)),
                            navController = navController,
                            startDestination = resolvedStartDestination,
                            enterTransition = { fadeIn(tween(150)) },
                            exitTransition = { fadeOut(tween(75)) },
                            popEnterTransition = { fadeIn(tween(150)) },
                            popExitTransition = { fadeOut(tween(75)) },
                        ) {
                            appComposable(AppDestination.WELCOME) {
                                OnboardingBinding(navController)
                            }
                            appComposable(AppDestination.IDENTITY_UNLOCK) {
                                val unlockViewModel: IdentityUnlockViewModel = hiltViewModel()
                                IdentityUnlockDestination(
                                    onResolved = {
                                        // ColumbaApplication bailed out of Reticulum init when
                                        // the key decrypt failed at cold-start. Now that the
                                        // re-wrap put a usable encryptedKeyData back on the row,
                                        // kick the service so the native stack comes up with
                                        // the restored identity — otherwise the user lands on
                                        // Chats with read-only history and sends silently fail.
                                        settingsViewModel.restartService()
                                        navController.navigate(Screen.Chats.route) {
                                            popUpTo(Screen.IdentityUnlock.route) { inclusive = true }
                                        }
                                    },
                                    onCancel = null,
                                    unlockViewModel = unlockViewModel,
                                )
                            }

                            appComposable(AppDestination.CHATS) {
                                DoubleBackToExitHandler(Screen.Chats.route)
                                ChatsDestination(voiceOnly = false)
                            }

                            appComposable(AppDestination.VOICE_CALLS) {
                                DoubleBackToExitHandler(AppDestination.VOICE_CALLS.routePattern)
                                ChatsDestination(voiceOnly = true)
                            }

                            callDetailsDestination(navController)

                            appComposable(
                                AppDestination.ANNOUNCES,
                                arguments =
                                    listOf(
                                        navArgument("filterType") {
                                            type = NavType.StringType
                                            nullable = true
                                            defaultValue = null
                                        },
                                    ),
                            ) { backStackEntry ->
                                val filterType = backStackEntry.arguments?.getString("filterType")
                                val announceViewModel: AnnounceStreamViewModel = hiltViewModel()
                                announceViewModel.presentation.Bind()
                                val streamSearchQuery by announceViewModel.searchQuery.collectAsStateWithLifecycle()
                                val streamNodeTypes by announceViewModel.selectedNodeTypes.collectAsStateWithLifecycle()
                                val streamShowAudio by announceViewModel.showAudioAnnounces.collectAsStateWithLifecycle()
                                val streamInterfaceTypes by announceViewModel.selectedInterfaceTypes.collectAsStateWithLifecycle()
                                val streamReachableCount by announceViewModel.reachableAnnounceCount.collectAsStateWithLifecycle()
                                val streamNewCount by announceViewModel.newAnnounceCount.collectAsStateWithLifecycle()
                                val streamWindowRefreshPending by announceViewModel.windowRefreshPending.collectAsStateWithLifecycle()
                                val streamRowEdits by announceViewModel.rowEdits.collectAsStateWithLifecycle()
                                val streamIsAnnouncing by announceViewModel.isAnnouncing.collectAsStateWithLifecycle()
                                val streamAnnounceSuccess by announceViewModel.announceSuccess.collectAsStateWithLifecycle()
                                val streamAnnounceError by announceViewModel.announceError.collectAsStateWithLifecycle()
                                AnnounceStreamScreen(
                                    announces = announceViewModel.announces,
                                    searchQuery = streamSearchQuery,
                                    onSearchQueryChange = { announceViewModel.searchQuery.value = it },
                                    selectedNodeTypes = streamNodeTypes,
                                    showAudioAnnounces = streamShowAudio,
                                    selectedInterfaceTypes = streamInterfaceTypes,
                                    onNodeTypesChange = announceViewModel::updateSelectedNodeTypes,
                                    onShowAudioChange = announceViewModel::updateShowAudioAnnounces,
                                    onInterfaceTypesChange = announceViewModel::updateSelectedInterfaceTypes,
                                    reachableCount = streamReachableCount,
                                    newAnnouncesCount = streamNewCount,
                                    windowRefreshPending = streamWindowRefreshPending,
                                    rowEdits = streamRowEdits,
                                    isAnnouncing = streamIsAnnouncing,
                                    announceSuccess = streamAnnounceSuccess,
                                    announceError = streamAnnounceError,
                                    onTriggerAnnounce = announceViewModel::triggerAnnounce,
                                    onRefreshAnnounces = announceViewModel::refreshAnnounces,
                                    onToggleContact = { hash -> announceViewModel.toggleContact(hash) },
                                    onDeleteAnnounce = announceViewModel::deleteAnnounce,
                                    onDeleteAllAnnounces = announceViewModel::deleteAllAnnounces,
                                    initialFilterType = filterType,
                                    onPeerClick = { destinationHash, _ ->
                                        val encodedHash = Uri.encode(destinationHash)
                                        navController.navigate("announce_detail/$encodedHash")
                                    },
                                    onStartChat = { destinationHash, peerName ->
                                        val encodedHash = Uri.encode(destinationHash)
                                        val encodedName = Uri.encode(peerName)
                                        navController.navigate("messaging/$encodedHash/$encodedName")
                                    },
                                )
                            }

                            appComposable(AppDestination.CONTACTS) {
                                DoubleBackToExitHandler(Screen.Contacts.route)
                                ContactsDestination(
                                    pendingDeepLinkContact = pendingContactAdd,
                                    onDeepLinkContactProcessed = { pendingContactAdd = null },
                                )
                            }

                            appComposable(AppDestination.MAP) {
                                DoubleBackToExitHandler(Screen.Map.route)
                                MapBinding(
                                    mapViewModel = mapViewModel,
                                    onNavigateToConversation = { destinationHash ->
                                        // Navigate to messaging screen with the contact
                                        val encodedHash = Uri.encode(destinationHash)
                                        // Use a placeholder name - the messaging screen will fetch the actual name
                                        navController.navigate("messaging/$encodedHash/Contact")
                                    },
                                    onNavigateToOfflineMaps = {
                                        navController.navigate("offline_maps")
                                    },
                                    onNavigateToRNodeWizardWithParams = { frequency, bandwidth, sf, cr ->
                                        navController.navigate(
                                            "rnode_wizard?loraFrequency=${frequency ?: -1L}" +
                                                "&loraBandwidth=${bandwidth ?: -1}" +
                                                "&loraSf=${sf ?: -1}" +
                                                "&loraCr=${cr ?: -1}",
                                        )
                                    },
                                    permissionSheetDismissed = mapPermissionSheetDismissed,
                                    onPermissionSheetDismissed = { mapPermissionSheetDismissed = true },
                                    permissionCardDismissed = mapPermissionCardDismissed,
                                    onPermissionCardDismissed = { mapPermissionCardDismissed = true },
                                )
                            }

                            // Map with focus location (for discovered interfaces)
                            appComposable(
                                AppDestination.MAP_FOCUS,
                                arguments =
                                    listOf(
                                        navArgument("lat") {
                                            type = NavType.FloatType
                                            defaultValue = 0f
                                        },
                                        navArgument("lon") {
                                            type = NavType.FloatType
                                            defaultValue = 0f
                                        },
                                        navArgument("label") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                        },
                                        navArgument("type") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                        },
                                        navArgument("height") {
                                            type = NavType.FloatType
                                            defaultValue = Float.NaN
                                        },
                                        navArgument("reachableOn") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                        },
                                        navArgument("port") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                        navArgument("frequency") {
                                            type = NavType.LongType
                                            defaultValue = -1L
                                        },
                                        navArgument("bandwidth") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                        navArgument("sf") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                        navArgument("cr") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                        navArgument("modulation") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                        },
                                        navArgument("status") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                        },
                                        navArgument("lastHeard") {
                                            type = NavType.LongType
                                            defaultValue = -1L
                                        },
                                        navArgument("hops") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                    ),
                            ) { backStackEntry ->
                                val lat = backStackEntry.arguments?.getFloat("lat")?.toDouble()
                                val lon = backStackEntry.arguments?.getFloat("lon")?.toDouble()
                                val label = backStackEntry.arguments?.getString("label")
                                val type = backStackEntry.arguments?.getString("type")
                                val height = backStackEntry.arguments?.getFloat("height")?.toDouble()
                                val reachableOn = backStackEntry.arguments?.getString("reachableOn")
                                val port = backStackEntry.arguments?.getInt("port")
                                val frequency = backStackEntry.arguments?.getLong("frequency")
                                val bandwidth = backStackEntry.arguments?.getInt("bandwidth")
                                val sf = backStackEntry.arguments?.getInt("sf")
                                val cr = backStackEntry.arguments?.getInt("cr")
                                val modulation = backStackEntry.arguments?.getString("modulation")
                                val status = backStackEntry.arguments?.getString("status")
                                val lastHeard = backStackEntry.arguments?.getLong("lastHeard")
                                val hops = backStackEntry.arguments?.getInt("hops")

                                // Build FocusInterfaceDetails if we have valid lat/lon
                                val focusDetails =
                                    buildFocusInterfaceDetails(
                                        lat = lat,
                                        lon = lon,
                                        label = label,
                                        type = type,
                                        height = height,
                                        reachableOn = reachableOn,
                                        port = port,
                                        frequency = frequency,
                                        bandwidth = bandwidth,
                                        sf = sf,
                                        cr = cr,
                                        modulation = modulation,
                                        status = status,
                                        lastHeard = lastHeard,
                                        hops = hops,
                                    )

                                MapBinding(
                                    mapViewModel = mapViewModel,
                                    onNavigateToConversation = { destinationHash ->
                                        val encodedHash = Uri.encode(destinationHash)
                                        navController.navigate("messaging/$encodedHash/Contact")
                                    },
                                    onNavigateToOfflineMaps = {
                                        navController.navigate("offline_maps")
                                    },
                                    onNavigateToRNodeWizardWithParams = { frequency, bandwidth, sf, cr ->
                                        navController.navigate(
                                            "rnode_wizard?loraFrequency=${frequency ?: -1L}" +
                                                "&loraBandwidth=${bandwidth ?: -1}" +
                                                "&loraSf=${sf ?: -1}" +
                                                "&loraCr=${cr ?: -1}",
                                        )
                                    },
                                    focusLatitude = if (lat != 0.0) lat else null,
                                    focusLongitude = if (lon != 0.0) lon else null,
                                    focusLabel = label?.ifEmpty { null },
                                    focusInterfaceDetails = focusDetails,
                                    permissionSheetDismissed = mapPermissionSheetDismissed,
                                    onPermissionSheetDismissed = { mapPermissionSheetDismissed = true },
                                    permissionCardDismissed = mapPermissionCardDismissed,
                                    onPermissionCardDismissed = { mapPermissionCardDismissed = true },
                                )
                            }

                            appComposable(AppDestination.IDENTITY) {
                                IdentityNetworkStatusDestination(
                                    onBackClick = { navController.popBackStack() },
                                )
                            }

                            appComposable(AppDestination.SETTINGS) {
                                DoubleBackToExitHandler(Screen.Settings.route)
                                val context = androidx.compose.ui.platform.LocalContext.current
                                val blockedUsersViewModel: BlockedUsersViewModel = hiltViewModel()
                                val identityViewModel: IdentityViewModel = hiltViewModel()
                                val blockedPeerCount by blockedUsersViewModel.blockedPeerCount.collectAsStateWithLifecycle()
                                val identityUiState by identityViewModel.uiState.collectAsStateWithLifecycle()
                                val qrCodeData = (identityUiState as? IdentityUiState.Ready)?.qrCodeData
                                val identityIsLoading = identityUiState is IdentityUiState.Loading
                                val identityError = (identityUiState as? IdentityUiState.Error)?.message
                                val threadsEnabled by settingsViewModel.threadsEnabled.collectAsStateWithLifecycle()
                                val appLockSettings by settingsViewModel.appLockSettings.collectAsStateWithLifecycle()
                                val telemetryCollectorMessages = settingsViewModel.telemetryCollectorMessage
                                val sharedInstanceAccessEvents = settingsViewModel.sharedInstanceAccessEvents
                                var pendingCrashReport by remember {
                                    mutableStateOf<CrashReport?>(null)
                                }
                                LaunchedEffect(Unit) {
                                    if (crashReportManager.hasPendingCrashReport()) {
                                        pendingCrashReport = crashReportManager.getPendingCrashReport()
                                    }
                                }
                                val systemInfo =
                                    remember(
                                        settingsState.identityHash,
                                        settingsState.reticulumVersion,
                                        settingsState.lxmfVersion,
                                        settingsState.bleReticulumVersion,
                                        settingsState.lxstVersion,
                                    ) {
                                        DeviceInfoUtil.getSystemInfo(
                                            context = context,
                                            identityHash = settingsState.identityHash,
                                            reticulumVersion = settingsState.reticulumVersion,
                                            lxmfVersion = settingsState.lxmfVersion,
                                            bleReticulumVersion = settingsState.bleReticulumVersion,
                                            lxstVersion = settingsState.lxstVersion,
                                        )
                                    }
                                SettingsScreen(
                                    state = SettingsContactsState(settingsState, settingsViewModel),
                                    systemInfo = systemInfo,
                                    threadsEnabled = threadsEnabled,
                                    appLockEnabled = appLockSettings.enabled,
                                    appLockRelockIntervalMinutes = appLockSettings.relockIntervalMinutes,
                                    blockedPeerCount = blockedPeerCount,
                                    qrCodeData = qrCodeData,
                                    identityIsLoading = identityIsLoading,
                                    identityError = identityError,
                                    onRetryIdentity = identityViewModel::retry,
                                    pendingCrashReport = pendingCrashReport,
                                    onGenerateBugReport = { info, report ->
                                        crashReportManager.generateBugReport(info, report)
                                    },
                                    onClearPendingCrashReport = {
                                        crashReportManager.clearPendingCrashReport()
                                        pendingCrashReport = null
                                    },
                                    telemetryCollectorMessages = telemetryCollectorMessages,
                                    sharedInstanceAccessEvents = sharedInstanceAccessEvents,
                                    identityShareTextProvider = { identityViewModel.shareText(it) },
                                    crashReportingAvailable = BuildConfig.CRASH_REPORTING_AVAILABLE,
                                    onSetBlockUnknownSenders = settingsViewModel::setBlockUnknownSenders,
                                    onSetAllowCallsFromContactsOnly = settingsViewModel::setAllowCallsFromContactsOnly,
                                    onSetNotificationPrivacyLevel = settingsViewModel::setNotificationPrivacyLevel,
                                    onSetAppLockEnabled = settingsViewModel::setAppLockEnabled,
                                    onSetAppLockRelockInterval = settingsViewModel::setAppLockRelockInterval,
                                    onSetNotificationsEnabled = settingsViewModel::setNotificationsEnabled,
                                    onSetAllowVoiceCalls = settingsViewModel::setAllowVoiceCalls,
                                    onToggleAutoAnnounce = settingsViewModel::toggleAutoAnnounce,
                                    onSetAnnounceInterval = settingsViewModel::setAnnounceInterval,
                                    onTriggerManualAnnounce = settingsViewModel::triggerManualAnnounce,
                                    onSetLocationSharingEnabled = settingsViewModel::setLocationSharingEnabled,
                                    onStopSharingWith = settingsViewModel::stopSharingWith,
                                    onStopAllSharing = settingsViewModel::stopAllSharing,
                                    onSetDefaultSharingDuration = settingsViewModel::setDefaultSharingDuration,
                                    onSetLocationPrecisionRadius = settingsViewModel::setLocationPrecisionRadius,
                                    onSetTelemetryCollectorEnabled = settingsViewModel::setTelemetryCollectorEnabled,
                                    onSetTelemetryCollectorAddress = settingsViewModel::setTelemetryCollectorAddress,
                                    onSetTelemetrySendInterval = settingsViewModel::setTelemetrySendInterval,
                                    onSendTelemetryNow = settingsViewModel::sendTelemetryNow,
                                    onSetTelemetryRequestEnabled = settingsViewModel::setTelemetryRequestEnabled,
                                    onSetTelemetryRequestInterval = settingsViewModel::setTelemetryRequestInterval,
                                    onRequestTelemetryNow = settingsViewModel::requestTelemetryNow,
                                    onSetTelemetryHostModeEnabled = settingsViewModel::setTelemetryHostModeEnabled,
                                    onSetTelemetryAllowedRequesters = settingsViewModel::setTelemetryAllowedRequesters,
                                    onSetMapSourceHttpEnabled = settingsViewModel::setMapSourceHttpEnabled,
                                    onSetMapSourceRmspEnabled = settingsViewModel::setMapSourceRmspEnabled,
                                    onSetMapMarkerDeclutterEnabled = settingsViewModel::setMapMarkerDeclutterEnabled,
                                    onSetDefaultDeliveryMethod = settingsViewModel::setDefaultDeliveryMethod,
                                    onSetTryPropagationOnFail = settingsViewModel::setTryPropagationOnFail,
                                    onSetAutoSelectPropagationNode = settingsViewModel::setAutoSelectPropagationNode,
                                    onAddManualPropagationNode = settingsViewModel::addManualPropagationNode,
                                    onSetAutoRetrieveEnabled = settingsViewModel::setAutoRetrieveEnabled,
                                    onSetRetrievalIntervalSeconds = settingsViewModel::setRetrievalIntervalSeconds,
                                    onSyncNow = settingsViewModel::syncNow,
                                    onSetIncomingMessageSizeLimit = settingsViewModel::setIncomingMessageSizeLimit,
                                    onSetSortMessagesBySentTime = settingsViewModel::setSortMessagesBySentTime,
                                    onSetImageCompressionPreset = settingsViewModel::setImageCompressionPreset,
                                    onSetBottomNavTabs = settingsViewModel::setBottomNavTabs,
                                    onSetTheme = settingsViewModel::setTheme,
                                    onSetThemeMode = settingsViewModel::setThemeMode,
                                    onSetBatteryProfile = settingsViewModel::setBatteryProfile,
                                    onSetTransportNodeEnabled = settingsViewModel::setTransportNodeEnabled,
                                    onSetShareInstanceHostingEnabled = settingsViewModel::setShareInstanceHostingEnabled,
                                    onRestartReticulum = settingsViewModel::restartService,
                                    onSetCrashReportingEnabled = settingsViewModel::setCrashReportingEnabled,
                                    onSetThreadsEnabled = settingsViewModel::setThreadsEnabled,
                                    onSetAnnounceFilterEnabled = settingsViewModel::setAnnounceFilterEnabled,
                                    onSetAutoStartOnBoot = settingsViewModel::setAutoStartOnBoot,
                                    copyrightYear = BuildConfig.COPYRIGHT_YEAR,
                                    onCanAuthenticateWithCredential = {
                                        androidx.biometric.BiometricManager.from(context).canAuthenticate(
                                            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK or
                                                androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                                        ) == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
                                    },
                                    onCheckForUpdates = settingsViewModel::checkForUpdates,
                                    onSetIncludePrereleaseUpdates = settingsViewModel::setIncludePrereleaseUpdates,
                                    onToggleCardExpanded = settingsViewModel::toggleCardExpanded,
                                    onToggleQrDialog = settingsViewModel::toggleQrDialog,
                                    onToggleSharedInstanceBannerExpanded = settingsViewModel::toggleSharedInstanceBannerExpanded,
                                    onTogglePreferOwnInstance = settingsViewModel::togglePreferOwnInstance,
                                    onSaveRpcKey = settingsViewModel::saveRpcKey,
                                    onCopySharedInstanceAccessConfig = settingsViewModel::copySharedInstanceAccessConfig,
                                    onSwitchToSharedInstance = settingsViewModel::switchToSharedInstance,
                                    onDismissSharedInstanceAvailable = settingsViewModel::dismissSharedInstanceAvailable,
                                    onNavigateToInterfaces = {
                                        navController.navigate("interface_management")
                                    },
                                    onNavigateToBleConnections = {
                                        navController.navigate("ble_connection_status")
                                    },
                                    onNavigateToIdentity = {
                                        navController.navigate("my_identity")
                                    },
                                    onNavigateToNetworkStatus = {
                                        navController.navigate("network_status")
                                    },
                                    onNavigateToIdentityManager = {
                                        navController.navigate("identity_manager")
                                    },
                                    onNavigateToNotifications = {
                                        navController.navigate("notification_settings")
                                    },
                                    onNavigateToCustomThemes = {
                                        navController.navigate("theme_management")
                                    },
                                    onNavigateToPropagationNodes = {
                                        navController.navigate("propagation_nodes")
                                    },
                                    onNavigateToMigration = {
                                        navController.navigate("migration")
                                    },
                                    onNavigateToApkSharing = {
                                        navController.navigate("apk_sharing")
                                    },
                                    onNavigateToAnnounces = { filterType ->
                                        val route =
                                            if (filterType != null) {
                                                "${Screen.Announces.route}?filterType=$filterType"
                                            } else {
                                                Screen.Announces.route
                                            }
                                        navController.navigate(route) {
                                            popUpTo(navController.graph.startDestinationId) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = false // Don't restore state so filter applies
                                        }
                                    },
                                    onNavigateToFlasher = {
                                        navController.navigate("rnode_flasher")
                                    },
                                    onNavigateToPyxisUpdater = {
                                        navController.navigate("pyxis_updater")
                                    },
                                    onNavigateToBlockedUsers = {
                                        navController.navigate("blocked_users")
                                    },
                                    onNavigateToAnnounceFilter = {
                                        navController.navigate("announce_filter")
                                    },
                                )
                            }

                            appComposable(
                                AppDestination.USB_DEVICE_ACTION,
                                arguments =
                                    listOf(
                                        navArgument("usbDeviceId") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                        navArgument("usbVendorId") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                        navArgument("usbProductId") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                        navArgument("usbDeviceName") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                            nullable = true
                                        },
                                        navArgument("pyxisVersion") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                            nullable = true
                                        },
                                    ),
                            ) { backStackEntry ->
                                val usbDeviceId = backStackEntry.arguments?.getInt("usbDeviceId") ?: -1
                                val usbVendorId = backStackEntry.arguments?.getInt("usbVendorId") ?: -1
                                val usbProductId = backStackEntry.arguments?.getInt("usbProductId") ?: -1
                                val usbDeviceName = backStackEntry.arguments?.getString("usbDeviceName") ?: "USB Device"
                                val pyxisVersion = backStackEntry.arguments?.getString("pyxisVersion")?.ifBlank { null }

                                // State for disable transport operation
                                val context = androidx.compose.ui.platform.LocalContext.current
                                val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
                                var isDisablingTransport by androidx.compose.runtime.remember {
                                    androidx.compose.runtime.mutableStateOf(false)
                                }
                                var disableTransportResult: Boolean? by androidx.compose.runtime.remember {
                                    androidx.compose.runtime.mutableStateOf(null)
                                }

                                network.columba.app.ui.screens.UsbDeviceActionScreen(
                                    deviceName = usbDeviceName,
                                    pyxisVersion = pyxisVersion,
                                    isEsp32S3Candidate =
                                        network.columba.app.rns.host.flasher.ESPToolFlasher.isNativeUsbDevice(
                                            usbVendorId,
                                            usbProductId,
                                        ),
                                    onNavigateBack = { navController.popBackStack() },
                                    onUpdatePyxis = {
                                        navController.navigate("pyxis_updater?usbDeviceId=$usbDeviceId") {
                                            popUpTo("usb_device_action") { inclusive = true }
                                        }
                                    },
                                    onFlashFirmware = {
                                        val route =
                                            "rnode_flasher" +
                                                "?usbDeviceId=$usbDeviceId" +
                                                "&usbVendorId=$usbVendorId" +
                                                "&usbProductId=$usbProductId" +
                                                "&usbDeviceName=${Uri.encode(usbDeviceName)}"
                                        navController.navigate(route) {
                                            popUpTo("usb_device_action") { inclusive = true }
                                        }
                                    },
                                    onConfigureRNode = {
                                        val route =
                                            "rnode_wizard?connectionType=usb" +
                                                "&usbDeviceId=$usbDeviceId" +
                                                "&usbVendorId=$usbVendorId" +
                                                "&usbProductId=$usbProductId" +
                                                "&usbDeviceName=${Uri.encode(usbDeviceName)}"
                                        navController.navigate(route) {
                                            popUpTo("usb_device_action") { inclusive = true }
                                        }
                                    },
                                    onConfigureTransport = {
                                        val route =
                                            "rnode_wizard?connectionType=usb" +
                                                "&transportMode=true" +
                                                "&usbDeviceId=$usbDeviceId" +
                                                "&usbVendorId=$usbVendorId" +
                                                "&usbProductId=$usbProductId" +
                                                "&usbDeviceName=${Uri.encode(usbDeviceName)}"
                                        navController.navigate(route) {
                                            popUpTo("usb_device_action") { inclusive = true }
                                        }
                                    },
                                    onDisableTransport = {
                                        isDisablingTransport = true
                                        coroutineScope.launch {
                                            val flasher =
                                                network.columba.app.rns.host.flasher
                                                    .RNodeFlasher(context)
                                            val success = flasher.tncModeController.disableTncMode(usbDeviceId)
                                            isDisablingTransport = false
                                            disableTransportResult = success
                                        }
                                    },
                                    isDisablingTransport = isDisablingTransport,
                                    disableTransportResult = disableTransportResult,
                                    onDismissDisableResult = { disableTransportResult = null },
                                )
                            }

                            appComposable(
                                AppDestination.PYXIS_UPDATER,
                                arguments =
                                    listOf(
                                        navArgument("packageUri") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                            nullable = true
                                        },
                                        navArgument("usbDeviceId") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                    ),
                            ) { backStackEntry ->
                                val pyxisViewModel: PyxisUpdaterViewModel = hiltViewModel()
                                PyxisUpdaterScreen(
                                    onNavigateBack = { navController.popBackStack() },
                                    initialPackageUri = backStackEntry.arguments?.getString("packageUri"),
                                    initialDeviceId =
                                        backStackEntry.arguments?.getInt("usbDeviceId")?.takeIf { it >= 0 },
                                    state = pyxisViewModel.state.collectAsStateWithLifecycle().value,
                                    actions = pyxisViewModel,
                                )
                            }

                            appComposable(
                                AppDestination.RNODE_FLASHER,
                                arguments =
                                    listOf(
                                        navArgument("skipDetection") {
                                            type = NavType.BoolType
                                            defaultValue = false
                                        },
                                        navArgument("tncConfigOnly") {
                                            type = NavType.BoolType
                                            defaultValue = false
                                        },
                                        navArgument("usbDeviceId") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                        navArgument("usbVendorId") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                        navArgument("usbProductId") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                        navArgument("usbDeviceName") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                            nullable = true
                                        },
                                    ),
                            ) { backStackEntry ->
                                val skipDetection = backStackEntry.arguments?.getBoolean("skipDetection") ?: false
                                val tncConfigOnly = backStackEntry.arguments?.getBoolean("tncConfigOnly") ?: false
                                val usbDeviceId = backStackEntry.arguments?.getInt("usbDeviceId") ?: -1
                                val flasherViewModel: FlasherViewModel = hiltViewModel()
                                RNodeFlasherScreen(
                                    onNavigateBack = { navController.popBackStack() },
                                    onComplete = { navController.popBackStack() },
                                    onNavigateToRNodeWizard = {
                                        navController.navigate("rnode_wizard")
                                    },
                                    skipDetection = skipDetection,
                                    tncConfigOnly = tncConfigOnly,
                                    preselectedUsbDeviceId = if (usbDeviceId > 0) usbDeviceId else null,
                                    state = flasherViewModel.state.collectAsStateWithLifecycle().value,
                                    actions = flasherViewModel,
                                )
                            }

                            appComposable(AppDestination.INTERFACE_MANAGEMENT) {
                                val viewModel: InterfaceManagementViewModel = hiltViewModel()
                                viewModel.presentation.Bind()
                                val importViewModel: InterfaceImportViewModel = hiltViewModel()
                                val state by viewModel.state.collectAsStateWithLifecycle()
                                val configState by viewModel.configState.collectAsStateWithLifecycle()
                                val importState by importViewModel.state.collectAsStateWithLifecycle()
                                val actions =
                                    remember(viewModel, importViewModel) {
                                        object : InterfaceManagementActions {
                                            override fun refreshExternalPendingChanges() {
                                                viewModel.refreshExternalPendingChanges()
                                            }

                                            override fun exportConfigText(interfaceEntity: InterfaceEntity): String? =
                                                viewModel.exportConfigText(interfaceEntity)

                                            override fun dismissBlePermissionRequest() {
                                                viewModel.dismissBlePermissionRequest()
                                            }

                                            override fun updateBlePermissions(granted: Boolean) {
                                                viewModel.updateBlePermissions(granted)
                                            }

                                            override fun applyChanges() {
                                                viewModel.applyChanges()
                                            }

                                            override fun toggleInterface(
                                                id: Long,
                                                enabled: Boolean,
                                                hasPermissions: Boolean,
                                            ) {
                                                viewModel.toggleInterface(id, enabled, hasPermissions)
                                            }

                                            override fun showEditDialog(interfaceEntity: InterfaceEntity) {
                                                viewModel.showEditDialog(interfaceEntity)
                                            }

                                            override fun deleteInterface(id: Long) {
                                                viewModel.deleteInterface(id)
                                            }

                                            override fun hideDialog() {
                                                viewModel.hideDialog()
                                            }

                                            override fun saveInterface() {
                                                viewModel.saveInterface()
                                            }

                                            override fun updateConfigState(update: (InterfaceConfigState) -> InterfaceConfigState) {
                                                viewModel.updateConfigState(update)
                                            }

                                            override fun clearSuccess() {
                                                viewModel.clearSuccess()
                                            }

                                            override fun clearError() {
                                                viewModel.clearError()
                                            }

                                            override fun clearInfo() {
                                                viewModel.clearInfo()
                                            }

                                            override fun clearApplyError() {
                                                viewModel.clearApplyError()
                                            }

                                            override fun requestBlePermission() {
                                                viewModel.requestBlePermission()
                                            }

                                            override fun showAddDialog() {
                                                viewModel.showAddDialog()
                                            }

                                            override fun openImportDialog() {
                                                importViewModel.open()
                                            }

                                            override fun closeImportDialog() {
                                                importViewModel.close()
                                            }

                                            override fun updateImportText(text: String) {
                                                importViewModel.updateText(text)
                                            }

                                            override fun toggleImportItem(index: Int) {
                                                importViewModel.toggle(index)
                                            }

                                            override fun importSelected() {
                                                importViewModel.importSelected()
                                            }

                                            override fun consumeImportResult() {
                                                importViewModel.consumeResult()
                                            }
                                        }
                                    }
                                InterfaceManagementScreen(
                                    state = state,
                                    configState = configState,
                                    importState = importState,
                                    actions = actions,
                                    onNavigateBack = { navController.popBackStack() },
                                    onNavigateToRNodeWizard = { interfaceId ->
                                        if (interfaceId != null) {
                                            navController.navigate("rnode_wizard?interfaceId=$interfaceId")
                                        } else {
                                            navController.navigate("rnode_wizard")
                                        }
                                    },
                                    onNavigateToRNodePairingRepair = { interfaceId ->
                                        navController.navigate(
                                            "rnode_wizard?interfaceId=$interfaceId&repairPairing=true",
                                        )
                                    },
                                    onNavigateToTcpClientWizard = { interfaceId ->
                                        if (interfaceId != null) {
                                            navController.navigate("tcp_client_wizard?interfaceId=$interfaceId")
                                        } else {
                                            navController.navigate("tcp_client_wizard")
                                        }
                                    },
                                    onNavigateToInterfaceStats = { interfaceId ->
                                        navController.navigate("interface_stats/$interfaceId")
                                    },
                                    onNavigateToDiscoveredInterfaces = {
                                        navController.navigate("discovered_interfaces")
                                    },
                                )
                            }

                            appComposable(AppDestination.DISCOVERED_INTERFACES) {
                                val discoveredVm: DiscoveredInterfacesViewModel = hiltViewModel()
                                val discoveredState by discoveredVm.state.collectAsStateWithLifecycle()
                                DiscoveredInterfacesScreen(
                                    onNavigateBack = { navController.popBackStack() },
                                    onNavigateToTcpClientWizard = { host, port, name, ifacNet, ifacKey ->
                                        val encodedHost = Uri.encode(host)
                                        val encodedName = Uri.encode(name)
                                        val ifacNetParam =
                                            if (!ifacNet.isNullOrEmpty()) "&ifacNetname=${Uri.encode(ifacNet)}" else ""
                                        val ifacKeyParam =
                                            if (!ifacKey.isNullOrEmpty()) "&ifacNetkey=${Uri.encode(ifacKey)}" else ""
                                        navController.navigate(
                                            "tcp_client_wizard?host=$encodedHost&port=$port&name=$encodedName" +
                                                ifacNetParam + ifacKeyParam,
                                        )
                                    },
                                    onNavigateToMapWithInterface = { details ->
                                        val encodedLabel = Uri.encode(details.name)
                                        val encodedType = Uri.encode(details.type)
                                        val encodedReachableOn = Uri.encode(details.reachableOn ?: "")
                                        val encodedModulation = Uri.encode(details.modulation ?: "")
                                        val encodedStatus = Uri.encode(details.status ?: "")
                                        navController.navigate(
                                            "map_focus?lat=${details.latitude}&lon=${details.longitude}" +
                                                "&label=$encodedLabel&type=$encodedType" +
                                                "&height=${details.height ?: Float.NaN}" +
                                                "&reachableOn=$encodedReachableOn&port=${details.port ?: -1}" +
                                                "&frequency=${details.frequency ?: -1L}&bandwidth=${details.bandwidth ?: -1}" +
                                                "&sf=${details.spreadingFactor ?: -1}&cr=${details.codingRate ?: -1}" +
                                                "&modulation=$encodedModulation&status=$encodedStatus" +
                                                "&lastHeard=${details.lastHeard ?: -1L}&hops=${details.hops ?: -1}",
                                        )
                                    },
                                    onNavigateToRNodeWizardWithParams = { frequency, bandwidth, sf, cr ->
                                        navController.navigate(
                                            "rnode_wizard?loraFrequency=${frequency ?: -1L}" +
                                                "&loraBandwidth=${bandwidth ?: -1}" +
                                                "&loraSf=${sf ?: -1}" +
                                                "&loraCr=${cr ?: -1}",
                                        )
                                    },
                                    state = discoveredState,
                                    onSetUserLocation = { lat, lon -> discoveredVm.setUserLocation(lat, lon) },
                                    onLoadDiscoveredInterfaces = { discoveredVm.loadDiscoveredInterfaces() },
                                    onToggleDiscovery = { discoveredVm.toggleDiscovery() },
                                    onSetAutoconnectCount = { discoveredVm.setAutoconnectCount(it) },
                                    onSetAutoconnectInterfaceMode = { discoveredVm.setAutoconnectInterfaceMode(it) },
                                    onToggleAutoconnectIfacOnly = { discoveredVm.toggleAutoconnectIfacOnly() },
                                    onApplyDiscoveryRestart = { discoveredVm.applyPendingDiscoveryRestart() },
                                    onSetSortMode = { discoveredVm.setSortMode(it) },
                                    onSetSearchQuery = { discoveredVm.setSearchQuery(it) },
                                    onToggleTypeFilter = { discoveredVm.toggleTypeFilter(it) },
                                    onToggleIfacOnlyFilter = { discoveredVm.toggleIfacOnlyFilter() },
                                    onClearFilters = { discoveredVm.clearFilters() },
                                    calculateDistance = { discoveredVm.calculateDistance(it) },
                                    isAutoconnected = { discoveredVm.isAutoconnected(it) },
                                )
                            }

                            appComposable(
                                AppDestination.TCP_CLIENT_WIZARD,
                                arguments =
                                    listOf(
                                        navArgument("interfaceId") {
                                            type = NavType.LongType
                                            defaultValue = -1L
                                        },
                                        navArgument("host") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                        },
                                        navArgument("port") {
                                            type = NavType.IntType
                                            defaultValue = 0
                                        },
                                        navArgument("name") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                        },
                                        navArgument("ifacNetname") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                        },
                                        navArgument("ifacNetkey") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                        },
                                    ),
                            ) { backStackEntry ->
                                val interfaceId = backStackEntry.arguments?.getLong("interfaceId") ?: -1L
                                val host = backStackEntry.arguments?.getString("host") ?: ""
                                val port = backStackEntry.arguments?.getInt("port") ?: 0
                                val name = backStackEntry.arguments?.getString("name") ?: ""
                                val ifacNetname = backStackEntry.arguments?.getString("ifacNetname") ?: ""
                                val ifacNetkey = backStackEntry.arguments?.getString("ifacNetkey") ?: ""
                                val tcpWizardViewModel: TcpClientWizardViewModel = hiltViewModel()
                                val tcpWizardState by tcpWizardViewModel.state.collectAsStateWithLifecycle()
                                TcpClientWizardScreen(
                                    state = tcpWizardState,
                                    communityServers = tcpWizardViewModel.getCommunityServers(),
                                    onNavigateBack = { navController.popBackStack() },
                                    onComplete = {
                                        navController.completeCurrentFlow(AppDestination.TCP_CLIENT_WIZARD)
                                    },
                                    interfaceId = if (interfaceId > 0) interfaceId else null,
                                    initialHost = host.ifEmpty { null },
                                    initialPort = if (port > 0) port else null,
                                    initialName = name.ifEmpty { null },
                                    initialIfacNetname = ifacNetname.ifEmpty { null },
                                    initialIfacNetkey = ifacNetkey.ifEmpty { null },
                                    onLoadExistingInterface = tcpWizardViewModel::loadExistingInterface,
                                    onSetInitialValues = tcpWizardViewModel::setInitialValues,
                                    onGoToPreviousStep = tcpWizardViewModel::goToPreviousStep,
                                    onGoToNextStep = tcpWizardViewModel::goToNextStep,
                                    onSaveConfiguration = tcpWizardViewModel::saveConfiguration,
                                    onConsumeSaveSuccess = tcpWizardViewModel::consumeSaveSuccess,
                                    onClearSaveError = tcpWizardViewModel::clearSaveError,
                                    canProceed = tcpWizardViewModel::canProceed,
                                    onSelectServer = tcpWizardViewModel::selectServer,
                                    onEnableCustomMode = tcpWizardViewModel::enableCustomMode,
                                    onInterfaceNameChange = tcpWizardViewModel::updateInterfaceName,
                                    onTargetHostChange = tcpWizardViewModel::updateTargetHost,
                                    onTargetPortChange = tcpWizardViewModel::updateTargetPort,
                                    onNetworkNameChange = tcpWizardViewModel::setNetworkName,
                                    onPassphraseChange = tcpWizardViewModel::setPassphrase,
                                    onPassphraseVisibilityToggle = tcpWizardViewModel::togglePassphraseVisibility,
                                    onNetworkRestrictionChange = tcpWizardViewModel::updateNetworkRestriction,
                                    onInterfaceModeChange = tcpWizardViewModel::updateInterfaceMode,
                                    onBootstrapOnlyToggle = tcpWizardViewModel::toggleBootstrapOnly,
                                    onSocksProxyToggle = tcpWizardViewModel::toggleSocksProxy,
                                    onSocksProxyHostChange = tcpWizardViewModel::updateSocksProxyHost,
                                    onSocksProxyPortChange = tcpWizardViewModel::updateSocksProxyPort,
                                    onKissFramingToggle = tcpWizardViewModel::toggleKissFraming,
                                    onFixedMtuChange = tcpWizardViewModel::updateFixedMtu,
                                )
                            }

                            appComposable(
                                AppDestination.RNODE_WIZARD,
                                arguments =
                                    listOf(
                                        navArgument("interfaceId") {
                                            type = NavType.LongType
                                            defaultValue = -1L
                                        },
                                        navArgument("repairPairing") {
                                            type = NavType.BoolType
                                            defaultValue = false
                                        },
                                        navArgument("connectionType") {
                                            type = NavType.StringType
                                            nullable = true
                                            defaultValue = null
                                        },
                                        navArgument("transportMode") {
                                            type = NavType.BoolType
                                            defaultValue = false
                                        },
                                        navArgument("usbDeviceId") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                        navArgument("usbVendorId") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                        navArgument("usbProductId") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                        navArgument("usbDeviceName") {
                                            type = NavType.StringType
                                            nullable = true
                                            defaultValue = null
                                        },
                                        navArgument("loraFrequency") {
                                            type = NavType.LongType
                                            defaultValue = -1L
                                        },
                                        navArgument("loraBandwidth") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                        navArgument("loraSf") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                        navArgument("loraCr") {
                                            type = NavType.IntType
                                            defaultValue = -1
                                        },
                                    ),
                            ) { backStackEntry ->
                                val interfaceId = backStackEntry.arguments?.getLong("interfaceId") ?: -1L
                                val repairPairing = backStackEntry.arguments?.getBoolean("repairPairing") ?: false
                                val connectionType = backStackEntry.arguments?.getString("connectionType")
                                val transportMode = backStackEntry.arguments?.getBoolean("transportMode") ?: false
                                val usbDeviceId = backStackEntry.arguments?.getInt("usbDeviceId") ?: -1
                                val usbVendorId = backStackEntry.arguments?.getInt("usbVendorId") ?: -1
                                val usbProductId = backStackEntry.arguments?.getInt("usbProductId") ?: -1
                                val usbDeviceName = backStackEntry.arguments?.getString("usbDeviceName")
                                val loraFrequency = backStackEntry.arguments?.getLong("loraFrequency") ?: -1L
                                val loraBandwidth = backStackEntry.arguments?.getInt("loraBandwidth") ?: -1
                                val loraSf = backStackEntry.arguments?.getInt("loraSf") ?: -1
                                val loraCr = backStackEntry.arguments?.getInt("loraCr") ?: -1
                                val wizardViewModel: RNodeWizardViewModel = hiltViewModel()
                                wizardViewModel.presentation.Bind()
                                network.columba.app.ui.screens.rnode.RNodeWizardScreen(
                                    editingInterfaceId = if (interfaceId >= 0) interfaceId else null,
                                    repairPairing = repairPairing,
                                    preselectedConnectionType = connectionType,
                                    preselectedUsbDeviceId = if (usbDeviceId >= 0) usbDeviceId else null,
                                    preselectedUsbVendorId = if (usbVendorId >= 0) usbVendorId else null,
                                    preselectedUsbProductId = if (usbProductId >= 0) usbProductId else null,
                                    preselectedUsbDeviceName = usbDeviceName,
                                    preselectedLoraFrequency = if (loraFrequency > 0) loraFrequency else null,
                                    preselectedLoraBandwidth = if (loraBandwidth > 0) loraBandwidth else null,
                                    preselectedLoraSf = if (loraSf > 0) loraSf else null,
                                    preselectedLoraCr = if (loraCr > 0) loraCr else null,
                                    transportMode = transportMode,
                                    onNavigateBack = { navController.popBackStack() },
                                    onComplete = {
                                        if (transportMode) {
                                            navController.popBackStack()
                                        } else {
                                            navController.completeCurrentFlow(AppDestination.RNODE_WIZARD)
                                        }
                                    },
                                    state = wizardViewModel.state.collectAsStateWithLifecycle().value,
                                    actions = wizardViewModel,
                                )
                            }

                            appComposable(
                                AppDestination.INTERFACE_STATS,
                                arguments =
                                    listOf(
                                        navArgument("interfaceId") {
                                            type = NavType.LongType
                                        },
                                    ),
                            ) { backStackEntry ->
                                val interfaceStatsVm: InterfaceStatsViewModel = hiltViewModel()
                                interfaceStatsVm.presentation.Bind()
                                val interfaceStatsState by interfaceStatsVm.state.collectAsStateWithLifecycle()
                                network.columba.app.ui.screens.InterfaceStatsScreen(
                                    onNavigateBack = { navController.popBackStack() },
                                    onNavigateToEdit = { interfaceId, interfaceType ->
                                        // Route to appropriate wizard based on interface type
                                        val route =
                                            when (interfaceType) {
                                                "TCPClient" -> "tcp_client_wizard?interfaceId=$interfaceId"
                                                "RNode" -> "rnode_wizard?interfaceId=$interfaceId"
                                                else -> "rnode_wizard?interfaceId=$interfaceId"
                                            }
                                        navController.navigate(route)
                                    },
                                    state = interfaceStatsState,
                                    onToggleEnabled = { interfaceStatsVm.toggleEnabled() },
                                    onRequestUsbPermission = { interfaceStatsVm.requestUsbPermission() },
                                )
                            }

                            appComposable(AppDestination.NOTIFICATION_SETTINGS) {
                                val notificationSettingsViewModel: NotificationSettingsViewModel = hiltViewModel()
                                val notificationSettingsState by notificationSettingsViewModel.state.collectAsStateWithLifecycle()
                                NotificationSettingsScreen(
                                    onNavigateBack = { navController.popBackStack() },
                                    state = notificationSettingsState,
                                    onToggleNotificationsEnabled = notificationSettingsViewModel::toggleNotificationsEnabled,
                                    onSetNotificationPrivacyLevel = notificationSettingsViewModel::setNotificationPrivacyLevel,
                                    onToggleReceivedMessage = notificationSettingsViewModel::toggleReceivedMessage,
                                    onToggleReceivedMessageFavorite = notificationSettingsViewModel::toggleReceivedMessageFavorite,
                                    onToggleHeardAnnounce = notificationSettingsViewModel::toggleHeardAnnounce,
                                    onToggleAnnounceDirectOnly = notificationSettingsViewModel::toggleAnnounceDirectOnly,
                                    onToggleAnnounceExcludeTcp = notificationSettingsViewModel::toggleAnnounceExcludeTcp,
                                    onToggleBleConnected = notificationSettingsViewModel::toggleBleConnected,
                                    onToggleBleDisconnected = notificationSettingsViewModel::toggleBleDisconnected,
                                    onMarkNotificationPermissionRequested = notificationSettingsViewModel::markNotificationPermissionRequested,
                                )
                            }

                            appComposable(AppDestination.ANNOUNCE_FILTER) {
                                val filterSettingsState by settingsViewModel.state.collectAsStateWithLifecycle()
                                AnnounceFilterScreen(
                                    state = AnnounceFilterUiState(
                                        announceFilterEnabled = filterSettingsState.announceFilterEnabled,
                                        announceFilterWhileHosting = filterSettingsState.announceFilterWhileHosting,
                                        announceFilterAllowNodes = filterSettingsState.announceFilterAllowNodes,
                                        announceFilterAllowCalls = filterSettingsState.announceFilterAllowCalls,
                                        announceFilterAllowDiscovery = filterSettingsState.announceFilterAllowDiscovery,
                                        announceFilterCustomAspects = filterSettingsState.announceFilterCustomAspects,
                                        announceFilterMaxHops = filterSettingsState.announceFilterMaxHops,
                                        announceFilterPending = filterSettingsState.announceFilterPending,
                                        isRestarting = settingsState.isRestarting,
                                        isHostingSharedInstance = filterSettingsState.isHostingSharedInstance,
                                        discoverInterfacesEnabled = filterSettingsState.discoverInterfacesEnabled,
                                    ),
                                    onNavigateBack = { navController.popBackStack() },
                                    onSetAnnounceFilterEnabled = settingsViewModel::setAnnounceFilterEnabled,
                                    onSetAnnounceFilterAllowNodes = settingsViewModel::setAnnounceFilterAllowNodes,
                                    onSetAnnounceFilterAllowCalls = settingsViewModel::setAnnounceFilterAllowCalls,
                                    onSetAnnounceFilterAllowDiscovery = settingsViewModel::setAnnounceFilterAllowDiscovery,
                                    onSetAnnounceFilterWhileHosting = settingsViewModel::setAnnounceFilterWhileHosting,
                                    onSetAnnounceFilterMaxHops = settingsViewModel::setAnnounceFilterMaxHops,
                                    onAddAnnounceFilterAspect = settingsViewModel::addAnnounceFilterAspect,
                                    onRemoveAnnounceFilterAspect = settingsViewModel::removeAnnounceFilterAspect,
                                    onRestartService = settingsViewModel::restartService,
                                )
                            }

                            appComposable(AppDestination.BLOCKED_USERS) {
                                val blockedUsersViewModel: BlockedUsersViewModel = hiltViewModel()
                                val blockedPeers by blockedUsersViewModel.blockedPeers.collectAsStateWithLifecycle()
                                BlockedUsersScreen(
                                    onBackClick = { navController.popBackStack() },
                                    onUnblock = blockedUsersViewModel::unblockUser,
                                    onToggleBlackhole = blockedUsersViewModel::toggleBlackhole,
                                    blockedPeers = blockedPeers,
                                )
                            }

                            appComposable(AppDestination.PROPAGATION_NODES) {
                                val propagationNodesViewModel: PropagationNodesViewModel = hiltViewModel()
                                val propagationNodesState by propagationNodesViewModel.state.collectAsStateWithLifecycle()
                                PropagationNodesScreen(
                                    state = propagationNodesState,
                                    onBackClick = { navController.popBackStack() },
                                    onReorder = propagationNodesViewModel::reorder,
                                    onRestrictionChange = propagationNodesViewModel::setRestriction,
                                    onRemove = propagationNodesViewModel::remove,
                                    onSetActiveNow = propagationNodesViewModel::setActiveNow,
                                    onImportCurrentRelay = propagationNodesViewModel::importCurrentRelay,
                                    onAddFromAnnounce = propagationNodesViewModel::addFromAnnounce,
                                    onAddByHash = propagationNodesViewModel::addByHash,
                                    onLoadSavedRelayCandidates = { propagationNodesViewModel.loadSavedRelayCandidates() },
                                    onLoadTopCandidates = { propagationNodesViewModel.loadTopCandidates() },
                                )
                            }

                            appComposable(AppDestination.THEME_MANAGEMENT) {
                                val themeManagementViewModel: ThemeManagementViewModel = hiltViewModel()
                                val customThemes by themeManagementViewModel.themes.collectAsStateWithLifecycle(initialValue = emptyList())
                                ThemeManagementScreen(
                                    onBackClick = { navController.popBackStack() },
                                    onCreateTheme = {
                                        navController.navigate("theme_editor")
                                    },
                                    onEditTheme = { themeId ->
                                        navController.navigate("theme_editor/$themeId")
                                    },
                                    onApplyTheme = { themeId ->
                                        settingsViewModel.applyCustomTheme(themeId)
                                    },
                                    themes = customThemes,
                                    onDeleteTheme = themeManagementViewModel::deleteTheme,
                                )
                            }

                            appComposable(AppDestination.THEME_EDITOR_NEW) {
                                val themeEditorViewModel: ThemeEditorViewModel = hiltViewModel()
                                val themeEditorState by themeEditorViewModel.state.collectAsStateWithLifecycle()
                                ThemeEditorScreen(
                                    themeId = null,
                                    initialDarkTheme = settingsState.themeMode.resolveDark(isSystemInDarkTheme()),
                                    onBackClick = { navController.popBackStack() },
                                    onSave = { navController.popBackStack() },
                                    state = themeEditorState,
                                    selectedColor = themeEditorViewModel.getSelectedColor(),
                                    onUpdateThemeName = themeEditorViewModel::updateThemeName,
                                    onUpdateThemeDescription = themeEditorViewModel::updateThemeDescription,
                                    onToggleHarmonizedMode = themeEditorViewModel::toggleHarmonizedMode,
                                    onSelectColorRole = themeEditorViewModel::selectColorRole,
                                    onUpdateSelectedColor = themeEditorViewModel::updateSelectedColor,
                                    onSaveTheme = themeEditorViewModel::saveTheme,
                                    onSaveAndApplyTheme = themeEditorViewModel::saveAndApplyTheme,
                                )
                            }

                            appComposable(
                                AppDestination.THEME_EDITOR_EXISTING,
                                arguments =
                                    listOf(
                                        navArgument("themeId") { type = NavType.LongType },
                                    ),
                            ) { backStackEntry ->
                                val themeId = backStackEntry.arguments?.getLong("themeId")

                                val themeEditorViewModel: ThemeEditorViewModel = hiltViewModel()
                                val themeEditorState by themeEditorViewModel.state.collectAsStateWithLifecycle()
                                ThemeEditorScreen(
                                    themeId = themeId,
                                    initialDarkTheme = settingsState.themeMode.resolveDark(isSystemInDarkTheme()),
                                    onBackClick = { navController.popBackStack() },
                                    onSave = { navController.popBackStack() },
                                    state = themeEditorState,
                                    selectedColor = themeEditorViewModel.getSelectedColor(),
                                    onUpdateThemeName = themeEditorViewModel::updateThemeName,
                                    onUpdateThemeDescription = themeEditorViewModel::updateThemeDescription,
                                    onToggleHarmonizedMode = themeEditorViewModel::toggleHarmonizedMode,
                                    onSelectColorRole = themeEditorViewModel::selectColorRole,
                                    onUpdateSelectedColor = themeEditorViewModel::updateSelectedColor,
                                    onSaveTheme = themeEditorViewModel::saveTheme,
                                    onSaveAndApplyTheme = themeEditorViewModel::saveAndApplyTheme,
                                )
                            }

                            appComposable(AppDestination.BLE_CONNECTION_STATUS) {
                                val bleVm: BleConnectionsViewModel = hiltViewModel()
                                val bleUiState by bleVm.uiState.collectAsStateWithLifecycle()
                                // Bluetooth enable result: state updates itself via flow
                                val bluetoothEnableLauncher =
                                    rememberLauncherForActivityResult(
                                        contract = ActivityResultContracts.StartActivityForResult(),
                                    ) { result ->
                                        Log.d("BleConnectionStatus", "Bluetooth enable result: ${result.resultCode}")
                                    }
                                val btController =
                                    rememberBluetoothPermissionController(
                                        onEnableRequested = { _ ->
                                            bleVm.getEnableBluetoothIntent()?.let { intent ->
                                                bluetoothEnableLauncher.launch(intent)
                                            }
                                        },
                                        onOpenSettingsRequested = { ctx ->
                                            val intent = bleVm.getBluetoothSettingsIntent()
                                            ctx.startActivity(intent)
                                        },
                                    )
                                BleConnectionStatusScreen(
                                    onBackClick = { navController.popBackStack() },
                                    uiState = bleUiState,
                                    onRefresh = { bleVm.refresh() },
                                    onDisconnect = { bleVm.disconnectPeer(it) },
                                    onEnableBluetooth = btController.onEnableClick,
                                    onOpenBluetoothSettings = btController.onOpenSettingsClick,
                                    onScreenVisible = { bleVm.startPeriodicRefresh() },
                                    onScreenHidden = { bleVm.stopPeriodicRefresh() },
                                )
                            }

                            appComposable(
                                AppDestination.IDENTITY_MANAGER,
                                arguments =
                                    listOf(
                                        navArgument("base32Key") {
                                            type = NavType.StringType
                                            nullable = true
                                            defaultValue = null
                                        },
                                    ),
                            ) { backStackEntry ->
                                val base32Key = backStackEntry.arguments?.getString("base32Key")
                                val identityManagerViewModel: IdentityManagerViewModel = hiltViewModel()
                                val managedIdentities by identityManagerViewModel.identities.collectAsStateWithLifecycle()
                                val activeManaged by identityManagerViewModel.activeIdentity.collectAsStateWithLifecycle()
                                val managerUiState by identityManagerViewModel.uiState.collectAsStateWithLifecycle()
                                IdentityManagerScreen(
                                    onNavigateBack = { navController.popBackStack() },
                                    prefilledBase32Key = base32Key,
                                    identities =
                                        managedIdentities.map { entity ->
                                            ManagedIdentity(
                                                identityHash = entity.identityHash,
                                                displayName = entity.displayName,
                                                filePath = entity.filePath,
                                                lastUsedTimestamp = entity.lastUsedTimestamp,
                                            )
                                        },
                                    activeIdentity =
                                        activeManaged?.let { entity ->
                                            ManagedIdentity(
                                                identityHash = entity.identityHash,
                                                displayName = entity.displayName,
                                                filePath = entity.filePath,
                                                lastUsedTimestamp = entity.lastUsedTimestamp,
                                            )
                                        },
                                    uiState = managerUiState,
                                    onCreateIdentity = identityManagerViewModel::createNewIdentity,
                                    onSwitchToIdentity = { hash, password ->
                                        if (password == null) {
                                            identityManagerViewModel.switchToIdentity(hash)
                                        } else {
                                            identityManagerViewModel.switchToIdentity(hash, password)
                                        }
                                    },
                                    onDeleteIdentity = identityManagerViewModel::deleteIdentity,
                                    onRenameIdentity = identityManagerViewModel::renameIdentity,
                                    onImportIdentity = identityManagerViewModel::importIdentity,
                                    onImportIdentityFromBase32 = identityManagerViewModel::importIdentityFromBase32,
                                    onImportIdentityFromBackup = identityManagerViewModel::importIdentityFromBackup,
                                    onRequestExport = { hash, filePath, asText ->
                                        identityManagerViewModel.requestExport(hash, filePath, asText)
                                    },
                                    onContinueExport = { hash, filePath, asText, password ->
                                        identityManagerViewModel.continueExport(hash, filePath, asText, password)
                                    },
                                    onContinueEncryptedImport = identityManagerViewModel::continueEncryptedImport,
                                    onSetPasswordProtection = identityManagerViewModel::setPasswordProtection,
                                    onChangeProtectionPassword = identityManagerViewModel::changeProtectionPassword,
                                    onRemovePasswordProtection = identityManagerViewModel::removePasswordProtection,
                                    onIsIdentityPasswordProtected = { hash ->
                                        identityManagerViewModel.isIdentityPasswordProtected(hash)
                                    },
                                    onSaveExportedIdentityToFile = identityManagerViewModel::saveExportedIdentityToFile,
                                    onResetUiState = identityManagerViewModel::resetUiState,
                                )
                            }

                            appComposable(AppDestination.MIGRATION) {
                                val migrationViewModel: MigrationViewModel = hiltViewModel()
                                val migrationContext = androidx.compose.ui.platform.LocalContext.current
                                val migrationUiState by migrationViewModel.uiState.collectAsStateWithLifecycle()
                                val exportProgress by migrationViewModel.exportProgress.collectAsStateWithLifecycle()
                                val importProgress by migrationViewModel.importProgress.collectAsStateWithLifecycle()
                                val exportPreview by migrationViewModel.exportPreview.collectAsStateWithLifecycle()
                                val includeAttachments by migrationViewModel.includeAttachments.collectAsStateWithLifecycle()
                                MigrationScreen(
                                    onNavigateBack = { navController.popBackStack() },
                                    uiState = migrationUiState,
                                    exportProgress = exportProgress,
                                    importProgress = importProgress,
                                    exportPreview = exportPreview,
                                    includeAttachments = includeAttachments,
                                    onSaveExportToFile = { migrationViewModel.saveExportToFile(migrationContext.contentResolver, it) },
                                    onPreviewImport = { uri, password -> migrationViewModel.previewImport(uri, password) },
                                    onImportData = { uri, password -> migrationViewModel.importData(uri, password) },
                                    onExportData = migrationViewModel::exportData,
                                    onSetIncludeAttachments = migrationViewModel::setIncludeAttachments,
                                    onExportSaveDialogLaunched = migrationViewModel::onExportSaveDialogLaunched,
                                    onResetState = migrationViewModel::resetState,
                                    onSubmitIdentityPassword = migrationViewModel::submitIdentityPassword,
                                    onIdentityPasswordDismissed = migrationViewModel::onIdentityPasswordDismissed,
                                    onImportComplete = {
                                        // Service restart is handled by MigrationViewModel,
                                        // just navigate to chats after import completes
                                        navController.navigate("chats") {
                                            popUpTo(0) { inclusive = true }
                                        }
                                    },
                                )
                            }

                            appComposable(AppDestination.APK_SHARING) {
                                val apkSharingViewModel: ApkSharingViewModel = hiltViewModel()
                                val apkSharingState by
                                    apkSharingViewModel.state.collectAsStateWithLifecycle()
                                ApkSharingScreen(
                                    onNavigateBack = { navController.popBackStack() },
                                    state = apkSharingState,
                                    hotspotSupported = LocalHotspotManager.isSupported(),
                                    getRequiredHotspotPermissions =
                                        apkSharingViewModel::getRequiredHotspotPermissions,
                                    createShareIntent = apkSharingViewModel::createShareIntent,
                                    onStartHotspotSharing = apkSharingViewModel::startHotspotSharing,
                                    onHotspotPermissionGranted = apkSharingViewModel::onHotspotPermissionGranted,
                                )
                            }

                            appComposable(AppDestination.MY_IDENTITY) {
                                // Collect the :app-resident ViewModels and map their
                                // flows into MyIdentityScreen's state+callbacks seam.
                                val identityViewModel: IdentityViewModel = hiltViewModel()
                                val identityUiState by identityViewModel.uiState.collectAsStateWithLifecycle()
                                val readyIdentity = identityUiState as? IdentityUiState.Ready
                                val myIdentityState =
                                    MyIdentityState(
                                        displayName = settingsState.displayName,
                                        defaultDisplayName = settingsState.defaultDisplayName,
                                        iconName = settingsState.iconName,
                                        iconForegroundColor = settingsState.iconForegroundColor,
                                        iconBackgroundColor = settingsState.iconBackgroundColor,
                                        identityHash = readyIdentity?.identityHash,
                                        destinationHash = readyIdentity?.destinationHash,
                                        publicKey = readyIdentity?.publicKey,
                                        qrCodeData = readyIdentity?.qrCodeData,
                                        isLoading = identityUiState is IdentityUiState.Loading,
                                        error = (identityUiState as? IdentityUiState.Error)?.message,
                                    )
                                MyIdentityScreen(
                                    onNavigateBack = { navController.popBackStack() },
                                    state = myIdentityState,
                                    onSaveDisplayName = settingsViewModel::updateDisplayName,
                                    onSaveIconAppearance = settingsViewModel::updateIconAppearance,
                                    onRetryIdentityLoad = identityViewModel::retry,
                                )
                            }

                            appComposable(AppDestination.NETWORK_STATUS) {
                                IdentityNetworkStatusDestination(
                                    onBackClick = { navController.popBackStack() },
                                )
                            }

                            appComposable(AppDestination.QR_SCANNER) {
                                val contactsViewModel: ContactsViewModel = hiltViewModel()
                                val qrContext = LocalContext.current
                                QrScannerScreen(
                                    grantedCameraPermission =
                                        CameraPermissionManager.hasPermission(qrContext),
                                    permissionRationaleRes = CameraPermissionManager.getPermissionRationale(),
                                    decodeQrPayload = contactsViewModel::decodeQrCode,
                                    checkContactExists = contactsViewModel::checkContactExists,
                                    addContactFromQrCode = contactsViewModel::addContactFromQrCode,
                                    onBackClick = { navController.popBackStack() },
                                    onQrScanned = { qrData ->
                                        // Contact addition now handled by confirmation dialog
                                    },
                                    onNavigateToConversation = { destinationHash ->
                                        // Contact already exists - navigate to conversation
                                        val contacts = contactsViewModel.contacts.value
                                        val contact = contacts.find { it.destinationHash == destinationHash }
                                        val peerName = contact?.displayName ?: destinationHash.take(16)
                                        val encodedHash = Uri.encode(destinationHash)
                                        val encodedName = Uri.encode(peerName)
                                        navController.navigate("messaging/$encodedHash/$encodedName")
                                    },
                                )
                            }

                            appComposable(
                                AppDestination.MESSAGING,
                                arguments =
                                    listOf(
                                        navArgument("destinationHash") { type = NavType.StringType },
                                        navArgument("peerName") { type = NavType.StringType },
                                        navArgument("fromNotification") {
                                            type = NavType.BoolType
                                            defaultValue = false
                                        },
                                        navArgument("notificationEventId") {
                                            type = NavType.LongType
                                            defaultValue = 0L
                                        },
                                        navArgument("threadId") {
                                            type = NavType.StringType
                                            nullable = true
                                            defaultValue = null
                                        },
                                        navArgument("threadTitle") {
                                            type = NavType.StringType
                                            nullable = true
                                            defaultValue = null
                                        },
                                    ),
                            ) { backStackEntry ->
                                val destinationHash = backStackEntry.arguments?.getString("destinationHash").orEmpty()
                                val peerName = backStackEntry.arguments?.getString("peerName").orEmpty()
                                val fromNotification = backStackEntry.arguments?.getBoolean("fromNotification") == true
                                val notificationEventId =
                                    backStackEntry.arguments?.getLong("notificationEventId") ?: 0L
                                val initialThreadId =
                                    backStackEntry.arguments?.getString("threadId")?.takeIf { it.isNotEmpty() }
                                val initialThreadTitle =
                                    backStackEntry.arguments?.getString("threadTitle")?.takeIf { it.isNotEmpty() }

                                MessagingBinding(
                                    destinationHash = destinationHash,
                                    peerName = peerName,
                                    fromNotification = fromNotification,
                                    notificationEventId = notificationEventId,
                                    initialThreadId = initialThreadId,
                                    initialThreadTitle = initialThreadTitle,
                                    navController = navController,
                                    mapViewModel = mapViewModel,
                                )
                            }

                            appComposable(
                                AppDestination.MESSAGE_DETAIL,
                                arguments =
                                    listOf(
                                        navArgument("messageId") { type = NavType.StringType },
                                    ),
                            ) { backStackEntry ->
                                val messageId = backStackEntry.arguments?.getString("messageId").orEmpty()

                                val messageDetailVm: MessageDetailViewModel = hiltViewModel()
                                val messageDetail by messageDetailVm.message.collectAsStateWithLifecycle()
                                MessageDetailScreen(
                                    messageId = messageId,
                                    onBackClick = { navController.popBackStack() },
                                    message = messageDetail,
                                    onLoadMessage = { messageDetailVm.loadMessage(it) },
                                )
                            }

                            appComposable(
                                AppDestination.ANNOUNCE_DETAIL,
                                arguments =
                                    listOf(
                                        navArgument("destinationHash") { type = NavType.StringType },
                                    ),
                            ) { backStackEntry ->
                                val destinationHash = backStackEntry.arguments?.getString("destinationHash").orEmpty()
                                val announceDetailViewModel: AnnounceStreamViewModel = hiltViewModel()
                                val autoIdentifyViewModel: NomadNetAutoIdentifyViewModel = hiltViewModel()
                                val detailAnnounce by announceDetailViewModel.getAnnounceFlow(destinationHash).collectAsStateWithLifecycle(initialValue = null)
                                val detailSightings by remember(destinationHash) {
                                    announceDetailViewModel.getRecentInterfaceSightings(destinationHash)
                                }.collectAsStateWithLifecycle(initialValue = emptyList())
                                val detailIsContact by announceDetailViewModel.isContactFlow(destinationHash).collectAsStateWithLifecycle(initialValue = false)
                                val detailIsMyRelay by announceDetailViewModel.isMyRelayFlow(destinationHash).collectAsStateWithLifecycle(initialValue = false)
                                val detailIsPreferredRelay by announceDetailViewModel.isPreferredRelayFlow(destinationHash).collectAsStateWithLifecycle(initialValue = false)
                                val detailLinkedAnnounces by announceDetailViewModel.getLinkedAnnouncesFlow(destinationHash).collectAsStateWithLifecycle(initialValue = emptyList())
                                val detailIsTransportEnabled by announceDetailViewModel.isTransportEnabled.collectAsStateWithLifecycle(initialValue = false)
                                val autoIdentifyNodes by autoIdentifyViewModel.autoIdentifyNodes.collectAsStateWithLifecycle()

                                AnnounceDetailScreen(
                                    announce = detailAnnounce,
                                    isContact = detailIsContact,
                                    isMyRelay = detailIsMyRelay,
                                    isPreferredRelay = detailIsPreferredRelay,
                                    linkedAnnounces = detailLinkedAnnounces,
                                    interfaceSightings = detailSightings,
                                    isTransportEnabled = detailIsTransportEnabled,
                                    autoIdentifyNodes = autoIdentifyNodes,
                                    onToggleContact = { hash -> announceDetailViewModel.toggleContact(hash) },
                                    onSetAsMyRelay = announceDetailViewModel::setAsMyRelay,
                                    onAddToPriorityList = { hash, nickname -> announceDetailViewModel.addToPriorityList(hash, nickname) },
                                    onBlockPeer = { hash, peerName, publicKey, blackhole ->
                                        announceDetailViewModel.blockPeer(
                                            destinationHash = hash,
                                            peerName = peerName,
                                            publicKey = publicKey,
                                            blackholeEnabled = blackhole,
                                        )
                                    },
                                    onUnsetRelayAndDelete = { hash, autoSelectNew ->
                                        announceDetailViewModel.unsetRelayAndDelete(hash, autoSelectNew)
                                    },
                                    onSetAutoIdentifyForNode = autoIdentifyViewModel::setAutoIdentifyForNode,
                                    destinationHash = destinationHash,
                                    onBackClick = { navController.popBackStack() },
                                    onViewAnnounce = { hash ->
                                        navController.navigateToEntity(
                                            destination = AppDestination.ANNOUNCE_DETAIL,
                                            route = "announce_detail/${Uri.encode(hash)}",
                                            identityArguments = mapOf("destinationHash" to hash),
                                        )
                                    },
                                    onStartChat = { destHash, peerName ->
                                        // Navigate back to chats tab
                                        navController.navigate(Screen.Chats.route) {
                                            popUpTo(navController.graph.startDestinationId) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                        // Then navigate to the messaging screen
                                        val encodedHash = Uri.encode(destHash)
                                        val encodedName = Uri.encode(peerName)
                                        navController.navigate("messaging/$encodedHash/$encodedName")
                                    },
                                    onBrowseNode = { destHash ->
                                        // Open as the NomadNet tab's session: the
                                        // Contacts flow stays saved under its own
                                        // tab, and Back/Close lands on the tab home.
                                        navController.openNomadNetPage(destHash, "/page/index.mu")
                                    },
                                )
                            }

                            // NomadNet Browser screen
                            appComposable(
                                AppDestination.NOMADNET_BROWSER,
                                arguments =
                                    listOf(
                                        navArgument("destinationHash") { type = NavType.StringType },
                                        navArgument("path") {
                                            type = NavType.StringType
                                            defaultValue = "/page/index.mu"
                                        },
                                        navArgument("restoreSession") {
                                            type = NavType.BoolType
                                            defaultValue = false
                                        },
                                        navArgument("requestData") {
                                            type = NavType.StringType
                                            defaultValue = ""
                                        },
                                    ),
                            ) { backStackEntry ->
                                val destHash = backStackEntry.arguments?.getString("destinationHash").orEmpty()
                                val path = backStackEntry.arguments?.getString("path") ?: "/page/index.mu"
                                // Set only by the tab home's Continue row: serve the
                                // in-memory session snapshot (page, in-page history,
                                // form drafts) instead of re-fetching.
                                val restoreSession =
                                    backStackEntry.arguments?.getBoolean("restoreSession") ?: false
                                // Set when a saved page or its pinned shortcut
                                // remembers the request that fetched it.
                                val requestData =
                                    backStackEntry.arguments?.getString("requestData")?.takeIf { it.isNotEmpty() }
                                // The browser is always pushed on top of the NomadNet
                                // tab home, so Back (system or toolbar) is a plain pop
                                // back onto that home. The screen's own BackHandler
                                // (URL editing, in-site page history) is composed later
                                // and keeps priority while either is active.
                                BackHandler { navController.popBackStack() }
                                val browserViewModel: NomadNetBrowserViewModel = hiltViewModel()
                                val autoIdentifyViewModel: NomadNetAutoIdentifyViewModel = hiltViewModel()
                                val sitesViewModel: NomadNetSitesViewModel = hiltViewModel()
                                val browserState by browserViewModel.browserState.collectAsStateWithLifecycle()
                                val browserFormFields by browserViewModel.formFields.collectAsStateWithLifecycle()
                                val browserRenderingMode by browserViewModel.renderingMode.collectAsStateWithLifecycle()
                                val browserIsIdentified by browserViewModel.isIdentified.collectAsStateWithLifecycle()
                                val browserIdentifyInProgress by browserViewModel.identifyInProgress.collectAsStateWithLifecycle()
                                val browserIdentifyError by browserViewModel.identifyError.collectAsStateWithLifecycle()
                                val browserAutoIdentifyNodes by autoIdentifyViewModel.autoIdentifyNodes.collectAsStateWithLifecycle()
                                val browserPartialStates by browserViewModel.partialStates.collectAsStateWithLifecycle()
                                val browserImageStates by browserViewModel.imageStates.collectAsStateWithLifecycle()
                                val browserImageLoadingMode by browserViewModel.imageLoadingMode.collectAsStateWithLifecycle()
                                val browserPullRefreshing by browserViewModel.isPullRefreshing.collectAsStateWithLifecycle()
                                val browserSavedPageKeys by sitesViewModel.savedKeys.collectAsStateWithLifecycle()
                                val browserCanGoBack by browserViewModel.canGoBack.collectAsStateWithLifecycle()
                                val browserDownloadState by browserViewModel.downloadState.collectAsStateWithLifecycle()
                                NomadNetBrowserScreen(
                                    destinationHash = destHash,
                                    initialPath = path,
                                    restoreSession = restoreSession,
                                    initialRequestData = requestData,
                                    browserState = browserState,
                                    formFields = browserFormFields,
                                    renderingMode = browserRenderingMode,
                                    isIdentified = browserIsIdentified,
                                    identifyInProgress = browserIdentifyInProgress,
                                    identifyError = browserIdentifyError,
                                    autoIdentifyNodes = browserAutoIdentifyNodes,
                                    partialStates = browserPartialStates,
                                    imageStates = browserImageStates,
                                    navigationEvents = browserViewModel.navigationEvent,
                                    imageLoadingMode = browserImageLoadingMode,
                                    isPullRefreshing = browserPullRefreshing,
                                    savedPageKeys = browserSavedPageKeys,
                                    canGoBack = browserCanGoBack,
                                    downloadState = browserDownloadState,
                                    onLoadPage = { hash, pagePath, restore, reqData ->
                                        browserViewModel.loadPage(hash, pagePath, restore, reqData)
                                    },
                                    onGoBack = browserViewModel::goBack,
                                    onRefresh = browserViewModel::refresh,
                                    onCancelLoading = browserViewModel::cancelLoading,
                                    onRetry = browserViewModel::retry,
                                    onNavigateToUrl = browserViewModel::navigateToUrl,
                                    onNavigateToLink = browserViewModel::navigateToLink,
                                    onUpdateField = browserViewModel::updateField,
                                    onRetryPageImage = browserViewModel::retryPageImage,
                                    onIdentifyToNode = browserViewModel::identifyToNode,
                                    onClearIdentifyError = browserViewModel::clearIdentifyError,
                                    onSetAutoIdentifyForNode = autoIdentifyViewModel::setAutoIdentifyForNode,
                                    onSetRenderingMode = browserViewModel::setRenderingMode,
                                    onSetImageLoadingMode = browserViewModel::setImageLoadingMode,
                                    onLoadPageImages = browserViewModel::loadPageImages,
                                    onClearImageCache = browserViewModel::clearImageCache,
                                    onCloseSiteAction = browserViewModel::closeSite,
                                    onClearDownload = browserViewModel::clearDownload,
                                    onCancelDownload = browserViewModel::cancelDownload,
                                    onToggleSaved = { hash, persistPath, label, reqData ->
                                        sitesViewModel.toggleSaved(hash, persistPath, label, reqData)
                                    },
                                    onPinShortcut = { spec ->
                                        NomadNetShortcutPinner.requestPin(context, spec)
                                    },
                                    onBackClick = { navController.popBackStack() },
                                    // Close Site drops the persisted last node (see the
                                    // screen's closeSite() call) and then leaves the
                                    // browser, so the home no longer offers to continue
                                    // the site that was just closed.
                                    onCloseSite = { navController.popBackStack() },
                                    onOpenConversation = { conversationHash ->
                                        val encodedHash = Uri.encode(conversationHash)
                                        val encodedName = Uri.encode(conversationHash.take(12))
                                        navController.navigate("messaging/$encodedHash/$encodedName")
                                    },
                                    onOpenUrl = { url -> safeOpenUrl(context, url) },
                                )
                            }

                            // NomadNet tab home: a hub with an address field,
                            // a "Continue" row for the last-opened page and the
                            // saved pages list. It never loads a page by itself,
                            // so the tab is always a chooser and Back from the
                            // browser lands here.
                            appComposable(AppDestination.NOMADNET_HOME) {
                                DoubleBackToExitHandler(AppDestination.NOMADNET_HOME.routePattern)
                                val nomadNetSitesViewModel: NomadNetSitesViewModel = hiltViewModel()
                                val nomadNetSavedSites by nomadNetSitesViewModel.savedSites.collectAsStateWithLifecycle()
                                NomadNetHomeScreen(
                                    lastPageNodeHash = settingsState.nomadNetLastNodeHash,
                                    lastPagePath = settingsState.nomadNetLastViewPath,
                                    savedSites = nomadNetSavedSites,
                                    nodeSummary = nomadNetSitesViewModel::nodeSummary,
                                    onRemoveSaved = nomadNetSitesViewModel::removeSaved,
                                    onRestoreSaved = nomadNetSitesViewModel::restoreSaved,
                                    onPinShortcut = { spec ->
                                        NomadNetShortcutPinner.requestPin(context, spec)
                                    },
                                    identiconBytes = NomadNetShortcutPinner::identiconBytes,
                                    onOpenPage = { nodeHash, path, requestData ->
                                        navController.openNomadNetPage(nodeHash, path, requestData = requestData)
                                    },
                                    // Continue reopens the page the user left on with
                                    // its drafts and in-page history intact.
                                    onContinuePage = { nodeHash, path ->
                                        navController.openNomadNetPage(nodeHash, path, restoreSession = true)
                                    },
                                    onOpenConversation = { conversationHash ->
                                        val encodedHash = Uri.encode(conversationHash)
                                        val encodedName = Uri.encode(conversationHash.take(12))
                                        navController.navigate("messaging/$encodedHash/$encodedName")
                                    },
                                )
                            }

                            // Offline Maps management screen
                            appComposable(AppDestination.OFFLINE_MAPS) {
                                val offlineMapsVm: OfflineMapsViewModel = hiltViewModel()
                                val offlineMapsState by offlineMapsVm.state.collectAsStateWithLifecycle()
                                OfflineMapsScreen(
                                    onNavigateBack = { navController.popBackStack() },
                                    onNavigateToDownload = { navController.navigate("offline_map_download") },
                                    onNavigateToUpdate = { regionId ->
                                        navController.navigate("offline_map_download?updateRegionId=$regionId")
                                    },
                                    state = offlineMapsState,
                                    onImportMbtilesFile = { offlineMapsVm.importMbtilesFile(it) },
                                    onClearError = { offlineMapsVm.clearError() },
                                    onClearImportSuccess = { offlineMapsVm.clearImportSuccess() },
                                    onDeleteRegion = { offlineMapsVm.deleteRegion(it) },
                                    onCheckForUpdates = { offlineMapsVm.checkForUpdates(it) },
                                    onSetDefaultRegion = { offlineMapsVm.setDefaultRegion(it) },
                                    onClearDefaultRegion = { offlineMapsVm.clearDefaultRegion() },
                                )
                            }

                            // Offline Map download wizard (with optional update parameter)
                            appComposable(
                                AppDestination.OFFLINE_MAP_DOWNLOAD,
                                arguments =
                                    listOf(
                                        navArgument("updateRegionId") {
                                            type = NavType.LongType
                                            defaultValue = -1L
                                        },
                                    ),
                            ) { backStackEntry ->
                                val updateRegionId = backStackEntry.arguments?.getLong("updateRegionId") ?: -1L
                                val wizardViewModel: OfflineMapDownloadViewModel = hiltViewModel()
                                val wizardState by wizardViewModel.state.collectAsStateWithLifecycle()
                                val wizardActions =
                                    remember(wizardViewModel) {
                                        OfflineMapDownloadActions(
                                            initForUpdate = wizardViewModel::initForUpdate,
                                            previousStep = wizardViewModel::previousStep,
                                            nextStep = wizardViewModel::nextStep,
                                            setLocation = wizardViewModel::setLocation,
                                            setLocationFromCurrent = wizardViewModel::setLocationFromCurrent,
                                            setAddressQuery = wizardViewModel::setAddressQuery,
                                            searchAddress = wizardViewModel::searchAddress,
                                            selectAddressResult = wizardViewModel::selectAddressResult,
                                            enableHttp = wizardViewModel::enableHttp,
                                            setRadiusOption = wizardViewModel::setRadiusOption,
                                            setZoomRange = wizardViewModel::setZoomRange,
                                            setName = wizardViewModel::setName,
                                            clearError = wizardViewModel::clearError,
                                            cancelDownload = wizardViewModel::cancelDownload,
                                        )
                                    }
                                OfflineMapDownloadScreen(
                                    state = wizardState,
                                    actions = wizardActions,
                                    onNavigateBack = { navController.popBackStack() },
                                    onDownloadComplete = {
                                        navController.completeCurrentFlow(AppDestination.OFFLINE_MAP_DOWNLOAD)
                                    },
                                    updateRegionId = if (updateRegionId > 0) updateRegionId else null,
                                )
                            }

                            // Voice Call Screen (outgoing/active call)
                            appComposable(
                                AppDestination.VOICE_CALL,
                                arguments =
                                    listOf(
                                        navArgument("destinationHash") { type = NavType.StringType },
                                        navArgument("autoAnswer") {
                                            type = NavType.BoolType
                                            defaultValue = false
                                        },
                                        navArgument("profileCode") {
                                            type = NavType.IntType
                                            defaultValue = -1 // -1 means use default
                                        },
                                    ),
                            ) { backStackEntry ->
                                val destinationHash = backStackEntry.arguments?.getString("destinationHash").orEmpty()
                                val autoAnswer = backStackEntry.arguments?.getBoolean("autoAnswer") ?: false
                                val profileCodeArg = backStackEntry.arguments?.getInt("profileCode") ?: -1
                                val profileCode = if (profileCodeArg == -1) null else profileCodeArg

                                VoiceCallScreenBinding(
                                    destinationHash = destinationHash,
                                    onEndCall = exitCallFlow,
                                    autoAnswer = autoAnswer,
                                    profileCode = profileCode,
                                )
                            }

                            // New call — manual destination entry (identity or LXST destination hash)
                            appComposable(AppDestination.NEW_CALL) {
                                val newCallPickerViewModel: NewCallPickerViewModel = hiltViewModel()
                                val recentDestinations by newCallPickerViewModel.recentDestinations.collectAsStateWithLifecycle()
                                NewCallScreen(
                                    recentDestinations = recentDestinations,
                                    onBackClick = { navController.popBackStack() },
                                    onModeSelected = { mode ->
                                        val modeSegment =
                                            if (mode == network.columba.app.viewmodel.NewCallInputMode.IDENTITY_HASH) {
                                                "identity"
                                            } else {
                                                "lxst"
                                            }
                                        navController.navigate("new_call/entry/$modeSegment")
                                    },
                                    onRecentSelected = { recent ->
                                        val modeSegment =
                                            if (recent.mode == network.columba.app.viewmodel.NewCallInputMode.IDENTITY_HASH) {
                                                "identity"
                                            } else {
                                                "lxst"
                                            }
                                        navController.navigate("new_call/entry/$modeSegment?initialHash=${recent.hash}")
                                    },
                                )
                            }

                            appComposable(
                                AppDestination.NEW_CALL_HASH_ENTRY,
                                arguments =
                                    listOf(
                                        navArgument("mode") { type = NavType.StringType },
                                        navArgument("initialHash") {
                                            type = NavType.StringType
                                            nullable = true
                                            defaultValue = null
                                        },
                                    ),
                            ) { backStackEntry ->
                                val mode =
                                    if (backStackEntry.arguments?.getString("mode") == "lxst") {
                                        network.columba.app.viewmodel.NewCallInputMode.LXST_DESTINATION_HASH
                                    } else {
                                        network.columba.app.viewmodel.NewCallInputMode.IDENTITY_HASH
                                    }
                                val newCallViewModel: NewCallViewModel = hiltViewModel()
                                val newCallLookupState by newCallViewModel.state.collectAsStateWithLifecycle()

                                NewCallHashEntryScreen(
                                    mode = mode,
                                    lookupState = newCallLookupState,
                                    initialHash = backStackEntry.arguments?.getString("initialHash"),
                                    onSubmit = { hash -> newCallViewModel.submit(hash, mode) },
                                    onSearchNetwork = { newCallViewModel.searchNetwork(it) },
                                    onBackClick = { navController.popBackStack() },
                                    onViewNodeDetails = { destinationHash ->
                                        val encodedHash = Uri.encode(destinationHash)
                                        navController.navigate("announce_detail/$encodedHash")
                                    },
                                    onStartCall = { destinationHash ->
                                        val encodedHash = Uri.encode(destinationHash)
                                        navController.navigate("voice_call/$encodedHash")
                                    },
                                )
                            }

                            appComposable(AppDestination.NEW_MESSAGE) {
                                NewMessageBinding(navController = navController)
                            }

                            // Incoming Call Screen
                            appComposable(
                                AppDestination.INCOMING_CALL,
                                arguments =
                                    listOf(
                                        navArgument("identityHash") { type = NavType.StringType },
                                    ),
                            ) { backStackEntry ->
                                val identityHash = backStackEntry.arguments?.getString("identityHash").orEmpty()
                                val incomingCallViewModel: CallViewModel = hiltViewModel()
                                val incomingCallState by incomingCallViewModel.callState.collectAsStateWithLifecycle()
                                val incomingPeerName by incomingCallViewModel.peerName.collectAsStateWithLifecycle()

                                IncomingCallScreen(
                                    identityHash = identityHash,
                                    callState = incomingCallState,
                                    peerName = incomingPeerName,
                                    onAnswer = incomingCallViewModel::answerCall,
                                    onDecline = incomingCallViewModel::declineCall,
                                    onCallAnswered = {
                                        // Navigate to voice call screen when answered
                                        val encodedHash = Uri.encode(identityHash)
                                        navController.navigateToAnsweredCall("voice_call/$encodedHash")
                                    },
                                    onCallDeclined = exitCallFlow,
                                )
                            }
                        }
                    }
                }

                // Bluetooth permission bottom sheet
                // Only show if activity is at least STARTED to prevent BadTokenException
                // when ModalBottomSheet tries to create popup window with invalid token
                if (showPermissionBottomSheet && LifecycleGuard.isActiveForWindows(lifecycleOwner)) {
                    val currentStatus =
                        if (BlePermissionManager.hasAllPermissions(context)) {
                            BlePermissionManager.PermissionStatus.Granted
                        } else {
                            BlePermissionManager.checkPermissionStatus(context)
                        }

                    val useAppSettings =
                        hasRequestedBluetoothOnce &&
                            currentStatus is BlePermissionManager.PermissionStatus.Denied

                    BlePermissionBottomSheet(
                        onDismiss = { showPermissionBottomSheet = false },
                        onRequestPermissions = {
                            showPermissionBottomSheet = false
                            if (useAppSettings) {
                                // Open app settings so the user can manually enable permissions.
                                val intent =
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null),
                                    ).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                context.startActivity(intent)
                            } else {
                                val permissions = BlePermissionManager.getRequiredPermissions()
                                permissionLauncher.launch(permissions.toTypedArray())
                            }
                        },
                        sheetState = sheetState,
                        primaryActionLabel = if (useAppSettings) stringResource(R.string.ble_ctrl_open_settings) else stringResource(R.string.ble_ctrl_grant_permissions),
                    )
                }

                // One-time anonymous crash-reporting opt-in for existing users. The
                // ViewModel gates visibility (sentry flavor, onboarding complete, prompt
                // not yet seen, not already opted in) and marks it seen on either choice.
                if (showCrashReportingOptIn) {
                    network.columba.app.ui.screens.settings.dialogs.CrashReportingOptInDialog(
                        onEnable = { settingsViewModel.enableCrashReportingFromPrompt() },
                        onDismiss = { settingsViewModel.dismissCrashReportingPrompt() },
                    )
                }
            }
        }
    }
}
