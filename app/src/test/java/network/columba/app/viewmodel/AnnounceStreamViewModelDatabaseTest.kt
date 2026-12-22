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
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import network.columba.app.data.crypto.IdentityKeyEncryptor
import network.columba.app.data.crypto.IdentityKeyMigrator
import network.columba.app.data.crypto.IdentityKeyProvider
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.entity.AnnounceEntity
import network.columba.app.data.db.entity.BlockedPeerEntity
import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.db.entity.ContactStatus
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.db.entity.PeerActivityType
import network.columba.app.data.di.DatabaseModule
import network.columba.app.data.model.InterfaceType
import network.columba.app.data.repository.Announce
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.BlockedPeerRepository
import network.columba.app.data.repository.ContactRepository
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.data.storage.AttachmentStorageManager
import network.columba.app.data.util.HashUtils
import network.columba.app.notifications.NotificationHelper
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelemetry
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.model.AnnounceEvent
import network.columba.app.rns.api.model.DeliveryStatusUpdate
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.LinkEvent
import network.columba.app.rns.api.model.LocationTelemetry
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.model.NodeType
import network.columba.app.rns.api.model.ReceivedMessage
import network.columba.app.rns.api.util.AppDataParser
import network.columba.app.rns.api.util.Aspects
import network.columba.app.rns.api.util.PropagationTransferLimitParser
import network.columba.app.rns.api.util.toHex
import network.columba.app.rns.host.di.ServiceDatabaseProvider
import network.columba.app.rns.host.notifications.ServiceMessageNotifier
import network.columba.app.rns.host.persistence.PeerActivityCollector
import network.columba.app.rns.host.persistence.ServicePersistenceManager
import network.columba.app.rns.host.persistence.ServiceSettingsAccessor
import network.columba.app.rns.host.util.PeerNameResolver
import network.columba.app.service.IdentityResolutionManager
import network.columba.app.service.MessageCollector
import network.columba.app.service.PropagationNodeManager
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.msgpack.core.MessagePack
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
        const val ACTIVE_IDENTITY_HASH = "active_identity_for_recovery_0001"
        const val ACTIVE_DESTINATION = "local_destination_for_recovery"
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
    private val appCollectors = mutableListOf<MessageCollector>()
    private val collectionJobs = mutableListOf<Job>()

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
        appCollectors.forEach { it.stopCollecting() }
        appCollectors.clear()
        collectionJobs.forEach { it.cancel() }
        collectionJobs.clear()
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
    fun `empty discovery stream counts metadata-only peer arrival without advancing activity`() =
        runBlocking {
            networkStatus.value = NetworkStatus.READY
            val vm = buildViewModel()
            viewModel = vm
            val destination = "6a".repeat(16)

            vm.newAnnounceCount.test(timeout = 5.seconds) {
                assertEquals(0, awaitItem())
                appRepository.saveAnnounceMetadata(
                    destinationHash = destination,
                    peerName = "Path Peer",
                    publicKey = ByteArray(32) { 0x6A.toByte() },
                    appData = null,
                    hops = 2,
                    timestamp = 1_000L,
                    nodeType = NodeType.PEER.name,
                    receivingInterface = "TCPClientInterface[Path]",
                    receivingInterfaceType = InterfaceType.TCP_CLIENT.storageName,
                    aspect = Aspects.LXMF_DELIVERY,
                )
                assertEquals(1, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            val row = requireNotNull(appDb.announceDao().getAnnounce(destination))
            assertEquals("Path Peer", row.peerName)
            assertEquals(0L, row.lastSeenTimestamp)
            val sighting = appDb.announceDao().getRecentInterfaceSightings(destination, 0L).first().single()
            assertEquals(0L, sighting.lastSeenTimestamp)
            assertNull(serviceDb.peerActivityDao().getActivity(destination))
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

    private data class AppHarness(
        val collector: MessageCollector,
        val notificationCalls: MutableStateFlow<Int>,
    )

    private suspend fun insertActiveIdentity() {
        serviceDb
            .localIdentityDao()
            .insert(
                LocalIdentityEntity(
                    identityHash = ACTIVE_IDENTITY_HASH,
                    displayName = "Local",
                    destinationHash = ACTIVE_DESTINATION,
                    filePath = "/tmp/local",
                    createdTimestamp = 1L,
                    lastUsedTimestamp = 1L,
                    isActive = true,
                ),
            )
    }

    private suspend fun awaitFlowSubscription(flow: MutableSharedFlow<*>) {
        withTimeout(5_000L) {
            while (flow.subscriptionCount.value == 0) delay(10)
        }
    }

    private suspend fun awaitEventually(
        message: String,
        condition: suspend () -> Boolean,
    ) {
        withTimeout(5_000L) {
            while (!condition()) delay(20)
            assertTrue(message, condition())
        }
    }

    private fun packetId(event: AnnounceEvent): String =
        "announce:${event.announcePacketHash!!.toHex()}"

    private fun rowCount(table: String): Int =
        serviceDb.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    private fun dropTrigger(name: String) {
        serviceDb.openHelper.writableDatabase.execSQL("DROP TRIGGER IF EXISTS $name")
    }

    private fun installFailIdentityTrigger(
        name: String,
        identityHash: String,
        timestampUpdate: Boolean = false,
    ) {
        dropTrigger(name)
        val operation = if (timestampUpdate) "UPDATE OF lastSeenTimestamp" else "INSERT"
        serviceDb.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER $name BEFORE $operation ON peer_identities " +
                "WHEN NEW.peerHash = '${identityHash.replace("'", "''")}' " +
                "BEGIN SELECT RAISE(ABORT, 'injected service failure'); END",
        )
    }

    private suspend fun persistFromEvent(event: AnnounceEvent): Boolean {
        val destination = event.destinationHash.toHex()
        val parsedName =
            event.displayName
                ?: event.appData?.let { AppDataParser.parseDisplayName(it, event.aspect.orEmpty()) }
        val peerName =
            parsedName?.takeIf(PeerNameResolver::isValidPeerName)
                ?: PeerNameResolver.formatHashAsFallback(destination)
        val isPropagationNode =
            event.nodeType == NodeType.PROPAGATION_NODE || event.aspect == Aspects.LXMF_PROPAGATION
        val transferLimitKb =
            if (isPropagationNode) {
                PropagationTransferLimitParser.parsePropagationTransferLimitKb(event.appData)
            } else {
                null
            }
        return persistence.persistAnnounce(
            destinationHash = destination,
            peerName = peerName,
            publicKey = event.identity.publicKey,
            appData = event.appData,
            hops = event.hops,
            timestamp = event.timestamp,
            nodeType = event.nodeType.name,
            receivingInterface = event.receivingInterface,
            receivingInterfaceType = InterfaceType.fromName(event.receivingInterface).storageName,
            aspect = event.aspect,
            stampCost = event.stampCost,
            stampCostFlexibility = event.stampCostFlexibility,
            peeringCost = event.peeringCost,
            propagationTransferLimitKb = transferLimitKb,
            announcePacketHash = event.announcePacketHash?.toHex(),
            isPathResponse = event.isPathResponse,
        )
    }

    private fun propagationAnnounceEvent(
        destinationSeed: Int,
        packetSeed: Int,
        timestamp: Long,
        appData: ByteArray = propagationAppData("Relay Alpha", 256),
        publicKey: ByteArray = PUBLIC_KEY,
    ): AnnounceEvent =
        AnnounceEvent(
            destinationHash = ByteArray(16) { destinationSeed.toByte() },
            identity = Identity(ByteArray(16) { 0x31.toByte() }, publicKey, null),
            appData = appData,
            hops = 3,
            timestamp = timestamp,
            nodeType = NodeType.PROPAGATION_NODE,
            receivingInterface = "Bluetooth_LE",
            aspect = Aspects.LXMF_PROPAGATION,
            displayName = null,
            stampCost = 16,
            stampCostFlexibility = 3,
            peeringCost = 18,
            announcePacketHash = ByteArray(4) { (packetSeed + it).toByte() },
            isPathResponse = false,
        )

    private fun propagationAppData(
        name: String,
        limitKb: Int,
    ): ByteArray {
        val nameBytes = name.toByteArray()
        val packer = MessagePack.newDefaultBufferPacker()
        try {
            packer.packArrayHeader(7)
            packer.packBoolean(false)
            packer.packLong(1L)
            packer.packBoolean(true)
            packer.packDouble(limitKb.toDouble())
            packer.packDouble(10240.0)
            packer.packArrayHeader(3)
            packer.packInt(16)
            packer.packInt(3)
            packer.packInt(18)
            packer.packMapHeader(2)
            packer.packInt(0xFE)
            packer.packString("lxmd")
            packer.packInt(0x01)
            packer.packBinaryHeader(nameBytes.size)
            packer.writePayload(nameBytes)
        } finally {
            packer.close()
        }
        return packer.toByteArray()
    }

    private fun startServiceCollector(
        announceFlow: MutableSharedFlow<AnnounceEvent>,
        now: () -> Long,
    ): Job {
        val backend = mockk<RnsBackend>()
        every { backend.core.observeAnnounces() } returns announceFlow
        every { backend.lxmf.observeMessages() } returns emptyFlow<ReceivedMessage>()
        every { backend.lxmf.observeDeliveryStatus() } returns emptyFlow<DeliveryStatusUpdate>()
        every { backend.core.observeLinks() } returns emptyFlow<LinkEvent>()
        every { backend.telemetry.locationTelemetryFlow } returns MutableSharedFlow<LocationTelemetry>()
        every { backend.transportAdmin.reactionReceivedFlow } returns MutableSharedFlow<String>()
        val collector =
            PeerActivityCollector(
                backend = backend,
                persistence = persistence,
                notifier = mockk<ServiceMessageNotifier>(),
                now = now,
            )
        val job = collector.start(managerScope)
        collectionJobs.add(job)
        return job
    }

    private fun buildAppHarness(
        announceFlow: MutableSharedFlow<AnnounceEvent>,
        announceDaoForFallback: network.columba.app.data.db.dao.AnnounceDao = appDb.announceDao(),
    ): AppHarness {
        val core = mockk<RnsCore>()
        every { core.observeAnnounces() } returns announceFlow
        val lxmf = mockk<RnsLxmf>()
        every { lxmf.observeMessages() } returns emptyFlow<ReceivedMessage>()
        val notificationCalls = MutableStateFlow(0)
        val notificationHelper = mockk<NotificationHelper>()
        coEvery { notificationHelper.notifyAnnounceHeard(any(), any(), any(), any(), any()) } coAnswers {
            notificationCalls.value = notificationCalls.value + 1
        }
        val identityRepository =
            IdentityRepository(
                identityDao = appDb.localIdentityDao(),
                database = appDb,
                context = context,
                ioDispatcher = Dispatchers.IO,
                keyEncryptor = mockk<IdentityKeyEncryptor>(),
                keyMigrator = mockk<IdentityKeyMigrator>(),
                keyProvider = mockk<IdentityKeyProvider>(),
            )
        val conversationRepository =
            ConversationRepository(
                conversationDao = appDb.conversationDao(),
                messageDao = appDb.messageDao(),
                peerIdentityDao = appDb.peerIdentityDao(),
                localIdentityDao = appDb.localIdentityDao(),
                attachmentStorage = AttachmentStorageManager(context),
                draftDao = appDb.draftDao(),
                threadDao = appDb.threadDao(),
                database = appDb,
            )
        val collector =
            MessageCollector(
                rnsCore = core,
                rnsLxmf = lxmf,
                conversationRepository = conversationRepository,
                announceRepository = AnnounceRepository(announceDaoForFallback),
                contactRepository =
                    ContactRepository(
                        contactDao = appDb.contactDao(),
                        localIdentityDao = appDb.localIdentityDao(),
                        announceDao = appDb.announceDao(),
                    ),
                identityRepository = identityRepository,
                notificationHelper = notificationHelper,
                peerIconDao = appDb.peerIconDao(),
                messageDao = appDb.messageDao(),
            )
        appCollectors.add(collector)
        collector.startCollecting()
        return AppHarness(collector, notificationCalls)
    }

    @Test
    fun reviewStaleReplay() = runBlocking {
        insertActiveIdentity()
        val fresh = propagationAnnounceEvent(0x61, 0x11, 2000L)
        val stale = propagationAnnounceEvent(0x61, 0x12, 1500L)
        assertTrue(persistFromEvent(fresh))
        assertTrue(persistFromEvent(stale))
        assertTrue(persistFromEvent(stale.copy(timestamp = 3000L)))
        assertEquals(2000L, serviceDb.peerActivityDao().getActivity(fresh.destinationHash.toHex())?.lastReceivedAt)
    }

    @Test
    fun reviewInterleavedMetadata() = runBlocking {
        insertActiveIdentity()
        val first = propagationAnnounceEvent(0x61, 0x11, 1000L)
        val fresh = propagationAnnounceEvent(0x61, 0x12, 3000L)
        assertTrue(persistFromEvent(first))
        val dao = appDb.announceDao()
        val proxy = object : network.columba.app.data.db.dao.AnnounceDao by dao {
            override suspend fun upsertAnnounceMetadata(
                announce: network.columba.app.data.db.entity.AnnounceEntity,
                observationTimestamp: Long,
                incomingPeerName: String?,
            ) {
                assertTrue(persistFromEvent(fresh))
                dao.upsertAnnounceMetadata(announce, observationTimestamp, incomingPeerName)
            }
        }
        val destination = first.destinationHash.toHex()
        AnnounceRepository(proxy).saveAnnounceMetadata(destination, "Path", PUBLIC_KEY, null, 4, 2000L, "PROPAGATION_NODE")
        assertEquals(3000L, serviceDb.announceDao().getAnnounce(destination)?.lastSeenTimestamp)
    }

    @Test
    fun `failed timestamp refresh rolls back a known peer and allows metadata fallback`() = runBlocking {
        insertActiveIdentity()
        val now = System.currentTimeMillis()
        val first = propagationAnnounceEvent(0x61, 0x11, now - 1000L)
        val next = propagationAnnounceEvent(0x61, 0x12, now, propagationAppData("Beta", 512))
        assertTrue(persistFromEvent(first))
        val key = HashUtils.computeIdentityHash(PUBLIC_KEY)
        // Both packets carry the same key. The second write only refreshes its timestamp.
        val destination = first.destinationHash.toHex()
        assertEquals(first.timestamp, serviceDb.peerIdentityDao().getPeerIdentity(key)?.lastSeenTimestamp)
        installFailIdentityTrigger("fail_refresh", key, timestampUpdate = true)
        try {
            assertFalse(persistFromEvent(next))
        } finally {
            dropTrigger("fail_refresh")
        }
        assertFalse(serviceDb.peerActivityDao().hasEvent(packetId(next)))
        assertEquals(first.timestamp, serviceDb.peerIdentityDao().getPeerIdentity(key)?.lastSeenTimestamp)
        assertEquals(256, serviceDb.announceDao().getAnnounce(destination)?.propagationTransferLimitKb)

        val flow = MutableSharedFlow<AnnounceEvent>(extraBufferCapacity = 4)
        val harness = buildAppHarness(flow)
        awaitFlowSubscription(flow)
        flow.emit(next)
        awaitEventually("fallback finished") { harness.notificationCalls.value == 1 }
        assertEquals(512, serviceDb.announceDao().getAnnounce(destination)?.propagationTransferLimitKb)
        assertFalse(serviceDb.peerActivityDao().hasEvent(packetId(next)))
    }

    @Test
    fun missingPathMetadataPreservesInterveningServiceUpdate() = runBlocking {
        checkMissingMetadata(true)
    }

    @Test
    fun missingFallbackMetadataPreservesInterveningServiceUpdate() = runBlocking {
        checkMissingMetadata(false)
    }

    private suspend fun checkMissingMetadata(pathResponse: Boolean) {
        insertActiveIdentity()
        val first = propagationAnnounceEvent(0x61, 0x11, 1000L)
        val second = propagationAnnounceEvent(0x61, 0x12, 2000L, propagationAppData("Beta", 512))
        val third = propagationAnnounceEvent(0x61, 0x13, 3000L).copy(appData = null, isPathResponse = pathResponse)
        val destination = first.destinationHash.toHex()
        assertTrue(persistFromEvent(first))
        val dao = appDb.announceDao()
        val proxy = object : network.columba.app.data.db.dao.AnnounceDao by dao {
            override suspend fun getAnnounce(destinationHash: String): network.columba.app.data.db.entity.AnnounceEntity? {
                val old = dao.getAnnounce(destinationHash)
                // A pending service write completes after the fallback read but before its transaction.
                check(persistFromEvent(second))
                return old
            }
        }
        val flow = MutableSharedFlow<AnnounceEvent>(extraBufferCapacity = 4)
        val harness = buildAppHarness(flow, proxy)
        awaitFlowSubscription(flow)
        flow.emit(third)
        awaitEventually("app fallback complete") { harness.notificationCalls.value == 1 }
        val row = requireNotNull(serviceDb.announceDao().getAnnounce(destination))
        assertEquals(if (pathResponse) 2000L else 3000L, row.lastSeenTimestamp)
        assertEquals("Beta" to 512, row.peerName to row.propagationTransferLimitKb)
    }

    @Suppress("LongMethod")
    @Test
    fun `service-only and active observers converge to identical state with no duplicate app writes`() =
        runBlocking {
            insertActiveIdentity()
            val now = 2_000L
            val identityHash = HashUtils.computeIdentityHash(PUBLIC_KEY)
            val serviceFlow = MutableSharedFlow<AnnounceEvent>(extraBufferCapacity = 4)
            val appFlow = MutableSharedFlow<AnnounceEvent>(extraBufferCapacity = 4)
            startServiceCollector(serviceFlow) { now }
            awaitFlowSubscription(serviceFlow)

            val eventA =
                propagationAnnounceEvent(
                    destinationSeed = 0x61,
                    packetSeed = 0x11,
                    timestamp = now,
                    appData = propagationAppData("Relay Alpha", 256),
                )
            val destinationA = eventA.destinationHash.toHex()
            serviceFlow.emit(eventA)
            awaitEventually("service-only event A must commit metadata, activity and key") {
                serviceDb.peerActivityDao().hasEvent(packetId(eventA)) &&
                    serviceDb.announceDao().getAnnounce(destinationA) != null &&
                    serviceDb.peerIdentityDao().getPeerIdentity(identityHash) != null
            }
            val baselineAnnounce = serviceDb.announceDao().getAnnounce(destinationA)
            assertEquals("Relay Alpha", baselineAnnounce?.peerName)
            assertEquals(256, baselineAnnounce?.propagationTransferLimitKb)
            assertEquals(16, baselineAnnounce?.stampCost)
            assertEquals(3, baselineAnnounce?.stampCostFlexibility)
            assertEquals(18, baselineAnnounce?.peeringCost)
            assertEquals("BLE", baselineAnnounce?.receivingInterfaceType)
            assertEquals(3, baselineAnnounce?.hops)
            assertEquals(now, baselineAnnounce?.lastSeenTimestamp)
            assertEquals(identityHash, baselineAnnounce?.computedIdentityHash)
            val baselineSighting =
                serviceDb.announceDao().getRecentInterfaceSightings(destinationA, Long.MIN_VALUE).first().single()
            assertEquals(now, baselineSighting.lastSeenTimestamp)
            assertEquals("BLE", baselineSighting.interfaceType)
            assertEquals(3, baselineSighting.hops)

            // The app observer starts only after the service-only baseline is durable.
            val harness = buildAppHarness(appFlow)
            awaitFlowSubscription(appFlow)

            val eventB =
                propagationAnnounceEvent(
                    destinationSeed = 0x62,
                    packetSeed = 0x12,
                    timestamp = now,
                    appData = propagationAppData("Relay Alpha", 256),
                )
            val destinationB = eventB.destinationHash.toHex()
            serviceFlow.emit(eventB)
            awaitEventually("service event B must commit before app observer sees it") {
                serviceDb.peerActivityDao().hasEvent(packetId(eventB)) &&
                    serviceDb.announceDao().getAnnounce(destinationB) != null &&
                    serviceDb.peerIdentityDao().getPeerIdentity(identityHash)?.lastSeenTimestamp == now
            }
            val announceBeforeApp = serviceDb.announceDao().getAnnounce(destinationB)
            val keyBeforeApp = serviceDb.peerIdentityDao().getPeerIdentity(identityHash)
            val sightingsBeforeApp = rowCount("announce_interface_sightings")
            val eventsBeforeApp = rowCount("peer_activity_events")
            val announcesBeforeApp = rowCount("announces")
            val identitiesBeforeApp = rowCount("peer_identities")

            appFlow.emit(eventB)
            awaitEventually("app observer must process admitted event without duplicate writes") {
                harness.notificationCalls.value >= 1
            }
            delay(100)

            assertEquals(announceBeforeApp, appDb.announceDao().getAnnounce(destinationB))
            val keyAfterApp = serviceDb.peerIdentityDao().getPeerIdentity(identityHash)
            assertNotNull(keyBeforeApp)
            assertNotNull(keyAfterApp)
            assertEquals(keyBeforeApp?.peerHash, keyAfterApp?.peerHash)
            assertArrayEquals(keyBeforeApp?.publicKey, keyAfterApp?.publicKey)
            assertEquals(keyBeforeApp?.lastSeenTimestamp, keyAfterApp?.lastSeenTimestamp)
            assertEquals(sightingsBeforeApp, rowCount("announce_interface_sightings"))
            assertEquals(eventsBeforeApp, rowCount("peer_activity_events"))
            assertEquals(announcesBeforeApp, rowCount("announces"))
            assertEquals(identitiesBeforeApp, rowCount("peer_identities"))
            assertEquals(1, identitiesBeforeApp)
            assertEquals(now, serviceDb.peerActivityDao().getActivity(destinationB)?.lastReceivedAt)
            assertEquals(PeerActivityType.ANNOUNCE, serviceDb.peerActivityDao().getActivity(destinationB)?.activityType)

            val convergedAnnounce = appDb.announceDao().getAnnounce(destinationB)
            assertNotNull(convergedAnnounce)
            assertEquals(baselineAnnounce?.peerName, convergedAnnounce?.peerName)
            assertEquals(baselineAnnounce?.propagationTransferLimitKb, convergedAnnounce?.propagationTransferLimitKb)
            assertEquals(baselineAnnounce?.stampCost, convergedAnnounce?.stampCost)
            assertEquals(baselineAnnounce?.stampCostFlexibility, convergedAnnounce?.stampCostFlexibility)
            assertEquals(baselineAnnounce?.peeringCost, convergedAnnounce?.peeringCost)
            assertEquals(baselineAnnounce?.receivingInterfaceType, convergedAnnounce?.receivingInterfaceType)
            assertEquals(baselineAnnounce?.aspect, convergedAnnounce?.aspect)
            assertEquals(baselineAnnounce?.hops, convergedAnnounce?.hops)
            assertEquals(baselineAnnounce?.lastSeenTimestamp, convergedAnnounce?.lastSeenTimestamp)
            assertEquals(baselineAnnounce?.computedIdentityHash, convergedAnnounce?.computedIdentityHash)
            assertArrayEquals(baselineAnnounce!!.publicKey, convergedAnnounce!!.publicKey)
            assertArrayEquals(baselineAnnounce.appData, convergedAnnounce.appData)
            val convergedSighting =
                appDb.announceDao().getRecentInterfaceSightings(destinationB, Long.MIN_VALUE).first().single()
            assertEquals(baselineSighting.interfaceType, convergedSighting.interfaceType)
            assertEquals(baselineSighting.receivingInterface, convergedSighting.receivingInterface)
            assertEquals(baselineSighting.hops, convergedSighting.hops)
            assertEquals(baselineSighting.lastSeenTimestamp, convergedSighting.lastSeenTimestamp)
            assertEquals(now, serviceDb.peerActivityDao().getActivity(destinationA)?.lastReceivedAt)
            assertEquals(now, serviceDb.peerActivityDao().getActivity(destinationB)?.lastReceivedAt)
            assertEquals(now, serviceDb.peerIdentityDao().getPeerIdentity(identityHash)?.lastSeenTimestamp)
        }

    @Suppress("LongMethod")
    @Test
    fun `app-first equal timestamp converges and service fills fields app could not derive`() =
        runBlocking {
            insertActiveIdentity()
            val now = 2_000L
            val identityHash = HashUtils.computeIdentityHash(PUBLIC_KEY)
            val serviceFlow = MutableSharedFlow<AnnounceEvent>(extraBufferCapacity = 4)
            val appFlow = MutableSharedFlow<AnnounceEvent>(extraBufferCapacity = 4)
            startServiceCollector(serviceFlow) { now }
            val harness = buildAppHarness(appFlow)
            awaitFlowSubscription(serviceFlow)
            awaitFlowSubscription(appFlow)

            val event =
                propagationAnnounceEvent(
                    destinationSeed = 0x63,
                    packetSeed = 0x13,
                    timestamp = now,
                    appData = propagationAppData("Relay Alpha", 256),
                )
            val destination = event.destinationHash.toHex()
            appDb.contactDao().insertContact(
                ContactEntity(
                    destinationHash = destination,
                    identityHash = ACTIVE_IDENTITY_HASH,
                    publicKey = null,
                    addedTimestamp = 100L,
                    addedVia = "MANUAL_PENDING",
                    status = ContactStatus.PENDING_IDENTITY,
                ),
            )
            appFlow.emit(event)
            awaitEventually("app fallback must write metadata before the service sees the event") {
                appDb.announceDao().getAnnounce(destination)?.lastSeenTimestamp == now &&
                    harness.notificationCalls.value >= 1
            }
            val appFirst = serviceDb.announceDao().getAnnounce(destination)
            assertEquals("Relay Alpha", appFirst?.peerName)
            assertEquals(256, appFirst?.propagationTransferLimitKb)
            assertEquals(now, appFirst?.lastSeenTimestamp)
            val resolvedContact = appDb.contactDao().getContact(destination, ACTIVE_IDENTITY_HASH)
            assertEquals(ContactStatus.ACTIVE, resolvedContact?.status)
            assertArrayEquals(PUBLIC_KEY, resolvedContact?.publicKey)
            assertEquals(0, rowCount("conversations"))

            serviceFlow.emit(event)
            awaitEventually("service admits equal-time event activity and key after app-first write") {
                serviceDb.peerActivityDao().hasEvent(packetId(event)) &&
                    serviceDb.peerActivityDao().getActivity(destination)?.lastReceivedAt == now &&
                    serviceDb.peerIdentityDao().getPeerIdentity(identityHash)?.lastSeenTimestamp == now
            }
            val converged = appDb.announceDao().getAnnounce(destination)
            assertEquals(appFirst, converged)
            assertEquals(now, converged?.lastSeenTimestamp)
            val sightings =
                appDb.announceDao().getRecentInterfaceSightings(destination, Long.MIN_VALUE).first()
            assertEquals(1, sightings.size)
            assertEquals(now, sightings.single().lastSeenTimestamp)
            assertEquals(PeerActivityType.ANNOUNCE, serviceDb.peerActivityDao().getActivity(destination)?.activityType)

            val seededDestination = ByteArray(16) { 0x64.toByte() }.toHex()
            val seededEvent =
                propagationAnnounceEvent(
                    destinationSeed = 0x64,
                    packetSeed = 0x14,
                    timestamp = now,
                    appData = propagationAppData("Relay Alpha", 256),
                )
            appDb.announceDao().upsertAnnounce(
                AnnounceEntity(
                    destinationHash = seededDestination,
                    peerName = PeerNameResolver.formatHashAsFallback(seededDestination),
                    publicKey = PUBLIC_KEY,
                    appData = null,
                    hops = 3,
                    lastSeenTimestamp = now,
                    nodeType = NodeType.PROPAGATION_NODE.name,
                    receivingInterface = "Bluetooth_LE",
                    receivingInterfaceType = null,
                    aspect = Aspects.LXMF_PROPAGATION,
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    computedIdentityHash = null,
                ),
            )
            serviceFlow.emit(seededEvent)
            assertEquals(0, rowCount("conversations"))
            awaitEventually("service fills service-only derived fields at equal timestamp") {
                val row = appDb.announceDao().getAnnounce(seededDestination)
                serviceDb.peerActivityDao().hasEvent(packetId(seededEvent)) &&
                    row?.peerName == "Relay Alpha" &&
                    row.propagationTransferLimitKb == 256 &&
                    row.computedIdentityHash == identityHash &&
                    row.appData != null &&
                    row.stampCost == 16 &&
                    row.stampCostFlexibility == 3 &&
                    row.peeringCost == 18 &&
                    row.receivingInterfaceType == "BLE" &&
                    serviceDb.peerIdentityDao().getPeerIdentity(identityHash)?.lastSeenTimestamp == now &&
                    serviceDb.peerActivityDao().getActivity(seededDestination)?.lastReceivedAt == now
            }
            val seededFinal = appDb.announceDao().getAnnounce(seededDestination)
            assertEquals("Relay Alpha", seededFinal?.peerName)
            assertEquals(256, seededFinal?.propagationTransferLimitKb)
            assertEquals(identityHash, seededFinal?.computedIdentityHash)
            assertNotNull(seededFinal?.appData)
            assertEquals(16, seededFinal?.stampCost)
            assertEquals(3, seededFinal?.stampCostFlexibility)
            assertEquals(18, seededFinal?.peeringCost)
            assertEquals("BLE", seededFinal?.receivingInterfaceType)
            assertEquals(now, seededFinal?.lastSeenTimestamp)
            val seededSightings =
                appDb.announceDao().getRecentInterfaceSightings(seededDestination, Long.MIN_VALUE).first()
            assertEquals(1, seededSightings.size)
            assertEquals(now, seededSightings.single().lastSeenTimestamp)
            assertEquals(now, serviceDb.peerActivityDao().getActivity(seededDestination)?.lastReceivedAt)
            assertEquals(now, serviceDb.peerIdentityDao().getPeerIdentity(identityHash)?.lastSeenTimestamp)
        }

    @Test
    fun `service failure after writes begin rolls back and app fallback rescues metadata without event activity`() =
        runBlocking {
            insertActiveIdentity()
            val now = 2_000L
            val identityHash = HashUtils.computeIdentityHash(PUBLIC_KEY)
            val destination = ByteArray(16) { 0x65.toByte() }.toHex()
            val event =
                propagationAnnounceEvent(
                    destinationSeed = 0x65,
                    packetSeed = 0x15,
                    timestamp = now,
                    appData = propagationAppData("Relay Alpha", 256),
                )
            serviceDb.peerActivityDao().recordActivityOnce(
                eventId = "proof:$destination",
                destinationHash = destination,
                receivedAt = now - 100L,
                activityType = PeerActivityType.PROOF,
            )

            installFailIdentityTrigger("fail_key_for_fallback", identityHash)
            assertFalse(persistFromEvent(event))
            assertNull(appDb.announceDao().getAnnounce(destination))
            assertTrue(
                appDb.announceDao().getRecentInterfaceSightings(destination, Long.MIN_VALUE).first().isEmpty(),
            )
            assertNull(serviceDb.peerIdentityDao().getPeerIdentity(identityHash))
            assertFalse(serviceDb.peerActivityDao().hasEvent(packetId(event)))
            assertTrue(serviceDb.peerActivityDao().hasEvent("proof:$destination"))
            assertEquals(now - 100L, serviceDb.peerActivityDao().getActivity(destination)?.lastReceivedAt)
            assertEquals(PeerActivityType.PROOF, serviceDb.peerActivityDao().getActivity(destination)?.activityType)

            dropTrigger("fail_key_for_fallback")
            val appFlow = MutableSharedFlow<AnnounceEvent>(extraBufferCapacity = 4)
            val harness = buildAppHarness(appFlow)
            awaitFlowSubscription(appFlow)
            appFlow.emit(event)
            awaitEventually("app fallback rescues metadata after service rollback") {
                appDb.announceDao().getAnnounce(destination)?.propagationTransferLimitKb == 256 &&
                    harness.notificationCalls.value >= 1
            }
            val rescued = appDb.announceDao().getAnnounce(destination)
            assertEquals("Relay Alpha", rescued?.peerName)
            assertEquals(256, rescued?.propagationTransferLimitKb)
            assertEquals(identityHash, rescued?.computedIdentityHash)
            assertEquals(now, rescued?.lastSeenTimestamp)
            val rescuedSightings =
                appDb.announceDao().getRecentInterfaceSightings(destination, Long.MIN_VALUE).first()
            assertEquals(1, rescuedSightings.size)
            assertEquals(now, rescuedSightings.single().lastSeenTimestamp)
            assertNotNull(serviceDb.peerIdentityDao().getPeerIdentity(identityHash))
            assertEquals(now, serviceDb.peerIdentityDao().getPeerIdentity(identityHash)?.lastSeenTimestamp)
            assertFalse(serviceDb.peerActivityDao().hasEvent(packetId(event)))
            assertEquals(now - 100L, serviceDb.peerActivityDao().getActivity(destination)?.lastReceivedAt)
            assertEquals(PeerActivityType.PROOF, serviceDb.peerActivityDao().getActivity(destination)?.activityType)
        }

    @Test
    fun `service-only baseline commits all rows after the same injected failure is removed`() =
        runBlocking {
            insertActiveIdentity()
            val now = 2_000L
            val identityHash = HashUtils.computeIdentityHash(PUBLIC_KEY)
            val destination = ByteArray(16) { 0x66.toByte() }.toHex()
            val event =
                propagationAnnounceEvent(
                    destinationSeed = 0x66,
                    packetSeed = 0x16,
                    timestamp = now,
                    appData = propagationAppData("Relay Alpha", 256),
                )
            serviceDb.peerActivityDao().recordActivityOnce(
                eventId = "proof:$destination",
                destinationHash = destination,
                receivedAt = now - 100L,
                activityType = PeerActivityType.PROOF,
            )

            installFailIdentityTrigger("fail_key_for_baseline", identityHash)
            assertFalse(persistFromEvent(event))
            assertNull(serviceDb.announceDao().getAnnounce(destination))
            assertNull(serviceDb.peerIdentityDao().getPeerIdentity(identityHash))
            assertFalse(serviceDb.peerActivityDao().hasEvent(packetId(event)))
            assertEquals(now - 100L, serviceDb.peerActivityDao().getActivity(destination)?.lastReceivedAt)

            dropTrigger("fail_key_for_baseline")
            assertTrue(persistFromEvent(event))
            val announce = serviceDb.announceDao().getAnnounce(destination)
            assertEquals("Relay Alpha", announce?.peerName)
            assertEquals(256, announce?.propagationTransferLimitKb)
            assertEquals(identityHash, announce?.computedIdentityHash)
            assertEquals(now, announce?.lastSeenTimestamp)
            val sightings =
                serviceDb.announceDao().getRecentInterfaceSightings(destination, Long.MIN_VALUE).first()
            assertEquals(1, sightings.size)
            assertEquals(now, sightings.single().lastSeenTimestamp)
            assertNotNull(serviceDb.peerIdentityDao().getPeerIdentity(identityHash))
            assertEquals(now, serviceDb.peerIdentityDao().getPeerIdentity(identityHash)?.lastSeenTimestamp)
            assertTrue(serviceDb.peerActivityDao().hasEvent(packetId(event)))
            assertEquals(now, serviceDb.peerActivityDao().getActivity(destination)?.lastReceivedAt)
            assertEquals(PeerActivityType.ANNOUNCE, serviceDb.peerActivityDao().getActivity(destination)?.activityType)
        }

    @Test
    fun `recent row service failure lets fallback rescue newer announce metadata without service activity`() =
        runBlocking {
            insertActiveIdentity()
            val now = System.currentTimeMillis()
            val destination = ByteArray(16) { 0x67.toByte() }.toHex()
            val oldKey = ByteArray(32) { 0x55.toByte() }
            val newKey = ByteArray(32) { 0x66.toByte() }
            val oldEvent =
                propagationAnnounceEvent(
                    destinationSeed = 0x67,
                    packetSeed = 0x20,
                    timestamp = now,
                    appData = propagationAppData("Relay Alpha", 256),
                    publicKey = oldKey,
                )
            val newEvent =
                propagationAnnounceEvent(
                    destinationSeed = 0x67,
                    packetSeed = 0x21,
                    timestamp = now + 1L,
                    appData = propagationAppData("Relay Beta", 512),
                    publicKey = newKey,
                )
            assertTrue(persistFromEvent(oldEvent))
            val existing = serviceDb.announceDao().getAnnounce(destination)
            assertEquals("Relay Alpha", existing?.peerName)
            assertEquals(256, existing?.propagationTransferLimitKb)
            val oldIdentityHash = HashUtils.computeIdentityHash(oldKey)
            val newIdentityHash = HashUtils.computeIdentityHash(newKey)
            assertEquals(now, serviceDb.peerIdentityDao().getPeerIdentity(oldIdentityHash)?.lastSeenTimestamp)

            installFailIdentityTrigger("fail_key_for_recent", newIdentityHash)
            assertFalse(persistFromEvent(newEvent))
            assertEquals(existing, serviceDb.announceDao().getAnnounce(destination))
            assertNull(serviceDb.peerIdentityDao().getPeerIdentity(newIdentityHash))
            assertFalse(serviceDb.peerActivityDao().hasEvent(packetId(newEvent)))
            assertEquals(now, serviceDb.peerActivityDao().getActivity(destination)?.lastReceivedAt)

            dropTrigger("fail_key_for_recent")
            val appFlow = MutableSharedFlow<AnnounceEvent>(extraBufferCapacity = 4)
            val harness = buildAppHarness(appFlow)
            awaitFlowSubscription(appFlow)
            appFlow.emit(newEvent)
            awaitEventually("fallback key rescue must complete") {
                serviceDb.peerIdentityDao().getPeerIdentity(newIdentityHash)?.lastSeenTimestamp == now + 1L &&
                    harness.notificationCalls.value >= 1
            }
            val rescued = serviceDb.announceDao().getAnnounce(destination)
            assertEquals("Relay Beta", rescued?.peerName)
            assertEquals(512, rescued?.propagationTransferLimitKb)
            assertEquals(newIdentityHash, rescued?.computedIdentityHash)
            assertEquals(now + 1L, rescued?.lastSeenTimestamp)
            assertEquals(now, existing?.lastSeenTimestamp)
            val sightings =
                serviceDb.announceDao().getRecentInterfaceSightings(destination, Long.MIN_VALUE).first()
            assertEquals(1, sightings.size)
            assertEquals(now + 1L, sightings.single().lastSeenTimestamp)
            assertFalse(serviceDb.peerActivityDao().hasEvent(packetId(newEvent)))
            assertEquals(now, serviceDb.peerActivityDao().getActivity(destination)?.lastReceivedAt)
            assertEquals(now, serviceDb.peerIdentityDao().getPeerIdentity(oldIdentityHash)?.lastSeenTimestamp)
            assertNotNull(serviceDb.peerIdentityDao().getPeerIdentity(newIdentityHash))
            assertEquals(now + 1L, serviceDb.peerIdentityDao().getPeerIdentity(newIdentityHash)?.lastSeenTimestamp)
        }

    @Suppress("LongMethod")
    @Test
    fun `blocked peer path response and replay fault rows keep exact surviving state`() =
        runBlocking {
            insertActiveIdentity()
            val now = 2_000L
            val identityHash = HashUtils.computeIdentityHash(PUBLIC_KEY)
            val blockedDestination = ByteArray(16) { 0x68.toByte() }.toHex()
            val blockedEvent =
                propagationAnnounceEvent(destinationSeed = 0x68, packetSeed = 0x30, timestamp = now)
            serviceDb.contactDao().insertContact(
                ContactEntity(
                    destinationHash = blockedDestination,
                    identityHash = ACTIVE_IDENTITY_HASH,
                    publicKey = null,
                    addedTimestamp = 100L,
                    addedVia = "MANUAL_PENDING",
                    status = ContactStatus.PENDING_IDENTITY,
                ),
            )
            serviceDb.blockedPeerDao().insertBlockedPeer(
                BlockedPeerEntity(
                    peerHash = blockedDestination,
                    identityHash = ACTIVE_IDENTITY_HASH,
                    peerIdentityHash = identityHash,
                    displayName = null,
                    blockedTimestamp = 100L,
                ),
            )
            assertFalse(persistFromEvent(blockedEvent))
            val appFlow = MutableSharedFlow<AnnounceEvent>(extraBufferCapacity = 4)
            val harness = buildAppHarness(appFlow)
            awaitFlowSubscription(appFlow)
            val notificationBeforeBlocked = harness.notificationCalls.value
            appFlow.emit(blockedEvent)
            delay(100)
            assertNull(serviceDb.announceDao().getAnnounce(blockedDestination))
            assertTrue(
                serviceDb.announceDao().getRecentInterfaceSightings(blockedDestination, Long.MIN_VALUE).first().isEmpty(),
            )
            assertFalse(serviceDb.peerActivityDao().hasEvent(packetId(blockedEvent)))
            assertNull(serviceDb.peerIdentityDao().getPeerIdentity(identityHash))
            val blockedContact = serviceDb.contactDao().getContact(blockedDestination, ACTIVE_IDENTITY_HASH)
            assertEquals(ContactStatus.PENDING_IDENTITY, blockedContact?.status)
            assertNull(blockedContact?.publicKey)
            assertEquals(notificationBeforeBlocked, harness.notificationCalls.value)

            val pathDestination = ByteArray(16) { 0x69.toByte() }.toHex()
            val pathEvent =
                propagationAnnounceEvent(
                    destinationSeed = 0x69,
                    packetSeed = 0x31,
                    timestamp = now,
                    appData = propagationAppData("Relay Alpha", 256),
                ).copy(isPathResponse = true)
            installFailIdentityTrigger("fail_key_for_path", identityHash)
            assertFalse(persistFromEvent(pathEvent))
            assertNull(serviceDb.announceDao().getAnnounce(pathDestination))
            assertTrue(
                serviceDb.announceDao().getRecentInterfaceSightings(pathDestination, Long.MIN_VALUE).first().isEmpty(),
            )
            assertNull(serviceDb.peerIdentityDao().getPeerIdentity(identityHash))
            assertFalse(serviceDb.peerActivityDao().hasEvent(packetId(pathEvent)))
            dropTrigger("fail_key_for_path")
            appFlow.emit(pathEvent)
            awaitEventually("path fallback writes metadata and zero activity") {
                serviceDb.announceDao().getAnnounce(pathDestination)?.peerName == "Relay Alpha" &&
                    harness.notificationCalls.value >= notificationBeforeBlocked + 1
            }
            val pathRow = serviceDb.announceDao().getAnnounce(pathDestination)
            assertEquals(0L, pathRow?.lastSeenTimestamp)
            assertEquals(256, pathRow?.propagationTransferLimitKb)
            assertNotNull(serviceDb.peerIdentityDao().getPeerIdentity(identityHash))
            assertEquals(0L, serviceDb.peerIdentityDao().getPeerIdentity(identityHash)?.lastSeenTimestamp)
            val pathSightings =
                serviceDb.announceDao().getRecentInterfaceSightings(pathDestination, Long.MIN_VALUE).first()
            assertEquals(1, pathSightings.size)
            assertEquals(0L, pathSightings.single().lastSeenTimestamp)
            assertFalse(serviceDb.peerActivityDao().hasEvent(packetId(pathEvent)))
            assertNull(serviceDb.peerActivityDao().getActivity(pathDestination))

            val replayDestination = ByteArray(16) { 0x6a.toByte() }.toHex()
            val replayEvent =
                propagationAnnounceEvent(destinationSeed = 0x6a, packetSeed = 0x32, timestamp = now)
            assertTrue(persistFromEvent(replayEvent))
            val replayIdentityHash = HashUtils.computeIdentityHash(PUBLIC_KEY)
            val replayRowBefore = serviceDb.announceDao().getAnnounce(replayDestination)
            val replayKeyBefore = serviceDb.peerIdentityDao().getPeerIdentity(replayIdentityHash)
            val replaySightingsBefore = rowCount("announce_interface_sightings")
            val replayEventsBefore = rowCount("peer_activity_events")
            val replayNotificationsBefore = harness.notificationCalls.value
            appFlow.emit(replayEvent.copy(timestamp = now + 1_000L))
            awaitEventually("replay fallback still posts one notification without writes") {
                harness.notificationCalls.value == replayNotificationsBefore + 1
            }
            delay(100)
            assertEquals(replayRowBefore, serviceDb.announceDao().getAnnounce(replayDestination))
            assertEquals(replayKeyBefore?.publicKey?.toHex(), serviceDb.peerIdentityDao().getPeerIdentity(replayIdentityHash)?.publicKey?.toHex())
            assertEquals(replayKeyBefore?.lastSeenTimestamp, serviceDb.peerIdentityDao().getPeerIdentity(replayIdentityHash)?.lastSeenTimestamp)
            assertEquals(replaySightingsBefore, rowCount("announce_interface_sightings"))
            assertEquals(replayEventsBefore, rowCount("peer_activity_events"))
            assertEquals(now, serviceDb.peerActivityDao().getActivity(replayDestination)?.lastReceivedAt)
        }

    @Test
    fun `storage failure affecting service and app keys leaves announce metadata rescued`() =
        runBlocking {
            insertActiveIdentity()
            val now = 2_000L
            val identityHash = HashUtils.computeIdentityHash(PUBLIC_KEY)
            val destination = ByteArray(16) { 0x6b.toByte() }.toHex()
            val event =
                propagationAnnounceEvent(destinationSeed = 0x6b, packetSeed = 0x33, timestamp = now)
            installFailIdentityTrigger("fail_key_for_both_instances", identityHash)
            assertFalse(persistFromEvent(event))
            assertNull(serviceDb.announceDao().getAnnounce(destination))
            assertNull(serviceDb.peerIdentityDao().getPeerIdentity(identityHash))

            val appFlow = MutableSharedFlow<AnnounceEvent>(extraBufferCapacity = 4)
            val harness = buildAppHarness(appFlow)
            awaitFlowSubscription(appFlow)
            appFlow.emit(event)
            awaitEventually("announce metadata survives while both key writes fail") {
                serviceDb.announceDao().getAnnounce(destination)?.lastSeenTimestamp == now &&
                    harness.notificationCalls.value >= 1
            }
            val rescued = serviceDb.announceDao().getAnnounce(destination)
            assertEquals("Relay Alpha", rescued?.peerName)
            assertEquals(256, rescued?.propagationTransferLimitKb)
            assertNull(serviceDb.peerIdentityDao().getPeerIdentity(identityHash))
            assertFalse(serviceDb.peerActivityDao().hasEvent(packetId(event)))
            assertNull(serviceDb.peerActivityDao().getActivity(destination))
            assertEquals(
                1,
                serviceDb.announceDao().getRecentInterfaceSightings(destination, Long.MIN_VALUE).first().size,
            )
            dropTrigger("fail_key_for_both_instances")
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
