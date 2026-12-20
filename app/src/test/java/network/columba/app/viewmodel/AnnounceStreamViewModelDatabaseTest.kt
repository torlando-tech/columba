package network.columba.app.viewmodel

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.room.ExperimentalRoomApi
import androidx.room.MultiInstanceInvalidationService
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.di.DatabaseModule
import network.columba.app.data.repository.Announce
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.BlockedPeerRepository
import network.columba.app.data.repository.ContactRepository
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.model.AnnounceEvent
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.host.di.ServiceDatabaseProvider
import network.columba.app.rns.host.persistence.ServicePersistenceManager
import network.columba.app.rns.host.persistence.ServiceSettingsAccessor
import network.columba.app.service.IdentityResolutionManager
import network.columba.app.service.PropagationNodeManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

/**
 * The service is the announce writer; a screen observes the resulting Room state through the
 * app-process database instance. Two file-backed Room instances with multi-instance invalidation
 * model the service and app processes sharing `columba_database`.
 */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalRoomApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AnnounceStreamViewModelDatabaseTest {
    private companion object {
        const val DB_NAME = "announce_stream_vm_db_test"
        val DESTINATION = "ab".repeat(16)
        val PUBLIC_KEY = ByteArray(32) { 0x42.toByte() }
    }

    private lateinit var context: Context
    private lateinit var serviceDb: ColumbaDatabase
    private lateinit var appDb: ColumbaDatabase
    private lateinit var appRepository: AnnounceRepository
    private lateinit var persistence: ServicePersistenceManager
    private lateinit var managerScope: CoroutineScope
    private lateinit var networkStatus: MutableStateFlow<NetworkStatus>
    private lateinit var announceEvents: MutableSharedFlow<AnnounceEvent>
    private var viewModel: AnnounceStreamViewModel? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(DB_NAME)
        val invalidationContext = MultiInstanceBindContext(context)
        serviceDb = DatabaseModule.buildColumbaDatabase(invalidationContext, DB_NAME)
        appDb = DatabaseModule.buildColumbaDatabase(invalidationContext, DB_NAME)
        mockkObject(ServiceDatabaseProvider)
        every { ServiceDatabaseProvider.getDatabase(any()) } returns serviceDb
        appRepository = AnnounceRepository(appDb.announceDao())
        managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        persistence =
            ServicePersistenceManager(
                context = invalidationContext,
                scope = managerScope,
                settingsAccessor = ServiceSettingsAccessor(invalidationContext),
                startDeliveryReconciliation = false,
            )
        networkStatus = MutableStateFlow(NetworkStatus.INITIALIZING)
        announceEvents = MutableSharedFlow(extraBufferCapacity = 4)
        Dispatchers.setMain(UnconfinedTestDispatcher())
        AnnounceStreamViewModel.updateIntervalMs = 0L
    }

    @After
    fun tearDown() {
        viewModel?.viewModelScope?.cancel()
        viewModel = null
        Dispatchers.resetMain()
        managerScope.cancel()
        unmockkObject(ServiceDatabaseProvider)
        serviceDb.close()
        appDb.close()
        context.deleteDatabase(DB_NAME)
        AnnounceStreamViewModel.updateIntervalMs = 30_000L
    }

    @Test
    fun `cold start screen sees announce persisted by service before screen opens`() =
        runBlocking {
            assertTrue(
                persistence.persistAnnounce(
                    destinationHash = DESTINATION,
                    peerName = "Cold Start Update",
                    publicKey = PUBLIC_KEY,
                    appData = null,
                    hops = 2,
                    timestamp = 1000L,
                    nodeType = "NODE",
                    receivingInterface = "BLE",
                    receivingInterfaceType = "BLE",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = "11".repeat(32),
                    isPathResponse = false,
                ),
            )

            // Service was still starting when the screen opened; it becomes READY after opening.
            viewModel = buildViewModel()
            networkStatus.value = NetworkStatus.READY

            val row =
                withTimeout(5_000L) {
                    checkNotNull(viewModel).getAnnounceFlow(DESTINATION).first { it?.peerName == "Cold Start Update" }
                }
            assertNotNull(row)
            assertEquals("Cold Start Update", row?.peerName)
            assertEquals(1000L, row?.lastSeenTimestamp)
            assertEquals(2, row?.hops)
        }

    @Test
    @Suppress("SleepInsteadOfDelay") // pump Robolectric's paused main looper while waiting on Room
    fun `already-running screen updates while visible and reads latest state after pause`() =
        runBlocking {
            networkStatus.value = NetworkStatus.READY
            val vm = buildViewModel()
            viewModel = vm
            val flow = vm.getAnnounceFlow(DESTINATION)
            val observed = MutableStateFlow<Announce?>(null)
            val initialEmission = CompletableDeferred<Unit>()
            val collectionJob =
                launch(Dispatchers.Unconfined) {
                    flow.collect {
                        observed.value = it
                        initialEmission.complete(Unit)
                    }
                }

            awaitCondition({ initialEmission.isCompleted }, "initial observer subscription must emit")
            assertNull(observed.value)

            assertTrue(
                persistence.persistAnnounce(
                    destinationHash = DESTINATION,
                    peerName = "Visible Update",
                    publicKey = PUBLIC_KEY,
                    appData = null,
                    hops = 2,
                    timestamp = 1000L,
                    nodeType = "NODE",
                    receivingInterface = "BLE",
                    receivingInterfaceType = "BLE",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = "11".repeat(32),
                    isPathResponse = false,
                ),
            )
            awaitCondition(
                { observed.value?.peerName == "Visible Update" },
                "multi-instance invalidation must deliver service write while screen is visible",
            )
            assertEquals(1000L, observed.value?.lastSeenTimestamp)

            // Screen paused: its observer is gone while the service persists a newer packet.
            collectionJob.cancelAndJoin()
            awaitCondition({ observed.value?.peerName == "Visible Update" }, "observer must stay stopped while paused")
            assertTrue(
                persistence.persistAnnounce(
                    destinationHash = DESTINATION,
                    peerName = "Paused Update",
                    publicKey = PUBLIC_KEY,
                    appData = null,
                    hops = 2,
                    timestamp = 2000L,
                    nodeType = "NODE",
                    receivingInterface = "BLE",
                    receivingInterfaceType = "BLE",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = "22".repeat(32),
                    isPathResponse = false,
                ),
            )
            flow.test(timeout = 5.seconds) {
                val paused = awaitItem()
                assertEquals("Paused Update", paused?.peerName)
                assertEquals(2000L, paused?.lastSeenTimestamp)
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun buildViewModel(): AnnounceStreamViewModel {
        val core = mockk<RnsCore>()
        every { core.networkStatus } returns networkStatus.asStateFlow()
        every { core.observeAnnounces() } returns announceEvents.asSharedFlow()
        coEvery { core.isTransportEnabled() } returns false
        coEvery { core.shutdown() } returns Result.success(Unit)
        coEvery { core.getPathTableHashes() } returns emptyList()

        return AnnounceStreamViewModel(
            rnsCore = core,
            announceRepository = appRepository,
            contactRepository = mockk<ContactRepository>(),
            propagationNodeManager = mockk<PropagationNodeManager>(),
            identityRepository = mockk<IdentityRepository>(),
            blockedPeerRepository = mockk<BlockedPeerRepository>(),
            identityResolutionManager = mockk<IdentityResolutionManager>(),
        )
    }

    @Suppress("SleepInsteadOfDelay") // pump Robolectric's paused main looper while waiting on Room
    private fun awaitCondition(
        condition: () -> Boolean,
        message: String,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition() && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue(message, condition())
    }

    /**
     * Robolectric's service registry does not supply a binder for Room's declared
     * [MultiInstanceInvalidationService]. Give both Room instances the real Room service binder so the
     * existing multi-instance invalidation client runs its normal protocol locally.
     */
    private class MultiInstanceBindContext(
        base: Context,
    ) : ContextWrapper(base) {
        private val component = ComponentName(this, MultiInstanceInvalidationService::class.java)
        private val invalidationBinder: IBinder =
            checkNotNull(MultiInstanceInvalidationService().onBind(Intent()))

        override fun getApplicationContext(): Context = this

        override fun bindService(
            service: Intent,
            conn: ServiceConnection,
            flags: Int,
        ): Boolean {
            conn.onServiceConnected(component, invalidationBinder)
            return true
        }

        override fun unbindService(conn: ServiceConnection) {
            conn.onServiceDisconnected(component)
        }
    }
}
