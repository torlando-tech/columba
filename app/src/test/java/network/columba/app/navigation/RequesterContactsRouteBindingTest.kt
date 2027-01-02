package network.columba.app.navigation

import android.app.Application
import android.os.Looper
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.model.EnrichedContact
import network.columba.app.data.repository.ContactRepository
import network.columba.app.map.MapTileSourceManager
import network.columba.app.repository.AppLockSettings
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.repository.InterfaceRepository
import network.columba.app.repository.NomadNetLastPage
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelephony
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.notifications.NotificationHelper
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.service.LocationSharingManager
import network.columba.app.service.PropagationNodeManager
import network.columba.app.service.TelemetryCollectorManager
import network.columba.app.service.UpdateChecker
import network.columba.app.util.CrashReportManager
import network.columba.app.test.RecordingActivityResultRegistry
import network.columba.app.test.RecordingActivityResultRegistryOwner
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TestFactories
import network.columba.app.ui.components.LocalCapabilities
import network.columba.app.ui.model.ImageCompressionPreset
import network.columba.app.ui.screens.SettingsScreen
import network.columba.app.ui.theme.PresetTheme
import network.columba.app.ui.theme.ThemeMode
import network.columba.app.util.SystemInfo
import network.columba.app.viewmodel.SettingsCardId
import network.columba.app.viewmodel.SettingsState
import network.columba.app.viewmodel.SettingsViewModel
import network.columba.app.viewmodel.SharedInstanceAccessEvent
import network.columba.app.viewmodel.UiMessage
import io.mockk.Runs
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.atomic.AtomicInteger

/**
 * Route-binding tests for the Settings destination's requester-contacts wiring.
 *
 * MainActivity collects [SettingsViewModel.requesterContacts] with
 * `collectAsStateWithLifecycle` **inside** the Settings navigation destination
 * and overlays it into the screen state through [SettingsContactsState], the
 * production binding composable the `appComposable(AppDestination.SETTINGS)`
 * block calls. A VM-only test that manually collects the property cannot catch
 * forgotten screen wiring — the destination could stop passing the contacts
 * and every lifetime test would stay green — so this test mounts the real
 * [SettingsScreen] inside the real `appComposable(AppDestination.SETTINGS)`
 * route, calls the same production [SettingsContactsState] binding, and runs
 * it over the real [SettingsViewModel] with a counting fake contact flow that
 * switches
 * identities (A → B with different labels, then no active identity) exactly
 * like [ContactRepository.getEnrichedContacts]'s `flatMapLatest` over the
 * active identity:
 *
 * - the join starts only once the destination is composed and cancels when it
 *   leaves (destination lifecycle),
 * - the rendered summary follows the live list (dialog closed, summary visible),
 * - a save made under B records B's selection, never a stale A contact, and a
 *   cancelled edit records nothing,
 * - switching to no active identity cancels the upstream collector (the
 *   repository's `flowOf(emptyList())` branch replaces the Room join).
 *
 * The base settings state stands in for the collected `settingsViewModel.state`
 * (theme/labels plumbing is out of scope here); the binding under test is the
 * production [SettingsContactsState] itself, so removing either the
 * destination-scoped collection or the contacts overlay fails this test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RequesterContactsRouteBindingTest {
    /**
     * UnconfinedTestDispatcher overrides Dispatchers.Main so the ViewModel's
     * scope runs inline (same pattern as IncomingCallActivityTest); the compose
     * rule drives its own clock, and the collection inside the NavHost
     * destination binds to the destination's lifecycle owner.
     */
    private val testDispatcher = UnconfinedTestDispatcher()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private lateinit var navController: androidx.navigation.NavHostController
    private lateinit var viewModel: SettingsViewModel
    private val recordedSaves = mutableListOf<Set<String>>()

    // Counting fake with the repository's identity-switching shape.
    private val started = AtomicInteger()
    private val active = AtomicInteger()
    private val identitySwitch = MutableStateFlow<String?>("A")
    private val contactsForA = MutableStateFlow(listOf<EnrichedContact>())
    private val contactsForB = MutableStateFlow(listOf<EnrichedContact>())

    private val fakeContacts: Flow<List<EnrichedContact>> =
        identitySwitch.flatMapLatest { identity ->
            if (identity == null) {
                // The real repository serves flowOf(emptyList()) with no active
                // identity — no Room join at all.
                flowOf(emptyList())
            } else {
                flow {
                    started.incrementAndGet()
                    active.incrementAndGet()
                    try {
                        val source =
                            if (identity == "A") contactsForA else contactsForB
                        source.collect { emit(it) }
                    } finally {
                        active.decrementAndGet()
                    }
                }
            }
        }

    // Dependency mocks (the stub set SettingsViewModel's suites need)
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var identityRepository: IdentityRepository
    private lateinit var rnsBackend: RnsBackend
    private lateinit var rnsCore: RnsCore
    private lateinit var rnsLxmf: RnsLxmf
    private lateinit var rnsTransportAdmin: RnsTransportAdmin
    private lateinit var rnsTelephony: RnsTelephony
    private lateinit var interfaceConfigManager: InterfaceConfigManager
    private lateinit var propagationNodeManager: PropagationNodeManager
    private lateinit var locationSharingManager: LocationSharingManager
    private lateinit var interfaceRepository: InterfaceRepository
    private lateinit var mapTileSourceManager: MapTileSourceManager
    private lateinit var telemetryCollectorManager: TelemetryCollectorManager
    private lateinit var contactRepository: ContactRepository
    private lateinit var updateChecker: UpdateChecker
    private lateinit var crashReportManager: CrashReportManager
    private lateinit var notificationHelper: NotificationHelper
    private lateinit var context: android.content.Context

    private val telemetryAllowedRequestersFlow = MutableStateFlow(emptySet<String>())
    private val rpcKeyFlow = MutableStateFlow<String?>(null)
    private val autoAnnounceEnabledFlow = MutableStateFlow(true)
    private val autoAnnounceIntervalHoursFlow = MutableStateFlow(3)
    private val lastAutoAnnounceTimeFlow = MutableStateFlow<Long?>(null)
    private val nextAutoAnnounceTimeFlow = MutableStateFlow<Long?>(null)
    private val themePreferenceFlow = MutableStateFlow(PresetTheme.VIBRANT)
    private val themeModeFlow = MutableStateFlow(ThemeMode.SYSTEM)
    private val activeIdentityFlow = MutableStateFlow<LocalIdentityEntity?>(null)
    private val networkStatusFlow = MutableStateFlow(NetworkStatus.READY)
    private val autoRetrieveEnabledFlow = MutableStateFlow(true)
    private val retrievalIntervalSecondsFlow = MutableStateFlow(30)
    private val transportNodeEnabledFlow = MutableStateFlow(true)
    private val defaultDeliveryMethodFlow = MutableStateFlow("direct")

    /**
     * The stand-in for the globally collected settings state: host mode on and
     * the Location Sharing card expanded, so the allowed-requesters summary and
     * its edit button are reachable, with A's hash preselected.
     */
    private val baseState =
        SettingsState(
            isLoading = false,
            displayName = "Test",
            telemetryHostModeEnabled = true,
            telemetryAllowedRequesters = setOf("aa11"),
            cardExpansionStates = mapOf(SettingsCardId.LOCATION_SHARING.name to true),
        )

    @Before
    @Suppress("LongMethod") // SettingsViewModel has many dependencies requiring mock setup
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        SettingsViewModel.enableMonitors = false

        contactsForA.value = listOf(contact("aa11", "Alice"))
        contactsForB.value = listOf(contact("bb22", "Bob"))

        settingsRepository = mockk()
        every { settingsRepository.bottomNavTabsFlow } returns flowOf(null)
        every { settingsRepository.nomadNetLastPageFlow } returns flowOf(NomadNetLastPage(null, null))
        every { settingsRepository.threadsEnabledFlow } returns flowOf(false)
        every { settingsRepository.notificationPrivacyLevelFlow } returns
            flowOf(network.columba.app.data.model.NotificationPrivacyLevel.DEFAULT)
        every { settingsRepository.appLockSettings() } returns
            MutableStateFlow(AppLockSettings(enabled = false, relockIntervalMinutes = 0))
        identityRepository = mockk()
        rnsBackend = mockk()
        rnsCore = mockk()
        rnsLxmf = mockk()
        rnsTransportAdmin = mockk()
        rnsTelephony = mockk()
        coEvery { rnsTelephony.setIncomingEnabled(any()) } just Runs
        interfaceConfigManager = mockk()
        propagationNodeManager = mockk()
        locationSharingManager = mockk()
        interfaceRepository = mockk()
        mapTileSourceManager = mockk()
        telemetryCollectorManager = mockk()
        contactRepository = mockk()
        updateChecker = mockk()
        crashReportManager = mockk()
        coEvery { crashReportManager.updateCrashReportingConsent(any(), any(), any()) } returns Unit
        notificationHelper = mockk()
        coEvery { notificationHelper.setMessagePrivacyLevel(any()) } just Runs
        context =
            mockk {
                val mockEditor =
                    mockk<android.content.SharedPreferences.Editor>(relaxed = true) {
                        every { putBoolean(any(), any()) } returns this
                        every { commit() } returns true
                        every { apply() } just Runs
                    }
                val mockPrefs =
                    mockk<android.content.SharedPreferences> {
                        every { edit() } returns mockEditor
                        every { getBoolean(any(), any()) } returns false
                    }
                every { getSharedPreferences(any(), any()) } returns mockPrefs
                every { startForegroundService(any()) } returns null
                every { filesDir } returns
                    kotlin.io.path.createTempDirectory("columba-route-binding-test").toFile()
            }

        every { contactRepository.getEnrichedContacts() } returns fakeContacts

        every { telemetryCollectorManager.isEnabled } returns MutableStateFlow(false)
        every { telemetryCollectorManager.isSending } returns MutableStateFlow(false)
        every { telemetryCollectorManager.isRequesting } returns MutableStateFlow(false)
        coEvery { telemetryCollectorManager.setAllowedRequesters(any()) } just Runs
        every { interfaceRepository.enabledInterfaces } returns MutableStateFlow(emptyList<InterfaceConfig>())
        every { locationSharingManager.activeSessions } returns MutableStateFlow(emptyList())

        every { settingsRepository.incomingMessageSizeLimitKbFlow } returns MutableStateFlow(1024)
        every { settingsRepository.preferOwnInstanceFlow } returns MutableStateFlow(false)
        every { settingsRepository.isSharedInstanceFlow } returns MutableStateFlow(false)
        every { settingsRepository.shareInstanceHostingEnabledFlow } returns MutableStateFlow(false)
        coEvery { settingsRepository.getShareInstanceHostingEnabled() } returns false
        every { settingsRepository.rpcKeyFlow } returns rpcKeyFlow
        every { settingsRepository.autoAnnounceEnabledFlow } returns autoAnnounceEnabledFlow
        every { settingsRepository.autoAnnounceIntervalHoursFlow } returns autoAnnounceIntervalHoursFlow
        every { settingsRepository.lastAutoAnnounceTimeFlow } returns lastAutoAnnounceTimeFlow
        every { settingsRepository.nextAutoAnnounceTimeFlow } returns nextAutoAnnounceTimeFlow
        every { settingsRepository.themePreferenceFlow } returns themePreferenceFlow
        every { settingsRepository.themeModeFlow } returns themeModeFlow
        every { settingsRepository.getAllCustomThemes() } returns flowOf(emptyList())
        every { settingsRepository.autoRetrieveEnabledFlow } returns autoRetrieveEnabledFlow
        every { settingsRepository.retrievalIntervalSecondsFlow } returns retrievalIntervalSecondsFlow
        every { settingsRepository.transportNodeEnabledFlow } returns transportNodeEnabledFlow
        every { settingsRepository.crashReportingConsentFlow } returns MutableStateFlow(false)
        every { settingsRepository.hasCompletedOnboardingFlow } returns MutableStateFlow(true)
        every { settingsRepository.hasSeenCrashReportingPromptFlow } returns MutableStateFlow(true)
        every { settingsRepository.defaultDeliveryMethodFlow } returns defaultDeliveryMethodFlow
        every { settingsRepository.telemetryAllowedRequestersFlow } returns telemetryAllowedRequestersFlow
        every { settingsRepository.telemetryCollectorEnabledFlow } returns MutableStateFlow(false)
        every { settingsRepository.telemetryCollectorAddressFlow } returns MutableStateFlow<String?>(null)
        every { settingsRepository.telemetrySendIntervalSecondsFlow } returns
            MutableStateFlow(SettingsRepository.DEFAULT_TELEMETRY_SEND_INTERVAL_SECONDS)
        every { settingsRepository.lastTelemetrySendTimeFlow } returns MutableStateFlow<Long?>(null)
        every { settingsRepository.lastTelemetryRequestTimeFlow } returns MutableStateFlow<Long?>(null)
        every { settingsRepository.telemetryRequestEnabledFlow } returns MutableStateFlow(false)
        every { settingsRepository.telemetryRequestIntervalSecondsFlow } returns
            MutableStateFlow(SettingsRepository.DEFAULT_TELEMETRY_REQUEST_INTERVAL_SECONDS)
        every { settingsRepository.lastTelemetryRequestTimeFlow } returns MutableStateFlow<Long?>(null)
        every { settingsRepository.telemetryHostModeEnabledFlow } returns MutableStateFlow(false)
        every { settingsRepository.mapSourceHttpEnabledFlow } returns MutableStateFlow(false)
        every { settingsRepository.mapSourceRmspEnabledFlow } returns MutableStateFlow(false)
        every { settingsRepository.mapMarkerDeclutterEnabledFlow } returns MutableStateFlow(true)
        every { mapTileSourceManager.observeRmspServerCount() } returns flowOf(0)
        every { mapTileSourceManager.hasOfflineMaps() } returns flowOf(false)
        every { identityRepository.activeIdentity } returns activeIdentityFlow
        every { propagationNodeManager.currentRelay } returns MutableStateFlow(null)
        every { propagationNodeManager.isSyncing } returns MutableStateFlow(false)
        every { propagationNodeManager.lastSyncTimestamp } returns MutableStateFlow<Long?>(null)
        every { settingsRepository.blockUnknownSendersFlow } returns MutableStateFlow(false)
        every { settingsRepository.allowCallsFromContactsOnlyFlow } returns MutableStateFlow(false)
        every { settingsRepository.allowVoiceCallsFlow } returns MutableStateFlow(true)
        every { settingsRepository.locationSharingEnabledFlow } returns MutableStateFlow(false)
        every { settingsRepository.defaultSharingDurationFlow } returns MutableStateFlow("ONE_HOUR")
        every { settingsRepository.locationPrecisionRadiusFlow } returns MutableStateFlow(0)
        every { settingsRepository.preciseLocationPromptDismissedFlow } returns MutableStateFlow(false)
        every { settingsRepository.autoStartOnBootFlow } returns MutableStateFlow(true)
        every { settingsRepository.notificationsEnabledFlow } returns MutableStateFlow(true)
        every { settingsRepository.notificationReceivedMessageFlow } returns MutableStateFlow(true)
        every { settingsRepository.notificationReceivedMessageFavoriteFlow } returns MutableStateFlow(true)
        every { settingsRepository.notificationHeardAnnounceFlow } returns MutableStateFlow(false)
        every { settingsRepository.notificationBleConnectedFlow } returns MutableStateFlow(false)
        every { settingsRepository.notificationBleDisconnectedFlow } returns MutableStateFlow(false)
        every { settingsRepository.notificationAnnounceDirectOnlyFlow } returns MutableStateFlow(true)
        every { settingsRepository.notificationAnnounceExcludeTcpFlow } returns MutableStateFlow(true)
        every { settingsRepository.hasRequestedNotificationPermissionFlow } returns MutableStateFlow(false)
        every { settingsRepository.includePrereleaseUpdates } returns MutableStateFlow(false)
        every { settingsRepository.sortMessagesBySentTime } returns flowOf(false)
        every { settingsRepository.tryPropagationOnFailFlow } returns MutableStateFlow(true)
        every { settingsRepository.batteryProfileFlow } returns
            MutableStateFlow(BatteryProfile.BALANCED)
        every { settingsRepository.announceFilterEnabledFlow } returns MutableStateFlow(true)
        every { settingsRepository.announceFilterWhileHostingFlow } returns MutableStateFlow(false)
        every { settingsRepository.announceFilterAllowNodesFlow } returns MutableStateFlow(true)
        every { settingsRepository.announceFilterAllowCallsFlow } returns MutableStateFlow(true)
        every { settingsRepository.announceFilterAllowDiscoveryFlow } returns MutableStateFlow(true)
        every { settingsRepository.announceFilterCustomAspectsFlow } returns MutableStateFlow(emptyList())
        every { settingsRepository.announceFilterMaxHopsFlow } returns MutableStateFlow(0)
        every { settingsRepository.discoverInterfacesEnabledFlow } returns MutableStateFlow(false)
        every { settingsRepository.imageCompressionPresetFlow } returns
            MutableStateFlow(ImageCompressionPreset.AUTO)
        coEvery { identityRepository.getActiveIdentitySync() } returns null
        coEvery { interfaceConfigManager.applyInterfaceChanges(any(), any()) } returns Result.success(Unit)
        every { rnsCore.networkStatus } returns networkStatusFlow
        every { rnsBackend.capabilities } returns MutableStateFlow(BackendCapabilities.UNKNOWN)

        viewModel =
            SettingsViewModel(
                context = context,
                settingsRepository = settingsRepository,
                identityRepository = identityRepository,
                rnsBackend = rnsBackend,
                rnsCore = rnsCore,
                rnsLxmf = rnsLxmf,
                rnsTransportAdmin = rnsTransportAdmin,
                rnsTelephony = rnsTelephony,
                interfaceConfigManager = interfaceConfigManager,
                propagationNodeManager = propagationNodeManager,
                locationSharingManager = locationSharingManager,
                interfaceRepository = interfaceRepository,
                mapTileSourceManager = mapTileSourceManager,
                telemetryCollectorManager = telemetryCollectorManager,
                contactRepository = contactRepository,
                updateChecker = updateChecker,
                crashReportManager = crashReportManager,
                notificationHelper = notificationHelper,
            )

        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalCapabilities provides BackendCapabilities.UNKNOWN,
                    LocalActivityResultRegistryOwner provides
                        RecordingActivityResultRegistryOwner(RecordingActivityResultRegistry()),
                ) {
                    navController = rememberNavController()
                    NavHost(
                        navController = navController,
                        startDestination = "away",
                    ) {
                        appComposable(AppDestination.SETTINGS) {
                            // The production binding: MainActivity calls the same
                            // SettingsContactsState destination composable, so removing
                            // the destination-scoped collection or the contacts overlay
                            // cannot keep this test green.
                            SettingsScreen(
                                state = SettingsContactsState(baseState, viewModel),
                                systemInfo = TEST_SYSTEM_INFO,
                                threadsEnabled = false,
                                appLockEnabled = false,
                                appLockRelockIntervalMinutes = 0,
                                blockedPeerCount = 0,
                                qrCodeData = null,
                                pendingCrashReport = null,
                                onGenerateBugReport = { _, _ -> "" },
                                onClearPendingCrashReport = {},
                                telemetryCollectorMessages = MutableSharedFlow<UiMessage>(),
                                sharedInstanceAccessEvents =
                                    MutableSharedFlow<SharedInstanceAccessEvent>(),
                                identityShareTextProvider = { null },
                                crashReportingAvailable = false,
                                copyrightYear = "2025",
                                onCanAuthenticateWithCredential = { false },
                                onSetBlockUnknownSenders = {},
                                onSetAllowCallsFromContactsOnly = {},
                                onSetNotificationPrivacyLevel = { kotlinx.coroutines.CompletableDeferred(true) },
                                onSetAppLockEnabled = {},
                                onSetAppLockRelockInterval = {},
                                onSetNotificationsEnabled = {},
                                onSetNotificationReceivedMessage = {},
                                onSetNotificationReceivedMessageFavorite = {},
                                onSetNotificationHeardAnnounce = {},
                                onSetNotificationAnnounceDirectOnly = {},
                                onSetNotificationAnnounceExcludeTcp = {},
                                onSetNotificationBleConnected = {},
                                onSetNotificationBleDisconnected = {},
                                onMarkNotificationPermissionRequested = {},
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
                                onSetTelemetryAllowedRequesters = { hashes -> recordedSaves += hashes },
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
                                onToggleCardExpanded = { _, _ -> },
                                onToggleQrDialog = {},
                                onToggleSharedInstanceBannerExpanded = {},
                                onTogglePreferOwnInstance = {},
                                onSaveRpcKey = {},
                                onCopySharedInstanceAccessConfig = {},
                                onSwitchToSharedInstance = {},
                                onDismissSharedInstanceAvailable = {},
                            )
                        }
                        composable("away") { Text("Away") }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        idleMainLooper()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        clearAllMocks()
        SettingsViewModel.enableMonitors = true
    }

    private fun navigateToSettings() {
        composeRule.runOnUiThread { navController.navigate(AppDestination.SETTINGS.routePattern) }
        composeRule.waitForIdle()
        idleMainLooper()
    }

    @Test
    fun `the_settings_destination_starts_the_join_only_while_composed_and_leaving_cancels_it`() {
        assertEquals(0, started.get())
        assertEquals(0, active.get())

        navigateToSettings()
        assertEquals(1, started.get())
        assertEquals(1, active.get())

        // Named contact visible in the summary, with the dialog closed.
        composeRule.onAllNodesWithText("Alice", substring = false).assertCountEquals(1)

        // The list is live while the summary is visible and the dialog is closed.
        contactsForA.value = listOf(contact("aa11", "Alicia"))
        composeRule.waitForIdle()
        idleMainLooper()
        composeRule.onAllNodesWithText("Alicia", substring = false).assertCountEquals(1)
        composeRule.onAllNodesWithText("Alice", substring = false).assertCountEquals(0)

        // Leave the destination: the join cancels.
        composeRule.runOnUiThread { navController.navigate("away") }
        composeRule.waitForIdle()
        idleMainLooper()
        assertEquals(0, active.get())
        assertEquals(1, started.get())
    }

    @Test
    fun `switch_a_to_b_updates_labels_and_saving_under_b_never_records_a_stale_a_selection`() {
        navigateToSettings()
        openAllowedRequestersDialog()
        assertEquals(1, started.get())

        // Switch identity A → B while the destination stays composed: the
        // repository's flatMapLatest cancels A's inner flow and starts B's.
        identitySwitch.value = "B"
        composeRule.waitForIdle()
        idleMainLooper()
        assertEquals(2, started.get())
        assertEquals(1, active.get())
        composeRule.onAllNodesWithText("Alice", substring = false).assertCountEquals(0)
        composeRule.onNodeWithText("Bob", substring = false).assertExists()

        // Open the picker under B: only B's contacts are listed, the edit saves
        // B's selection, and a cancelled edit saves nothing.
        openAllowedRequestersDialog()
        composeRule.onAllNodesWithText("Alice", substring = false).assertCountEquals(0)
        composeRule
            .onNodeWithText("Bob", substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule
            .onNodeWithText(resText(network.columba.app.ui.R.string.settings_location_done))
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        // The save is the dialog's actual selection: the preference-seeded A hash
        // (current preference-backed behavior) plus the B contact picked here —
        // never any stale A contact row, which is not in the picker under B.
        assertEquals(listOf(setOf("aa11", "bb22")), recordedSaves)

        // Cancel another edit: nothing is recorded.
        openAllowedRequestersDialog()
        composeRule
            .onNodeWithText(resText(network.columba.app.ui.R.string.settings_location_cancel))
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(listOf(setOf("aa11", "bb22")), recordedSaves)
    }

    @Test
    fun `switching_to_no_active_identity_clears_the_list_and_cancels_the_upstream`() {
        navigateToSettings()
        assertEquals(1, started.get())
        assertEquals(1, active.get())

        identitySwitch.value = "B"
        composeRule.waitForIdle()
        idleMainLooper()
        assertEquals(2, started.get())

        // No active identity: the repository serves flowOf(emptyList()) — the
        // counted B inner flow is cancelled, and no new counted start happens.
        identitySwitch.value = null
        composeRule.waitForIdle()
        idleMainLooper()
        assertEquals(0, active.get())
        assertEquals(2, started.get())
        composeRule.onAllNodesWithText("Bob", substring = false).assertCountEquals(0)
        composeRule.onAllNodesWithText("Alice", substring = false).assertCountEquals(0)
    }

    private fun openAllowedRequestersDialog() {
        composeRule
            .onNodeWithContentDescription(resText(R.string.settings_location_edit_allowed_cd))
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        idleMainLooper()
    }

    private fun idleMainLooper() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun resText(id: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun contact(hash: String, name: String): EnrichedContact =
        TestFactories.createEnrichedContact(destinationHash = hash, displayName = name)

    private companion object {
        private val TEST_SYSTEM_INFO =
            SystemInfo(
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
    }
}
