package network.columba.app.viewmodel

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.model.EnrichedContact
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.map.MapTileSourceManager
import network.columba.app.repository.InterfaceRepository
import network.columba.app.repository.NomadNetLastPage
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.repository.AppLockSettings
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.service.LocationSharingManager
import network.columba.app.service.PropagationNodeManager
import network.columba.app.service.TelemetryCollectorManager
import network.columba.app.test.TestFactories
import network.columba.app.ui.theme.PresetTheme
import network.columba.app.ui.theme.ThemeMode
import io.mockk.Runs
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * Lifetime tests for [SettingsViewModel.requesterContacts].
 *
 * The contact list for the allowed-requesters picker is sourced straight from
 * [ContactRepository.getEnrichedContacts] through a zero-stop-timeout,
 * zero-replay `WhileSubscribed` start, collected with the Settings
 * destination's lifecycle in MainActivity. These tests pin the contract with a
 * counting fake repository: the upstream Room join must never run because the
 * SettingsViewModel exists (initialization, unrelated settings updates,
 * shared-instance transitions, or an incoming announce invalidating the
 * watched tables), only because the Settings destination is subscribed — and
 * it must cancel the moment the last subscriber leaves, with nothing hidden
 * running or carrying stale contacts into the globally observed settings
 * state.
 *
 * A global collector of the full settings state runs throughout every test,
 * mirroring the always-on `settingsViewModel.state` collection in
 * MainActivity; the "normal activity owner" pattern (`collectAsStateWithLifecycle`
 * with the destination lifecycle) is exercised in
 * `RequesterContactsRouteBindingTest`, which mounts the real route binding.
 * The old `loadContacts()` init subscription failed the zero-on-init
 * assertion by construction: it collected the enrichment flow forever from
 * the moment the ViewModel was built.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RequesterContactsLifetimeTest {
    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private val testDispatcher = UnconfinedTestDispatcher()

    /**
     * Fake for `contactRepository.getEnrichedContacts()`: every upstream start
     * bumps [started], the currently-running upstream bumps [active] and
     * decrements it in `finally` (cancellation included), and [contacts] is
     * the mutable list the fake serves — an incoming announce invalidating the
     * watched tables is a write to it.
     */
    private class CountingContactFlow : Flow<List<EnrichedContact>> {
        val started = AtomicInteger()
        val active = AtomicInteger()
        val contacts = MutableStateFlow<List<EnrichedContact>>(emptyList())

        override suspend fun collect(collector: FlowCollector<List<EnrichedContact>>) {
            started.incrementAndGet()
            active.incrementAndGet()
            try {
                contacts.collect { collector.emit(it) }
            } finally {
                active.decrementAndGet()
            }
        }
    }

    private val countingFlow = CountingContactFlow()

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
    private lateinit var contactRepository: network.columba.app.data.repository.ContactRepository
    private lateinit var updateChecker: network.columba.app.service.UpdateChecker
    private lateinit var crashReportManager: network.columba.app.util.CrashReportManager
    private lateinit var notificationHelper: network.columba.app.notifications.NotificationHelper
    private lateinit var context: android.content.Context
    private lateinit var viewModel: SettingsViewModel

    // Mutable flows for controlling test scenarios
    private val telemetryAllowedRequestersFlow = MutableStateFlow(emptySet<String>())
    private val preferOwnInstanceFlow = MutableStateFlow(false)
    private val isSharedInstanceFlow = MutableStateFlow(false)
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
    private val defaultDeliveryMethodFlow = MutableStateFlow("direct")

    @Suppress("LongMethod") // SettingsViewModel has many dependencies requiring mock setup
    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)

        // Disable monitor coroutines during testing to avoid infinite loops
        SettingsViewModel.enableMonitors = false

        settingsRepository = mockk()
        every { settingsRepository.bottomNavTabsFlow } returns flowOf(null)
        every { settingsRepository.nomadNetLastPageFlow } returns flowOf(NomadNetLastPage(null, null))
        every { settingsRepository.threadsEnabledFlow } returns flowOf(false)
        every { settingsRepository.notificationPrivacyLevelFlow } returns
            flowOf(network.columba.app.data.model.NotificationPrivacyLevel.DEFAULT)
        every { settingsRepository.appLockSettings() } returns
            MutableStateFlow(
                AppLockSettings(
                    enabled = false,
                    relockIntervalMinutes = 0,
                ),
            )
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
                    kotlin.io.path.createTempDirectory("columba-snapshot-test").toFile()
            }

        // Counting fake for the requester-contacts join: the whole point of the test.
        every { contactRepository.getEnrichedContacts() } returns countingFlow

        // Mock TelemetryCollectorManager flows used during init
        every { telemetryCollectorManager.isEnabled } returns MutableStateFlow(false)
        every { telemetryCollectorManager.isSending } returns MutableStateFlow(false)
        every { telemetryCollectorManager.isRequesting } returns MutableStateFlow(false)
        // The dialog's save path lands here
        coEvery { telemetryCollectorManager.setAllowedRequesters(any()) } just Runs

        // Mock interfaceRepository flows
        every { interfaceRepository.enabledInterfaces } returns MutableStateFlow(emptyList<InterfaceConfig>())

        // Mock locationSharingManager flows
        every { locationSharingManager.activeSessions } returns MutableStateFlow(emptyList())

        // Setup repository flow mocks
        every { settingsRepository.incomingMessageSizeLimitKbFlow } returns MutableStateFlow(1024)
        every { settingsRepository.preferOwnInstanceFlow } returns preferOwnInstanceFlow
        every { settingsRepository.isSharedInstanceFlow } returns isSharedInstanceFlow
        every { settingsRepository.shareInstanceHostingEnabledFlow } returns MutableStateFlow(false)
        coEvery { settingsRepository.getShareInstanceHostingEnabled() } returns false
        coEvery { settingsRepository.saveShareInstanceHostingEnabled(true) } returns Unit
        coEvery { settingsRepository.saveShareInstanceHostingEnabled(false) } returns Unit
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

        // Relay/sync monitor flows read during init
        every { propagationNodeManager.currentRelay } returns MutableStateFlow(null)
        every { propagationNodeManager.isSyncing } returns MutableStateFlow(false)
        every { propagationNodeManager.lastSyncTimestamp } returns MutableStateFlow<Long?>(null)

        // Privacy settings flows
        every { settingsRepository.blockUnknownSendersFlow } returns MutableStateFlow(false)
        every { settingsRepository.allowCallsFromContactsOnlyFlow } returns MutableStateFlow(false)
        every { settingsRepository.allowVoiceCallsFlow } returns MutableStateFlow(true)

        // Location sharing settings flows
        every { settingsRepository.locationSharingEnabledFlow } returns MutableStateFlow(false)
        every { settingsRepository.defaultSharingDurationFlow } returns MutableStateFlow("ONE_HOUR")
        every { settingsRepository.locationPrecisionRadiusFlow } returns MutableStateFlow(0)
        every { settingsRepository.preciseLocationPromptDismissedFlow } returns MutableStateFlow(false)

        // Bottom nav / remaining combine flows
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
        every { settingsRepository.batteryProfileFlow } returns MutableStateFlow(network.columba.app.rns.api.model.BatteryProfile.BALANCED)
        every { settingsRepository.announceFilterEnabledFlow } returns MutableStateFlow(true)
        every { settingsRepository.announceFilterWhileHostingFlow } returns MutableStateFlow(false)
        every { settingsRepository.announceFilterAllowNodesFlow } returns MutableStateFlow(true)
        every { settingsRepository.announceFilterAllowCallsFlow } returns MutableStateFlow(true)
        every { settingsRepository.announceFilterAllowDiscoveryFlow } returns MutableStateFlow(true)
        every { settingsRepository.announceFilterCustomAspectsFlow } returns MutableStateFlow(emptyList())
        every { settingsRepository.announceFilterMaxHopsFlow } returns MutableStateFlow(0)
        every { settingsRepository.discoverInterfacesEnabledFlow } returns MutableStateFlow(false)
        every { settingsRepository.imageCompressionPresetFlow } returns
            MutableStateFlow(network.columba.app.ui.model.ImageCompressionPreset.AUTO)

        // Mock other required methods
        coEvery { identityRepository.getActiveIdentitySync() } returns null
        coEvery { interfaceConfigManager.applyInterfaceChanges(any(), any()) } returns Result.success(Unit)

        // Mock RNS seam sub-interfaces
        every { rnsCore.networkStatus } returns networkStatusFlow
        every { rnsBackend.capabilities } returns MutableStateFlow(BackendCapabilities.UNKNOWN)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        clearAllMocks()
        SettingsViewModel.enableMonitors = true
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

    private fun contact(hash: String, name: String): EnrichedContact =
        TestFactories.createEnrichedContact(destinationHash = hash, displayName = name)

    /** The always-on MainActivity settings-state collection (line 408/906 shape). */
    private fun kotlinx.coroutines.test.TestScope.collectGlobalState(): Job =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.state.collect {}
        }

    @Test
    fun `initialization_unrelated_updates_shared_instance_transitions_and_announce_invalidation_never_start_the_join`() =
        runTest {
            viewModel = createViewModel()
            advanceUntilIdle()
            // The global settings state stays collected the whole test, exactly
            // like MainActivity's global `settingsViewModel.state`.
            collectGlobalState()
            advanceUntilIdle()

            // An incoming announce invalidating the contact/announce/conversation
            // join while Settings is absent.
            countingFlow.contacts.value = listOf(contact("aa11", "Alice"))
            advanceUntilIdle()
            assertEquals(0, countingFlow.started.get())
            assertEquals(0, countingFlow.active.get())

            // Unrelated settings updates.
            autoAnnounceEnabledFlow.value = false
            themeModeFlow.value = ThemeMode.DARK
            advanceUntilIdle()
            assertEquals(0, countingFlow.started.get())

            // Shared-instance transitions (the recovery path applySettingsUpdate walks).
            preferOwnInstanceFlow.value = true
            isSharedInstanceFlow.value = true
            advanceUntilIdle()
            assertEquals(0, countingFlow.started.get())
            assertEquals(0, countingFlow.active.get())
        }

    @Test
    fun `settings_subscription_runs_exactly_one_upstream_and_cancels_after_the_last_subscriber_leaves`() =
        runTest {
            viewModel = createViewModel()
            advanceUntilIdle()
            collectGlobalState()
            advanceUntilIdle()
            assertEquals(0, countingFlow.started.get())

            // Enter Settings: the destination collects the property.
            val owner1 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.requesterContacts.collect {}
                }
            advanceUntilIdle()
            assertEquals(1, countingFlow.started.get())
            assertEquals(1, countingFlow.active.get())

            // Overlapping owners (activity re-creation while the old owner still
            // runs): the stateIn upstream stays a single collector.
            val owner2 =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.requesterContacts.collect {}
                }
            advanceUntilIdle()
            assertEquals(1, countingFlow.started.get())
            assertEquals(1, countingFlow.active.get())

            // Emit a named contact; the picker sees it, the global state does not.
            val alice = contact("aa11", "Alice")
            countingFlow.contacts.value = listOf(alice)
            advanceUntilIdle()
            assertEquals(listOf(alice), viewModel.requesterContacts.value)
            assertEquals(emptyList<EnrichedContact>(), viewModel.state.value.contacts)

            // Edit and save: the allowed-requester selection persists through the
            // collector manager.
            viewModel.setTelemetryAllowedRequesters(setOf("aa11"))
            advanceUntilIdle()
            coVerify(exactly = 1) { telemetryCollectorManager.setAllowedRequesters(setOf("aa11")) }

            // A second dialog session cancelled without Done makes no save call
            // (the route test taps the real Cancel button); the preference-backed
            // flow keeps its previous value and nothing else was persisted.
            assertEquals(emptySet<String>(), telemetryAllowedRequestersFlow.value)
            coVerify(exactly = 1) { telemetryCollectorManager.setAllowedRequesters(setOf("aa11")) }

            // Leave, then pause and dispose: cancel both owners.
            owner1.cancel()
            owner2.cancel()
            advanceUntilIdle()
            assertEquals(0, countingFlow.active.get())
            assertEquals(1, countingFlow.started.get())

            // No hidden emissions: with zero subscribers the upstream is not
            // running, and the zero-replay start dropped the stale list instead
            // of carrying it into a later reopen.
            countingFlow.contacts.value = listOf(contact("bb22", "Bob"))
            advanceUntilIdle()
            assertEquals(1, countingFlow.started.get())
            assertEquals(0, countingFlow.active.get())
            assertEquals(emptyList<EnrichedContact>(), viewModel.requesterContacts.value)
            assertEquals(emptyList<EnrichedContact>(), viewModel.state.value.contacts)
        }

    @Test
    fun `reopen_after_offline_edits_shows_updated_names_and_selections`() =
        runTest {
            viewModel = createViewModel()
            advanceUntilIdle()
            val global = collectGlobalState()
            advanceUntilIdle()

            val owner =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.requesterContacts.collect {}
                }
            advanceUntilIdle()
            countingFlow.contacts.value = listOf(contact("aa11", "Alice"))
            advanceUntilIdle()
            assertEquals("Alice", viewModel.requesterContacts.value.first().displayName)

            // Leave Settings.
            owner.cancel()
            advanceUntilIdle()
            assertEquals(0, countingFlow.active.get())

            // Offline edits while the destination is gone: the contact list changes
            // and the preference-backed allowed-requester selection is updated.
            val bob = contact("bb22", "Bob")
            countingFlow.contacts.value = listOf(contact("aa11", "Alicia"), bob)
            telemetryAllowedRequestersFlow.value = setOf("bb22")
            advanceUntilIdle()

            // Reopen: the zero-replay start re-runs the upstream exactly once and
            // serves the current list, no stale Alice.
            val reopen =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.requesterContacts.collect {}
                }
            advanceUntilIdle()
            assertEquals(2, countingFlow.started.get())
            assertEquals(1, countingFlow.active.get())
            assertEquals(
                listOf("Alicia", "Bob"),
                viewModel.requesterContacts.value.map { it.displayName },
            )

            // The preference-backed selection the picker seeds from is the
            // offline-edited one, not the value that was visible when leaving.
            assertEquals(setOf("bb22"), viewModel.state.value.telemetryAllowedRequesters)
            assertEquals(setOf("bb22"), telemetryAllowedRequestersFlow.value)

            reopen.cancel()
            global.cancel()
            advanceUntilIdle()
            assertEquals(0, countingFlow.active.get())
        }
}
