package network.columba.app.service

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import io.mockk.Ordering
import io.mockk.Runs
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.dao.AnnounceDao
import network.columba.app.data.db.entity.AnnounceEntity
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.repository.InterfaceRepository
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.host.persistence.ReticulumConfigSnapshot
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for InterfaceConfigManager.
 *
 * Tests cover:
 * - Manager lifecycle during service restart (stop before, start after)
 * - Correct order of manager stop/start calls
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InterfaceConfigManagerTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var testScope: TestScope

    private lateinit var context: Context
    private lateinit var rnsCore: RnsCore
    private lateinit var rnsTransportAdmin: RnsTransportAdmin
    private lateinit var interfaceRepository: InterfaceRepository
    private lateinit var identityRepository: IdentityRepository
    private lateinit var identityKeyProvider: network.columba.app.data.crypto.IdentityKeyProvider
    private lateinit var conversationRepository: ConversationRepository
    private lateinit var messageCollector: MessageCollector
    private lateinit var database: ColumbaDatabase
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var autoAnnounceManager: AutoAnnounceManager
    private lateinit var identityResolutionManager: IdentityResolutionManager
    private lateinit var propagationNodeManager: PropagationNodeManager
    private lateinit var transportObserver: network.columba.app.service.manager.InterfaceTransportObserver
    private lateinit var applicationScope: CoroutineScope

    private lateinit var manager: InterfaceConfigManager
    private lateinit var sharedPrefs: SharedPreferences
    private lateinit var sharedPrefsEditor: SharedPreferences.Editor

    // NoRelaxedMocks: Android Context and SharedPreferences require relaxed mocks.
    // LongMethod: setup configures mock stubs for InterfaceConfigManager's 15+ dependencies.
    @Suppress("NoRelaxedMocks", "LongMethod")
    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        testScope = TestScope(testDispatcher)

        context = mockk(relaxed = true)
        rnsCore = mockk()
        rnsTransportAdmin = mockk()
        interfaceRepository = mockk()
        identityRepository = mockk()
        identityKeyProvider = mockk()
        conversationRepository = mockk()
        messageCollector = mockk()
        database = mockk()
        settingsRepository = mockk()
        autoAnnounceManager = mockk()
        identityResolutionManager = mockk()
        propagationNodeManager = mockk()
        transportObserver = mockk()
        every { transportObserver.snapshotTransport() } returns
            network.columba.app.rns.host.manager.CurrentTransport.WIFI_LIKE
        applicationScope = testScope.backgroundScope

        // Setup SharedPreferences mock
        sharedPrefsEditor = mockk(relaxed = true)
        sharedPrefs = mockk(relaxed = true)
        every { context.getSharedPreferences(any(), any()) } returns sharedPrefs
        every { sharedPrefs.edit() } returns sharedPrefsEditor
        every { sharedPrefsEditor.putBoolean(any(), any()) } returns sharedPrefsEditor
        every { sharedPrefsEditor.commit() } returns true

        // Setup context mocks
        every { context.filesDir } returns
            mockk {
                every { absolutePath } returns "/data/data/network.columba.app/files"
            }
        every { context.packageName } returns "network.columba.app"

        // Setup ActivityManager mock - no running processes by default
        val activityManager = mockk<ActivityManager>()
        every { context.getSystemService(any()) } returns activityManager
        every { activityManager.runningAppProcesses } returns emptyList()

        // Setup interface repository mock
        every { interfaceRepository.enabledInterfaces } returns flowOf(emptyList())

        // Setup settings repository mock
        every { settingsRepository.preferOwnInstanceFlow } returns flowOf(true)
        every { settingsRepository.rpcKeyFlow } returns flowOf(null)
        coEvery { settingsRepository.getTransportNodeEnabled() } returns true
        coEvery { settingsRepository.getBatteryProfile() } returns BatteryProfile.BALANCED
        coEvery { settingsRepository.getDiscoverInterfacesEnabled() } returns false
        coEvery { settingsRepository.getAutoconnectDiscoveredCount() } returns 0
        coEvery { settingsRepository.getAutoconnectIfacOnly() } returns false
        coEvery { settingsRepository.getAutoconnectInterfaceMode() } returns null
        coEvery { settingsRepository.getShareInstanceHostingEnabled() } returns false
        coEvery { settingsRepository.getIncomingMessageSizeLimitKb() } returns 1024
        coEvery { settingsRepository.getAnnounceFilterEnabled() } returns false
        coEvery { settingsRepository.getAnnounceFilterWhileHosting() } returns false
        coEvery { settingsRepository.getAnnounceFilterAllowNodes() } returns true
        coEvery { settingsRepository.getAnnounceFilterAllowCalls() } returns true
        coEvery { settingsRepository.getAnnounceFilterAllowDiscovery() } returns true
        coEvery { settingsRepository.getAnnounceFilterCustomAspects() } returns emptyList()
        coEvery { settingsRepository.getAnnounceFilterMaxHops() } returns 0
        every { settingsRepository.sortMessagesBySentTime } returns flowOf(false)

        // Setup identity repository mock
        coEvery { identityRepository.getActiveIdentitySync() } returns null

        // Setup database mock
        val announceDao = mockk<AnnounceDao>()
        every { database.announceDao() } returns announceDao
        coEvery { announceDao.getAnnouncesBatch(any(), any()) } returns emptyList()

        // Setup conversation repository mock
        coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } returns emptyList()

        // Setup protocol mock
        coEvery { rnsCore.shutdown() } returns Result.success(Unit)
        coEvery { rnsCore.initialize(any()) } returns Result.success(Unit)

        // Shared-instance status persistence — defaults: not using a shared
        // instance. applyInterfaceChanges() persists the actual transport mode
        // on the initialize() success path (via SharedInstanceStatus.persist),
        // so every test that drives a successful restart reaches these stubs.
        // The client signal is `available && !hosting`, so stub hosting too;
        // the availability=false default short-circuits before the hosting
        // probe, but stub it for tests that flip availability to true.
        coEvery { rnsTransportAdmin.isSharedInstanceAvailable() } returns false
        coEvery { rnsTransportAdmin.isHostingSharedInstance() } returns false
        coEvery { settingsRepository.saveIsSharedInstance(any()) } just Runs

        // applyInterfaceChanges() refreshes the persisted snapshot on the
        // initialize() success path. ReticulumConfigSnapshot.write() does real
        // Android Parcel + file I/O, which isn't on the JVM unit-test classpath
        // (Parcel.obtain() throws "not mocked"), so stub the object to a no-op —
        // same boundary-mocking the rest of this test already does for Context.
        // The snapshot's own serialization is covered elsewhere; here we only
        // care about the manager's orchestration.
        mockkObject(ReticulumConfigSnapshot)
        every { ReticulumConfigSnapshot.write(any(), any(), any()) } just Runs

        // Setup manager mocks (start/stop methods)
        every { messageCollector.stopCollecting() } just Runs
        every { messageCollector.startCollecting() } just Runs
        every { autoAnnounceManager.stop() } just Runs
        every { autoAnnounceManager.start() } just Runs
        every { identityResolutionManager.stop() } just Runs
        every { identityResolutionManager.start(any()) } just Runs
        every { propagationNodeManager.stop() } just Runs
        every { propagationNodeManager.start() } just Runs

        manager =
            InterfaceConfigManager(
                context = context,
                rnsCore = rnsCore,
                rnsTransportAdmin = rnsTransportAdmin,
                interfaceRepository = interfaceRepository,
                identityRepository = identityRepository,
                identityKeyProvider = identityKeyProvider,
                conversationRepository = conversationRepository,
                messageCollector = messageCollector,
                database = database,
                settingsRepository = settingsRepository,
                autoAnnounceManager = autoAnnounceManager,
                identityResolutionManager = identityResolutionManager,
                propagationNodeManager = propagationNodeManager,
                transportObserver = transportObserver,
                applicationScope = applicationScope,
            )
    }

    @After
    fun tearDown() {
        // applicationScope handed to the manager is this TestScope's backgroundScope, which
        // no runTest owns. Cancel it before the stubs are dropped so nothing launched there
        // can outlive the class and be pinned on a later runTest in the same fork.
        testScope.backgroundScope.cancel()
        Dispatchers.resetMain()
        unmockkObject(ReticulumConfigSnapshot)
        clearAllMocks()
    }

    // ========== Identity Bail-Out Tests ==========

    @Test
    fun `applyInterfaceChanges - bails when active identity is password-protected`() =
        runTest {
            val identity =
                network.columba.app.data.db.entity.LocalIdentityEntity(
                    identityHash = "aabbccdd",
                    displayName = "Test",
                    destinationHash = "11223344",
                    filePath = "",
                    createdTimestamp = 0L,
                    lastUsedTimestamp = 0L,
                    isActive = true,
                )
            coEvery { identityRepository.getActiveIdentitySync() } returns identity
            coEvery { identityRepository.requiresPassword("aabbccdd") } returns true

            val result = manager.applyInterfaceChanges()

            assertTrue("Should fail when identity requires password", result.isFailure)
            // Service must not be reinitialized without a key.
            coVerify(exactly = 0) { rnsCore.initialize(any()) }
            // is_applying_config must be cleared so a follow-up apply in the same
            // session doesn't short-circuit on a stale flag.
            verify { sharedPrefsEditor.putBoolean("is_applying_config", false) }
        }

    @Test
    fun `applyInterfaceChanges - bails when active identity key cannot be decrypted`() =
        runTest {
            val identity =
                network.columba.app.data.db.entity.LocalIdentityEntity(
                    identityHash = "aabbccdd",
                    displayName = "Test",
                    destinationHash = "11223344",
                    filePath = "",
                    createdTimestamp = 0L,
                    lastUsedTimestamp = 0L,
                    isActive = true,
                )
            coEvery { identityRepository.getActiveIdentitySync() } returns identity
            coEvery { identityRepository.requiresPassword("aabbccdd") } returns false
            coEvery { identityKeyProvider.getDecryptedKeyData("aabbccdd", any()) } returns
                Result.failure(IllegalStateException("Keystore unavailable"))

            val result = manager.applyInterfaceChanges()

            assertTrue("Should fail when key decryption returns failure", result.isFailure)
            // Refusing to start with a null key protects against silently rotating
            // onto a fresh ephemeral identity.
            coVerify(exactly = 0) { rnsCore.initialize(any()) }
            verify { sharedPrefsEditor.putBoolean("is_applying_config", false) }
        }

    // ========== Manager Lifecycle Tests ==========

    @Test
    fun `applyInterfaceChanges - stops managers before service restart`() =
        runTest {
            // When
            val result = manager.applyInterfaceChanges()

            // Then: Should succeed
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)

            // And: All managers should have stop() called
            verify { autoAnnounceManager.stop() }
            verify { identityResolutionManager.stop() }
            verify { propagationNodeManager.stop() }
        }

    @Test
    fun `applyInterfaceChanges - starts managers after successful initialization`() =
        runTest {
            // When
            val result = manager.applyInterfaceChanges()

            // Then: Should succeed
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)

            // And: All managers should have start() called
            verify { autoAnnounceManager.start() }
            verify { identityResolutionManager.start(any()) }
            verify { propagationNodeManager.start() }
        }

    @Test
    fun `applyInterfaceChanges - refreshes config snapshot on successful initialization`() =
        runTest {
            // When
            val result = manager.applyInterfaceChanges()

            // Then: Should succeed
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)

            // And: the persisted snapshot is refreshed so a later OS-driven
            // :reticulum restart self-inits from the just-applied config rather
            // than a stale one. This is the core behavioral fix — assert it
            // explicitly so the call can't be silently dropped.
            verify { ReticulumConfigSnapshot.write(any(), any(), any()) }
        }

    @Test
    fun `applyInterfaceChanges - does not write snapshot when initialization fails`() =
        runTest {
            // Given: initialize() fails
            coEvery { rnsCore.initialize(any()) } returns
                Result.failure(RuntimeException("init failed"))

            // When
            val result = manager.applyInterfaceChanges()

            // Then: apply fails and the snapshot is NOT refreshed — a stale-but-
            // valid snapshot is preferable to one reflecting a config that never
            // came up. Guards that the write stays gated on the onSuccess path.
            assertTrue("applyInterfaceChanges should fail", result.isFailure)
            verify(exactly = 0) { ReticulumConfigSnapshot.write(any(), any(), any()) }
        }

    @Test
    fun `applyInterfaceChanges - managers stopped before collectors and started after`() =
        runTest {
            // When
            val result = manager.applyInterfaceChanges()

            // Then: Should succeed
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)

            // Verify order: stop managers happens early, start managers happens at the end
            coVerifyOrder {
                // Step 1: Stop message collector
                messageCollector.stopCollecting()

                // Step 1b: Stop managers
                autoAnnounceManager.stop()
                identityResolutionManager.stop()
                propagationNodeManager.stop()

                // ... (service restart happens in between) ...

                // Step 11: Start message collector
                messageCollector.startCollecting()

                // Step 12: Start managers
                autoAnnounceManager.start()
                identityResolutionManager.start(any())
                propagationNodeManager.start()
            }
        }

    @Test
    fun `applyInterfaceChanges - stops message collector first`() =
        runTest {
            // When
            val result = manager.applyInterfaceChanges()

            // Then: Should succeed and message collector should be stopped before managers
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            coVerify(ordering = Ordering.ORDERED) {
                messageCollector.stopCollecting()
                autoAnnounceManager.stop()
            }
        }

    @Test
    fun `applyInterfaceChanges - starts message collector before managers`() =
        runTest {
            // When
            val result = manager.applyInterfaceChanges()

            // Then: Should succeed and message collector should be started before managers
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            coVerify(ordering = Ordering.ORDERED) {
                messageCollector.startCollecting()
                autoAnnounceManager.start()
            }
        }

    @Test
    fun `applyInterfaceChanges - propagationNodeManager started with applicationScope`() =
        runTest {
            // When
            val result = manager.applyInterfaceChanges()

            // Then: Should succeed and identityResolutionManager.start() called with scope
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            verify { identityResolutionManager.start(applicationScope) }
        }

    @Test
    fun `applyInterfaceChanges - all three managers are started`() =
        runTest {
            // This test ensures we don't accidentally remove one of the manager start calls

            // When
            val result = manager.applyInterfaceChanges()

            // Then: Should succeed and all three managers should be started
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            verify(exactly = 1) { autoAnnounceManager.start() }
            verify(exactly = 1) { identityResolutionManager.start(any()) }
            verify(exactly = 1) { propagationNodeManager.start() }
        }

    @Test
    fun `applyInterfaceChanges - all three managers are stopped`() =
        runTest {
            // This test ensures we don't accidentally remove one of the manager stop calls

            // When
            val result = manager.applyInterfaceChanges()

            // Then: Should succeed and all three managers should be stopped
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            verify(exactly = 1) { autoAnnounceManager.stop() }
            verify(exactly = 1) { identityResolutionManager.stop() }
            verify(exactly = 1) { propagationNodeManager.stop() }
        }

    // ========== Transport Node Setting Tests ==========

    @Test
    fun `applyInterfaceChanges - loads transport node enabled setting`() =
        runTest {
            // When
            val result = manager.applyInterfaceChanges()

            // Then: Should succeed and load transport node setting from repository
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            coVerify { settingsRepository.getTransportNodeEnabled() }
        }

    @Test
    fun `applyInterfaceChanges - passes transport enabled true to config`() =
        runTest {
            // Given: Transport node is enabled
            coEvery { settingsRepository.getTransportNodeEnabled() } returns true

            // When
            val result = manager.applyInterfaceChanges()

            // Then: Should succeed and config should have enableTransport = true
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            coVerify {
                rnsCore.initialize(
                    match { config ->
                        config.enableTransport == true
                    },
                )
            }
        }

    @Test
    fun `applyInterfaceChanges - passes transport enabled false to config`() =
        runTest {
            // Given: Transport node is disabled
            coEvery { settingsRepository.getTransportNodeEnabled() } returns false

            // When
            val result = manager.applyInterfaceChanges()

            // Then: Should succeed and config should have enableTransport = false
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            coVerify {
                rnsCore.initialize(
                    match { config ->
                        config.enableTransport == false
                    },
                )
            }
        }

    @Test
    fun `applyInterfaceChanges - passes incoming message size limit to config`() =
        runTest {
            // Given: persisted limit from Settings (binary KB)
            coEvery { settingsRepository.getIncomingMessageSizeLimitKb() } returns 131072

            // When
            val result = manager.applyInterfaceChanges()

            // Then: backend receives the limit so it can prime the delivery
            // gate before the first delivery (columba#1106)
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            coVerify {
                rnsCore.initialize(
                    match { config ->
                        config.incomingMessageSizeLimitKb == 131072L
                    },
                )
            }
        }

    // ========== Bulk Restore Tests ==========

    @Test
    fun `applyInterfaceChanges - calls restorePeerIdentities when peer identities exist`() =
        runTest {
            // Given: NativeReticulumProtocol with peer identities
            val serviceRnsCore = mockk<RnsCore>()
            val serviceRnsTransportAdmin = mockk<RnsTransportAdmin>(relaxed = true)
            coEvery { serviceRnsCore.shutdown() } returns Result.success(Unit)
            coEvery { serviceRnsCore.initialize(any()) } returns Result.success(Unit)
            coEvery { serviceRnsCore.restorePeerIdentities(any()) } returns Result.success(5)
            coEvery { serviceRnsCore.restoreAnnounceIdentities(any()) } returns Result.success(0)

            val peerIdentities =
                listOf(
                    Pair("hash1", byteArrayOf(1, 2, 3)),
                    Pair("hash2", byteArrayOf(4, 5, 6)),
                )
            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } returns peerIdentities

            val managerWithServiceProtocol =
                InterfaceConfigManager(
                    context = context,
                    rnsCore = serviceRnsCore,
                    rnsTransportAdmin = serviceRnsTransportAdmin,
                    interfaceRepository = interfaceRepository,
                    identityRepository = identityRepository,
                    identityKeyProvider = identityKeyProvider,
                    conversationRepository = conversationRepository,
                    messageCollector = messageCollector,
                    database = database,
                    settingsRepository = settingsRepository,
                    autoAnnounceManager = autoAnnounceManager,
                    identityResolutionManager = identityResolutionManager,
                    propagationNodeManager = propagationNodeManager,
                    transportObserver = transportObserver,
                    applicationScope = applicationScope,
                )

            // When
            val result = managerWithServiceProtocol.applyInterfaceChanges()

            // Then: Should succeed and restorePeerIdentities should be called
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            coVerify { serviceRnsCore.restorePeerIdentities(peerIdentities) }
        }

    @Test
    fun `applyInterfaceChanges - calls restoreAnnounceIdentities when announces exist`() =
        runTest {
            // Given: NativeReticulumProtocol with announce identities
            val serviceRnsCore = mockk<RnsCore>()
            val serviceRnsTransportAdmin = mockk<RnsTransportAdmin>(relaxed = true)
            coEvery { serviceRnsCore.shutdown() } returns Result.success(Unit)
            coEvery { serviceRnsCore.initialize(any()) } returns Result.success(Unit)
            coEvery { serviceRnsCore.restoreAnnounceIdentities(any()) } returns Result.success(3)
            coEvery { serviceRnsCore.restorePeerIdentities(any()) } returns Result.success(0)

            val announces =
                listOf(
                    AnnounceEntity(
                        destinationHash = "destHash1",
                        peerName = "Test1",
                        publicKey = byteArrayOf(1, 2, 3),
                        appData = null,
                        hops = 1,
                        lastSeenTimestamp = System.currentTimeMillis(),
                        nodeType = "lxmf",
                        receivingInterface = null,
                        aspect = "lxmf.delivery",
                    ),
                    AnnounceEntity(
                        destinationHash = "destHash2",
                        peerName = "Test2",
                        publicKey = byteArrayOf(4, 5, 6),
                        appData = null,
                        hops = 2,
                        lastSeenTimestamp = System.currentTimeMillis(),
                        nodeType = "lxmf",
                        receivingInterface = null,
                        aspect = "lxmf.delivery",
                    ),
                )
            val announceDao = mockk<AnnounceDao>()
            every { database.announceDao() } returns announceDao
            coEvery { announceDao.getAnnouncesBatch(any(), any()) } returns announces

            val managerWithServiceProtocol =
                InterfaceConfigManager(
                    context = context,
                    rnsCore = serviceRnsCore,
                    rnsTransportAdmin = serviceRnsTransportAdmin,
                    interfaceRepository = interfaceRepository,
                    identityRepository = identityRepository,
                    identityKeyProvider = identityKeyProvider,
                    conversationRepository = conversationRepository,
                    messageCollector = messageCollector,
                    database = database,
                    settingsRepository = settingsRepository,
                    autoAnnounceManager = autoAnnounceManager,
                    identityResolutionManager = identityResolutionManager,
                    propagationNodeManager = propagationNodeManager,
                    transportObserver = transportObserver,
                    applicationScope = applicationScope,
                )

            // When
            val result = managerWithServiceProtocol.applyInterfaceChanges()

            // Then: Should succeed and restoreAnnounceIdentities should be called
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            coVerify {
                serviceRnsCore.restoreAnnounceIdentities(
                    match { list ->
                        list.size == 2 &&
                            list[0].first == "destHash1" &&
                            list[1].first == "destHash2"
                    },
                )
            }
        }

    @Test
    fun `applyInterfaceChanges - skips restorePeerIdentities when list is empty`() =
        runTest {
            // Given: NativeReticulumProtocol with no peer identities
            val serviceRnsCore = mockk<RnsCore>()
            val serviceRnsTransportAdmin = mockk<RnsTransportAdmin>(relaxed = true)
            coEvery { serviceRnsCore.shutdown() } returns Result.success(Unit)
            coEvery { serviceRnsCore.initialize(any()) } returns Result.success(Unit)

            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } returns emptyList()

            val managerWithServiceProtocol =
                InterfaceConfigManager(
                    context = context,
                    rnsCore = serviceRnsCore,
                    rnsTransportAdmin = serviceRnsTransportAdmin,
                    interfaceRepository = interfaceRepository,
                    identityRepository = identityRepository,
                    identityKeyProvider = identityKeyProvider,
                    conversationRepository = conversationRepository,
                    messageCollector = messageCollector,
                    database = database,
                    settingsRepository = settingsRepository,
                    autoAnnounceManager = autoAnnounceManager,
                    identityResolutionManager = identityResolutionManager,
                    propagationNodeManager = propagationNodeManager,
                    transportObserver = transportObserver,
                    applicationScope = applicationScope,
                )

            // When
            val result = managerWithServiceProtocol.applyInterfaceChanges()

            // Then: Should succeed and restorePeerIdentities should NOT be called
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            coVerify(exactly = 0) { serviceRnsCore.restorePeerIdentities(any()) }
        }

    @Test
    fun `applyInterfaceChanges - skips restoreAnnounceIdentities when list is empty`() =
        runTest {
            // Given: NativeReticulumProtocol with no announces
            val serviceRnsCore = mockk<RnsCore>()
            val serviceRnsTransportAdmin = mockk<RnsTransportAdmin>(relaxed = true)
            coEvery { serviceRnsCore.shutdown() } returns Result.success(Unit)
            coEvery { serviceRnsCore.initialize(any()) } returns Result.success(Unit)

            val announceDao = mockk<AnnounceDao>()
            every { database.announceDao() } returns announceDao
            coEvery { announceDao.getAnnouncesBatch(any(), any()) } returns emptyList()

            val managerWithServiceProtocol =
                InterfaceConfigManager(
                    context = context,
                    rnsCore = serviceRnsCore,
                    rnsTransportAdmin = serviceRnsTransportAdmin,
                    interfaceRepository = interfaceRepository,
                    identityRepository = identityRepository,
                    identityKeyProvider = identityKeyProvider,
                    conversationRepository = conversationRepository,
                    messageCollector = messageCollector,
                    database = database,
                    settingsRepository = settingsRepository,
                    autoAnnounceManager = autoAnnounceManager,
                    identityResolutionManager = identityResolutionManager,
                    propagationNodeManager = propagationNodeManager,
                    transportObserver = transportObserver,
                    applicationScope = applicationScope,
                )

            // When
            val result = managerWithServiceProtocol.applyInterfaceChanges()

            // Then: Should succeed and restoreAnnounceIdentities should NOT be called
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            coVerify(exactly = 0) { serviceRnsCore.restoreAnnounceIdentities(any()) }
        }

    @Test
    fun `applyInterfaceChanges - continues when restorePeerIdentities fails`() =
        runTest {
            // Given: NativeReticulumProtocol where restorePeerIdentities fails
            val serviceRnsCore = mockk<RnsCore>()
            val serviceRnsTransportAdmin = mockk<RnsTransportAdmin>(relaxed = true)
            coEvery { serviceRnsCore.shutdown() } returns Result.success(Unit)
            coEvery { serviceRnsCore.initialize(any()) } returns Result.success(Unit)
            coEvery { serviceRnsCore.restorePeerIdentities(any()) } returns Result.failure(Exception("Test failure"))
            coEvery { serviceRnsCore.restoreAnnounceIdentities(any()) } returns Result.success(0)

            val peerIdentities = listOf(Pair("hash1", byteArrayOf(1, 2, 3)))
            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } returns peerIdentities

            val managerWithServiceProtocol =
                InterfaceConfigManager(
                    context = context,
                    rnsCore = serviceRnsCore,
                    rnsTransportAdmin = serviceRnsTransportAdmin,
                    interfaceRepository = interfaceRepository,
                    identityRepository = identityRepository,
                    identityKeyProvider = identityKeyProvider,
                    conversationRepository = conversationRepository,
                    messageCollector = messageCollector,
                    database = database,
                    settingsRepository = settingsRepository,
                    autoAnnounceManager = autoAnnounceManager,
                    identityResolutionManager = identityResolutionManager,
                    propagationNodeManager = propagationNodeManager,
                    transportObserver = transportObserver,
                    applicationScope = applicationScope,
                )

            // When
            val result = managerWithServiceProtocol.applyInterfaceChanges()

            // Then: Should still succeed (peer restore failure is not fatal)
            assertTrue("applyInterfaceChanges should succeed even if peer restore fails", result.isSuccess)

            // And: Message collector should still be started
            verify { messageCollector.startCollecting() }
        }

    @Test
    fun `applyInterfaceChanges - continues when restoreAnnounceIdentities fails`() =
        runTest {
            // Given: NativeReticulumProtocol where restoreAnnounceIdentities fails
            val serviceRnsCore = mockk<RnsCore>()
            val serviceRnsTransportAdmin = mockk<RnsTransportAdmin>(relaxed = true)
            coEvery { serviceRnsCore.shutdown() } returns Result.success(Unit)
            coEvery { serviceRnsCore.initialize(any()) } returns Result.success(Unit)
            coEvery { serviceRnsCore.restoreAnnounceIdentities(any()) } returns Result.failure(Exception("Test failure"))
            coEvery { serviceRnsCore.restorePeerIdentities(any()) } returns Result.success(0)

            val announces =
                listOf(
                    AnnounceEntity(
                        destinationHash = "destHash1",
                        peerName = "Test1",
                        publicKey = byteArrayOf(1, 2, 3),
                        appData = null,
                        hops = 1,
                        lastSeenTimestamp = System.currentTimeMillis(),
                        nodeType = "lxmf",
                        receivingInterface = null,
                        aspect = "lxmf.delivery",
                    ),
                )
            val announceDao = mockk<AnnounceDao>()
            every { database.announceDao() } returns announceDao
            coEvery { announceDao.getAnnouncesBatch(any(), any()) } returns announces

            val managerWithServiceProtocol =
                InterfaceConfigManager(
                    context = context,
                    rnsCore = serviceRnsCore,
                    rnsTransportAdmin = serviceRnsTransportAdmin,
                    interfaceRepository = interfaceRepository,
                    identityRepository = identityRepository,
                    identityKeyProvider = identityKeyProvider,
                    conversationRepository = conversationRepository,
                    messageCollector = messageCollector,
                    database = database,
                    settingsRepository = settingsRepository,
                    autoAnnounceManager = autoAnnounceManager,
                    identityResolutionManager = identityResolutionManager,
                    propagationNodeManager = propagationNodeManager,
                    transportObserver = transportObserver,
                    applicationScope = applicationScope,
                )

            // When
            val result = managerWithServiceProtocol.applyInterfaceChanges()

            // Then: Should still succeed (announce restore failure is not fatal)
            assertTrue("applyInterfaceChanges should succeed even if announce restore fails", result.isSuccess)

            // And: Message collector should still be started
            verify { messageCollector.startCollecting() }
        }

    // ========== Shared Instance Status Persistence Tests ==========
    //
    // Regression: the Settings shared-instance banner/toggle is driven by the
    // `isSharedInstance` DataStore flag. That flag was previously only written in
    // unit tests, never in production code, so the banner always displayed
    // "Using Columba's Own Instance" even when connected to a shared instance
    // (e.g. reticulum-android on 127.0.0.1:37428), and toggling "Use Columba's
    // own instance" off restarted the daemon correctly but the UI snapped back
    // to the "own instance" state and appeared stuck.

    @Test
    fun `applyInterfaceChanges - persists shared instance status as false when not shared`() =
        runTest {
            // Given: not connected to a shared instance
            coEvery { rnsTransportAdmin.isSharedInstanceAvailable() } returns false

            // When
            val result = manager.applyInterfaceChanges()

            // Then: Should succeed and persist isSharedInstance = false
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            coVerify(exactly = 1) { settingsRepository.saveIsSharedInstance(false) }
        }

    @Test
    fun `applyInterfaceChanges - persists shared instance status as true when connected to shared instance`() =
        runTest {
            // Given: connected to a shared instance
            coEvery { rnsTransportAdmin.isSharedInstanceAvailable() } returns true

            // When
            val result = manager.applyInterfaceChanges()

            // Then: Should succeed and persist isSharedInstance = true
            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            coVerify(exactly = 1) { settingsRepository.saveIsSharedInstance(true) }
        }

    @Test
    fun `applyInterfaceChanges - does not call saveIsSharedInstance when initialization fails`() =
        runTest {
            // Given: initialize() fails
            coEvery { rnsCore.initialize(any()) } returns
                Result.failure(RuntimeException("init failed"))

            // When
            val result = manager.applyInterfaceChanges()

            // Then: Should fail and NOT persist any shared instance status
            assertTrue("applyInterfaceChanges should fail", result.isFailure)
            coVerify(exactly = 0) { settingsRepository.saveIsSharedInstance(any()) }
        }
}
