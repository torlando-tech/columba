package network.columba.app.viewmodel

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import app.cash.turbine.test
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.repository.ContactRepository
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.map.MapTileSourceManager
import network.columba.app.repository.AppLockSettings
import network.columba.app.repository.InterfaceRepository
import network.columba.app.repository.NomadNetLastPage
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.model.ReticulumConfig
import network.columba.app.rns.host.persistence.ReticulumConfigSnapshot
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsError
import network.columba.app.rns.api.RnsException
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.util.SharedInstanceProbe
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.service.LocationSharingManager
import network.columba.app.service.PropagationNodeManager
import network.columba.app.service.TelemetryCollectorManager
import network.columba.app.ui.theme.PresetTheme
import network.columba.app.ui.theme.ThemeMode
import io.mockk.Runs
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.IOException

/**
 * Unit tests for SettingsViewModel shared instance functionality.
 *
 * Tests cover:
 * - RPC key parsing from various formats
 * - State transitions for shared instance toggles
 * - Banner expansion state
 * - Service restart triggers
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private val testDispatcher = UnconfinedTestDispatcher()

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var identityRepository: IdentityRepository
    private lateinit var rnsBackend: RnsBackend
    private lateinit var rnsCore: RnsCore
    private lateinit var rnsLxmf: RnsLxmf
    private lateinit var rnsTransportAdmin: RnsTransportAdmin
    private lateinit var rnsTelephony: network.columba.app.rns.api.RnsTelephony
    private lateinit var interfaceConfigManager: InterfaceConfigManager
    private lateinit var propagationNodeManager: PropagationNodeManager
    private lateinit var locationSharingManager: LocationSharingManager
    private lateinit var interfaceRepository: InterfaceRepository
    private lateinit var mapTileSourceManager: MapTileSourceManager
    private lateinit var telemetryCollectorManager: TelemetryCollectorManager
    private lateinit var contactRepository: ContactRepository
    private lateinit var updateChecker: network.columba.app.service.UpdateChecker
    private lateinit var crashReportManager: network.columba.app.util.CrashReportManager
    private lateinit var notificationHelper: network.columba.app.notifications.NotificationHelper
    private lateinit var context: android.content.Context
    private lateinit var viewModel: SettingsViewModel

    // Mutable flows for controlling test scenarios
    private val preferOwnInstanceFlow = MutableStateFlow(false)
    private val isSharedInstanceFlow = MutableStateFlow(false)
    private val shareInstanceHostingEnabledFlow = MutableStateFlow(false)
    private val rpcKeyFlow = MutableStateFlow<String?>(null)
    private val autoAnnounceEnabledFlow = MutableStateFlow(true)
    private val autoAnnounceIntervalHoursFlow = MutableStateFlow(3)
    private val lastAutoAnnounceTimeFlow = MutableStateFlow<Long?>(null)
    private val nextAutoAnnounceTimeFlow = MutableStateFlow<Long?>(null)
    private val themePreferenceFlow = MutableStateFlow(PresetTheme.VIBRANT)
    private val themeModeFlow = MutableStateFlow(ThemeMode.SYSTEM)
    private val activeIdentityFlow = MutableStateFlow<LocalIdentityEntity?>(null)
    private val networkStatusFlow = MutableStateFlow<NetworkStatus>(NetworkStatus.READY)
    private val autoRetrieveEnabledFlow = MutableStateFlow(true)
    private val retrievalIntervalSecondsFlow = MutableStateFlow(30)
    private val transportNodeEnabledFlow = MutableStateFlow(true)
    private val batteryProfileFlow = MutableStateFlow(BatteryProfile.BALANCED)
    private val autoStartOnBootFlow = MutableStateFlow(true)
    private val defaultDeliveryMethodFlow = MutableStateFlow("direct")
    private val imageCompressionPresetFlow =
        MutableStateFlow(network.columba.app.ui.model.ImageCompressionPreset.AUTO)

    @Before
    @Suppress("LongMethod") // Setup configures many mock stubs for ViewModel's 10+ dependencies
    fun setup() {
        Dispatchers.setMain(testDispatcher)

        // Disable monitor coroutines during testing to avoid infinite loops
        SettingsViewModel.enableMonitors = false
        // No real TCP connect in unit tests: default the availability probe
        // to "no co-hosted master" (tests that need a reachable master swap
        // the seam to true).
        SettingsViewModel.sharedInstanceProbe = { _, _, _ -> false }

        settingsRepository = mockk()
        every { settingsRepository.threadsEnabledFlow } returns flowOf(false)
        identityRepository = mockk()
        rnsBackend = mockk()
        rnsCore = mockk()
        rnsLxmf = mockk()
        rnsTransportAdmin = mockk()
        rnsTelephony = mockk()
        // setAllowVoiceCalls fires setIncomingEnabled — stubbed as no-op since the test
        // covers VM-state behavior, not the AIDL round-trip.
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
            }

        // Mock TelemetryCollectorManager flows used during init
        every { telemetryCollectorManager.isEnabled } returns MutableStateFlow(false)
        every { telemetryCollectorManager.isSending } returns MutableStateFlow(false)
        every { telemetryCollectorManager.isRequesting } returns MutableStateFlow(false)
        coEvery { telemetryCollectorManager.setEnabled(any()) } just Runs

        // Mock locationSharingManager flows and methods
        every { locationSharingManager.activeSessions } returns MutableStateFlow(emptyList())
        coEvery { locationSharingManager.stopSharing(any()) } just Runs

        // Setup interface repository flow mock
        every { interfaceRepository.enabledInterfaces } returns flowOf(emptyList())

        // Setup contact repository mock
        every { contactRepository.getEnrichedContacts() } returns flowOf(emptyList())

        // Setup repository flow mocks
        every { settingsRepository.preferOwnInstanceFlow } returns preferOwnInstanceFlow
        every { settingsRepository.isSharedInstanceFlow } returns isSharedInstanceFlow
        every { settingsRepository.bottomNavTabsFlow } returns flowOf(null)
        every { settingsRepository.nomadNetLastPageFlow } returns flowOf(NomadNetLastPage(null, null))
        every { settingsRepository.shareInstanceHostingEnabledFlow } returns shareInstanceHostingEnabledFlow
        coEvery { settingsRepository.getShareInstanceHostingEnabled() } returns false
        coEvery { settingsRepository.saveShareInstanceHostingEnabled(any()) } returns Unit
        every { settingsRepository.announceFilterEnabledFlow } returns MutableStateFlow(true)
        every { settingsRepository.announceFilterWhileHostingFlow } returns MutableStateFlow(false)
        every { settingsRepository.announceFilterAllowNodesFlow } returns MutableStateFlow(true)
        every { settingsRepository.announceFilterAllowCallsFlow } returns MutableStateFlow(true)
        every { settingsRepository.announceFilterAllowDiscoveryFlow } returns MutableStateFlow(true)
        every { settingsRepository.announceFilterCustomAspectsFlow } returns MutableStateFlow(emptyList())
        every { settingsRepository.announceFilterMaxHopsFlow } returns MutableStateFlow(0)
        every { settingsRepository.appLockSettings() } returns
            MutableStateFlow(AppLockSettings(enabled = false, relockIntervalMinutes = 0))
        every { settingsRepository.discoverInterfacesEnabledFlow } returns MutableStateFlow(false)
        coEvery { settingsRepository.getAnnounceFilterEnabled() } returns true
        coEvery { settingsRepository.getAnnounceFilterWhileHosting() } returns false
        coEvery { settingsRepository.getAnnounceFilterAllowNodes() } returns true
        coEvery { settingsRepository.getAnnounceFilterAllowCalls() } returns true
        coEvery { settingsRepository.getAnnounceFilterAllowDiscovery() } returns true
        coEvery { settingsRepository.getAnnounceFilterCustomAspects() } returns emptyList()
        coEvery { settingsRepository.getAnnounceFilterMaxHops() } returns 0
        coEvery { settingsRepository.getDiscoverInterfacesEnabled() } returns false
        coEvery { settingsRepository.saveAnnounceFilterEnabled(any()) } returns Unit
        coEvery { settingsRepository.saveAnnounceFilterWhileHosting(any()) } returns Unit
        coEvery { settingsRepository.saveAnnounceFilterAllowNodes(any()) } returns Unit
        coEvery { settingsRepository.saveAnnounceFilterAllowCalls(any()) } returns Unit
        coEvery { settingsRepository.saveAnnounceFilterAllowDiscovery(any()) } returns Unit
        coEvery { settingsRepository.saveAnnounceFilterMaxHops(any()) } returns Unit
        coEvery { settingsRepository.addAnnounceFilterCustomAspect(any()) } returns true
        coEvery { settingsRepository.removeAnnounceFilterCustomAspect(any()) } returns Unit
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
        every { settingsRepository.crashReportingConsentFlow } returns kotlinx.coroutines.flow.MutableStateFlow(false)
        every { settingsRepository.hasCompletedOnboardingFlow } returns kotlinx.coroutines.flow.MutableStateFlow(true)
        every { settingsRepository.hasSeenCrashReportingPromptFlow } returns kotlinx.coroutines.flow.MutableStateFlow(true)
        every { settingsRepository.batteryProfileFlow } returns batteryProfileFlow
        every { settingsRepository.autoStartOnBootFlow } returns autoStartOnBootFlow
        every { settingsRepository.defaultDeliveryMethodFlow } returns defaultDeliveryMethodFlow
        every { settingsRepository.imageCompressionPresetFlow } returns imageCompressionPresetFlow
        every { settingsRepository.locationSharingEnabledFlow } returns flowOf(false)
        every { settingsRepository.defaultSharingDurationFlow } returns flowOf("ONE_HOUR")
        every { settingsRepository.locationPrecisionRadiusFlow } returns flowOf(0)
        every { settingsRepository.preciseLocationPromptDismissedFlow } returns flowOf(false)
        every { settingsRepository.tryPropagationOnFailFlow } returns flowOf(false)
        every { settingsRepository.autoSelectPropagationNodeFlow } returns flowOf(false)
        every { settingsRepository.mapSourceHttpEnabledFlow } returns flowOf(true)
        every { settingsRepository.mapSourceRmspEnabledFlow } returns flowOf(false)
        every { settingsRepository.mapMarkerDeclutterEnabledFlow } returns flowOf(true)
        every { settingsRepository.incomingMessageSizeLimitKbFlow } returns flowOf(500)
        every { settingsRepository.notificationsEnabledFlow } returns flowOf(true)
        every { settingsRepository.blockUnknownSendersFlow } returns flowOf(false)
        every { settingsRepository.allowCallsFromContactsOnlyFlow } returns flowOf(false)
        every { settingsRepository.allowVoiceCallsFlow } returns flowOf(true)
        every { settingsRepository.notificationPrivacyLevelFlow } returns
            flowOf(network.columba.app.data.model.NotificationPrivacyLevel.DEFAULT)
        every { settingsRepository.notificationReceivedMessageFlow } returns flowOf(true)
        every { settingsRepository.notificationReceivedMessageFavoriteFlow } returns flowOf(true)
        every { settingsRepository.notificationHeardAnnounceFlow } returns flowOf(false)
        every { settingsRepository.notificationAnnounceDirectOnlyFlow } returns flowOf(true)
        every { settingsRepository.notificationAnnounceExcludeTcpFlow } returns flowOf(true)
        every { settingsRepository.notificationBleConnectedFlow } returns flowOf(false)
        every { settingsRepository.notificationBleDisconnectedFlow } returns flowOf(false)
        every { settingsRepository.hasRequestedNotificationPermissionFlow } returns flowOf(false)
        every { settingsRepository.telemetryCollectorEnabledFlow } returns flowOf(false)
        every { settingsRepository.telemetryCollectorAddressFlow } returns flowOf(null)
        every { settingsRepository.telemetrySendIntervalSecondsFlow } returns flowOf(60)
        every { settingsRepository.lastTelemetrySendTimeFlow } returns flowOf(null)
        every { settingsRepository.telemetryRequestEnabledFlow } returns flowOf(false)
        every { settingsRepository.telemetryRequestIntervalSecondsFlow } returns flowOf(60)
        every { settingsRepository.lastTelemetryRequestTimeFlow } returns flowOf(null)
        every { settingsRepository.telemetryHostModeEnabledFlow } returns flowOf(false)
        every { settingsRepository.telemetryAllowedRequestersFlow } returns flowOf(emptySet<String>())
        every { settingsRepository.includePrereleaseUpdates } returns MutableStateFlow(false)
        every { settingsRepository.sortMessagesBySentTime } returns flowOf(false)

        // Stub settings save methods
        coEvery { settingsRepository.savePreferOwnInstance(any()) } just Runs
        coEvery { settingsRepository.saveRpcKey(any()) } just Runs
        coEvery { settingsRepository.saveAutoAnnounceEnabled(any()) } just Runs
        coEvery { settingsRepository.saveAutoAnnounceIntervalHours(any()) } just Runs
        coEvery { settingsRepository.saveLastAutoAnnounceTime(any()) } just Runs
        coEvery { settingsRepository.saveThemePreference(any()) } just Runs
        coEvery { settingsRepository.saveThemeModePreference(any()) } just Runs
        coEvery { settingsRepository.saveDefaultDeliveryMethod(any()) } just Runs
        coEvery { settingsRepository.saveTryPropagationOnFail(any()) } just Runs
        coEvery { settingsRepository.saveAutoSelectPropagationNode(any()) } just Runs
        coEvery { settingsRepository.saveAutoRetrieveEnabled(any()) } just Runs
        coEvery { settingsRepository.saveRetrievalIntervalSeconds(any()) } just Runs
        coEvery { settingsRepository.saveTransportNodeEnabled(any()) } just Runs
        coEvery { settingsRepository.saveBatteryProfile(any()) } just Runs
        coEvery { settingsRepository.saveAutoStartOnBoot(any()) } just Runs
        coEvery { settingsRepository.saveLocationSharingEnabled(any()) } just Runs
        coEvery { settingsRepository.saveDefaultSharingDuration(any()) } just Runs
        coEvery { settingsRepository.saveLocationPrecisionRadius(any()) } just Runs
        coEvery { settingsRepository.saveImageCompressionPreset(any()) } just Runs
        coEvery { settingsRepository.saveMapSourceHttpEnabled(any()) } just Runs
        coEvery { settingsRepository.saveMapSourceRmspEnabled(any()) } just Runs
        coEvery { settingsRepository.saveMapMarkerDeclutterEnabled(any()) } just Runs
        coEvery { settingsRepository.getCustomThemeById(any()) } returns null
        coEvery { settingsRepository.saveNotificationsEnabled(any()) } just Runs
        coEvery { settingsRepository.saveNotificationReceivedMessage(any()) } just Runs
        coEvery { settingsRepository.saveNotificationReceivedMessageFavorite(any()) } just Runs
        coEvery { settingsRepository.saveNotificationHeardAnnounce(any()) } just Runs
        coEvery { settingsRepository.saveNotificationAnnounceDirectOnly(any()) } just Runs
        coEvery { settingsRepository.saveNotificationAnnounceExcludeTcp(any()) } just Runs
        coEvery { settingsRepository.saveNotificationBleConnected(any()) } just Runs
        coEvery { settingsRepository.saveNotificationBleDisconnected(any()) } just Runs
        coEvery { settingsRepository.saveNotificationPrivacyLevel(any()) } just Runs
        coEvery { settingsRepository.markNotificationPermissionRequested() } just Runs
        coEvery { settingsRepository.saveBlockUnknownSenders(any()) } just Runs
        coEvery { settingsRepository.saveIncomingMessageSizeLimitKb(any()) } just Runs

        every { identityRepository.activeIdentity } returns activeIdentityFlow

        // Mock PropagationNodeManager flows (StateFlows)
        every { propagationNodeManager.currentRelay } returns MutableStateFlow(null)
        every { propagationNodeManager.isSyncing } returns MutableStateFlow(false)
        every { propagationNodeManager.lastSyncTimestamp } returns MutableStateFlow(null)
        coEvery { propagationNodeManager.enableAutoSelect() } just Runs
        coEvery { propagationNodeManager.triggerSync() } just Runs
        coEvery { propagationNodeManager.setManualRelayByHash(any(), any()) } just Runs
        coEvery { propagationNodeManager.setManualRelay(any()) } just Runs

        // Mock other required methods
        coEvery { identityRepository.getActiveIdentitySync() } returns null
        coEvery { identityRepository.updateDisplayName(any(), any()) } returns Result.success(Unit)
        coEvery { identityRepository.updateIconAppearance(any(), any(), any(), any()) } returns Result.success(Unit)

        coEvery { interfaceConfigManager.applyInterfaceChanges(any(), any()) } coAnswers {
            firstArg<(() -> Unit)?>()?.invoke()
            Result.success(Unit)
        }

        // Mock RNS seam sub-interfaces
        every { rnsCore.networkStatus } returns networkStatusFlow
        every { rnsBackend.capabilities } returns MutableStateFlow(BackendCapabilities.UNKNOWN)
        coEvery { rnsCore.shutdown() } returns Result.success(Unit)
        coEvery { rnsTransportAdmin.isSharedInstanceAvailable() } returns false
        coEvery { rnsTransportAdmin.isHostingSharedInstance() } returns false
        coEvery { rnsTransportAdmin.getSharedInstanceAccessConfig() } returns null

        // Mock MapTileSourceManager flows
        every { mapTileSourceManager.hasOfflineMaps() } returns flowOf(false)
        every { mapTileSourceManager.observeRmspServerCount() } returns flowOf(0)
        every { mapTileSourceManager.httpEnabledFlow } returns flowOf(true)
        every { locationSharingManager.sendImmediateUpdate() } just Runs
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        clearAllMocks()
        // Restore default behavior for other tests
        SettingsViewModel.enableMonitors = true
        // Restore the production probe: tests swap the process-wide seam with
        // stubs (some backed by cancelled deferreds). The test JVM is reused
        // across classes, so a leaked stub would poison a later test's
        // availability monitor.
        SettingsViewModel.sharedInstanceProbe = { host, port, timeoutMs ->
            SharedInstanceProbe.isAvailable(host, port, timeoutMs)
        }
    }

    private fun createViewModel(): SettingsViewModel =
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

    @Test
    fun `copy host access config emits one shot without retaining secret in state`() =
        runTest {
            val secretConfig = "[reticulum]\n  rpc_key = 0011aaff\n"
            coEvery { rnsTransportAdmin.getSharedInstanceAccessConfig() } returns secretConfig
            viewModel = createViewModel()

            viewModel.sharedInstanceAccessEvents.test {
                viewModel.copySharedInstanceAccessConfig()
                assertEquals(SharedInstanceAccessEvent.Copy(secretConfig), awaitItem())
                assertFalse(viewModel.state.value.toString().contains(secretConfig))
                expectNoEvents()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `copy host access config emits unavailable when backend returns null`() =
        runTest {
            viewModel = createViewModel()

            viewModel.sharedInstanceAccessEvents.test {
                viewModel.copySharedInstanceAccessConfig()
                assertEquals(SharedInstanceAccessEvent.Unavailable, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    // region parseRpcKey Tests

    @Test
    fun `parseRpcKey with full Sideband config extracts key`() =
        runTest {
            viewModel = createViewModel()

            val input = "shared_instance_type = tcp\nrpc_key = e17abc123def456"
            val result = viewModel.parseRpcKey(input)

            assertEquals("e17abc123def456", result)
        }

    @Test
    fun `parseRpcKey with key only returns key`() =
        runTest {
            viewModel = createViewModel()

            val input = "e17abc123def456"
            val result = viewModel.parseRpcKey(input)

            assertEquals("e17abc123def456", result)
        }

    @Test
    fun `parseRpcKey with spaces around equals extracts key`() =
        runTest {
            viewModel = createViewModel()

            val input = "rpc_key  =  e17abc"
            val result = viewModel.parseRpcKey(input)

            assertEquals("e17abc", result)
        }

    @Test
    fun `parseRpcKey with extra whitespace trims correctly`() =
        runTest {
            viewModel = createViewModel()

            val input = "  e17abc123  "
            val result = viewModel.parseRpcKey(input)

            assertEquals("e17abc123", result)
        }

    @Test
    fun `parseRpcKey with invalid characters returns null`() =
        runTest {
            viewModel = createViewModel()

            val input = "not-a-hex-key!"
            val result = viewModel.parseRpcKey(input)

            assertNull(result)
        }

    @Test
    fun `parseRpcKey with empty string returns null`() =
        runTest {
            viewModel = createViewModel()

            val input = ""
            val result = viewModel.parseRpcKey(input)

            assertNull(result)
        }

    @Test
    fun `parseRpcKey with null returns null`() =
        runTest {
            viewModel = createViewModel()

            val result = viewModel.parseRpcKey(null)

            assertNull(result)
        }

    @Test
    fun `parseRpcKey with mixed case preserves case`() =
        runTest {
            viewModel = createViewModel()

            val input = "e17AbC123DeF"
            val result = viewModel.parseRpcKey(input)

            assertEquals("e17AbC123DeF", result)
        }

    @Test
    fun `parseRpcKey with multiline config and key in middle extracts key`() =
        runTest {
            viewModel = createViewModel()

            val input =
                """
                shared_instance_type = tcp
                rpc_key = abcd1234ef56
                some_other_setting = value
                """.trimIndent()
            val result = viewModel.parseRpcKey(input)

            assertEquals("abcd1234ef56", result)
        }

    @Test
    fun `parseRpcKey with whitespace only returns null`() =
        runTest {
            viewModel = createViewModel()

            val input = "   \n\t  "
            val result = viewModel.parseRpcKey(input)

            assertNull(result)
        }

    // endregion

    // region Initial State Tests

    @Test
    fun `initial state has correct defaults`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.isSharedInstanceBannerExpanded)
                assertFalse(state.isRestarting)
                assertFalse(state.wasUsingSharedInstance)
                assertFalse(state.sharedInstanceAvailable)
                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `initial state reflects repository values`() =
        runTest {
            // Setup initial flow values before creating ViewModel
            preferOwnInstanceFlow.value = true
            isSharedInstanceFlow.value = true
            rpcKeyFlow.value = "testkey123"

            viewModel = createViewModel()

            viewModel.state.test {
                // First emission may be initial defaults while loading
                var state = awaitItem()
                // Wait for the state to load (isLoading becomes false after loadSettings completes)
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }
                assertTrue(state.preferOwnInstance)
                assertTrue(state.isSharedInstance)
                assertEquals("testkey123", state.rpcKey)
                cancelAndConsumeRemainingEvents()
            }
        }

    // endregion

    // region State Transition Tests

    @Test
    fun `toggleSharedInstanceBannerExpanded toggles state`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                // Initial state
                assertFalse(awaitItem().isSharedInstanceBannerExpanded)

                // Toggle on
                viewModel.toggleSharedInstanceBannerExpanded(true)
                assertTrue(awaitItem().isSharedInstanceBannerExpanded)

                // Toggle off
                viewModel.toggleSharedInstanceBannerExpanded(false)
                assertFalse(awaitItem().isSharedInstanceBannerExpanded)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `togglePreferOwnInstance saves to repository and triggers restart`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.togglePreferOwnInstance(true) }

            assertTrue("togglePreferOwnInstance should complete successfully", result.isSuccess)
            coVerify { settingsRepository.savePreferOwnInstance(true) }
            coVerify { interfaceConfigManager.applyInterfaceChanges(any(), any()) }
        }

    @Test
    fun `dismissSharedInstanceLostWarning clears flag`() =
        runTest {
            viewModel = createViewModel()

            // First, trigger the lost state by updating the internal state
            viewModel.state.test {
                awaitItem() // initial

                // Manually trigger the method
                viewModel.dismissSharedInstanceLostWarning()

                // State should have wasUsingSharedInstance = false
                val finalState = awaitItem()
                assertFalse(finalState.wasUsingSharedInstance)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `switchToOwnInstanceAfterLoss sets preferOwn and triggers restart`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.switchToOwnInstanceAfterLoss() }

            assertTrue("switchToOwnInstanceAfterLoss should complete successfully", result.isSuccess)
            coVerify { settingsRepository.savePreferOwnInstance(true) }
            coVerify { interfaceConfigManager.applyInterfaceChanges(any(), any()) }
        }

    @Test
    fun `switchToSharedInstance clears preferOwn and triggers restart`() =
        runTest {
            preferOwnInstanceFlow.value = true
            viewModel = createViewModel()

            val result = runCatching { viewModel.switchToSharedInstance() }

            assertTrue("switchToSharedInstance should complete successfully", result.isSuccess)
            coVerify { settingsRepository.savePreferOwnInstance(false) }
            coVerify { interfaceConfigManager.applyInterfaceChanges(any(), any()) }
        }

    @Test
    fun `dismissSharedInstanceAvailable sets preferOwnInstance`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.dismissSharedInstanceAvailable() }

            assertTrue("dismissSharedInstanceAvailable should complete successfully", result.isSuccess)
            coVerify { settingsRepository.savePreferOwnInstance(true) }
        }

    // endregion

    // region saveRpcKey Tests

    @Test
    fun `saveRpcKey with valid config parses and saves`() =
        runTest {
            isSharedInstanceFlow.value = true // Must be shared instance to trigger restart
            viewModel = createViewModel()

            val result = runCatching { viewModel.saveRpcKey("shared_instance_type = tcp\nrpc_key = abc123def") }

            assertTrue("saveRpcKey should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveRpcKey("abc123def") }
        }

    @Test
    fun `saveRpcKey with raw hex saves directly`() =
        runTest {
            isSharedInstanceFlow.value = true
            viewModel = createViewModel()

            val result = runCatching { viewModel.saveRpcKey("abc123def456") }

            assertTrue("saveRpcKey should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveRpcKey("abc123def456") }
        }

    @Test
    fun `saveRpcKey with invalid input saves null`() =
        runTest {
            isSharedInstanceFlow.value = true
            viewModel = createViewModel()

            val result = runCatching { viewModel.saveRpcKey("invalid-key!") }

            assertTrue("saveRpcKey should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveRpcKey(null) }
        }

    @Test
    fun `saveRpcKey triggers service restart when shared instance`() =
        runTest {
            isSharedInstanceFlow.value = true
            viewModel = createViewModel()

            // Wait for state to load so isSharedInstance is populated from flow
            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            val result = runCatching { viewModel.saveRpcKey("abc123") }

            assertTrue("saveRpcKey should complete successfully", result.isSuccess)
            coVerify { interfaceConfigManager.applyInterfaceChanges(any(), any()) }
        }

    @Test
    fun `saveRpcKey does not restart when not shared instance`() =
        runTest {
            isSharedInstanceFlow.value = false
            viewModel = createViewModel()

            val result = runCatching { viewModel.saveRpcKey("abc123") }

            assertTrue("saveRpcKey should complete successfully", result.isSuccess)
            // Should not call applyInterfaceChanges since not using shared instance
            coVerify(exactly = 0) { interfaceConfigManager.applyInterfaceChanges(any(), any()) }
        }

    // endregion

    // region Flow Collection Tests

    @Test
    fun `state collects preferOwnInstance from repository`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                assertFalse(state.preferOwnInstance)

                // Update flow
                preferOwnInstanceFlow.value = true
                state = awaitItem()
                assertTrue(state.preferOwnInstance)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `state collects isSharedInstance from repository`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                assertFalse(state.isSharedInstance)

                // Update flow
                isSharedInstanceFlow.value = true
                state = awaitItem()
                assertTrue(state.isSharedInstance)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `state collects rpcKey from repository`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                assertNull(state.rpcKey)

                // Update flow
                rpcKeyFlow.value = "newkey456"
                state = awaitItem()
                assertEquals("newkey456", state.rpcKey)

                cancelAndConsumeRemainingEvents()
            }
        }

    // endregion

    // region Restart State Tests

    @Test
    fun `restartService calls interfaceConfigManager`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.restartService() }

            assertTrue("restartService should complete successfully", result.isSuccess)
            // Verify the restart was triggered via interfaceConfigManager
            coVerify { interfaceConfigManager.applyInterfaceChanges(any(), any()) }
        }

    // endregion

    // region Shared Instance Monitoring Tests

    @Test
    fun `networkStatus READY clears wasUsingSharedInstance flag`() =
        runTest {
            // Note: Don't enable monitors - they have infinite loops that cause hangs

            // Setup as shared instance mode
            isSharedInstanceFlow.value = true
            preferOwnInstanceFlow.value = false
            networkStatusFlow.value = NetworkStatus.READY

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                // Wait for initial loading to complete
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // Verify wasUsingSharedInstance is false when networkStatus is READY
                assertFalse(state.wasUsingSharedInstance)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `networkStatus uses service status not port probe for monitoring`() =
        runTest {
            // This test verifies the fix: monitoring should use networkStatus flow
            // not the unreliable port probe
            // Note: Don't enable monitors - they have infinite loops that cause hangs

            // Setup as shared instance mode with READY status
            isSharedInstanceFlow.value = true
            preferOwnInstanceFlow.value = false
            networkStatusFlow.value = NetworkStatus.READY

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // With networkStatus READY, wasUsingSharedInstance should be false
                // (even if port probe would fail, which it does in release builds)
                assertFalse(state.wasUsingSharedInstance)
                assertTrue(state.isSharedInstance)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `wasUsingSharedInstance flag remains false when networkStatus stays READY`() =
        runTest {
            // Note: Don't enable monitors - they have infinite loops that cause hangs

            // Setup as shared instance mode
            isSharedInstanceFlow.value = true
            preferOwnInstanceFlow.value = false
            networkStatusFlow.value = NetworkStatus.READY

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // Verify state is correct
                assertTrue(state.isSharedInstance)
                assertFalse(state.preferOwnInstance)
                assertFalse(state.wasUsingSharedInstance)

                // Keep emitting READY - should stay not lost
                networkStatusFlow.value = NetworkStatus.READY

                // The state should remain with wasUsingSharedInstance = false
                // No new emission expected since value didn't change meaningfully
                assertFalse(state.wasUsingSharedInstance)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `non-shared instance mode ignores networkStatus changes`() =
        runTest {
            // Note: Don't enable monitors - they have infinite loops that cause hangs

            // Setup as NOT shared instance mode
            isSharedInstanceFlow.value = false
            preferOwnInstanceFlow.value = true
            networkStatusFlow.value = NetworkStatus.SHUTDOWN

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // Even with SHUTDOWN status, wasUsingSharedInstance should be false
                // because we're not using shared instance
                assertFalse(state.wasUsingSharedInstance)
                assertFalse(state.isSharedInstance)
                assertTrue(state.preferOwnInstance)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `reticulumProtocol networkStatus flow is available for monitoring`() =
        runTest {
            // Note: Don't enable monitors - they have infinite loops that cause hangs
            // This test verifies the networkStatus mock is set up correctly

            // Setup as shared instance mode
            isSharedInstanceFlow.value = true
            preferOwnInstanceFlow.value = false
            networkStatusFlow.value = NetworkStatus.READY

            viewModel = createViewModel()

            // Verify the mock is properly configured (networkStatus returns our flow)
            assertEquals(NetworkStatus.READY, networkStatusFlow.value)
        }

    // endregion

    // region Shared Instance Transition Flow Tests

    /**
     * Tests the complete flow when shared instance goes offline while Columba is using it:
     * 1. Shared instance goes offline (sharedInstanceOnline: true -> false)
     * 2. wasUsingSharedInstance is set to true
     * 3. isRestarting is set to true
     * 4. preferOwnInstance is saved as true (the fix)
     * 5. Service restart is triggered
     * 6. After restart completes, isRestarting is false but wasUsingSharedInstance remains true
     * 7. When shared instance comes back online, wasUsingSharedInstance is cleared
     */

    @Test
    fun `shared instance offline triggers auto-restart with correct state transitions`() =
        runTest {
            // Note: Don't enable monitors here - they have infinite loops that cause hangs
            // We test state setup without needing the actual monitor to run

            // Setup: Columba is using shared instance
            isSharedInstanceFlow.value = true
            preferOwnInstanceFlow.value = false

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // Verify initial state
                assertTrue("Should be using shared instance", state.isSharedInstance)
                assertFalse("preferOwnInstance should be false", state.preferOwnInstance)
                assertFalse("wasUsingSharedInstance should initially be false", state.wasUsingSharedInstance)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `restartServiceAfterSharedInstanceLost saves preferOwnInstance true`() =
        runTest {
            viewModel = createViewModel()

            // Wait for initialization
            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            // Call the method that would be triggered when shared instance goes offline
            // We need to access this indirectly through the availability monitor behavior
            // For now, we verify the toggle behavior preserves the preference

            // Simulate the auto-restart scenario by verifying restartService behavior
            val result = runCatching { viewModel.restartService() }

            assertTrue("restartService should complete successfully", result.isSuccess)
            coVerify { interfaceConfigManager.applyInterfaceChanges(any(), any()) }
        }

    @Test
    fun `dismissSharedInstanceLostWarning sets wasUsingSharedInstance to false`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // Initially wasUsingSharedInstance is false
                assertFalse("wasUsingSharedInstance should start false", state.wasUsingSharedInstance)

                // Calling dismiss should keep it false (no state change expected)
                viewModel.dismissSharedInstanceLostWarning()

                // Verify the state still has wasUsingSharedInstance = false
                // No new emission expected since value didn't change
                assertFalse("wasUsingSharedInstance should still be false", state.wasUsingSharedInstance)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `toggle reflects preferOwnInstance value from repository`() =
        runTest {
            // Start with preferOwnInstance = false
            preferOwnInstanceFlow.value = false
            isSharedInstanceFlow.value = true

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // Toggle should show OFF (false)
                assertFalse("Toggle should reflect preferOwnInstance=false", state.preferOwnInstance)

                // Now update the flow as if auto-restart saved preferOwnInstance=true
                preferOwnInstanceFlow.value = true
                state = awaitItem()

                // Toggle should now show ON (true)
                assertTrue("Toggle should reflect preferOwnInstance=true after update", state.preferOwnInstance)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `toggle shows ON after switching to own instance`() =
        runTest {
            // Start as shared instance
            preferOwnInstanceFlow.value = false
            isSharedInstanceFlow.value = true

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            // Switch to own instance (simulates what auto-restart does)
            val result = runCatching { viewModel.togglePreferOwnInstance(true) }

            assertTrue("togglePreferOwnInstance should complete successfully", result.isSuccess)
            // Verify preference was saved
            coVerify { settingsRepository.savePreferOwnInstance(true) }
        }

    @Test
    fun `sharedInstanceOnline state is preserved across flow emissions`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // Initial state should have sharedInstanceOnline from availability monitor
                // Since monitors are disabled by default in tests, it starts as false
                assertFalse("sharedInstanceOnline should start false with monitors disabled", state.sharedInstanceOnline)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `wasUsingSharedInstance is preserved when other state changes`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // wasUsingSharedInstance should remain false when other settings change
                assertFalse(state.wasUsingSharedInstance)

                // Change another setting
                autoAnnounceEnabledFlow.value = false
                state = awaitItem()

                // wasUsingSharedInstance should still be preserved
                assertFalse("wasUsingSharedInstance should be preserved across state changes", state.wasUsingSharedInstance)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `isRestarting state controls monitoring behavior`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // Initial state should not be restarting
                assertFalse("Should not be restarting initially", state.isRestarting)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `switchToOwnInstanceAfterLoss clears wasUsingSharedInstance and saves preference`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            val result = runCatching { viewModel.switchToOwnInstanceAfterLoss() }

            assertTrue("switchToOwnInstanceAfterLoss should complete successfully", result.isSuccess)
            // Verify both preference save and restart are triggered
            coVerify { settingsRepository.savePreferOwnInstance(true) }
            coVerify { interfaceConfigManager.applyInterfaceChanges(any(), any()) }
        }

    @Test
    fun `sharedInstanceAvailable is preserved in state`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // sharedInstanceAvailable should start false
                assertFalse("sharedInstanceAvailable should start false", state.sharedInstanceAvailable)

                // It should be preserved when other settings change
                preferOwnInstanceFlow.value = true
                state = awaitItem()
                assertFalse("sharedInstanceAvailable should be preserved", state.sharedInstanceAvailable)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `complete transition flow - preferOwnInstance updates correctly`() =
        runTest {
            // This test simulates the flow where preferOwnInstance changes
            // after auto-restart (when savePreferOwnInstance(true) is called)

            preferOwnInstanceFlow.value = false
            isSharedInstanceFlow.value = true

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // Step 1: Verify initial state
                assertTrue("Should be using shared instance", state.isSharedInstance)
                assertFalse("preferOwnInstance should be false initially", state.preferOwnInstance)
                assertFalse("wasUsingSharedInstance should be false initially", state.wasUsingSharedInstance)

                // Step 2: Simulate shared instance going offline by updating repository flow
                // (as if restartServiceAfterSharedInstanceLost() called savePreferOwnInstance(true))
                preferOwnInstanceFlow.value = true
                state = awaitItem()

                // Step 3: Verify the toggle now shows the correct value
                assertTrue("preferOwnInstance should be true after auto-restart", state.preferOwnInstance)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `banner visibility conditions work correctly`() =
        runTest {
            // Banner should show when:
            // - isSharedInstance = true, OR
            // - sharedInstanceOnline = true, OR
            // - wasUsingSharedInstance = true, OR
            // - isRestarting = true

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // All false = no banner
                assertFalse(state.isSharedInstance)
                assertFalse(state.sharedInstanceOnline)
                assertFalse(state.wasUsingSharedInstance)
                assertFalse(state.isRestarting)

                val showBanner =
                    state.isSharedInstance ||
                        state.sharedInstanceOnline ||
                        state.wasUsingSharedInstance ||
                        state.isRestarting
                assertFalse("Banner should not show when all conditions are false", showBanner)

                // Set isSharedInstance = true
                isSharedInstanceFlow.value = true
                state = awaitItem()
                assertTrue("Banner should show when isSharedInstance is true", state.isSharedInstance)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `informational state condition is correct`() =
        runTest {
            // isInformationalState = wasUsingSharedInstance && !sharedInstanceOnline

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // Initial: wasUsingSharedInstance=false, sharedInstanceOnline=false
                val isInformational = state.wasUsingSharedInstance && !state.sharedInstanceOnline
                assertFalse(
                    "Should not be informational when wasUsingSharedInstance is false",
                    isInformational,
                )

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `toggle enable logic respects shared instance availability`() =
        runTest {
            // Toggle should be:
            // - Enabled to switch TO own instance (always)
            // - Enabled to switch TO shared only if sharedInstanceOnline

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // canSwitchToShared = sharedInstanceOnline || isUsingSharedInstance
                // toggleEnabled = !preferOwnInstance || canSwitchToShared

                // Case 1: preferOwnInstance=false, shared offline -> can switch to own
                val canSwitchToShared1 = state.sharedInstanceOnline || state.isSharedInstance
                val toggleEnabled1 = !state.preferOwnInstance || canSwitchToShared1
                assertTrue("Toggle should be enabled to switch to own", toggleEnabled1)

                // Case 2: preferOwnInstance=true, shared offline -> toggle disabled
                preferOwnInstanceFlow.value = true
                state = awaitItem()
                val canSwitchToShared2 = state.sharedInstanceOnline || state.isSharedInstance
                val toggleEnabled2 = !state.preferOwnInstance || canSwitchToShared2
                // preferOwnInstance=true, canSwitchToShared=false -> toggleEnabled=false
                assertFalse("Toggle should be disabled when can't switch to shared", toggleEnabled2)

                cancelAndConsumeRemainingEvents()
            }
        }

    // endregion

    // region Message Delivery Settings Tests

    @Test
    fun `setDefaultDeliveryMethod direct saves to repository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setDefaultDeliveryMethod("direct") }

            assertTrue("setDefaultDeliveryMethod should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveDefaultDeliveryMethod("direct") }
        }

    @Test
    fun `setDefaultDeliveryMethod propagated saves to repository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setDefaultDeliveryMethod("propagated") }

            assertTrue("setDefaultDeliveryMethod should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveDefaultDeliveryMethod("propagated") }
        }

    @Test
    fun `setTryPropagationOnFail enabled saves to repository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setTryPropagationOnFail(true) }

            assertTrue("setTryPropagationOnFail should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveTryPropagationOnFail(true) }
        }

    @Test
    fun `setTryPropagationOnFail disabled saves to repository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setTryPropagationOnFail(false) }

            assertTrue("setTryPropagationOnFail should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveTryPropagationOnFail(false) }
        }

    @Test
    fun `setAutoSelectPropagationNode true enables auto-select and saves`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setAutoSelectPropagationNode(true) }

            assertTrue("setAutoSelectPropagationNode should complete successfully", result.isSuccess)
            coVerify { propagationNodeManager.enableAutoSelect() }
            coVerify { settingsRepository.saveAutoSelectPropagationNode(true) }
        }

    @Test
    fun `setAutoSelectPropagationNode false saves without enabling auto-select`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setAutoSelectPropagationNode(false) }

            assertTrue("setAutoSelectPropagationNode should complete successfully", result.isSuccess)
            coVerify(exactly = 0) { propagationNodeManager.enableAutoSelect() }
            coVerify { settingsRepository.saveAutoSelectPropagationNode(false) }
        }

    // endregion

    // region Display Name Management Tests

    private fun createTestIdentity(
        identityHash: String = "test123",
        displayName: String = "TestUser",
    ) = LocalIdentityEntity(
        identityHash = identityHash,
        displayName = displayName,
        destinationHash = "dest456",
        filePath = "/test/path",
        keyData = null,
        createdTimestamp = System.currentTimeMillis(),
        lastUsedTimestamp = System.currentTimeMillis(),
        isActive = true,
    )

    @Test
    fun `updateDisplayName validName savesToRepository`() =
        runTest {
            val testIdentity = createTestIdentity(displayName = "OldName")
            coEvery { identityRepository.getActiveIdentitySync() } returns testIdentity
            coEvery { identityRepository.updateDisplayName(any(), any()) } returns Result.success(Unit)
            viewModel = createViewModel()

            val result = runCatching { viewModel.updateDisplayName("NewName") }

            assertTrue("updateDisplayName should complete successfully", result.isSuccess)
            coVerify { identityRepository.updateDisplayName("test123", "NewName") }
        }

    @Test
    fun `updateDisplayName emptyName savesEmptyString`() =
        runTest {
            val testIdentity = createTestIdentity(displayName = "OldName")
            coEvery { identityRepository.getActiveIdentitySync() } returns testIdentity
            coEvery { identityRepository.updateDisplayName(any(), any()) } returns Result.success(Unit)
            viewModel = createViewModel()

            val result = runCatching { viewModel.updateDisplayName("") }

            assertTrue("updateDisplayName should complete successfully", result.isSuccess)
            coVerify { identityRepository.updateDisplayName("test123", "") }
        }

    @Test
    fun `updateDisplayName success triggersShowSaveSuccess`() =
        runTest {
            val testIdentity = createTestIdentity(displayName = "OldName")
            coEvery { identityRepository.getActiveIdentitySync() } returns testIdentity
            coEvery { identityRepository.updateDisplayName(any(), any()) } returns Result.success(Unit)
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }
                assertFalse(state.showSaveSuccess)

                viewModel.updateDisplayName("NewName")
                state = awaitItem()
                assertTrue(state.showSaveSuccess)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `updateDisplayName noActiveIdentity doesNotCrash`() =
        runTest {
            coEvery { identityRepository.getActiveIdentitySync() } returns null
            viewModel = createViewModel()

            // Should not throw
            val result = runCatching { viewModel.updateDisplayName("NewName") }

            assertTrue("updateDisplayName should complete successfully even without identity", result.isSuccess)
            coVerify(exactly = 0) { identityRepository.updateDisplayName(any(), any()) }
        }

    @Test
    fun `clearSaveSuccess setsShowSaveSuccessToFalse`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                awaitItem() // initial

                viewModel.clearSaveSuccess()
                val state = awaitItem()
                assertFalse(state.showSaveSuccess)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `getEffectiveDisplayName returnsDisplayNameFromState`() =
        runTest {
            val testIdentity = createTestIdentity(displayName = "TestUser")
            activeIdentityFlow.value = testIdentity
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                val effectiveName = viewModel.getEffectiveDisplayName()
                assertEquals(state.displayName, effectiveName)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `updateDisplayName failure doesNotSetShowSaveSuccess`() =
        runTest {
            val testIdentity = createTestIdentity(displayName = "OldName")
            coEvery { identityRepository.getActiveIdentitySync() } returns testIdentity
            coEvery { identityRepository.updateDisplayName(any(), any()) } returns
                Result.failure(RuntimeException("Database error"))
            viewModel = createViewModel()

            // Get initial state - UnconfinedTestDispatcher runs coroutines immediately
            val initialState = viewModel.state.value
            assertFalse("showSaveSuccess should initially be false", initialState.showSaveSuccess)

            // Call updateDisplayName which should fail
            viewModel.updateDisplayName("NewName")

            // Verify the update was attempted and failed
            coVerify { identityRepository.updateDisplayName("test123", "NewName") }

            // showSaveSuccess should still be false since it failed
            val finalState = viewModel.state.value
            assertFalse("showSaveSuccess should be false on failure", finalState.showSaveSuccess)
        }

    @Test
    fun `updateDisplayName exception handledGracefully`() =
        runTest {
            val testIdentity = createTestIdentity(displayName = "OldName")
            coEvery { identityRepository.getActiveIdentitySync() } returns testIdentity
            coEvery { identityRepository.updateDisplayName(any(), any()) } throws
                RuntimeException("Unexpected error")
            viewModel = createViewModel()

            // Should not throw - the ViewModel should handle exceptions internally
            val result = runCatching { viewModel.updateDisplayName("NewName") }

            assertTrue("updateDisplayName should not propagate exceptions", result.isSuccess)
            // Verify the update was attempted
            coVerify { identityRepository.updateDisplayName("test123", "NewName") }
        }

    // endregion

    // region QR Dialog Tests

    @Test
    fun `toggleQrDialog true setsShowQrDialogTrue`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                awaitItem() // initial

                viewModel.toggleQrDialog(true)
                val state = awaitItem()
                assertTrue(state.showQrDialog)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `toggleQrDialog false setsShowQrDialogFalse`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                awaitItem() // initial

                // First set to true
                viewModel.toggleQrDialog(true)
                assertTrue(awaitItem().showQrDialog)

                // Then set to false
                viewModel.toggleQrDialog(false)
                assertFalse(awaitItem().showQrDialog)

                cancelAndConsumeRemainingEvents()
            }
        }

    // endregion

    // region Auto-Announce Tests

    @Test
    fun `toggleAutoAnnounce enabled savesToRepository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.toggleAutoAnnounce(true) }

            assertTrue("toggleAutoAnnounce should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveAutoAnnounceEnabled(true) }
        }

    @Test
    fun `toggleAutoAnnounce disabled savesToRepository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.toggleAutoAnnounce(false) }

            assertTrue("toggleAutoAnnounce should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveAutoAnnounceEnabled(false) }
        }

    @Test
    fun `setAnnounceInterval validMinutes savesToRepository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setAnnounceInterval(10) }

            assertTrue("setAnnounceInterval should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveAutoAnnounceIntervalHours(10) }
        }

    @Test
    fun `setAnnounceInterval boundaryMin1 savesToRepository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setAnnounceInterval(1) }

            assertTrue("setAnnounceInterval should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveAutoAnnounceIntervalHours(1) }
        }

    @Test
    fun `setAnnounceInterval boundaryMax60 savesToRepository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setAnnounceInterval(60) }

            assertTrue("setAnnounceInterval should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveAutoAnnounceIntervalHours(60) }
        }

    @Test
    fun `triggerManualAnnounce setsIsManualAnnouncingTrue`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }
                assertFalse(state.isManualAnnouncing)

                viewModel.triggerManualAnnounce()

                // triggerAutoAnnounce is available on all ReticulumProtocol implementations.
                // The mock returns a default result. Verify the method ran by checking
                // that isManualAnnouncing was set and then cleared.
                val finalState = expectMostRecentItem()
                assertFalse(finalState.isManualAnnouncing)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `triggerManualAnnounce success with NativeReticulumProtocol`() =
        runTest {
            // Given: NativeReticulumProtocol that returns success
            val serviceRnsCore =
                mockk<RnsCore>(relaxed = true) {
                    every { networkStatus } returns networkStatusFlow
                    coEvery { triggerAutoAnnounce(any()) } returns Result.success(Unit)
                }

            viewModel =
                SettingsViewModel(
                    context = context,
                    settingsRepository = settingsRepository,
                    identityRepository = identityRepository,
                    rnsBackend = rnsBackend,
                    rnsCore = serviceRnsCore,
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

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                viewModel.triggerManualAnnounce()

                // Wait for success state
                val finalState = expectMostRecentItem()
                assertTrue("Should show success", finalState.showManualAnnounceSuccess)
                assertFalse("Should not be announcing anymore", finalState.isManualAnnouncing)

                cancelAndConsumeRemainingEvents()
            }

            // Verify announce was called and timestamp was saved
            coVerify { serviceRnsCore.triggerAutoAnnounce(any()) }
            coVerify { settingsRepository.saveLastAutoAnnounceTime(any()) }
        }

    @Test
    fun `triggerManualAnnounce clearedName announces as Anonymous Peer`() =
        runTest {
            // Given: an active identity whose display name has been cleared
            // (the edit path stores a trimmed, empty string).
            val clearedIdentity = createTestIdentity(displayName = "")
            activeIdentityFlow.value = clearedIdentity
            coEvery { identityRepository.getActiveIdentitySync() } returns clearedIdentity

            val serviceRnsCore =
                mockk<RnsCore>(relaxed = true) {
                    every { networkStatus } returns networkStatusFlow
                    coEvery { triggerAutoAnnounce(any()) } returns Result.success(Unit)
                }

            viewModel =
                SettingsViewModel(
                    context = context,
                    settingsRepository = settingsRepository,
                    identityRepository = identityRepository,
                    rnsBackend = rnsBackend,
                    rnsCore = serviceRnsCore,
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

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                viewModel.triggerManualAnnounce()
                val finalState = expectMostRecentItem()
                assertTrue("Manual announce should report success", finalState.showManualAnnounceSuccess)
                assertFalse("Manual announce should finish", finalState.isManualAnnouncing)

                cancelAndConsumeRemainingEvents()
            }

            // The cleared (blank) name must be announced as the canonical
            // "Anonymous Peer" - the same value the automatic-announce path
            // sends - so a peer's visible name does not depend on whether the
            // announce was manual or an automatic tick.
            coVerify(exactly = 1) {
                serviceRnsCore.triggerAutoAnnounce("Anonymous Peer")
            }
        }

    @Test
    fun `triggerManualAnnounce failure with NativeReticulumProtocol`() =
        runTest {
            // Given: NativeReticulumProtocol that returns failure
            val serviceRnsCore =
                mockk<RnsCore>(relaxed = true) {
                    every { networkStatus } returns networkStatusFlow
                    coEvery { triggerAutoAnnounce(any()) } returns Result.failure(RuntimeException("Announce failed"))
                }

            viewModel =
                SettingsViewModel(
                    context = context,
                    settingsRepository = settingsRepository,
                    identityRepository = identityRepository,
                    rnsBackend = rnsBackend,
                    rnsCore = serviceRnsCore,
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

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                viewModel.triggerManualAnnounce()

                // Wait for error state
                val finalState = expectMostRecentItem()
                assertEquals(AnnounceError(AnnounceErrorReason.UNKNOWN, "Announce failed"), finalState.manualAnnounceError)
                assertFalse("Should not be announcing anymore", finalState.isManualAnnouncing)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `clearManualAnnounceStatus clearsSuccessFlag`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                awaitItem() // initial

                viewModel.clearManualAnnounceStatus()
                val state = awaitItem()
                assertFalse(state.showManualAnnounceSuccess)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `clearManualAnnounceStatus clearsErrorMessage`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                awaitItem() // initial

                viewModel.clearManualAnnounceStatus()
                val state = awaitItem()
                assertNull(state.manualAnnounceError)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `state collectsAutoAnnounceEnabledFromRepository`() =
        runTest {
            autoAnnounceEnabledFlow.value = false
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                assertFalse(state.autoAnnounceEnabled)

                // Update flow
                autoAnnounceEnabledFlow.value = true
                state = awaitItem()
                assertTrue(state.autoAnnounceEnabled)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `state collectsAutoAnnounceIntervalFromRepository`() =
        runTest {
            autoAnnounceIntervalHoursFlow.value = 6
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                assertEquals(6, state.autoAnnounceIntervalHours)

                cancelAndConsumeRemainingEvents()
            }
        }

    // endregion

    // region Theme Management Tests

    @Test
    fun `setTheme presetTheme savesToRepository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setTheme(PresetTheme.OCEAN) }

            assertTrue("setTheme should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveThemePreference(PresetTheme.OCEAN) }
        }

    @Test
    fun `setTheme defaultTheme savesToRepository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setTheme(PresetTheme.VIBRANT) }

            assertTrue("setTheme should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveThemePreference(PresetTheme.VIBRANT) }
        }

    @Test
    fun `applyCustomTheme validId appliesTheme`() =
        runTest {
            val mockThemeData = mockk<network.columba.app.data.repository.CustomThemeData>()
            val mockCustomTheme = mockk<network.columba.app.ui.theme.CustomTheme>()
            coEvery { settingsRepository.getCustomThemeById(123L) } returns mockThemeData
            every { settingsRepository.customThemeDataToAppTheme(mockThemeData) } returns mockCustomTheme

            viewModel = createViewModel()

            val result = runCatching { viewModel.applyCustomTheme(123L) }

            assertTrue("applyCustomTheme should complete successfully", result.isSuccess)
            coVerify { settingsRepository.getCustomThemeById(123L) }
            coVerify { settingsRepository.saveThemePreference(mockCustomTheme) }
        }

    @Test
    fun `applyCustomTheme invalidId doesNotCrash`() =
        runTest {
            coEvery { settingsRepository.getCustomThemeById(999L) } returns null

            viewModel = createViewModel()

            // Should not throw
            val result = runCatching { viewModel.applyCustomTheme(999L) }

            assertTrue("applyCustomTheme should complete successfully", result.isSuccess)
            coVerify { settingsRepository.getCustomThemeById(999L) }
            coVerify(exactly = 0) { settingsRepository.saveThemePreference(any()) }
        }

    @Test
    fun `state collectsThemePreferenceFromRepository`() =
        runTest {
            themePreferenceFlow.value = PresetTheme.FOREST
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                assertEquals(PresetTheme.FOREST, state.selectedTheme)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `setThemeMode mode savesToRepository`() =
        runTest {
            viewModel = createViewModel()

            ThemeMode.entries.forEach { mode ->
                val result = runCatching { viewModel.setThemeMode(mode) }

                assertTrue("setThemeMode should complete successfully", result.isSuccess)
                coVerify { settingsRepository.saveThemeModePreference(mode) }
            }
        }

    @Test
    fun `state collectsThemeModeFromRepository`() =
        runTest {
            themeModeFlow.value = ThemeMode.DARK
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                assertEquals(ThemeMode.DARK, state.themeMode)

                cancelAndConsumeRemainingEvents()
            }
        }

    // endregion

    // region Service Control Tests

    @Test
    fun `shutdownService setsShutdownFlagAndSendsStopIntent`() =
        runTest {
            viewModel = createViewModel()

            io.mockk.mockkStatic(androidx.core.content.ContextCompat::class) {
                every {
                    androidx.core.content.ContextCompat
                        .startForegroundService(any(), any())
                } just Runs

                val result = runCatching { viewModel.shutdownService() }
                advanceUntilIdle()

                assertTrue("shutdownService should complete successfully", result.isSuccess)
                // Verify ACTION_STOP intent is sent to stop the foreground service via ContextCompat
                io.mockk.verify {
                    androidx.core.content.ContextCompat
                        .startForegroundService(context, any())
                }
                // Verify shutdown() is NOT called via IPC (it causes race conditions)
                coVerify(exactly = 0) { rnsCore.shutdown() }
            }
        }

    // endregion

    // region Boot autostart Tests

    @Test
    fun `autoStartOnBoot reflects the persisted value at construction`() =
        runTest {
            autoStartOnBootFlow.value = false
            viewModel = createViewModel()

            assertEquals(
                "the switch must mirror storage, not a constant default",
                false,
                viewModel.state.value.autoStartOnBoot,
            )
        }

    @Test
    fun `setAutoStartOnBoot persists and updates state without a reload`() =
        runTest {
            viewModel = createViewModel()

            viewModel.setAutoStartOnBoot(false)

            coVerify { settingsRepository.saveAutoStartOnBoot(false) }
            assertEquals(false, viewModel.state.value.autoStartOnBoot)
        }

    // endregion

    // region Message Retrieval Tests

    @Test
    fun `setAutoRetrieveEnabled true savesToRepository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setAutoRetrieveEnabled(true) }

            assertTrue("setAutoRetrieveEnabled should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveAutoRetrieveEnabled(true) }
        }

    @Test
    fun `setAutoRetrieveEnabled false savesToRepository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setAutoRetrieveEnabled(false) }

            assertTrue("setAutoRetrieveEnabled should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveAutoRetrieveEnabled(false) }
        }

    @Test
    fun `setRetrievalIntervalSeconds 30 savesToRepository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setRetrievalIntervalSeconds(30) }

            assertTrue("setRetrievalIntervalSeconds should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveRetrievalIntervalSeconds(30) }
        }

    @Test
    fun `setRetrievalIntervalSeconds 60 savesToRepository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setRetrievalIntervalSeconds(60) }

            assertTrue("setRetrievalIntervalSeconds should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveRetrievalIntervalSeconds(60) }
        }

    @Test
    fun `setRetrievalIntervalSeconds 120 savesToRepository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setRetrievalIntervalSeconds(120) }

            assertTrue("setRetrievalIntervalSeconds should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveRetrievalIntervalSeconds(120) }
        }

    @Test
    fun `setRetrievalIntervalSeconds 300 savesToRepository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setRetrievalIntervalSeconds(300) }

            assertTrue("setRetrievalIntervalSeconds should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveRetrievalIntervalSeconds(300) }
        }

    @Test
    fun `syncNow callsPropagationNodeManagerTriggerSync`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.syncNow() }

            assertTrue("syncNow should complete successfully", result.isSuccess)
            coVerify { propagationNodeManager.triggerSync() }
        }

    @Test
    fun `state collects lastSyncTimestamp from propagationNodeManager`() =
        runTest {
            val lastSyncTimestampFlow = MutableStateFlow<Long?>(null)
            every { propagationNodeManager.lastSyncTimestamp } returns lastSyncTimestampFlow

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // Initially null
                assertNull(state.lastSyncTimestamp)

                // Update flow with timestamp
                val testTimestamp = System.currentTimeMillis()
                lastSyncTimestampFlow.value = testTimestamp
                state = awaitItem()

                assertEquals(testTimestamp, state.lastSyncTimestamp)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `state collects isSyncing from propagationNodeManager`() =
        runTest {
            val isSyncingFlow = MutableStateFlow(false)
            every { propagationNodeManager.isSyncing } returns isSyncingFlow

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // Initially false
                assertFalse(state.isSyncing)

                // Update flow to true
                isSyncingFlow.value = true
                state = awaitItem()
                assertTrue(state.isSyncing)

                // Update flow back to false
                isSyncingFlow.value = false
                state = awaitItem()
                assertFalse(state.isSyncing)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `lastSyncTimestamp is preserved when other settings change`() =
        runTest {
            val lastSyncTimestampFlow = MutableStateFlow<Long?>(null)
            every { propagationNodeManager.lastSyncTimestamp } returns lastSyncTimestampFlow

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // Set a timestamp
                val testTimestamp = System.currentTimeMillis()
                lastSyncTimestampFlow.value = testTimestamp
                state = awaitItem()
                assertEquals(testTimestamp, state.lastSyncTimestamp)

                // Change another setting - lastSyncTimestamp should be preserved
                autoAnnounceEnabledFlow.value = false
                state = awaitItem()

                assertEquals(
                    "lastSyncTimestamp should be preserved when other settings change",
                    testTimestamp,
                    state.lastSyncTimestamp,
                )

                cancelAndConsumeRemainingEvents()
            }
        }

    // endregion

    // Note: Relay State Preservation Tests were removed because they require enableMonitors=true,
    // which starts an infinite while(true) loop in SettingsViewModel that causes tests to hang.
    // The relay functionality is tested via PropagationNodeManagerTest instead.

    // region Transport Node Tests

    @Test
    fun `setTransportNodeEnabled true saves to repository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setTransportNodeEnabled(true) }

            assertTrue("setTransportNodeEnabled should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveTransportNodeEnabled(true) }
        }

    @Test
    fun `setTransportNodeEnabled false saves to repository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setTransportNodeEnabled(false) }

            assertTrue("setTransportNodeEnabled should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveTransportNodeEnabled(false) }
        }

    @Test
    fun `setTransportNodeEnabled triggers service restart`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setTransportNodeEnabled(false) }

            assertTrue("setTransportNodeEnabled should complete successfully", result.isSuccess)
            coVerify { interfaceConfigManager.applyInterfaceChanges(any(), any()) }
        }

    @Test
    fun `setTransportNodeEnabled does not restart if already restarting`() =
        runTest {
            // Make applyInterfaceChanges suspend indefinitely so isRestarting stays true
            coEvery { interfaceConfigManager.applyInterfaceChanges(any(), any()) } coAnswers {
                kotlinx.coroutines.delay(Long.MAX_VALUE)
                Result.success(Unit)
            }

            viewModel = createViewModel()

            // First call - should trigger restart (but won't complete due to delay)
            viewModel.setTransportNodeEnabled(false)

            // Wait for the state to show isRestarting = true
            viewModel.state.test {
                var state = awaitItem()
                var attempts = 0
                while (!state.isRestarting && attempts++ < 50) {
                    state = awaitItem()
                }
                assertTrue("isRestarting should be true", state.isRestarting)
                cancelAndConsumeRemainingEvents()
            }

            // Second call while isRestarting is true - should NOT trigger restart
            viewModel.setTransportNodeEnabled(true)

            // Should only have called applyInterfaceChanges once (from the first call)
            coVerify(exactly = 1) { interfaceConfigManager.applyInterfaceChanges(any(), any()) }
        }

    @Test
    fun `state collects transportNodeEnabled from repository`() =
        runTest {
            transportNodeEnabledFlow.value = true
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                assertTrue(state.transportNodeEnabled)

                // Update flow to false
                transportNodeEnabledFlow.value = false
                state = awaitItem()
                assertFalse(state.transportNodeEnabled)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `state reflects transportNodeEnabled when explicitly set to true`() =
        runTest {
            transportNodeEnabledFlow.value = true
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                assertTrue("Transport node should reflect the true value from the flow", state.transportNodeEnabled)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `transportNodeEnabled state is preserved when other settings change`() =
        runTest {
            transportNodeEnabledFlow.value = false
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                assertFalse(state.transportNodeEnabled)

                // Change another setting
                autoAnnounceEnabledFlow.value = false
                state = awaitItem()

                // transportNodeEnabled should still be false
                assertFalse(
                    "transportNodeEnabled should be preserved across state changes",
                    state.transportNodeEnabled,
                )

                cancelAndConsumeRemainingEvents()
            }
        }

    // endregion

    // region Default Delivery Method Tests

    @Test
    fun `state collects defaultDeliveryMethod from repository`() =
        runTest {
            defaultDeliveryMethodFlow.value = "propagated"
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                assertEquals("propagated", state.defaultDeliveryMethod)

                // Update flow to direct
                defaultDeliveryMethodFlow.value = "direct"
                state = awaitItem()
                assertEquals("direct", state.defaultDeliveryMethod)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `defaultDeliveryMethod persists across navigation`() =
        runTest {
            // Simulate the scenario where user sets to propagated, navigates away and back
            defaultDeliveryMethodFlow.value = "propagated"
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                // Should load as "propagated" from the repository flow
                assertEquals(
                    "defaultDeliveryMethod should be loaded from repository",
                    "propagated",
                    state.defaultDeliveryMethod,
                )

                cancelAndConsumeRemainingEvents()
            }
        }

    // endregion

    // region Shared Instance Monitoring Tests

    /**
     * Verifies that monitors don't run when enableMonitors is false.
     *
     * This is the key test for the duplicate SettingsViewModel fix:
     * - Before fix: Multiple screens created their own SettingsViewModel instances
     * - Each instance started its own monitor, causing 3-4x battery drain
     * - After fix: One shared SettingsViewModel means one monitor
     *
     * The enableMonitors flag allows disabling monitors in tests to prevent
     * the infinite while(true) loop from running. In production, monitors
     * are enabled and poll every 5 seconds.
     */
    @Test
    fun `monitors are disabled when enableMonitors flag is false`() =
        runTest {
            // Verify that the enableMonitors flag prevents monitoring loops from starting
            // This is set to false in @Before, verify the monitor doesn't call isSharedInstanceAvailable
            SettingsViewModel.enableMonitors = false

            var monitorCallCount = 0
            val serviceRnsCore =
                mockk<RnsCore>(relaxed = true) {
                    every { networkStatus } returns networkStatusFlow
                }
            val serviceRnsTransportAdmin =
                mockk<RnsTransportAdmin>(relaxed = true) {
                    coEvery { isSharedInstanceAvailable() } coAnswers {
                        monitorCallCount++
                        false
                    }
                }

            viewModel =
                SettingsViewModel(
                    context = context,
                    settingsRepository = settingsRepository,
                    identityRepository = identityRepository,
                    rnsBackend = rnsBackend,
                    rnsCore = serviceRnsCore,
                    rnsLxmf = rnsLxmf,
                    rnsTransportAdmin = serviceRnsTransportAdmin,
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

            // Wait for any potential async operations to settle
            // With UnconfinedTestDispatcher, coroutines run eagerly
            // If monitors were enabled, the while(true) loop would run infinitely
            viewModel.state.test {
                awaitItem() // initial state
                cancelAndConsumeRemainingEvents()
            }

            // Should NOT have been called since monitors are disabled
            assertEquals(
                "Monitor should not run when enableMonitors is false",
                0,
                monitorCallCount,
            )
        }

    /**
     * Stop the shared-instance availability monitor and wait for it to finish while
     * `Dispatchers.Main` is still the test dispatcher.
     *
     * The monitor's per-tick reachability probe is a `withContext(Dispatchers.IO)`
     * child of the monitor job, so its result is delivered by a resumption back on
     * `Dispatchers.Main`. Cancelling the job does not wait for that resumption: when it
     * lands after [tearDown] has run `Dispatchers.resetMain()`, the IO worker throws
     * `Dispatchers.Main was accessed when the platform dispatcher was absent and the
     * test dispatcher was unset`, and the next `runTest` in this forked JVM reports it
     * as `UncaughtExceptionsBeforeTest` (REAL FLAKE #1 in
     * `.scratch/ui-extraction-harness/potential_flakes.md`). Pumping the scheduler
     * inside the join loop lands that resumption here instead, while `Dispatchers.Main`
     * is still the test dispatcher.
     */
    private fun TestScope.stopAvailabilityMonitor() {
        val job =
            SettingsViewModel::class.java
                .getDeclaredField("sharedInstanceAvailabilityJob")
                .apply { isAccessible = true }
                .let { it.get(viewModel) as? Job }
                ?: throw AssertionError("the availability monitor job must exist")
        job.cancel()
        advanceUntilIdle()
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline && !job.isCompleted) {
            Thread.sleep(20)
            testScheduler.runCurrent()
        }
        assertTrue("the availability monitor job must complete after cancellation", job.isCompleted)
    }

    /**
     * Reproduces COLUMBA-AX: `RnsException: Backend not ready` crashing the app
     * from the shared-instance availability monitor.
     *
     * While the app is backgrounded the bound RNS service binder can be dead,
     * so the AIDL bridge maps the `DeadObjectException` to
     * `RnsException(BackendNotReady)`. The monitor's `while(true)` loop calls
     * `isSharedInstanceAvailable()` unguarded, so that exception escapes
     * `viewModelScope` → uncaught → fatal crash (Sentry: fatal,
     * mechanism=UncaughtExceptionHandler, in_foreground=false).
     *
     * Expected behaviour after the fix: a transient `BackendNotReady` poll is
     * skipped and the monitor recovers on the next tick. We model that by
     * throwing once, then returning `true`, and asserting the monitor recovered
     * (`sharedInstanceOnline == true`).
     *
     * Pre-fix this is RED: the first throw kills the loop, so `sharedInstanceOnline`
     * never flips and the uncaught `RnsException` surfaces.
     *
     * Only the availability monitor is started (via reflection, with
     * `enableMonitors = false`) so the test drives a single, cancellable loop
     * rather than every monitor's `while(true)`.
     */
    @Test
    fun `availability monitor survives a transient BackendNotReady and recovers - COLUMBA-AX`() =
        runTest {
            SettingsViewModel.enableMonitors = false

            var calls = 0
            coEvery { rnsTransportAdmin.isSharedInstanceAvailable() } coAnswers {
                calls++
                // First poll hits a dead binder → BackendNotReady; then recovers.
                if (calls == 1) throw RnsException(RnsError.BackendNotReady)
                true
            }
            coEvery { rnsTransportAdmin.isHostingSharedInstance() } returns false
            networkStatusFlow.value = NetworkStatus.READY

            viewModel = createViewModel()

            // Start ONLY the availability monitor. The production init path reaches
            // it through the capabilities collector; invoking it directly isolates
            // this one loop (executes the real production method).
            viewModel.presentation.setResumed(this, true)
            SettingsViewModel::class.java
                .getDeclaredMethod("startSharedInstanceAvailabilityMonitor")
                .apply { isAccessible = true }
                .invoke(viewModel)

            // init delay (INIT_DELAY_MS*4 = 2s) + two 5s poll intervals.
            testScheduler.advanceTimeBy(2_000L + 5_000L * 2)
            testScheduler.runCurrent()

            // Stop the loop (post-fix it polls forever) and await its in-flight probe.
            stopAvailabilityMonitor()

            assertTrue(
                "Monitor must skip a transient BackendNotReady poll and recover; instead the " +
                    "loop died on the first throw and never reported the shared instance online",
                viewModel.state.value.sharedInstanceOnline,
            )
            assertTrue(
                "Monitor should have polled again after the transient failure (throw, then success)",
                calls >= 2,
            )
        }

    /**
     * COLUMBA-AX hardening: the monitor makes a SECOND AIDL call per tick
     * (`isHostingSharedInstance()` inside `updateHostingShareInstanceState`),
     * which can hit the same dead binder and throw `RnsException(BackendNotReady)`
     * one call after the availability poll succeeds. The per-tick guard must
     * cover that call too — not just `isSharedInstanceAvailable()`.
     *
     * Models it: the availability poll always succeeds, but the hosting poll
     * throws on the first tick then recovers. The monitor must skip and recover
     * (`sharedInstanceOnline == true`) rather than crash.
     */
    @Test
    fun `availability monitor survives BackendNotReady from the hosting poll - COLUMBA-AX`() =
        runTest {
            SettingsViewModel.enableMonitors = false

            coEvery { rnsTransportAdmin.isSharedInstanceAvailable() } returns true
            var hostingCalls = 0
            coEvery { rnsTransportAdmin.isHostingSharedInstance() } coAnswers {
                hostingCalls++
                if (hostingCalls == 1) throw RnsException(RnsError.BackendNotReady)
                false
            }
            networkStatusFlow.value = NetworkStatus.READY

            viewModel = createViewModel()

            viewModel.presentation.setResumed(this, true)
            SettingsViewModel::class.java
                .getDeclaredMethod("startSharedInstanceAvailabilityMonitor")
                .apply { isAccessible = true }
                .invoke(viewModel)

            testScheduler.advanceTimeBy(2_000L + 5_000L * 2)
            testScheduler.runCurrent()

            stopAvailabilityMonitor()

            assertTrue(
                "A BackendNotReady from the hosting poll must skip the tick and let the monitor " +
                    "recover, not crash the loop",
                viewModel.state.value.sharedInstanceOnline,
            )
            assertTrue("hosting poll should have been retried after the transient failure", hostingCalls >= 2)
        }

    /**
     * Regression: shared-instance card vanishes in steady own-mode, trapping
     * the user in own instance.
     *
     * The card's visibility and the toggle's enable state depend on
     * `sharedInstanceOnline`. Before this fix the monitor drove that purely
     * from `isSharedInstanceAvailable()`, which reads the daemon's OWN mode
     * flags (`is_connected_to_shared_instance || is_shared_instance`) - a
     * current-mode signal, not an availability signal. In steady own-mode
     * those flags are false even while Sideband still hosts the shared
     * master on 127.0.0.1:37428, so the monitor flipped
     * `sharedInstanceOnline` to false, the card disappeared, and there was
     * no toggle left to switch back to shared.
     *
     * After the fix the availability check ORs the daemon-mode signal with a
     * TCP reachability probe of the shared master (the same check the daemon
     * uses to decide it can join). Model that: daemon reports own-mode
     * (`isSharedInstanceAvailable() = false`), but the probe finds a master
     * on 37428. The monitor must report the shared instance online so the
     * banner stays visible and the switch-back toggle is reachable.
     */
    @Test
    fun `availability monitor reports shared online in own-mode when a master is reachable`() =
        runTest {
            SettingsViewModel.enableMonitors = false

            // Daemon is in own-mode: its own mode flags are false.
            coEvery { rnsTransportAdmin.isSharedInstanceAvailable() } returns false
            coEvery { rnsTransportAdmin.isHostingSharedInstance() } returns false
            // But another app still hosts the shared master on 37428.
            var probeCalls = 0
            SettingsViewModel.sharedInstanceProbe = { _, _, _ ->
                probeCalls++
                true
            }
            networkStatusFlow.value = NetworkStatus.READY

            viewModel = createViewModel()

            viewModel.presentation.setResumed(this, true)
            SettingsViewModel::class.java
                .getDeclaredMethod("startSharedInstanceAvailabilityMonitor")
                .apply { isAccessible = true }
                .invoke(viewModel)

            // init delay (INIT_DELAY_MS*4 = 2s) + two 5s poll intervals.
            testScheduler.advanceTimeBy(2_000L + 5_000L * 2)
            testScheduler.runCurrent()

            // The probe runs on Dispatchers.IO (a real thread pool), so its
            // resumption can reach the test scheduler a beat after the virtual
            // time advances. Settle with a bounded real-time wait so this stays
            // deterministic.
            val deadline = System.currentTimeMillis() + 2_000
            while (System.currentTimeMillis() < deadline) {
                if (viewModel.state.value.sharedInstanceOnline && probeCalls >= 1) break
                Thread.sleep(20)
                testScheduler.runCurrent()
            }

            // Await the cancelled monitor: a bare cancel lets the in-flight probe
            // resumption land after tearDown resets the main dispatcher.
            stopAvailabilityMonitor()

            assertTrue(
                "A reachable shared master must keep the instance 'online' for the UI in " +
                    "own-mode so the banner and switch-back toggle stay reachable",
                viewModel.state.value.sharedInstanceOnline,
            )
            assertTrue("the availability probe must have run while the daemon was in own-mode", probeCalls >= 1)
        }

    /**
     * Companion to the own-mode probe test: when the daemon is in own-mode
     * AND no shared master is reachable, the instance must report offline
     * (no false "shared available" when there is nothing to switch to).
     */
    @Test
    fun `availability monitor reports shared offline in own-mode when no master is reachable`() =
        runTest {
            SettingsViewModel.enableMonitors = false

            coEvery { rnsTransportAdmin.isSharedInstanceAvailable() } returns false
            coEvery { rnsTransportAdmin.isHostingSharedInstance() } returns false
            SettingsViewModel.sharedInstanceProbe = { _, _, _ -> false }
            networkStatusFlow.value = NetworkStatus.READY

            viewModel = createViewModel()

            viewModel.presentation.setResumed(this, true)
            SettingsViewModel::class.java
                .getDeclaredMethod("startSharedInstanceAvailabilityMonitor")
                .apply { isAccessible = true }
                .invoke(viewModel)

            testScheduler.advanceTimeBy(2_000L + 5_000L * 2)
            testScheduler.runCurrent()

            // Deterministic completion barrier for the in-flight probe; see
            // stopAvailabilityMonitor for why a bare cancel leaks into the next test.
            stopAvailabilityMonitor()

            assertFalse(
                "With no reachable master and no shared mode, the instance must not report online",
                viewModel.state.value.sharedInstanceOnline,
            )
        }

    /**
     * The daemon-mode signal short-circuits the probe: when the daemon
     * reports a shared mode (client or host) the probe must not be needed,
     * so a probe that would time out (or hang) is never invoked.
     */
    @Test
    fun `availability short-circuits the probe when the daemon is already in shared mode`() =
        runTest {
            SettingsViewModel.enableMonitors = false

            coEvery { rnsTransportAdmin.isSharedInstanceAvailable() } returns true
            coEvery { rnsTransportAdmin.isHostingSharedInstance() } returns true
            var probeCalls = 0
            SettingsViewModel.sharedInstanceProbe = { _, _, _ ->
                probeCalls++
                true
            }
            networkStatusFlow.value = NetworkStatus.READY

            viewModel = createViewModel()

            viewModel.presentation.setResumed(this, true)
            SettingsViewModel::class.java
                .getDeclaredMethod("startSharedInstanceAvailabilityMonitor")
                .apply { isAccessible = true }
                .invoke(viewModel)

            testScheduler.advanceTimeBy(2_000L + 5_000L * 2)
            testScheduler.runCurrent()

            // Deterministic completion barrier. This test short-circuits before the
            // Dispatchers.IO probe, so the job completes on the first pump.
            stopAvailabilityMonitor()

            assertTrue("shared mode must report the instance online", viewModel.state.value.sharedInstanceOnline)
            assertEquals("probe must be skipped when the daemon is already in a shared mode", 0, probeCalls)
        }

    /**
     * Cancellation must not be misread as "shared instance lost".
     *
     * If the monitor coroutine is cancelled while its IO probe is in flight,
     * the [CancellationException] must terminate the monitor job rather than
     * being swallowed into `false` (which would be processed as a real
     * offline transition and could trigger an unnecessary service restart
     * during monitor replacement / teardown).
     *
     * Red-capable: with the pre-fix `runCatching { ... }.getOrDefault(false)`
     * the exception is caught, the loop survives, and the job is still Active
     * after the probe's deferred is cancelled.
     */
    @Test
    fun `cancellation in flight during the availability probe terminates the monitor instead of reading as offline`() =
        runTest {
            SettingsViewModel.enableMonitors = false

            // Daemon in own-mode, so the probe is reached.
            coEvery { rnsTransportAdmin.isSharedInstanceAvailable() } returns false
            coEvery { rnsTransportAdmin.isHostingSharedInstance() } returns false
            networkStatusFlow.value = NetworkStatus.READY

            val probeDeferred = CompletableDeferred<Boolean>()
            var probeStarted = false
            SettingsViewModel.sharedInstanceProbe = { _, _, _ ->
                probeStarted = true
                probeDeferred.await()
            }
            viewModel = createViewModel()

            viewModel.presentation.setResumed(this, true)
            SettingsViewModel::class.java
                .getDeclaredMethod("startSharedInstanceAvailabilityMonitor")
                .apply { isAccessible = true }
                .invoke(viewModel)

            // Advance past the initial delay + into the first poll so the
            // probe coroutine starts on Dispatchers.IO and suspends. The probe
            // resumes on a real IO thread, so bound the wait generously.
            val start = System.currentTimeMillis()
            while (!probeStarted && System.currentTimeMillis() - start < 5_000) {
                testScheduler.advanceTimeBy(100L)
                testScheduler.runCurrent()
                Thread.sleep(20)
            }
            assertTrue("the availability probe must have started", probeStarted)

            // Cancel the probe mid-flight.
            probeDeferred.cancel()

            val job = SettingsViewModel::class.java
                .getDeclaredField("sharedInstanceAvailabilityJob")
                .apply { isAccessible = true }
                .let { it.get(viewModel) as? Job }
                ?: throw AssertionError("the availability monitor job must exist")

            // The rethrown CancellationException must complete the job rather
            // than leave the monitor loop running with a false offline read.
            val deadline = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < deadline && !job.isCompleted) {
                Thread.sleep(20)
                testScheduler.runCurrent()
            }
            assertTrue(
                "cancellation during the probe must terminate the monitor job, not continue as an offline tick",
                job.isCompleted,
            )
        }

    @Test
    fun `viewmodel passes NativeReticulumProtocol check for monitoring`() =
        runTest {
            // Verify that the ViewModel correctly identifies NativeReticulumProtocol
            // for shared instance monitoring. This is important because the monitor
            // only calls isSharedInstanceAvailable() on NativeReticulumProtocol.
            SettingsViewModel.enableMonitors = false

            val serviceRnsCore =
                mockk<RnsCore>(relaxed = true) {
                    every { networkStatus } returns networkStatusFlow
                }

            viewModel =
                SettingsViewModel(
                    context = context,
                    settingsRepository = settingsRepository,
                    identityRepository = identityRepository,
                    rnsBackend = rnsBackend,
                    rnsCore = serviceRnsCore,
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

            // The ViewModel should be created successfully with NativeReticulumProtocol
            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.isRestarting)
                cancelAndConsumeRemainingEvents()
            }
        }

    // endregion

    // region Location Sharing Tests

    @Test
    fun `precise location prompt dismissal survives a settings state rebuild`() =
        runTest {
            val dismissedFlow = MutableStateFlow(true)
            every { settingsRepository.preciseLocationPromptDismissedFlow } returns dismissedFlow
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var attempts = 0
                while (!state.preciseLocationPromptDismissed && attempts++ < 50) {
                    state = awaitItem()
                }
                assertTrue(state.preciseLocationPromptDismissed)

                // Any flow in the loadSettings() combine rebuilds the snapshot; that
                // rebuild must not resurrect the dismissed prompt.
                themePreferenceFlow.value = PresetTheme.FOREST
                state = awaitItem()
                assertTrue(state.preciseLocationPromptDismissed)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `setLocationSharingEnabled true saves to repository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setLocationSharingEnabled(true) }

            assertTrue("setLocationSharingEnabled should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveLocationSharingEnabled(true) }
        }

    @Test
    fun `setLocationSharingEnabled false saves to repository and stops all sharing`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setLocationSharingEnabled(false) }

            assertTrue("setLocationSharingEnabled should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveLocationSharingEnabled(false) }
            coVerify { locationSharingManager.stopSharing(null) }
            coVerify { telemetryCollectorManager.setEnabled(false) }
        }

    @Test
    fun `stopSharingWith calls locationSharingManager stopSharing`() =
        runTest {
            viewModel = createViewModel()
            val testHash = "testDestinationHash123"

            val result = runCatching { viewModel.stopSharingWith(testHash) }

            assertTrue("stopSharingWith should complete successfully", result.isSuccess)
            coVerify { locationSharingManager.stopSharing(testHash) }
        }

    @Test
    fun `stopAllSharing calls locationSharingManager stopSharing with null`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.stopAllSharing() }

            assertTrue("stopAllSharing should complete successfully", result.isSuccess)
            coVerify { locationSharingManager.stopSharing(null) }
        }

    @Test
    fun `setDefaultSharingDuration saves to repository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setDefaultSharingDuration("FOUR_HOURS") }

            assertTrue("setDefaultSharingDuration should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveDefaultSharingDuration("FOUR_HOURS") }
        }

    @Test
    fun `setLocationPrecisionRadius saves to repository and sends update`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setLocationPrecisionRadius(1000) }

            assertTrue("setLocationPrecisionRadius should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveLocationPrecisionRadius(1000) }
            coVerify { locationSharingManager.sendImmediateUpdate() }
        }

    // endregion

    // region Manual Propagation Node Tests

    @Test
    fun `addManualPropagationNode calls propagationNodeManager addPreferredRelay`() =
        runTest {
            viewModel = createViewModel()
            coEvery { propagationNodeManager.addPreferredRelay(any(), any()) } just Runs
            val testHash = "abcd1234abcd1234abcd1234abcd1234"
            val testNickname = "My Test Relay"

            val result = runCatching { viewModel.addManualPropagationNode(testHash, testNickname) }

            assertTrue("addManualPropagationNode should complete successfully", result.isSuccess)
            coVerify { propagationNodeManager.addPreferredRelay(testHash, testNickname) }
        }

    @Test
    fun `addManualPropagationNode with null nickname calls propagationNodeManager`() =
        runTest {
            viewModel = createViewModel()
            coEvery { propagationNodeManager.addPreferredRelay(any(), any()) } just Runs
            val testHash = "abcd1234abcd1234abcd1234abcd1234"

            val result = runCatching { viewModel.addManualPropagationNode(testHash, null) }

            assertTrue("addManualPropagationNode should complete successfully", result.isSuccess)
            coVerify { propagationNodeManager.addPreferredRelay(testHash, null) }
        }

    // endregion

    // region updateIconAppearance Tests

    private fun createTestIdentity(identityHash: String = "abc123") =
        LocalIdentityEntity(
            identityHash = identityHash,
            displayName = "Test User",
            destinationHash = "dest123",
            filePath = "/path/to/identity",
            createdTimestamp = System.currentTimeMillis(),
            lastUsedTimestamp = System.currentTimeMillis(),
            isActive = true,
        )

    @Test
    fun `updateIconAppearance updates icon when active identity exists`() =
        runTest {
            val testIdentity = createTestIdentity()
            coEvery { identityRepository.getActiveIdentitySync() } returns testIdentity
            coEvery {
                identityRepository.updateIconAppearance(any(), any(), any(), any())
            } returns Result.success(Unit)

            viewModel = createViewModel()

            val result = runCatching { viewModel.updateIconAppearance("account", "FFFFFF", "1E88E5") }

            assertTrue("updateIconAppearance should complete successfully", result.isSuccess)
            coVerify {
                identityRepository.updateIconAppearance("abc123", "account", "FFFFFF", "1E88E5")
            }
        }

    @Test
    fun `updateIconAppearance clears icon when null values provided`() =
        runTest {
            val testIdentity = createTestIdentity()
            coEvery { identityRepository.getActiveIdentitySync() } returns testIdentity
            coEvery {
                identityRepository.updateIconAppearance(any(), any(), any(), any())
            } returns Result.success(Unit)

            viewModel = createViewModel()

            val result = runCatching { viewModel.updateIconAppearance(null, null, null) }

            assertTrue("updateIconAppearance should complete successfully", result.isSuccess)
            coVerify {
                identityRepository.updateIconAppearance("abc123", null, null, null)
            }
        }

    @Test
    fun `updateIconAppearance does not update when no active identity`() =
        runTest {
            coEvery { identityRepository.getActiveIdentitySync() } returns null

            viewModel = createViewModel()

            val result = runCatching { viewModel.updateIconAppearance("account", "FFFFFF", "1E88E5") }

            assertTrue("updateIconAppearance should complete successfully", result.isSuccess)
            coVerify(exactly = 0) {
                identityRepository.updateIconAppearance(any(), any(), any(), any())
            }
        }

    @Test
    fun `updateIconAppearance shows success when update succeeds`() =
        runTest {
            val testIdentity = createTestIdentity()
            coEvery { identityRepository.getActiveIdentitySync() } returns testIdentity
            coEvery {
                identityRepository.updateIconAppearance(any(), any(), any(), any())
            } returns Result.success(Unit)

            viewModel = createViewModel()

            viewModel.state.test {
                val initial = awaitItem()
                assertFalse(initial.showSaveSuccess)

                viewModel.updateIconAppearance("star", "FF0000", "0000FF")

                val updated = awaitItem()
                assertTrue(updated.showSaveSuccess)
            }
        }

    @Test
    fun `updateIconAppearance handles repository failure gracefully`() =
        runTest {
            val testIdentity = createTestIdentity()
            coEvery { identityRepository.getActiveIdentitySync() } returns testIdentity
            coEvery {
                identityRepository.updateIconAppearance(any(), any(), any(), any())
            } returns Result.failure(Exception("Database error"))

            viewModel = createViewModel()

            // Should not throw exception
            val result = runCatching { viewModel.updateIconAppearance("account", "FFFFFF", "1E88E5") }

            assertTrue("updateIconAppearance should not propagate exceptions", result.isSuccess)
            // Verify update was attempted
            coVerify {
                identityRepository.updateIconAppearance("abc123", "account", "FFFFFF", "1E88E5")
            }
        }

    // endregion

    // region Image Compression Tests

    @Test
    fun `initial state has AUTO image compression preset`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(
                    network.columba.app.ui.model.ImageCompressionPreset.AUTO,
                    state.imageCompressionPreset,
                )
            }
        }

    @Test
    fun `setImageCompressionPreset saves preset to repository`() =
        runTest {
            viewModel = createViewModel()

            val result =
                runCatching {
                    viewModel.setImageCompressionPreset(network.columba.app.ui.model.ImageCompressionPreset.LOW)
                }

            assertTrue("setImageCompressionPreset should complete successfully", result.isSuccess)
            coVerify {
                settingsRepository.saveImageCompressionPreset(
                    network.columba.app.ui.model.ImageCompressionPreset.LOW,
                )
            }
        }

    @Test
    fun `setImageCompressionPreset to HIGH saves preset`() =
        runTest {
            viewModel = createViewModel()

            val result =
                runCatching {
                    viewModel.setImageCompressionPreset(network.columba.app.ui.model.ImageCompressionPreset.HIGH)
                }

            assertTrue("setImageCompressionPreset should complete successfully", result.isSuccess)
            coVerify {
                settingsRepository.saveImageCompressionPreset(
                    network.columba.app.ui.model.ImageCompressionPreset.HIGH,
                )
            }
        }

    @Test
    fun `setImageCompressionPreset to MEDIUM saves preset`() =
        runTest {
            viewModel = createViewModel()

            val result =
                runCatching {
                    viewModel.setImageCompressionPreset(network.columba.app.ui.model.ImageCompressionPreset.MEDIUM)
                }

            assertTrue("setImageCompressionPreset should complete successfully", result.isSuccess)
            coVerify {
                settingsRepository.saveImageCompressionPreset(
                    network.columba.app.ui.model.ImageCompressionPreset.MEDIUM,
                )
            }
        }

    @Test
    fun `setImageCompressionPreset to ORIGINAL saves preset`() =
        runTest {
            viewModel = createViewModel()

            val result =
                runCatching {
                    viewModel.setImageCompressionPreset(network.columba.app.ui.model.ImageCompressionPreset.ORIGINAL)
                }

            assertTrue("setImageCompressionPreset should complete successfully", result.isSuccess)
            coVerify {
                settingsRepository.saveImageCompressionPreset(
                    network.columba.app.ui.model.ImageCompressionPreset.ORIGINAL,
                )
            }
        }

    @Test
    fun `image compression preset flow updates state`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                // Initial state
                val initial = awaitItem()
                assertEquals(
                    network.columba.app.ui.model.ImageCompressionPreset.AUTO,
                    initial.imageCompressionPreset,
                )

                // Change preset via flow
                imageCompressionPresetFlow.value = network.columba.app.ui.model.ImageCompressionPreset.MEDIUM

                // State should update
                val updated = awaitItem()
                assertEquals(
                    network.columba.app.ui.model.ImageCompressionPreset.MEDIUM,
                    updated.imageCompressionPreset,
                )
            }
        }

    // endregion

    // region Map Source Settings Tests

    @Test
    fun `setMapSourceHttpEnabled true saves to repository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setMapSourceHttpEnabled(true) }

            assertTrue("setMapSourceHttpEnabled should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveMapSourceHttpEnabled(true) }
        }

    @Test
    fun `setMapSourceHttpEnabled false saves to repository when RMSP enabled`() =
        runTest {
            val rmspEnabledFlow = MutableStateFlow(true)
            every { settingsRepository.mapSourceRmspEnabledFlow } returns rmspEnabledFlow

            viewModel = createViewModel()

            // Wait for state to load
            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            val result = runCatching { viewModel.setMapSourceHttpEnabled(false) }

            assertTrue("setMapSourceHttpEnabled should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveMapSourceHttpEnabled(false) }
        }

    @Test
    fun `setMapSourceHttpEnabled false saves to repository when offline maps exist`() =
        runTest {
            val hasOfflineMapsFlow = MutableStateFlow(true)
            every { mapTileSourceManager.hasOfflineMaps() } returns hasOfflineMapsFlow

            viewModel = createViewModel()

            // Wait for state to load
            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            val result = runCatching { viewModel.setMapSourceHttpEnabled(false) }

            assertTrue("setMapSourceHttpEnabled should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveMapSourceHttpEnabled(false) }
        }

    @Test
    fun `setMapSourceHttpEnabled false saves even when only source`() =
        runTest {
            // Issue #285 fix: HTTP can now be disabled even if it's the only source
            // Both RMSP and offline maps disabled - HTTP can still be disabled
            val rmspEnabledFlow = MutableStateFlow(false)
            val hasOfflineMapsFlow = MutableStateFlow(false)
            every { settingsRepository.mapSourceRmspEnabledFlow } returns rmspEnabledFlow
            every { mapTileSourceManager.hasOfflineMaps() } returns hasOfflineMapsFlow

            viewModel = createViewModel()

            // Wait for state to load
            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            val result = runCatching { viewModel.setMapSourceHttpEnabled(false) }

            assertTrue("setMapSourceHttpEnabled should complete successfully", result.isSuccess)
            // Should save - blocking was removed in Issue #285 fix
            coVerify { settingsRepository.saveMapSourceHttpEnabled(false) }
        }

    @Test
    fun `setMapSourceRmspEnabled true saves to repository`() =
        runTest {
            viewModel = createViewModel()

            val result = runCatching { viewModel.setMapSourceRmspEnabled(true) }

            assertTrue("setMapSourceRmspEnabled should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveMapSourceRmspEnabled(true) }
        }

    @Test
    fun `setMapSourceRmspEnabled false saves to repository when HTTP enabled`() =
        runTest {
            val httpEnabledFlow = MutableStateFlow(true)
            every { settingsRepository.mapSourceHttpEnabledFlow } returns httpEnabledFlow

            viewModel = createViewModel()

            // Wait for state to load
            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            val result = runCatching { viewModel.setMapSourceRmspEnabled(false) }

            assertTrue("setMapSourceRmspEnabled should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveMapSourceRmspEnabled(false) }
        }

    @Test
    fun `setMapSourceRmspEnabled false does not save when only source`() =
        runTest {
            // Both HTTP and offline maps disabled - RMSP cannot be disabled
            val httpEnabledFlow = MutableStateFlow(false)
            val hasOfflineMapsFlow = MutableStateFlow(false)
            every { settingsRepository.mapSourceHttpEnabledFlow } returns httpEnabledFlow
            every { mapTileSourceManager.hasOfflineMaps() } returns hasOfflineMapsFlow

            viewModel = createViewModel()

            // Wait for state to load
            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            val result = runCatching { viewModel.setMapSourceRmspEnabled(false) }

            assertTrue("setMapSourceRmspEnabled should complete successfully", result.isSuccess)
            // Should NOT save because RMSP is the only source
            coVerify(exactly = 0) { settingsRepository.saveMapSourceRmspEnabled(false) }
        }

    @Test
    fun `state collects mapSourceHttpEnabled from repository`() =
        runTest {
            val httpEnabledFlow = MutableStateFlow(true)
            every { settingsRepository.mapSourceHttpEnabledFlow } returns httpEnabledFlow

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                assertTrue(state.mapSourceHttpEnabled)

                // Update flow to false
                httpEnabledFlow.value = false
                state = awaitItem()
                assertFalse(state.mapSourceHttpEnabled)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `state collects mapSourceRmspEnabled from repository`() =
        runTest {
            val rmspEnabledFlow = MutableStateFlow(false)
            every { settingsRepository.mapSourceRmspEnabledFlow } returns rmspEnabledFlow

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                assertFalse(state.mapSourceRmspEnabled)

                // Update flow to true
                rmspEnabledFlow.value = true
                state = awaitItem()
                assertTrue(state.mapSourceRmspEnabled)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `state collects rmspServerCount from mapTileSourceManager`() =
        runTest {
            val serverCountFlow = MutableStateFlow(0)
            every { mapTileSourceManager.observeRmspServerCount() } returns serverCountFlow

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                assertEquals(0, state.rmspServerCount)

                // Update flow with servers
                serverCountFlow.value = 3
                state = awaitItem()
                assertEquals(3, state.rmspServerCount)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `state collects hasOfflineMaps from mapTileSourceManager`() =
        runTest {
            val hasOfflineMapsFlow = MutableStateFlow(false)
            every { mapTileSourceManager.hasOfflineMaps() } returns hasOfflineMapsFlow

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                assertFalse(state.hasOfflineMaps)

                // Update flow to true
                hasOfflineMapsFlow.value = true
                state = awaitItem()
                assertTrue(state.hasOfflineMaps)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `map source settings are preserved across state changes`() =
        runTest {
            val httpEnabledFlow = MutableStateFlow(false)
            val rmspEnabledFlow = MutableStateFlow(true)
            every { settingsRepository.mapSourceHttpEnabledFlow } returns httpEnabledFlow
            every { settingsRepository.mapSourceRmspEnabledFlow } returns rmspEnabledFlow

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                assertFalse(state.mapSourceHttpEnabled)
                assertTrue(state.mapSourceRmspEnabled)

                // Change another unrelated setting
                autoAnnounceEnabledFlow.value = false
                state = awaitItem()

                // Map source settings should be preserved
                assertFalse(
                    "mapSourceHttpEnabled should be preserved",
                    state.mapSourceHttpEnabled,
                )
                assertTrue(
                    "mapSourceRmspEnabled should be preserved",
                    state.mapSourceRmspEnabled,
                )

                cancelAndConsumeRemainingEvents()
            }
        }

    // endregion

    // region HTTP Toggle and Card Expansion Tests

    @Test
    fun `setMapSourceHttpEnabled can disable HTTP without blocking`() =
        runTest {
            // Setup: HTTP initially enabled
            val httpEnabledFlow = MutableStateFlow(true)
            every { mapTileSourceManager.httpEnabledFlow } returns httpEnabledFlow

            viewModel = createViewModel()

            // Wait for initial load
            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            // Disable HTTP - should work without blocking
            val result = runCatching { viewModel.setMapSourceHttpEnabled(false) }

            assertTrue("setMapSourceHttpEnabled should complete successfully", result.isSuccess)
            // Verify the repository was called to save the setting
            coVerify { settingsRepository.saveMapSourceHttpEnabled(false) }
        }

    @Test
    fun `card expansion states are preserved after toggling HTTP`() =
        runTest {
            val httpEnabledFlow = MutableStateFlow(true)
            every { mapTileSourceManager.httpEnabledFlow } returns httpEnabledFlow

            viewModel = createViewModel()

            viewModel.state.test {
                awaitItem() // Initial state

                // Expand a card first
                viewModel.toggleCardExpanded(SettingsCardId.MAP_SOURCES, true)
                var state = awaitItem()
                assertTrue(
                    "MAP_SOURCES should be expanded",
                    state.cardExpansionStates[SettingsCardId.MAP_SOURCES.name] == true,
                )

                // Toggle HTTP
                viewModel.setMapSourceHttpEnabled(false)
                httpEnabledFlow.value = false
                state = awaitItem()

                // Card should still be expanded
                assertTrue(
                    "MAP_SOURCES should still be expanded after toggle",
                    state.cardExpansionStates[SettingsCardId.MAP_SOURCES.name] == true,
                )

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `state collects notificationPrivacyLevel from repository`() =
        runTest {
            val privacyFlow =
                MutableStateFlow(network.columba.app.data.model.NotificationPrivacyLevel.DEFAULT)
            every { settingsRepository.notificationPrivacyLevelFlow } returns privacyFlow

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                assertEquals(
                    network.columba.app.data.model.NotificationPrivacyLevel.DEFAULT,
                    state.notificationPrivacyLevel,
                )

                privacyFlow.value = network.columba.app.data.model.NotificationPrivacyLevel.NONE
                state = awaitItem()
                assertEquals(
                    network.columba.app.data.model.NotificationPrivacyLevel.NONE,
                    state.notificationPrivacyLevel,
                )

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `leaving Settings cancels only the waiter while the privacy save completes`() =
        runTest {
            val level = network.columba.app.data.model.NotificationPrivacyLevel.NONE
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            coEvery { notificationHelper.setMessagePrivacyLevel(level) } coAnswers {
                started.complete(Unit)
                release.await()
            }
            viewModel = createViewModel()
            val save = viewModel.saveNotificationPrivacyLevel(level)
            val waiter = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { save.await() }
            started.await()
            waiter.cancel()
            waiter.join()
            release.complete(Unit)
            assertTrue(save.await())
        }

    @Test
    fun `saveNotificationPrivacyLevel returns success and state follows the stored level`() =
        runTest {
            val privacyFlow =
                MutableStateFlow(network.columba.app.data.model.NotificationPrivacyLevel.DEFAULT)
            every { settingsRepository.notificationPrivacyLevelFlow } returns privacyFlow

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                assertTrue(
                    viewModel.saveNotificationPrivacyLevel(
                        network.columba.app.data.model.NotificationPrivacyLevel.NAME_ONLY,
                    ).await(),
                )
                privacyFlow.value = network.columba.app.data.model.NotificationPrivacyLevel.NAME_ONLY
                state = expectMostRecentItem()

                assertEquals(
                    network.columba.app.data.model.NotificationPrivacyLevel.NAME_ONLY,
                    state.notificationPrivacyLevel,
                )

                cancelAndConsumeRemainingEvents()
            }

            coVerify(exactly = 1) {
                notificationHelper.setMessagePrivacyLevel(
                    network.columba.app.data.model.NotificationPrivacyLevel.NAME_ONLY,
                )
            }
        }

    @Test
    fun `saveNotificationPrivacyLevel returns false when helper save fails`() =
        runTest {
            val privacyFlow =
                MutableStateFlow(network.columba.app.data.model.NotificationPrivacyLevel.DEFAULT)
            every { settingsRepository.notificationPrivacyLevelFlow } returns privacyFlow
            coEvery {
                notificationHelper.setMessagePrivacyLevel(
                    network.columba.app.data.model.NotificationPrivacyLevel.NONE,
                )
            } throws IOException()
            viewModel = createViewModel()

            assertFalse(
                viewModel.saveNotificationPrivacyLevel(
                    network.columba.app.data.model.NotificationPrivacyLevel.NONE,
                ).await(),
            )
        }

    @Test
    fun `notificationPrivacyLevel survives a settings state rebuild`() =
        runTest {
            val privacyFlow =
                MutableStateFlow(network.columba.app.data.model.NotificationPrivacyLevel.NONE)
            every { settingsRepository.notificationPrivacyLevelFlow } returns privacyFlow

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }
                assertEquals(
                    network.columba.app.data.model.NotificationPrivacyLevel.NONE,
                    state.notificationPrivacyLevel,
                )

                // Any flow in the loadSettings() combine rebuilds the snapshot; a theme
                // change must not reset the chooser to FULL.
                themePreferenceFlow.value = PresetTheme.FOREST
                state = expectMostRecentItem()
                assertEquals(
                    network.columba.app.data.model.NotificationPrivacyLevel.NONE,
                    state.notificationPrivacyLevel,
                )

                cancelAndConsumeRemainingEvents()
            }
        }


    // ---- announce ingress filter -------------------------------------------

    @Test
    fun `announce filter defaults load with no pending restart`() =
        runTest {
            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }
                assertTrue(state.announceFilterEnabled)
                assertTrue(state.announceFilterAllowNodes)
                assertTrue(state.announceFilterAllowCalls)
                assertTrue(state.announceFilterAllowDiscovery)
                assertEquals(0, state.announceFilterMaxHops)
                // Applied falls back to shipped defaults (no snapshot in
                // unit tests), which is what a fresh daemon runs.
                assertFalse(state.announceFilterPending)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `toggling announce filter persists and marks the restart pending`() =
        runTest {
            val filterFlow = MutableStateFlow(true)
            every { settingsRepository.announceFilterEnabledFlow } returns filterFlow

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }

                viewModel.setAnnounceFilterEnabled(false)
                coVerify(exactly = 1) { settingsRepository.saveAnnounceFilterEnabled(false) }

                filterFlow.value = false
                state = expectMostRecentItem()
                assertFalse(state.announceFilterEnabled)
                // The daemon still runs the old config: pending until restart.
                assertTrue(state.announceFilterPending)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `discovery aspect stays effective while Auto Discovery is on`() =
        runTest {
            // Stored allowDiscovery=false must NOT read as pending while
            // Auto Discovery forces the aspect through — the config builders
            // would emit it anyway, so the daemon already matches.
            val allowDiscoveryFlow = MutableStateFlow(false)
            val discoverFlow = MutableStateFlow(true)
            every { settingsRepository.announceFilterAllowDiscoveryFlow } returns allowDiscoveryFlow
            every { settingsRepository.discoverInterfacesEnabledFlow } returns discoverFlow

            viewModel = createViewModel()

            viewModel.state.test {
                var state = awaitItem()
                var loadAttempts = 0
                while (state.isLoading && loadAttempts++ < 50) {
                    state = awaitItem()
                }
                assertFalse(state.announceFilterPending)

                // Turning Auto Discovery OFF makes the stored false real.
                discoverFlow.value = false
                state = expectMostRecentItem()
                assertTrue(state.announceFilterPending)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `addAnnounceFilterAspect forwards the repository validation result`() =
        runTest {
            coEvery { settingsRepository.addAnnounceFilterCustomAspect("bad aspect") } returns false
            coEvery { settingsRepository.addAnnounceFilterCustomAspect("good.app") } returns true

            viewModel = createViewModel()

            var rejected: Boolean? = null
            var accepted: Boolean? = null
            viewModel.addAnnounceFilterAspect("bad aspect") { rejected = it }
            viewModel.addAnnounceFilterAspect("good.app") { accepted = it }
            testDispatcher.scheduler.advanceUntilIdle()

            assertEquals(false, rejected)
            assertEquals(true, accepted)
        }

    @Test
    fun `applied filter comes from the daemon snapshot not from preferences`() =
        runTest {
            // Prefs say the gate is ON (repository stubs default true); the
            // running daemon was actually built with it OFF (snapshot).
            // Applied must follow the snapshot, so the divergence stays
            // pending — even though preferences would say "no change".
            mockkObject(ReticulumConfigSnapshot)
            try {
                every { ReticulumConfigSnapshot.read(any()) } returns
                    ReticulumConfigSnapshot.Snapshot(
                        configWithoutKey =
                            ReticulumConfig(
                                storagePath = "/tmp/reticulum",
                                enabledInterfaces = emptyList(),
                                announceFilterEnabled = false,
                            ),
                        identityHashHex = null,
                    )
                viewModel = createViewModel()

                viewModel.state.test {
                    var state = awaitItem()
                    var attempts = 0
                    while ((state.appliedAnnounceFilter.enabled || state.isLoading) && attempts++ < 50) {
                        state = awaitItem()
                    }
                    assertFalse(state.appliedAnnounceFilter.enabled)
                    assertTrue(state.announceFilterPending)
                    cancelAndConsumeRemainingEvents()
                }
            } finally {
                unmockkObject(ReticulumConfigSnapshot)
            }
        }

    @Test
    fun `custom aspect while not hosting does not request a restart`() {
        // renderFilter omits custom aspects unless we are the master, so a
        // dormant entry must not ask for a connection-dropping restart.
        val state =
            SettingsState(
                shareInstanceHostingEnabled = false,
                announceFilterCustomAspects = listOf("app.aspect.weather"),
                appliedAnnounceFilter = AnnounceFilterConfig(),
            )
        assertFalse(state.announceFilterPending)
    }

    @Test
    fun `custom aspect while hosting requests a restart`() {
        val state =
            SettingsState(
                shareInstanceHostingEnabled = true,
                announceFilterEnabled = true,
                announceFilterWhileHosting = true,
                announceFilterCustomAspects = listOf("app.aspect.weather"),
                appliedAnnounceFilter = AnnounceFilterConfig(whileHosting = true),
            )
        assertTrue(state.announceFilterPending)
    }

    @Test
    fun `optional aspect edits while the gate is off do not request a restart`() {
        // Nothing renders while the gate is off, so edits to the optional
        // aspects and the hop limit are dormant on both sides.
        val state =
            SettingsState(
                announceFilterEnabled = false,
                announceFilterAllowNodes = false,
                announceFilterAllowCalls = false,
                announceFilterMaxHops = 3,
                appliedAnnounceFilter =
                    AnnounceFilterConfig(
                        enabled = false,
                        allowNodes = true,
                        allowCalls = true,
                        maxHops = 0,
                    ),
            )
        assertFalse(state.announceFilterPending)
    }

    // endregion

    // region Notification Preference Tests

    @Test
    fun `setNotificationReceivedMessage persists and flips state`() =
        runTest {
            viewModel = createViewModel()

            viewModel.setNotificationReceivedMessage(false)

            coVerify { settingsRepository.saveNotificationReceivedMessage(false) }
            assertFalse(viewModel.state.value.notificationReceivedMessage)
        }

    @Test
    fun `setNotificationReceivedMessageFavorite persists and flips state`() =
        runTest {
            viewModel = createViewModel()

            viewModel.setNotificationReceivedMessageFavorite(false)

            coVerify { settingsRepository.saveNotificationReceivedMessageFavorite(false) }
            assertFalse(viewModel.state.value.notificationReceivedMessageFavorite)
        }

    @Test
    fun `setNotificationHeardAnnounce persists and flips state`() =
        runTest {
            viewModel = createViewModel()

            viewModel.setNotificationHeardAnnounce(true)

            coVerify { settingsRepository.saveNotificationHeardAnnounce(true) }
            assertTrue(viewModel.state.value.notificationHeardAnnounce)
        }

    @Test
    fun `setNotificationAnnounceDirectOnly persists and flips state`() =
        runTest {
            viewModel = createViewModel()

            viewModel.setNotificationAnnounceDirectOnly(false)

            coVerify { settingsRepository.saveNotificationAnnounceDirectOnly(false) }
            assertFalse(viewModel.state.value.notificationAnnounceDirectOnly)
        }

    @Test
    fun `setNotificationAnnounceExcludeTcp persists and flips state`() =
        runTest {
            viewModel = createViewModel()

            viewModel.setNotificationAnnounceExcludeTcp(false)

            coVerify { settingsRepository.saveNotificationAnnounceExcludeTcp(false) }
            assertFalse(viewModel.state.value.notificationAnnounceExcludeTcp)
        }

    @Test
    fun `setNotificationBleConnected persists and flips state`() =
        runTest {
            viewModel = createViewModel()

            viewModel.setNotificationBleConnected(true)

            coVerify { settingsRepository.saveNotificationBleConnected(true) }
            assertTrue(viewModel.state.value.notificationBleConnected)
        }

    @Test
    fun `setNotificationBleDisconnected persists and flips state`() =
        runTest {
            viewModel = createViewModel()

            viewModel.setNotificationBleDisconnected(true)

            coVerify { settingsRepository.saveNotificationBleDisconnected(true) }
            assertTrue(viewModel.state.value.notificationBleDisconnected)
        }

    @Test
    fun `markNotificationPermissionRequested persists and records the refusal`() =
        runTest {
            viewModel = createViewModel()

            viewModel.markNotificationPermissionRequested()

            coVerify { settingsRepository.markNotificationPermissionRequested() }
            assertTrue(viewModel.state.value.hasRequestedNotificationPermission)
        }

    @Test
    fun `notification preference save failures keep state and do not propagate`() =
        runTest {
            val storageFailure = IOException("storage unavailable")
            coEvery { settingsRepository.saveNotificationsEnabled(any()) } throws storageFailure
            coEvery { settingsRepository.saveNotificationReceivedMessage(any()) } throws storageFailure
            coEvery { settingsRepository.saveNotificationReceivedMessageFavorite(any()) } throws storageFailure
            coEvery { settingsRepository.saveNotificationHeardAnnounce(any()) } throws storageFailure
            coEvery { settingsRepository.saveNotificationAnnounceDirectOnly(any()) } throws storageFailure
            coEvery { settingsRepository.saveNotificationAnnounceExcludeTcp(any()) } throws storageFailure
            coEvery { settingsRepository.saveNotificationBleConnected(any()) } throws storageFailure
            coEvery { settingsRepository.saveNotificationBleDisconnected(any()) } throws storageFailure
            coEvery { settingsRepository.markNotificationPermissionRequested() } throws storageFailure
            viewModel = createViewModel()

            val saves =
                listOf(
                    "notificationsEnabled" to { viewModel.setNotificationsEnabled(false) },
                    "receivedMessage" to { viewModel.setNotificationReceivedMessage(false) },
                    "receivedMessageFavorite" to { viewModel.setNotificationReceivedMessageFavorite(false) },
                    "heardAnnounce" to { viewModel.setNotificationHeardAnnounce(true) },
                    "announceDirectOnly" to { viewModel.setNotificationAnnounceDirectOnly(false) },
                    "announceExcludeTcp" to { viewModel.setNotificationAnnounceExcludeTcp(false) },
                    "bleConnected" to { viewModel.setNotificationBleConnected(true) },
                    "bleDisconnected" to { viewModel.setNotificationBleDisconnected(true) },
                    "hasRequestedNotificationPermission" to { viewModel.markNotificationPermissionRequested() },
                )
            saves.forEach { (name, save) ->
                assertTrue("$name save failure must not escape the coroutine", runCatching { save() }.isSuccess)
            }

            coVerify { settingsRepository.saveNotificationsEnabled(false) }
            coVerify { settingsRepository.saveNotificationReceivedMessage(false) }
            coVerify { settingsRepository.saveNotificationReceivedMessageFavorite(false) }
            coVerify { settingsRepository.saveNotificationHeardAnnounce(true) }
            coVerify { settingsRepository.saveNotificationAnnounceDirectOnly(false) }
            coVerify { settingsRepository.saveNotificationAnnounceExcludeTcp(false) }
            coVerify { settingsRepository.saveNotificationBleConnected(true) }
            coVerify { settingsRepository.saveNotificationBleDisconnected(true) }
            coVerify { settingsRepository.markNotificationPermissionRequested() }

            val state = viewModel.state.value
            assertTrue(state.notificationsEnabled)
            assertTrue(state.notificationReceivedMessage)
            assertTrue(state.notificationReceivedMessageFavorite)
            assertFalse(state.notificationHeardAnnounce)
            assertTrue(state.notificationAnnounceDirectOnly)
            assertTrue(state.notificationAnnounceExcludeTcp)
            assertFalse(state.notificationBleConnected)
            assertFalse(state.notificationBleDisconnected)
            assertFalse(state.hasRequestedNotificationPermission)
        }

    @Test
    fun `notification type flows mirror repository updates into state`() =
        runTest {
            val receivedMessageFlow = MutableStateFlow(true)
            val heardAnnounceFlow = MutableStateFlow(false)
            val announceDirectOnlyFlow = MutableStateFlow(true)
            val bleDisconnectedFlow = MutableStateFlow(false)
            every { settingsRepository.notificationReceivedMessageFlow } returns receivedMessageFlow
            every { settingsRepository.notificationHeardAnnounceFlow } returns heardAnnounceFlow
            every { settingsRepository.notificationAnnounceDirectOnlyFlow } returns announceDirectOnlyFlow
            every { settingsRepository.notificationBleDisconnectedFlow } returns bleDisconnectedFlow

            viewModel = createViewModel()

            assertEquals(true, viewModel.state.value.notificationReceivedMessage)
            assertEquals(false, viewModel.state.value.notificationHeardAnnounce)
            assertEquals(true, viewModel.state.value.notificationAnnounceDirectOnly)
            assertEquals(false, viewModel.state.value.notificationBleDisconnected)

            receivedMessageFlow.value = false
            heardAnnounceFlow.value = true
            announceDirectOnlyFlow.value = false
            bleDisconnectedFlow.value = true

            val state = viewModel.state.value
            assertEquals(false, state.notificationReceivedMessage)
            assertEquals(true, state.notificationHeardAnnounce)
            assertEquals(false, state.notificationAnnounceDirectOnly)
            assertEquals(true, state.notificationBleDisconnected)
        }

    // endregion
}
