package network.columba.app.startup

import android.app.ActivityManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import network.columba.app.data.crypto.IdentityKeyProvider
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.dao.AnnounceDao
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.repository.InterfaceRepository
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsError
import network.columba.app.rns.api.RnsException
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelephony
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.rns.api.model.CallState
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.api.model.PropagationState
import network.columba.app.rns.api.model.ReticulumConfig
import network.columba.app.rns.api.model.VoiceCallState
import network.columba.app.rns.api.model.hasEquivalentInterfacesTo
import network.columba.app.rns.host.manager.CurrentTransport
import network.columba.app.rns.host.persistence.BackendInitializer
import network.columba.app.rns.host.persistence.BackendInitializer.InitOutcome
import network.columba.app.rns.host.persistence.ReticulumConfigSnapshot
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.service.manager.InterfaceTransportObserver
import network.columba.app.service.AutoAnnounceManager
import network.columba.app.service.IdentityResolutionManager
import network.columba.app.service.MessageCollector
import network.columba.app.service.PropagationNodeManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class StartupSnapshotRaceIntegrationTest {
    private lateinit var applicationContext: Context
    private lateinit var identityRepository: IdentityRepository
    private lateinit var keyProvider: IdentityKeyProvider

    @Before
    fun setUp() {
        applicationContext = ApplicationProvider.getApplicationContext()
        ReticulumConfigSnapshot.clear(applicationContext)
        ConfigApplyFlagManager(applicationContext).clearFlag()
        identityRepository = mockk()
        keyProvider = mockk()
        coEvery { identityRepository.getActiveIdentitySync() } returns null
    }

    @After
    fun tearDown() {
        ConfigApplyFlagManager(applicationContext).clearFlag()
        ReticulumConfigSnapshot.clear(applicationContext)
        io.mockk.clearAllMocks()
    }

    private fun configA(storagePath: String = "/data/data/test/files/reticulum") =
        ReticulumConfig(
            storagePath = storagePath,
            enabledInterfaces =
                listOf(
                    InterfaceConfig.AutoInterface(name = "auto", enabled = true),
                    InterfaceConfig.TCPClient(
                        name = "tcp-x",
                        enabled = true,
                        targetHost = "127.0.0.1",
                        targetPort = 4242,
                    ),
                ),
        )

    private fun configB(storagePath: String = "/data/data/test/files/reticulum") =
        configA(storagePath).copy(
            enabledInterfaces =
                configA(storagePath).enabledInterfaces +
                    InterfaceConfig.TCPClient(
                        name = "tcp-y",
                        enabled = true,
                        targetHost = "127.0.0.1",
                        targetPort = 4243,
                    ),
        )

    private class FakeBackend(
        private val enterGate: CompletableDeferred<Unit>? = null,
        private val enteredSignal: CompletableDeferred<Unit>? = null,
    ) {
        private val initMutex = Mutex()
        val core: RnsCore = mockk()
        val backend: RnsBackend = mockk()
        var running: List<InterfaceConfig>? = null
        var initializeCalls: Int = 0
        var shutdownCalls: Int = 0

        init {
            every { backend.core } returns core
            coEvery { core.initialize(any()) } coAnswers {
                initMutex.withLock {
                    val requested = firstArg<ReticulumConfig>()
                    initializeCalls++
                    enteredSignal?.complete(Unit)
                    enterGate?.await()
                    val current = running
                    if (current == null) {
                        running = requested.enabledInterfaces
                        Result.success(Unit)
                    } else if (requested.hasEquivalentInterfacesTo(current)) {
                        Result.success(Unit)
                    } else {
                        Result.failure(RnsException(RnsError.RunningConfigConflict))
                    }
                }
            }
            coEvery { core.shutdown() } coAnswers {
                initMutex.withLock {
                    shutdownCalls++
                    running = null
                    Result.success(Unit)
                }
            }
        }
    }

    private fun createManager(
        core: RnsCore,
        desiredInterfaces: List<InterfaceConfig>,
        scope: CoroutineScope,
    ): InterfaceConfigManager {
        val realContext = applicationContext
        val activityManager = mockk<ActivityManager>()
        every { activityManager.runningAppProcesses } returns emptyList()
        val context = spyk(realContext)
        every { context.getSystemService(any()) } returns activityManager
        every { context.startForegroundService(any()) } returns null
        every { context.startService(any()) } returns null

        val rnsTransportAdmin = mockk<RnsTransportAdmin>()
        coEvery { rnsTransportAdmin.isSharedInstanceAvailable() } returns false
        coEvery { rnsTransportAdmin.isHostingSharedInstance() } returns false

        val interfaceRepository = mockk<InterfaceRepository>()
        every { interfaceRepository.enabledInterfaces } returns flowOf(desiredInterfaces)

        val conversationRepository = mockk<ConversationRepository>()
        coEvery { conversationRepository.getPeerIdentitiesBatch(any(), any()) } returns emptyList()

        val settingsRepository = mockk<SettingsRepository>()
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
        coEvery { settingsRepository.saveIsSharedInstance(any()) } just Runs

        val messageCollector = mockk<MessageCollector>()
        val autoAnnounceManager = mockk<AutoAnnounceManager>()
        val identityResolutionManager = mockk<IdentityResolutionManager>()
        val propagationNodeManager = mockk<PropagationNodeManager>()
        every { messageCollector.stopCollecting() } just Runs
        every { messageCollector.startCollecting() } just Runs
        every { autoAnnounceManager.stop() } just Runs
        every { autoAnnounceManager.start() } just Runs
        every { identityResolutionManager.stop() } just Runs
        every { identityResolutionManager.start(any()) } just Runs
        every { propagationNodeManager.stop() } just Runs
        every { propagationNodeManager.start() } just Runs

        val database = mockk<ColumbaDatabase>()
        val announceDao = mockk<AnnounceDao>()
        every { database.announceDao() } returns announceDao
        coEvery { announceDao.getAnnouncesBatch(any(), any()) } returns emptyList()

        val transportObserver = mockk<InterfaceTransportObserver>()
        every { transportObserver.snapshotTransport() } returns CurrentTransport.WIFI_LIKE

        return InterfaceConfigManager(
            context = context,
            rnsCore = core,
            rnsTransportAdmin = rnsTransportAdmin,
            interfaceRepository = interfaceRepository,
            identityRepository = identityRepository,
            identityKeyProvider = keyProvider,
            conversationRepository = conversationRepository,
            messageCollector = messageCollector,
            database = database,
            settingsRepository = settingsRepository,
            autoAnnounceManager = autoAnnounceManager,
            identityResolutionManager = identityResolutionManager,
            propagationNodeManager = propagationNodeManager,
            transportObserver = transportObserver,
            applicationScope = scope,
            identityRestorationPolicy = IdentityRestorationPolicy("kotlin"),
        )
    }

    private fun reconciler(manager: InterfaceConfigManager): StartupConfigReconciler {
        // Use the real flag manager: InterfaceConfigManager owns the apply flag
        // while running, so a mock that always reports false would hide the
        // self-blocking pre-teardown guard.
        val flagManager = ConfigApplyFlagManager(applicationContext)
        val telephony = mockk<RnsTelephony>()
        coEvery { telephony.getCallState() } returns
            Result.success(
                VoiceCallState(
                    status = "idle",
                    isActive = false,
                    isMuted = false,
                    remoteIdentity = null,
                    profile = null,
                ),
            )
        every { telephony.callState } returns MutableStateFlow(CallState.Idle)
        val lxmf = mockk<RnsLxmf>()
        coEvery { lxmf.getPropagationState() } returns Result.success(PropagationState.IDLE)
        every { lxmf.propagationStateFlow } returns MutableSharedFlow()
        coEvery { lxmf.hasActiveTransfers() } returns Result.success(false)
        every { lxmf.observeTransferProgress() } returns emptyFlow()
        every { lxmf.observeDeliveryStatus() } returns emptyFlow()
        return StartupConfigReconciler(
            interfaceConfigManager = manager,
            configApplyFlagManager = flagManager,
            rnsTelephony = telephony,
            rnsLxmf = lxmf,
        )
    }

    private fun persistedInterfaces(): List<InterfaceConfig>? =
        ReticulumConfigSnapshot.read(applicationContext)?.configWithoutKey?.enabledInterfaces

    @Test
    fun `service-first stale snapshot is corrected to B with one apply and headless restart accepts B`() =
        runTest {
            val staleA = configA()
            assertTrue(ReticulumConfigSnapshot.write(applicationContext, staleA, "abcd1234"))
            coEvery { keyProvider.getDecryptedKeyData("abcd1234") } returns Result.success(ByteArray(64))

            val serviceCore = FakeBackend()
            val serviceInitializer = BackendInitializer(applicationContext, identityRepository, keyProvider)
            assertEquals(InitOutcome.INITIALIZED, serviceInitializer.initializeFromSnapshot(serviceCore.backend))
            assertEquals(staleA.enabledInterfaces, serviceCore.running)

            val manager = createManager(serviceCore.core, configB().enabledInterfaces, backgroundScope)
            val startupRevision = manager.currentApplyRevision()
            val uiConfig = configB()
            val uiResult = serviceCore.core.initialize(uiConfig)
            assertTrue(
                "UI initialize against service-owned A must report conflict, got $uiResult",
                uiResult.exceptionOrNull() is RnsException &&
                    (uiResult.exceptionOrNull() as RnsException).error is RnsError.RunningConfigConflict,
            )

            val correction = reconciler(manager).reconcile(expectedRevision = startupRevision)

            assertEquals(StartupConfigReconciler.Outcome.APPLIED, correction)
            assertEquals(uiConfig.enabledInterfaces, serviceCore.running)
            assertEquals("at most one corrective restart", 1, serviceCore.shutdownCalls)
            assertEquals(uiConfig.enabledInterfaces, persistedInterfaces())
            assertEquals(startupRevision + 1, manager.currentApplyRevision())

            val staleLateWrite =
                manager.confirmStartupSnapshot(
                    config = staleA,
                    identityHashHex = "abcd1234",
                    expectedRevision = startupRevision,
                )
            assertFalse("late stale startup completion must be rejected", staleLateWrite)
            assertEquals(uiConfig.enabledInterfaces, persistedInterfaces())

            val headlessCore = FakeBackend()
            val headlessInitializer = BackendInitializer(applicationContext, identityRepository, keyProvider)
            assertEquals(InitOutcome.INITIALIZED, headlessInitializer.initializeFromSnapshot(headlessCore.backend))
            assertEquals("headless restart must load corrected B", uiConfig.enabledInterfaces, headlessCore.running)
            assertEquals(uiConfig.enabledInterfaces, persistedInterfaces())
        }

    @Test
    fun `snapshot write failure keeps live B and retry repairs headless startup`() =
        runTest {
            val staleA = configA()
            assertTrue(ReticulumConfigSnapshot.write(applicationContext, staleA, "abcd1234"))
            mockkObject(ReticulumConfigSnapshot)
            try {
                every { ReticulumConfigSnapshot.write(any(), any(), any()) } returns false
                val core = FakeBackend()
                val manager = createManager(core.core, configB().enabledInterfaces, backgroundScope)
                val startupRevision = manager.currentApplyRevision()

                val applyResult = manager.applyInterfaceChanges()

                assertTrue("snapshot persistence failure must be reported", applyResult.isFailure)
                assertEquals(configB().enabledInterfaces, core.running)
                val liveRevision = manager.currentApplyRevision()
                assertTrue("live ownership must advance despite the write failure", liveRevision > startupRevision)

                val staleWrite =
                    manager.confirmStartupSnapshot(staleA, "abcd1234", expectedRevision = startupRevision)
                assertFalse("older startup completion cannot overwrite live B", staleWrite)
                assertEquals("failed write leaves stale A on disk", staleA.enabledInterfaces, persistedInterfaces())

                unmockkObject(ReticulumConfigSnapshot)
                assertTrue("retry persists the live config", manager.retryPersistLiveSnapshot())
                assertEquals(configB().enabledInterfaces, persistedInterfaces())
                assertEquals("retry must not change live ownership", liveRevision, manager.currentApplyRevision())

                val headlessCore = FakeBackend()
                val headlessInitializer = BackendInitializer(applicationContext, identityRepository, keyProvider)
                assertEquals(InitOutcome.INITIALIZED, headlessInitializer.initializeFromSnapshot(headlessCore.backend))
                assertEquals("headless startup must load repaired B", configB().enabledInterfaces, headlessCore.running)
            } finally {
                runCatching { unmockkObject(ReticulumConfigSnapshot) }
            }
        }

    @Test
    fun `ui-first running B rejects stale snapshot A and publishes B without corrective restart`() =
        runTest {
            val staleA = configA()
            assertTrue(ReticulumConfigSnapshot.write(applicationContext, staleA, identityHashHex = null))

            val core = FakeBackend()
            val manager = createManager(core.core, configB().enabledInterfaces, backgroundScope)
            val startupRevision = manager.currentApplyRevision()
            val uiConfig = configB()
            assertTrue("UI initialize must win", core.core.initialize(uiConfig).isSuccess)
            assertEquals(uiConfig.enabledInterfaces, core.running)

            val serviceInitializer = BackendInitializer(applicationContext, identityRepository, keyProvider)
            assertEquals(
                InitOutcome.CONFIG_CONFLICT,
                serviceInitializer.initializeFromSnapshot(core.backend),
            )
            assertEquals("stale service snapshot must not replace live B", uiConfig.enabledInterfaces, core.running)
            assertEquals(0, core.shutdownCalls)

            assertTrue(
                "UI must publish its winning startup config",
                manager.confirmStartupSnapshot(uiConfig, identityHashHex = null, expectedRevision = startupRevision),
            )
            assertEquals(uiConfig.enabledInterfaces, persistedInterfaces())

            val staleLateWrite =
                manager.confirmStartupSnapshot(staleA, identityHashHex = null, expectedRevision = startupRevision)
            assertFalse("late stale startup completion must be rejected", staleLateWrite)
            assertEquals(uiConfig.enabledInterfaces, persistedInterfaces())

            val headlessCore = FakeBackend()
            val headlessInitializer = BackendInitializer(applicationContext, identityRepository, keyProvider)
            assertEquals(InitOutcome.INITIALIZED, headlessInitializer.initializeFromSnapshot(headlessCore.backend))
            assertEquals(uiConfig.enabledInterfaces, headlessCore.running)
        }

    @Test
    fun `overlapping initializations keep UI-owned B live and never let stale A roll back snapshot`() =
        runTest {
            val staleA = configA()
            assertTrue(ReticulumConfigSnapshot.write(applicationContext, staleA, "abcd1234"))

            val keyGate = CompletableDeferred<Unit>()
            val keyEntered = CompletableDeferred<Unit>()
            coEvery { keyProvider.getDecryptedKeyData("abcd1234") } coAnswers {
                keyEntered.complete(Unit)
                keyGate.await()
                Result.success(ByteArray(64))
            }

            val initializeGate = CompletableDeferred<Unit>()
            val initializeEntered = CompletableDeferred<Unit>()
            val core = FakeBackend(enterGate = initializeGate, enteredSignal = initializeEntered)
            val manager = createManager(core.core, configB().enabledInterfaces, backgroundScope)
            val startupRevision = manager.currentApplyRevision()
            val uiConfig = configB()

            val uiJob = async { core.core.initialize(uiConfig) }
            advanceUntilIdle()
            initializeEntered.await()

            val serviceInitializer = BackendInitializer(applicationContext, identityRepository, keyProvider)
            val serviceJob = async { serviceInitializer.initializeFromSnapshot(core.backend) }
            advanceUntilIdle()
            keyEntered.await()

            initializeGate.complete(Unit)
            advanceUntilIdle()
            keyGate.complete(Unit)
            advanceUntilIdle()

            assertTrue("UI initialize must win overlapping race", uiJob.await().isSuccess)
            assertEquals("stale snapshot initializer must lose", InitOutcome.CONFIG_CONFLICT, serviceJob.await())
            assertEquals(uiConfig.enabledInterfaces, core.running)
            assertEquals(0, core.shutdownCalls)

            assertTrue(
                manager.confirmStartupSnapshot(uiConfig, identityHashHex = null, expectedRevision = startupRevision),
            )
            assertEquals(uiConfig.enabledInterfaces, persistedInterfaces())

            val staleLateWrite =
                manager.confirmStartupSnapshot(staleA, identityHashHex = "abcd1234", expectedRevision = startupRevision)
            assertFalse("late stale startup completion must be rejected", staleLateWrite)
            assertEquals(uiConfig.enabledInterfaces, persistedInterfaces())

            val headlessCore = FakeBackend()
            val headlessInitializer = BackendInitializer(applicationContext, identityRepository, keyProvider)
            assertEquals(InitOutcome.INITIALIZED, headlessInitializer.initializeFromSnapshot(headlessCore.backend))
            assertEquals(uiConfig.enabledInterfaces, headlessCore.running)
        }
}
