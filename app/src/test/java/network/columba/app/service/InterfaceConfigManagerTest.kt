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
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import network.columba.app.BuildConfig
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
import network.columba.app.startup.IdentityRestorationPolicy
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
    private lateinit var announceDao: AnnounceDao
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
        announceDao = mockk<AnnounceDao>()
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
        every { ReticulumConfigSnapshot.write(any(), any(), any()) } returns true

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

    private fun managerWithRestoringCore(
        serviceRnsCore: RnsCore,
        policy: IdentityRestorationPolicy,
    ): InterfaceConfigManager =
        InterfaceConfigManager(
            context = context,
            rnsCore = serviceRnsCore,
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
            identityRestorationPolicy = policy,
        )

    private fun assertNextManagersStartedOnce() {
        verify(exactly = 1) { messageCollector.startCollecting() }
        verify(exactly = 1) { autoAnnounceManager.start() }
        verify(exactly = 1) { identityResolutionManager.start(applicationScope) }
        verify(exactly = 1) { propagationNodeManager.start() }
    }

    private suspend fun assertRestoreCancellationRestartsManagers(core: RestoringRnsCore) {
        var cancellation: CancellationException? = null
        try {
            managerWithRestoringCore(core, IdentityRestorationPolicy("python"))
                .applyInterfaceChanges()
            error("CancellationException should propagate")
        } catch (e: CancellationException) {
            cancellation = e
        }

        assertNotNull(cancellation)
        assertEquals(1, core.peerRestoreCalls)
        assertNextManagersStartedOnce()
        verify(exactly = 1) { sharedPrefsEditor.putBoolean("is_applying_config", false) }
    }

    private fun assertConsumedPairsEqual(
        expected: List<List<Pair<String, ByteArray>>>,
        actual: List<List<Pair<String, ByteArray>>>,
    ) {
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (expectedBatch, actualBatch) ->
            assertEquals(expectedBatch.size, actualBatch.size)
            expectedBatch.zip(actualBatch).forEach { (expectedPair, actualPair) ->
                assertEquals(expectedPair.first, actualPair.first)
                assertArrayEquals(expectedPair.second, actualPair.second)
            }
        }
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
    fun `onboarding returns after snapshot while peer restoration remains serialized`() =
        runTest {
            val core = RestoringRnsCore()
            val manager = managerWithRestoringCore(core, IdentityRestorationPolicy("python"))
            val restoreStarted = CompletableDeferred<Unit>()
            val releaseRestore = CompletableDeferred<Unit>()
            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } coAnswers {
                restoreStarted.complete(Unit)
                releaseRestore.await()
                emptyList()
            }
            val ready = async { manager.applyForOnboarding() }
            restoreStarted.await()
            runCurrent()
            verify { ReticulumConfigSnapshot.write(any(), any(), any()) }
            assertTrue(ready.isCompleted)
            assertTrue(ready.await().isSuccess)
            verify(exactly = 0) { messageCollector.startCollecting() }

            val next = async { manager.applyInterfaceChanges() }
            runCurrent()
            assertEquals(1, core.initializeCalls)
            assertFalse(next.isCompleted)
            releaseRestore.complete(Unit)
            assertTrue(next.await().isSuccess)
            verify(exactly = 2) { messageCollector.startCollecting() }
        }

    @Test
    fun `onboarding reports initialization and snapshot failures`() =
        runTest {
            every { ReticulumConfigSnapshot.write(any(), any(), any()) } returns false
            assertTrue(manager.applyForOnboarding().isFailure)
            coEvery { rnsCore.initialize(any()) } returns Result.failure(IllegalStateException("init"))
            assertTrue(manager.applyForOnboarding().isFailure)
            verify(exactly = 1) { ReticulumConfigSnapshot.write(any(), any(), any()) }
        }

    @Test
    fun `applyInterfaceChanges - python policy consumes peer page and skips announce batch`() =
        runTest {
            val core = RestoringRnsCore()
            val peerIdentities =
                listOf(
                    Pair("hash1", byteArrayOf(1, 2, 3)),
                    Pair("hash2", byteArrayOf(4, 5, 6)),
                )
            val peerFetchCalls = mutableListOf<Pair<Int, Int>>()
            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } coAnswers {
                peerFetchCalls += firstArg<Int>() to secondArg<Int>()
                peerIdentities
            }

            val result =
                managerWithRestoringCore(core, IdentityRestorationPolicy("python"))
                    .applyInterfaceChanges()

            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            assertEquals(listOf(200 to 0), peerFetchCalls)
            assertEquals(1, core.peerRestoreCalls)
            assertConsumedPairsEqual(listOf(peerIdentities), core.consumedPeerIdentities)
            assertEquals(0, core.announceRestoreCalls)
            coVerify(exactly = 0) { announceDao.getAnnouncesBatch(any(), any()) }
            verify(exactly = 0) { database.announceDao() }
            assertNextManagersStartedOnce()
        }

    @Test
    fun `applyInterfaceChanges - kotlin policy skips peer fetch announce fetch and restoration IPC`() =
        runTest {
            val core = RestoringRnsCore()

            val result =
                managerWithRestoringCore(core, IdentityRestorationPolicy("kotlin"))
                    .applyInterfaceChanges()

            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            coVerify(exactly = 0) { conversationRepository.getPeerIdentitiesBatch(any(), any()) }
            coVerify(exactly = 0) { announceDao.getAnnouncesBatch(any(), any()) }
            verify(exactly = 0) { database.announceDao() }
            assertEquals(0, core.peerRestoreCalls)
            assertEquals(0, core.announceRestoreCalls)
            assertNextManagersStartedOnce()
        }

    @Test
    fun `applyInterfaceChanges - current build flavor policy matches flavor matrix`() =
        runTest {
            val core = RestoringRnsCore()
            val peerIdentities = listOf(Pair("hash1", byteArrayOf(1, 2, 3)))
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
            val peerFetchCalls = mutableListOf<Pair<Int, Int>>()
            var announceFetchCalls = 0
            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } coAnswers {
                peerFetchCalls += firstArg<Int>() to secondArg<Int>()
                peerIdentities
            }
            coEvery { announceDao.getAnnouncesBatch(any(), any()) } coAnswers {
                announceFetchCalls++
                announces
            }

            val result =
                managerWithRestoringCore(core, IdentityRestorationPolicy(BuildConfig.RNS_IMPL))
                    .applyInterfaceChanges()

            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            when (BuildConfig.RNS_IMPL) {
                "kotlin" -> {
                    assertEquals(0, peerFetchCalls.size)
                    assertEquals(0, announceFetchCalls)
                    assertEquals(0, core.peerRestoreCalls)
                    assertEquals(0, core.announceRestoreCalls)
                }
                "python" -> {
                    assertEquals(listOf(200 to 0), peerFetchCalls)
                    assertEquals(1, core.peerRestoreCalls)
                    assertConsumedPairsEqual(listOf(peerIdentities), core.consumedPeerIdentities)
                    assertEquals(0, announceFetchCalls)
                    assertEquals(0, core.announceRestoreCalls)
                }
                else -> error("Unexpected BuildConfig.RNS_IMPL=${BuildConfig.RNS_IMPL}")
            }
            coVerify(exactly = 0) { announceDao.getAnnouncesBatch(any(), any()) }
            verify(exactly = 0) { database.announceDao() }
            assertNextManagersStartedOnce()
        }

    @Test
    fun `applyInterfaceChanges - future policy preserves peer and announce restoration`() =
        runTest {
            val core = RestoringRnsCore()
            val peerIdentities =
                listOf(
                    Pair("hash1", byteArrayOf(1, 2, 3)),
                    Pair("hash2", byteArrayOf(4, 5, 6)),
                )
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
            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } returns peerIdentities
            coEvery { announceDao.getAnnouncesBatch(any(), any()) } returns announces

            val result =
                managerWithRestoringCore(core, IdentityRestorationPolicy("future"))
                    .applyInterfaceChanges()

            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            assertEquals(1, core.peerRestoreCalls)
            assertConsumedPairsEqual(listOf(peerIdentities), core.consumedPeerIdentities)
            assertEquals(1, core.announceRestoreCalls)
            assertConsumedPairsEqual(
                listOf(
                    listOf(
                        "destHash1" to byteArrayOf(1, 2, 3),
                        "destHash2" to byteArrayOf(4, 5, 6),
                    ),
                ),
                core.consumedAnnounceIdentities,
            )
            assertNextManagersStartedOnce()
        }

    @Test
    fun `applyInterfaceChanges - python policy empty peer page starts managers once`() =
        runTest {
            val core = RestoringRnsCore()
            val peerFetchCalls = mutableListOf<Pair<Int, Int>>()
            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } coAnswers {
                peerFetchCalls += firstArg<Int>() to secondArg<Int>()
                emptyList()
            }

            val result =
                managerWithRestoringCore(core, IdentityRestorationPolicy("python"))
                    .applyInterfaceChanges()

            assertTrue("applyInterfaceChanges should succeed", result.isSuccess)
            assertEquals(listOf(200 to 0), peerFetchCalls)
            assertEquals(0, core.peerRestoreCalls)
            coVerify(exactly = 0) { announceDao.getAnnouncesBatch(any(), any()) }
            verify(exactly = 0) { database.announceDao() }
            assertNextManagersStartedOnce()
        }

    @Test
    fun `applyInterfaceChanges - peer restore failure stays nonfatal under python policy`() =
        runTest {
            val core = RestoringRnsCore()
            core.peerRestoreHandler = { Result.failure(IllegalStateException("Test failure")) }
            val peerIdentities = listOf(Pair("hash1", byteArrayOf(1, 2, 3)))
            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } returns peerIdentities

            val result =
                managerWithRestoringCore(core, IdentityRestorationPolicy("python"))
                    .applyInterfaceChanges()

            assertTrue("peer restore failure must not fail apply", result.isSuccess)
            assertEquals(1, core.peerRestoreCalls)
            assertConsumedPairsEqual(listOf(peerIdentities), core.consumedPeerIdentities)
            assertEquals(0, core.announceRestoreCalls)
            assertNextManagersStartedOnce()
        }

    @Test
    fun `applyInterfaceChanges - announce restore failure stays nonfatal under future policy`() =
        runTest {
            val core = RestoringRnsCore()
            core.announceRestoreHandler = { Result.failure(IllegalStateException("Test failure")) }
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
            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } returns emptyList()
            coEvery { announceDao.getAnnouncesBatch(any(), any()) } returns announces

            val result =
                managerWithRestoringCore(core, IdentityRestorationPolicy("future"))
                    .applyInterfaceChanges()

            assertTrue("announce restore failure must not fail apply", result.isSuccess)
            assertEquals(0, core.peerRestoreCalls)
            assertEquals(1, core.announceRestoreCalls)
            assertConsumedPairsEqual(
                listOf(listOf("destHash1" to byteArrayOf(1, 2, 3))),
                core.consumedAnnounceIdentities,
            )
            assertNextManagersStartedOnce()
        }

    @Test
    fun `applyInterfaceChanges - direct restore cancellation propagates after restarting managers and clears apply flag`() =
        runTest {
            val core = RestoringRnsCore()
            core.peerRestoreHandler = { throw CancellationException("cancel restore") }
            val peerIdentities = listOf(Pair("hash1", byteArrayOf(1, 2, 3)))
            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } returns peerIdentities

            assertRestoreCancellationRestartsManagers(core)
        }

    @Test
    fun `applyInterfaceChanges - returned restore cancellation propagates after restarting managers and clears apply flag`() =
        runTest {
            val core = RestoringRnsCore()
            core.peerRestoreHandler = { Result.failure(CancellationException("cancel restore result")) }
            val peerIdentities = listOf(Pair("hash1", byteArrayOf(1, 2, 3)))
            coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } returns peerIdentities

            assertRestoreCancellationRestartsManagers(core)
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

    @Test
    fun `confirmStartupSnapshot writes and advances revision when no newer apply completed`() =
        runTest {
            val config =
                network.columba.app.rns.api.model.ReticulumConfig(
                    storagePath = "/tmp",
                    enabledInterfaces = emptyList(),
                )
            val revisionBefore = manager.currentApplyRevision()

            val written =
                manager.confirmStartupSnapshot(
                    config = config,
                    identityHashHex = "identity-hash",
                    expectedRevision = revisionBefore,
                )

            assertTrue("current revision startup snapshot must be written", written)
            assertEquals(revisionBefore + 1, manager.currentApplyRevision())
            verify(exactly = 1) {
                ReticulumConfigSnapshot.write(context, config, "identity-hash")
            }
        }

    @Test
    fun `confirmStartupSnapshot skips stale startup config after a newer apply completes`() =
        runTest {
            val staleStartupConfig =
                network.columba.app.rns.api.model.ReticulumConfig(
                    storagePath = "/tmp",
                    enabledInterfaces = emptyList(),
                )
            val startupRevision = manager.currentApplyRevision()
            val applyResult = manager.applyInterfaceChanges()
            assertTrue("newer apply should succeed", applyResult.isSuccess)
            val revisionAfterApply = manager.currentApplyRevision()
            assertTrue("apply must advance the snapshot revision", revisionAfterApply > startupRevision)

            val written =
                manager.confirmStartupSnapshot(
                    config = staleStartupConfig,
                    identityHashHex = null,
                    expectedRevision = startupRevision,
                )

            assertFalse("stale startup snapshot must be skipped", written)
            assertEquals(revisionAfterApply, manager.currentApplyRevision())
            verify(exactly = 0) {
                ReticulumConfigSnapshot.write(context, staleStartupConfig, null)
            }
        }

    @Test
    fun `conditional apply skips without touching backend when guard denies`() =
        runTest {
            val outcome = manager.applyInterfaceChangesIfAllowed(allow = { false })

            assertEquals(InterfaceConfigManager.GuardedApplyOutcome.SKIPPED, outcome)
            coVerify(exactly = 0) { rnsCore.shutdown() }
            coVerify(exactly = 0) { rnsCore.initialize(any()) }
            verify(exactly = 0) { messageCollector.stopCollecting() }
        }

    @Test
    fun `apply reports snapshot write failure but keeps live revision and repairs on retry`() =
        runTest {
            val startupRevision = manager.currentApplyRevision()
            val staleConfig =
                network.columba.app.rns.api.model.ReticulumConfig(
                    storagePath = "/tmp",
                    enabledInterfaces = emptyList(),
                )
            val appliedConfigSlot = slot<network.columba.app.rns.api.model.ReticulumConfig>()
            every { ReticulumConfigSnapshot.write(any(), any(), any()) } returns false
            every {
                ReticulumConfigSnapshot.write(any(), capture(appliedConfigSlot), any())
            } returns false

            val applyResult = manager.applyInterfaceChanges()

            assertTrue("snapshot persistence failure must be reported", applyResult.isFailure)
            val liveRevision = manager.currentApplyRevision()
            assertTrue("live ownership must advance despite write failure", liveRevision > startupRevision)
            val appliedConfig = appliedConfigSlot.captured

            val staleWritten =
                manager.confirmStartupSnapshot(
                    config = staleConfig,
                    identityHashHex = "identity-hash",
                    expectedRevision = startupRevision,
                )
            assertFalse("older startup completion must not overwrite the live config", staleWritten)
            verify(exactly = 0) {
                ReticulumConfigSnapshot.write(context, staleConfig, "identity-hash")
            }

            every { ReticulumConfigSnapshot.write(any(), any(), any()) } returns true
            assertTrue("subsequent successful write must repair persistence", manager.retryPersistLiveSnapshot())
            assertEquals("retry must not disturb live ownership", liveRevision, manager.currentApplyRevision())
            verify(exactly = 2) {
                ReticulumConfigSnapshot.write(context, appliedConfig, null)
            }
        }

    @Test
    fun `conditional apply revalidates session before teardown and keeps backend running`() =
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
            val gate = CompletableDeferred<Unit>()
            val entered = CompletableDeferred<Unit>()
            coEvery { identityRepository.getActiveIdentitySync() } returns identity
            coEvery { identityKeyProvider.getDecryptedKeyData("aabbccdd", any()) } coAnswers {
                entered.complete(Unit)
                gate.await()
                Result.success(ByteArray(64))
            }
            var callActive = false
            val job =
                async {
                    manager.applyInterfaceChangesIfAllowed(allow = { !callActive })
                }
            runCurrent()
            entered.await()
            callActive = true
            gate.complete(Unit)
            advanceUntilIdle()

            val outcome = job.await()

            assertEquals(InterfaceConfigManager.GuardedApplyOutcome.SKIPPED, outcome)
            coVerify(exactly = 0) { rnsCore.shutdown() }
            coVerify(exactly = 0) { rnsCore.initialize(any()) }
            coVerify(exactly = 0) { settingsRepository.saveIsSharedInstance(any()) }
            assertNextManagersStartedOnce()
        }

    @Test
    fun `conditional apply forwards exact discovery values read for the restart`() =
        runTest {
            coEvery { settingsRepository.getAutoconnectDiscoveredCount() } returns 7
            coEvery { settingsRepository.getAutoconnectInterfaceMode() } returns "wifi"
            var reportedCount = -1
            var reportedMode: String? = "missing"

            val outcome =
                manager.applyInterfaceChangesIfAllowed(
                    allow = { true },
                    onAppliedConfig = { count, mode ->
                        reportedCount = count
                        reportedMode = mode
                    },
                )

            assertEquals(InterfaceConfigManager.GuardedApplyOutcome.APPLIED, outcome)
            assertEquals(7, reportedCount)
            assertEquals("wifi", reportedMode)
        }
}
