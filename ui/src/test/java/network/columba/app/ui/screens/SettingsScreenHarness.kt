package network.columba.app.ui.screens
import android.app.Application
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.test.RecordingActivityResultRegistry
import network.columba.app.test.RecordingActivityResultRegistryOwner
import network.columba.app.ui.components.LocalCapabilities
import network.columba.app.util.SystemInfo
import network.columba.app.viewmodel.SettingsCardId
import network.columba.app.viewmodel.SettingsState
import network.columba.app.viewmodel.SharedInstanceAccessEvent
import network.columba.app.viewmodel.UiMessage

/**
 * Shared rig for the SettingsScreen harness layers (issue 094): the real
 * [SettingsScreen] over recorded callbacks, with everything the screen renders
 * supplied as state and everything it does recorded so a test can name what
 * happened instead of only that it did not crash.
 *
 * Nothing here is relaxed: every callback the screen can invoke is recorded,
 * and any interaction a test exercises asserts on the recording rather than
 * only that it did not crash. `onToggleCardExpanded` and the notification
 * callbacks write through to the same state flow the screen renders, so "tap
 * the header, the card opens" and "granting permission enables the card" are
 * exercised through the real state→UI mapping and not asserted on callbacks
 * alone.
 */
class SettingsScreenHarness(
    private val composeRule: ComposeContentTestRule,
    initialState: SettingsState = SettingsState(isLoading = false),
    /**
     * When true, permission launches are recorded in [permissionLaunches] instead of
     * going to the host activity's registry, so a screen test without an activity
     * shadow can still observe the request. Set false to answer the request through
     * the real registry (createAndroidComposeRule).
     */
    private val recordPermissionLaunches: Boolean = true,
) {
    val state = MutableStateFlow(initialState)

    /** Navigation callbacks that fired, in tap order. */
    val navigations = mutableListOf<String>()

    /** `onToggleCardExpanded` calls as `CARD=true|false`, in call order. */
    val expansionCalls = mutableListOf<String>()

    /** `onSetNotificationsEnabled` arguments, in call order. */
    val notificationPersistence = mutableListOf<Boolean>()

    /** `onSetNotificationPrivacyLevel` selections, in call order. */
    val notificationPrivacySelections = mutableListOf<NotificationPrivacyLevel>()

    /** Return value for privacy saves; false simulates a failed persistence. */
    var privacySaveResult: Boolean = true
    var pendingPrivacySave: kotlinx.coroutines.CompletableDeferred<Boolean>? = null

    /** Per-type notification preference writes as `name=value`, in call order. */
    val notificationPreferencePersistence = mutableListOf<String>()

    /** `onMarkNotificationPermissionRequested` calls, in call order. */
    val permissionRequestMarks = mutableListOf<String>()

    /** Actions taken on the shared-instance-available notice: `switch` or `dismiss`. */
    val sharedInstanceActions = mutableListOf<String>()

    /** What the screen asked the system for (the TOR-31 permission request). */
    val permissionLaunches = RecordingActivityResultRegistry()

    private val telemetryMessages = MutableSharedFlow<UiMessage>()
    private val sharedInstanceEvents = MutableSharedFlow<SharedInstanceAccessEvent>()

    /** The screen exactly as this rig wires it: state flow plus recording callbacks. */
    @Composable
    fun Screen() {
        if (recordPermissionLaunches) {
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides RecordingActivityResultRegistryOwner(permissionLaunches),
            ) {
                ScreenContent()
            }
        } else {
            ScreenContent()
        }
    }

    @Composable
    private fun ScreenContent() {
        CompositionLocalProvider(LocalCapabilities provides HARNESS_CAPABILITIES) {
            SettingsScreen(
                state = state.collectAsState().value,
                systemInfo = TEST_SYSTEM_INFO,
                threadsEnabled = false,
                appLockEnabled = false,
                appLockRelockIntervalMinutes = 0,
                blockedPeerCount = 0,
                qrCodeData = null,
                pendingCrashReport = null,
                crashReportingAvailable = false,
                copyrightYear = "2025",
                onCanAuthenticateWithCredential = { false },
                onGenerateBugReport = { _, _ -> "" },
                onClearPendingCrashReport = {},
                telemetryCollectorMessages = telemetryMessages,
                sharedInstanceAccessEvents = sharedInstanceEvents,
                identityShareTextProvider = { null },
                onSetBlockUnknownSenders = {},
                onSetAllowCallsFromContactsOnly = {},
                onSetNotificationPrivacyLevel = { level ->
                    notificationPrivacySelections += level
                    if (privacySaveResult && pendingPrivacySave == null) {
                        state.value = state.value.copy(notificationPrivacyLevel = level)
                    }
                    pendingPrivacySave ?: kotlinx.coroutines.CompletableDeferred(privacySaveResult)
                },
                onSetAppLockEnabled = {},
                onSetAppLockRelockInterval = {},
                onSetNotificationsEnabled = { enabled ->
                    notificationPersistence += enabled
                    state.value = state.value.copy(notificationsEnabled = enabled)
                },
                onSetNotificationReceivedMessage = { enabled ->
                    notificationPreferencePersistence += "receivedMessage=$enabled"
                    state.value = state.value.copy(notificationReceivedMessage = enabled)
                },
                onSetNotificationReceivedMessageFavorite = { enabled ->
                    notificationPreferencePersistence += "receivedMessageFavorite=$enabled"
                    state.value = state.value.copy(notificationReceivedMessageFavorite = enabled)
                },
                onSetNotificationHeardAnnounce = { enabled ->
                    notificationPreferencePersistence += "heardAnnounce=$enabled"
                    state.value = state.value.copy(notificationHeardAnnounce = enabled)
                },
                onSetNotificationAnnounceDirectOnly = { enabled ->
                    notificationPreferencePersistence += "announceDirectOnly=$enabled"
                    state.value = state.value.copy(notificationAnnounceDirectOnly = enabled)
                },
                onSetNotificationAnnounceExcludeTcp = { enabled ->
                    notificationPreferencePersistence += "announceExcludeTcp=$enabled"
                    state.value = state.value.copy(notificationAnnounceExcludeTcp = enabled)
                },
                onSetNotificationBleConnected = { enabled ->
                    notificationPreferencePersistence += "bleConnected=$enabled"
                    state.value = state.value.copy(notificationBleConnected = enabled)
                },
                onSetNotificationBleDisconnected = { enabled ->
                    notificationPreferencePersistence += "bleDisconnected=$enabled"
                    state.value = state.value.copy(notificationBleDisconnected = enabled)
                },
                onMarkNotificationPermissionRequested = {
                    permissionRequestMarks += "markNotificationPermissionRequested()"
                    state.value = state.value.copy(hasRequestedNotificationPermission = true)
                },
                onSetAllowVoiceCalls = {},
                onToggleAutoAnnounce = {},
                onSetAnnounceInterval = {},
                onTriggerManualAnnounce = {},
                onSetLocationSharingEnabled = {},
                onStopSharingWith = {},
                onStopAllSharing = {},
                onSetDefaultSharingDuration = {},
                onSetLocationPrecisionRadius = {},
                onSetTelemetryCollectorEnabled = {},
                onSetTelemetryCollectorAddress = {},
                onSetTelemetrySendInterval = {},
                onSendTelemetryNow = {},
                onSetTelemetryRequestEnabled = {},
                onSetTelemetryRequestInterval = {},
                onRequestTelemetryNow = {},
                onSetTelemetryHostModeEnabled = {},
                onSetTelemetryAllowedRequesters = {},
                onSetMapSourceHttpEnabled = {},
                onSetMapSourceRmspEnabled = {},
                onSetMapMarkerDeclutterEnabled = {},
                onSetDefaultDeliveryMethod = {},
                onSetTryPropagationOnFail = {},
                onSetAutoSelectPropagationNode = {},
                onAddManualPropagationNode = { _, _ -> },
                onSetAutoRetrieveEnabled = {},
                onSetRetrievalIntervalSeconds = {},
                onSyncNow = {},
                onSetIncomingMessageSizeLimit = {},
                onSetSortMessagesBySentTime = {},
                onSetImageCompressionPreset = {},
                onSetBottomNavTabs = {},
                onSetTheme = {},
                onSetThemeMode = {},
                onSetBatteryProfile = {},
                onSetTransportNodeEnabled = {},
                onSetShareInstanceHostingEnabled = {},
                onRestartReticulum = {},
                onSetCrashReportingEnabled = {},
                onSetThreadsEnabled = {},
                onSetAnnounceFilterEnabled = {},
                onSetAutoStartOnBoot = {},
                onCheckForUpdates = {},
                onSetIncludePrereleaseUpdates = {},
                onToggleCardExpanded = { card: SettingsCardId, expanded: Boolean ->
                    expansionCalls += "${card.name}=$expanded"
                    state.value =
                        state.value.copy(
                            cardExpansionStates = state.value.cardExpansionStates + (card.name to expanded),
                        )
                },
                onToggleQrDialog = {},
                onToggleSharedInstanceBannerExpanded = {},
                onTogglePreferOwnInstance = {},
                onSaveRpcKey = {},
                onCopySharedInstanceAccessConfig = {},
                onSwitchToSharedInstance = { sharedInstanceActions += "switch" },
                onDismissSharedInstanceAvailable = { sharedInstanceActions += "dismiss" },
                onNavigateToInterfaces = { navigations += "interfaces" },
                onNavigateToBleConnections = { navigations += "bleConnections" },
                onNavigateToIdentity = { navigations += "identity" },
                onNavigateToNetworkStatus = { navigations += "networkStatus" },
                onNavigateToIdentityManager = { navigations += "identityManager" },
                onNavigateToCustomThemes = { navigations += "customThemes" },
                onNavigateToPropagationNodes = { navigations += "propagationNodes" },
                onNavigateToMigration = { navigations += "migration" },
                onNavigateToAnnounces = { filterType -> navigations += "announces:$filterType" },
                onNavigateToFlasher = { navigations += "flasher" },
                onNavigateToPyxisUpdater = { navigations += "pyxisUpdater" },
                onNavigateToApkSharing = { navigations += "apkSharing" },
                onNavigateToBlockedUsers = { navigations += "blockedUsers" },
                onNavigateToAnnounceFilter = { navigations += "announceFilter" },
            )
        }
    }

    /** Render at the host viewport and settle, as every layer-A/B test starts. */
    fun show() {
        composeRule.setContent { MaterialTheme { Screen() } }
        composeRule.waitForIdle()
    }

    /**
     * Scroll [text] into this window, then tap it. `performClick()` on a node
     * outside the host window silently no-ops, so long settings content always
     * scrolls first (see `findings/robolectric-verticalscroll-scroll-execution.md`).
     */
    fun tapText(text: String) {
        composeRule.onNodeWithText(text).apply {
            performScrollTo()
            performClick()
        }
        composeRule.waitForIdle()
    }

    /** [tapText] for controls addressed by `testTag` instead of label. */
    fun tapTag(tag: String) {
        composeRule.onNodeWithTag(tag).apply {
            performScrollTo()
            performClick()
        }
        composeRule.waitForIdle()
    }

    fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    companion object {
        /**
         * The announce-filter section of the Advanced card — the only on-screen route to
         * `onNavigateToAnnounceFilter` — is gated on `performance.announceIngressFilter`, which the
         * composition local's `BackendCapabilities.UNKNOWN` default reports as unsupported. That one
         * flag is the only difference from the default: this is what makes the route reachable, not a
         * simulated backend.
         */
        private val HARNESS_CAPABILITIES: BackendCapabilities =
            BackendCapabilities.UNKNOWN.copy(
                performance =
                    BackendCapabilities.UNKNOWN.performance.copy(announceIngressFilter = true),
            )

        /** Static system-info snapshot; the screen renders it verbatim. */
        private val TEST_SYSTEM_INFO = SystemInfo(
            appVersion = "test",
            appBuildCode = 1,
            buildType = "debug",
            gitCommitHash = "testhash",
            buildDate = "1970-01-01 00:00 UTC",
            androidVersion = "14",
            apiLevel = 34,
            deviceModel = "Robolectric",
            manufacturer = "JUnit",
            identityHash = null,
            reticulumVersion = null,
            lxmfVersion = null,
            bleReticulumVersion = null,
            lxstVersion = null,
        )

        /** The card layout every expanded-card test starts from: everything collapsed but [cards]. */
        fun stateWithCardsExpanded(vararg cards: SettingsCardId): SettingsState {
            val collapsed = SettingsState(isLoading = false)
            return cards.fold(collapsed) { acc, card ->
                acc.copy(cardExpansionStates = acc.cardExpansionStates + (card.name to true))
            }
        }
    }
}
