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
 * only that it did not crash. `onToggleCardExpanded` is deliberately the one
 * *stateful* callback: it writes through to the same state flow the screen
 * renders, so "tap the header, the card opens" is exercised through the real
 * state→UI mapping and not asserted on the callback alone.
 */
class SettingsScreenHarness(
    private val composeRule: ComposeContentTestRule,
    initialState: SettingsState = SettingsState(isLoading = false),
) {
    val state = MutableStateFlow(initialState)

    /** Navigation callbacks that fired, in tap order. */
    val navigations = mutableListOf<String>()

    /** `onToggleCardExpanded` calls as `CARD=true|false`, in call order. */
    val expansionCalls = mutableListOf<String>()

    /** `onSetNotificationsEnabled` arguments, in call order. */
    val notificationPersistence = mutableListOf<Boolean>()

    /** Actions taken on the shared-instance-available notice: `switch` or `dismiss`. */
    val sharedInstanceActions = mutableListOf<String>()

    /** What the screen asked the system for (the TOR-31 permission request). */
    val permissionLaunches = RecordingActivityResultRegistry()

    private val telemetryMessages = MutableSharedFlow<UiMessage>()
    private val sharedInstanceEvents = MutableSharedFlow<SharedInstanceAccessEvent>()

    /** The screen exactly as this rig wires it: state flow plus recording callbacks. */
    @Composable
    fun Screen() {
        CompositionLocalProvider(
            LocalActivityResultRegistryOwner provides RecordingActivityResultRegistryOwner(permissionLaunches),
            LocalCapabilities provides HARNESS_CAPABILITIES,
        ) {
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
                onCheckOverlayPermission = { false },
                onCheckFullScreenPermission = { false },
                onOpenOverlaySettings = {},
                onOpenFullScreenSettings = {},
                onGenerateBugReport = { _, _ -> "" },
                onClearPendingCrashReport = {},
                telemetryCollectorMessages = telemetryMessages,
                sharedInstanceAccessEvents = sharedInstanceEvents,
                identityShareTextProvider = { null },
                onSetBlockUnknownSenders = {},
                onSetAllowCallsFromContactsOnly = {},
                onSetNotificationPrivacyLevel = {},
                onSetAppLockEnabled = {},
                onSetAppLockRelockInterval = {},
                onSetNotificationsEnabled = { enabled -> notificationPersistence += enabled },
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
                onNavigateToNotifications = { navigations += "notifications" },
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
