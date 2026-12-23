package network.columba.app.viewmodel

import android.app.Application
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.room.RoomDatabase.QueryCallback
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.entity.AnnounceEntity
import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.repository.ContactRepository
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
import network.columba.app.repository.AppLockSettings
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.service.LocationSharingManager
import network.columba.app.service.PropagationNodeManager
import network.columba.app.service.TelemetryCollectorManager
import network.columba.app.service.UpdateChecker
import network.columba.app.util.CrashReportManager
import network.columba.app.map.MapTileSourceManager
import network.columba.app.notifications.NotificationHelper
import network.columba.app.ui.theme.PresetTheme
import network.columba.app.ui.theme.ThemeMode
import io.mockk.Runs
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * Room-backed join-count test for [SettingsViewModel.requesterContacts].
 *
 * The allowed-requesters picker joins contacts, announces, conversations and
 * peer activity for the active identity. Before this PR the SettingsViewModel
 * subscribed to that join from `init` — the query ran on every invalidation of
 * any watched table whether or not Settings was open. The test-only query
 * callback here counts only the enrichment join shape
 * (`FROM contacts c LEFT JOIN announces a ON c.destinationHash =
 * a.destinationHash`) on a real in-memory Room database with a real
 * [ContactRepository]:
 *
 * - with the global settings state collected (the always-on MainActivity
 *   collection) and unrelated announces updated while Settings is absent, the
 *   enrichment join never runs — zero executions;
 * - entering Settings (subscribing the destination-collected property) runs
 *   the join once and an announce update while subscribed re-runs it — the
 *   visible positive control;
 * - after the last subscriber leaves, further unrelated announce updates run
 *   zero joins again.
 *
 * Both executors are direct (same-thread), so every Room task drains
 * synchronously and the counts are deterministic without sleeps.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RequesterContactsRoomJoinTest {
    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private val testDispatcher = UnconfinedTestDispatcher()

    private lateinit var database: ColumbaDatabase
    private lateinit var contactRepository: ContactRepository
    private lateinit var viewModel: SettingsViewModel

    /** Executions of the enrichment join shape, counted by the query callback. */
    private val joinCount = AtomicInteger()

    private val directExecutor = java.util.concurrent.Executor { it.run() }

    // Dependency mocks for the rest of the ViewModel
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
    private lateinit var updateChecker: UpdateChecker
    private lateinit var crashReportManager: CrashReportManager
    private lateinit var notificationHelper: NotificationHelper
    private lateinit var context: android.content.Context

    @Before
    @Suppress("LongMethod") // SettingsViewModel has many dependencies requiring mock setup
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        SettingsViewModel.enableMonitors = false

        context = ApplicationProvider.getApplicationContext<android.content.Context>()
        database =
            Room
                .inMemoryDatabaseBuilder(context, ColumbaDatabase::class.java)
                .allowMainThreadQueries()
                .setQueryExecutor(directExecutor)
                .setTransactionExecutor(directExecutor)
                .setQueryCallback(
                    QueryCallback { sql, _ ->
                        if (sql.contains("FROM contacts c") &&
                            sql.contains("LEFT JOIN announces a ON c.destinationHash = a.destinationHash")
                        ) {
                            joinCount.incrementAndGet()
                        }
                    },
                    directExecutor,
                )
                .build()
        contactRepository =
            ContactRepository(
                contactDao = database.contactDao(),
                localIdentityDao = database.localIdentityDao(),
                announceDao = database.announceDao(),
            )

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
        updateChecker = mockk()
        crashReportManager = mockk()
        coEvery { crashReportManager.updateCrashReportingConsent(any(), any(), any()) } returns Unit
        notificationHelper = mockk()
        coEvery { notificationHelper.setMessagePrivacyLevel(any()) } just Runs

        every { telemetryCollectorManager.isEnabled } returns MutableStateFlow(false)
        every { telemetryCollectorManager.isSending } returns MutableStateFlow(false)
        every { telemetryCollectorManager.isRequesting } returns MutableStateFlow(false)
        every { interfaceRepository.enabledInterfaces } returns MutableStateFlow(emptyList<InterfaceConfig>())
        every { locationSharingManager.activeSessions } returns MutableStateFlow(emptyList())

        every { settingsRepository.incomingMessageSizeLimitKbFlow } returns MutableStateFlow(1024)
        every { settingsRepository.preferOwnInstanceFlow } returns MutableStateFlow(false)
        every { settingsRepository.isSharedInstanceFlow } returns MutableStateFlow(false)
        every { settingsRepository.shareInstanceHostingEnabledFlow } returns MutableStateFlow(false)
        coEvery { settingsRepository.getShareInstanceHostingEnabled() } returns false
        every { settingsRepository.rpcKeyFlow } returns MutableStateFlow<String?>(null)
        every { settingsRepository.autoAnnounceEnabledFlow } returns MutableStateFlow(true)
        every { settingsRepository.autoAnnounceIntervalHoursFlow } returns MutableStateFlow(3)
        every { settingsRepository.lastAutoAnnounceTimeFlow } returns MutableStateFlow<Long?>(null)
        every { settingsRepository.nextAutoAnnounceTimeFlow } returns MutableStateFlow<Long?>(null)
        every { settingsRepository.themePreferenceFlow } returns MutableStateFlow(PresetTheme.VIBRANT)
        every { settingsRepository.themeModeFlow } returns MutableStateFlow(ThemeMode.SYSTEM)
        every { settingsRepository.getAllCustomThemes() } returns flowOf(emptyList())
        every { settingsRepository.autoRetrieveEnabledFlow } returns MutableStateFlow(true)
        every { settingsRepository.retrievalIntervalSecondsFlow } returns MutableStateFlow(30)
        every { settingsRepository.transportNodeEnabledFlow } returns MutableStateFlow(true)
        every { settingsRepository.crashReportingConsentFlow } returns MutableStateFlow(false)
        every { settingsRepository.hasCompletedOnboardingFlow } returns MutableStateFlow(true)
        every { settingsRepository.hasSeenCrashReportingPromptFlow } returns MutableStateFlow(true)
        every { settingsRepository.defaultDeliveryMethodFlow } returns MutableStateFlow("direct")
        every { settingsRepository.telemetryAllowedRequestersFlow } returns MutableStateFlow(emptySet<String>())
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
        every { identityRepository.activeIdentity } returns MutableStateFlow<LocalIdentityEntity?>(null)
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
            MutableStateFlow(network.columba.app.ui.model.ImageCompressionPreset.AUTO)
        coEvery { identityRepository.getActiveIdentitySync() } returns null
        coEvery { interfaceConfigManager.applyInterfaceChanges(any(), any()) } returns Result.success(Unit)
        every { rnsCore.networkStatus } returns MutableStateFlow(NetworkStatus.READY)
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
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        clearAllMocks()
        SettingsViewModel.enableMonitors = true
        if (::database.isInitialized) {
            database.close()
        }
    }

    private fun unrelatedAnnounce(hash: String): AnnounceEntity =
        AnnounceEntity(
            destinationHash = hash,
            peerName = "Unrelated",
            publicKey = ByteArray(32) { it.toByte() },
            appData = null,
            hops = 1,
            lastSeenTimestamp = System.currentTimeMillis(),
            nodeType = "PEER",
            receivingInterface = null,
            aspect = "lxmf.delivery",
            isFavorite = false,
            favoritedTimestamp = null,
            stampCost = null,
            stampCostFlexibility = null,
            peeringCost = null,
        )

    @Test
    fun `announce_updates_while_settings_is_absent_run_zero_enrichment_joins`() =
        runTest(testDispatcher) {
            // Seed the active identity and one contact (the fixture, not the flow).
            database.localIdentityDao().insert(
                LocalIdentityEntity(
                    identityHash = IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "test_dest_hash_123456789012345678",
                    filePath = "/data/identity_$IDENTITY_HASH",
                    keyData = null,
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                ),
            )
            database.contactDao().insertContact(
                ContactEntity(
                    destinationHash = "aa11aa11aa11aa11aa11aa11aa11aa11",
                    identityHash = IDENTITY_HASH,
                    publicKey = ByteArray(32) { it.toByte() },
                    addedTimestamp = System.currentTimeMillis(),
                    addedVia = "ANNOUNCE",
                    isPinned = false,
                ),
            )
            database.contactDao().insertContact(
                ContactEntity(
                    destinationHash = "bb22bb22bb22bb22bb22bb22bb22bb22",
                    identityHash = IDENTITY_HASH,
                    publicKey = ByteArray(32) { it.toByte() },
                    addedTimestamp = System.currentTimeMillis(),
                    addedVia = "ANNOUNCE",
                    isPinned = false,
                ),
            )

            // The always-on global settings-state collection (MainActivity shape).
            val globalState =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.state.collect {}
                }
            advanceUntilIdle()

            // Unrelated announces while Settings is absent: the watched announce
            // table changes, the join is not subscribed, so no enrichment query runs.
            database.announceDao().upsertAnnounceRow(unrelatedAnnounce("dead01dead01dead01"))
            advanceUntilIdle()
            assertEquals(0, joinCount.get())
            database.announceDao().upsertAnnounceRow(unrelatedAnnounce("dead02dead02dead02"))
            advanceUntilIdle()
            assertEquals(0, joinCount.get())

            globalState.cancel()
        }

    @Test
    fun `entering_settings_runs_the_join_once_per_invalidation_and_leaving_returns_to_zero`() =
        runTest(testDispatcher) {
            database.localIdentityDao().insert(
                LocalIdentityEntity(
                    identityHash = IDENTITY_HASH,
                    displayName = "Test Identity",
                    destinationHash = "test_dest_hash_123456789012345678",
                    filePath = "/data/identity_$IDENTITY_HASH",
                    keyData = null,
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                ),
            )
            database.contactDao().insertContact(
                ContactEntity(
                    destinationHash = "aa11aa11aa11aa11aa11aa11aa11aa11",
                    identityHash = IDENTITY_HASH,
                    publicKey = ByteArray(32) { it.toByte() },
                    addedTimestamp = System.currentTimeMillis(),
                    addedVia = "ANNOUNCE",
                    isPinned = false,
                ),
            )
            database.announceDao().upsertAnnounceRow(
                unrelatedAnnounce("aa11aa11aa11aa11aa11aa11aa11aa11").copy(peerName = "Alice"),
            )

            val globalState =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.state.collect {}
                }
            advanceUntilIdle()
            assertEquals(0, joinCount.get())

            // Enter Settings: the destination-collected property subscribes the
            // enrichment join — the visible positive control.
            val settingsOwner =
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    viewModel.requesterContacts.collect {}
                }
            advanceUntilIdle()
            assertEquals("the join must run on entering Settings", 1, joinCount.get())
            assertEquals(
                "Alice",
                viewModel.requesterContacts.value.firstOrNull()?.displayName,
            )

            // While subscribed, an announce invalidation re-runs the join.
            database.announceDao().upsertAnnounceRow(
                unrelatedAnnounce("dead03dead03dead03"),
            )
            advanceUntilIdle()
            assertEquals(2, joinCount.get())

            // Leave Settings: the last subscriber is gone.
            settingsOwner.cancel()
            advanceUntilIdle()

            // After leaving, further unrelated announce updates run zero joins.
            database.announceDao().upsertAnnounceRow(unrelatedAnnounce("dead04dead04dead04"))
            advanceUntilIdle()
            assertEquals(
                "no join after the last subscriber left",
                2,
                joinCount.get(),
            )

            globalState.cancel()
            assertTrue(viewModel.state.value.contacts.isEmpty())
        }

    private companion object {
        private const val IDENTITY_HASH = "test_identity_hash_12345678901234"
    }
}
