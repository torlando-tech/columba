package network.columba.app.rns.host.persistence

import androidx.room.Room
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.data.storage.AttachmentStorageManager
import network.columba.app.data.util.HashUtils
import network.columba.app.domain.model.SignatureStatus
import network.columba.app.rns.api.model.ReceivedMessage
import network.reticulum.crypto.Hashes
import network.reticulum.destination.Destination
import network.columba.app.data.db.entity.AnnounceEntity
import network.columba.app.data.db.entity.BlockedPeerEntity
import network.columba.app.data.model.InterfaceType
import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.db.entity.ConversationEntity
import network.columba.app.data.db.entity.MessageEntity
import network.columba.app.rns.api.model.DeliveryStatus
import network.columba.app.rns.api.model.DeliveryStatusUpdate
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelemetry
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.util.toHex
import network.columba.app.rns.host.di.ServiceDatabaseProvider
import network.columba.app.test.DatabaseTest
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import network.columba.app.rns.host.notifications.ServiceMessageNotifier
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CyclicBarrier

/**
 * Database-backed tests for ServicePersistenceManager.
 *
 * Unlike the mock-based ServicePersistenceManagerTest, these tests use a real in-memory
 * Room database to verify actual behavior including:
 * - Announce upsert with favorite preservation
 * - Message persistence with identity scoping
 * - Message deduplication (real INSERT vs skip)
 * - Conversation creation/update atomicity
 * - Unknown sender blocking with contact lookup
 * - Display name cascading lookup
 *
 * The ServiceSettingsAccessor is still mocked since it's just SharedPreferences access.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ServicePersistenceManagerDatabaseTest : DatabaseTest() {
    private lateinit var testScope: TestScope
    private lateinit var settingsAccessor: ServiceSettingsAccessor
    private lateinit var persistenceManager: ServicePersistenceManager

    private val testPublicKey = ByteArray(64) { it.toByte() }
    private val testAppData = "Test App Data".toByteArray()

    @Before
    fun setupManager() {
        testScope = TestScope(UnconfinedTestDispatcher())
        settingsAccessor = mockk()

        // Default: don't block unknown senders
        every { settingsAccessor.getBlockUnknownSenders() } returns false

        // Mock ServiceDatabaseProvider to return our real in-memory database
        mockkObject(ServiceDatabaseProvider)
        every { ServiceDatabaseProvider.getDatabase(any()) } returns database

        persistenceManager = ServicePersistenceManager(context, testScope, settingsAccessor, false)
    }

    @After
    fun teardownManager() {
        // setupManager hands production `testScope` for its fire-and-forget persistence launches.
        // Cancel that scope and wait for those launches to unwind while everything they touch is
        // still alive: JUnit runs this @After before DatabaseTest.closeDb(), so the Room database,
        // the ServiceDatabaseProvider object mock and the settings stubs are all in place here. One
        // that outlives the test resumes against a closed database and the unmocked provider - which
        // then builds a real Room database mid-teardown - and its calls get answered by whichever
        // test re-stubs that singleton next. Production catches the exceptions these launches throw,
        // so the #1498 fork-collector blame is the secondary risk in this class and the stub race is
        // the primary one. Wait rather than sleep: an undrained launch fails teardown, not a neighbour.
        val handedToManager = testScope.coroutineContext.job
        handedToManager.cancel()
        val drained =
            runBlocking {
                withTimeoutOrNull(5_000) {
                    handedToManager.join()
                } != null
            }
        try {
            assertTrue("persistence launches must finish before the database and stubs go away", drained)
        } finally {
            // The assert can fail, and what comes next is process-global state:
            // mockkObject(ServiceDatabaseProvider) and these stubs have to come down even then, or
            // the next class in the fork answers calls with the stubs this class installed.
            unmockkObject(ServiceDatabaseProvider)
            clearAllMocks()
        }
    }

    // ========== persistAnnounce() Tests ==========
    //
    // Note: persistAnnounce uses scope.launch (fire-and-forget pattern) which makes it
    // difficult to test deterministically. Room's suspend DAO methods dispatch to
    // Dispatchers.IO, which isn't controlled by our test dispatcher.
    //
    // We use advanceUntilIdle() + Thread.sleep() to ensure the async operations complete.
    // This is a pragmatic compromise for testing fire-and-forget coroutines.

    @Suppress("SleepInsteadOfDelay") // Room dispatches to IO, test dispatcher can't control it
    @Test
    fun `persistAnnounce inserts new announce into database`() =
        testScope.runTest {
            val destinationHash = "announce_dest_hash_1234567890"

            persistenceManager.persistAnnounce(
                destinationHash = destinationHash,
                peerName = "Test Peer",
                publicKey = testPublicKey,
                appData = testAppData,
                hops = 2,
                timestamp = System.currentTimeMillis(),
                nodeType = "LXMF_PEER",
                receivingInterface = "BLE",
                receivingInterfaceType = "BLE",
                aspect = "lxmf.delivery",
                stampCost = null,
                stampCostFlexibility = null,
                peeringCost = null,
                propagationTransferLimitKb = null,
                announcePacketHash = "00112233",
                isPathResponse = false,
            )
            advanceUntilIdle()
            Thread.sleep(100) // Allow Room's IO dispatcher to complete

            // Verify announce was inserted
            val saved = announceDao.getAnnounce(destinationHash)
            assertNotNull("Announce should be saved", saved)
            assertEquals("Test Peer", saved?.peerName)
            assertEquals(2, saved?.hops)
            assertEquals("LXMF_PEER", saved?.nodeType)
            assertFalse("New announce should not be favorited", saved?.isFavorite ?: true)
            val activity = database.peerActivityDao().getActivity(destinationHash)
            assertEquals(saved?.lastSeenTimestamp, activity?.lastReceivedAt)
            assertEquals("ANNOUNCE", activity?.activityType)
        }

    @Test
    fun `path response updates announce metadata without advancing peer activity`() =
        testScope.runTest {
            val destinationHash = "path_response_peer"
            insertTestIdentity()
            contactDao.insertContact(
                ContactEntity(
                    destinationHash = destinationHash,
                    identityHash = TEST_IDENTITY_HASH,
                    publicKey = testPublicKey,
                    addedTimestamp = 500L,
                    addedVia = "MANUAL",
                ),
            )

            database.peerActivityDao().recordActivity(
                destinationHash = destinationHash,
                receivedAt = 1_000L,
                activityType = "MESSAGE",
            )

            assertTrue(
                persistenceManager.persistAnnounce(
                    destinationHash = destinationHash,
                    peerName = "Cached Peer",
                    publicKey = testPublicKey,
                    appData = testAppData,
                    hops = 3,
                    timestamp = 2_000L,
                    nodeType = "PEER",
                    receivingInterface = "TCP",
                    receivingInterfaceType = "TCP",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = "aabbccdd",
                    isPathResponse = true,
                ),
            )

            val announce = announceDao.getAnnounce(destinationHash)
            assertNotNull(announce)
            assertEquals("Cached Peer", announce?.peerName)
            assertEquals(3, announce?.hops)
            assertEquals(0L, announce?.lastSeenTimestamp)
            val activity = database.peerActivityDao().getActivity(destinationHash)
            assertEquals(1_000L, activity?.lastReceivedAt)
            assertEquals("MESSAGE", activity?.activityType)
            val identityHash = network.columba.app.data.util.HashUtils.computeIdentityHash(testPublicKey)
            assertEquals(0L, peerIdentityDao.getPeerIdentity(identityHash)?.lastSeenTimestamp)
            val contact = contactDao.getEnrichedContacts(TEST_IDENTITY_HASH, currentTime = 2_000L).first().single()
            assertEquals(1_000L, contact.lastSeenTimestamp)
        }

    @Test
    fun `replayed announce packet updates peer activity only once`() =
        testScope.runTest {
            val destinationHash = "replayed_announce_peer"

            suspend fun persist(timestamp: Long) =
                persistenceManager.persistAnnounce(
                    destinationHash = destinationHash,
                    peerName = "Peer",
                    publicKey = testPublicKey,
                    appData = testAppData,
                    hops = 1,
                    timestamp = timestamp,
                    nodeType = "PEER",
                    receivingInterface = "TCP",
                    receivingInterfaceType = "TCP",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = "11223344",
                    isPathResponse = false,
                )

            assertTrue(persist(1_000L))
            assertTrue(persist(9_000L))

            val activity = database.peerActivityDao().getActivity(destinationHash)
            assertEquals(1_000L, activity?.lastReceivedAt)
            assertEquals("ANNOUNCE", activity?.activityType)
            assertEquals(1_000L, announceDao.getAnnounce(destinationHash)?.lastSeenTimestamp)
        }

    @Test
    fun `hashless announce updates metadata without advancing peer activity`() =
        testScope.runTest {
            val destinationHash = "hashless_announce_peer"

            assertTrue(
                persistenceManager.persistAnnounce(
                    destinationHash = destinationHash,
                    peerName = "Peer",
                    publicKey = testPublicKey,
                    appData = testAppData,
                    hops = 1,
                    timestamp = 4_000L,
                    nodeType = "PEER",
                    receivingInterface = "TCP",
                    receivingInterfaceType = "TCP",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = null,
                    isPathResponse = false,
                ),
            )

            assertNotNull(announceDao.getAnnounce(destinationHash))
            assertNull(database.peerActivityDao().getActivity(destinationHash))
        }

    @Test
    fun `service-only announce stores destination and identity keys without creating a conversation`() =
        testScope.runTest {
            insertTestIdentity()
            val destinationHash = "orphan_key_peer"
            val timestamp = 1_234L
            val packetHash = "0a0b0c0d"

            assertTrue(
                persistenceManager.persistAnnounce(
                    destinationHash = destinationHash,
                    peerName = "Orphan Key Peer",
                    publicKey = testPublicKey,
                    appData = testAppData,
                    hops = 2,
                    timestamp = timestamp,
                    nodeType = "PEER",
                    receivingInterface = "TCPClientInterface[Backbone]",
                    receivingInterfaceType = null,
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = packetHash,
                    isPathResponse = false,
                ),
            )

            val saved = announceDao.getAnnounce(destinationHash)
            assertNotNull(saved)
            val identityHash = HashUtils.computeIdentityHash(testPublicKey)
            assertEquals(destinationHash, saved?.destinationHash)
            assertEquals(identityHash, saved?.computedIdentityHash)
            assertEquals(timestamp, saved?.lastSeenTimestamp)

            val peerIdentity = peerIdentityDao.getPeerIdentity(identityHash)
            assertNotNull("validated public key must be stored as the identity key", peerIdentity)
            assertArrayEquals(testPublicKey, peerIdentity?.publicKey)
            assertEquals(timestamp, peerIdentity?.lastSeenTimestamp)

            assertNull("announce storage must not create a conversation", conversationDao.getConversation(destinationHash, TEST_IDENTITY_HASH))
            val sightings = announceDao.getRecentInterfaceSightings(destinationHash, Long.MIN_VALUE).first()
            assertEquals(1, sightings.size)
            assertEquals(InterfaceType.TCP_CLIENT.storageName, sightings.single().interfaceType)
            assertEquals("TCPClientInterface[Backbone]", sightings.single().receivingInterface)
            assertEquals(2, sightings.single().hops)
            assertEquals(timestamp, sightings.single().lastSeenTimestamp)
        }

    @Test
    fun `propagation node announce persists transfer limit stamp fields interface and hops`() =
        testScope.runTest {
            insertTestIdentity()
            val destinationHash = "propagation_peer"
            val timestamp = 5_000L
            val packetHash = "0e0f1011"

            assertTrue(
                persistenceManager.persistAnnounce(
                    destinationHash = destinationHash,
                    peerName = "Relay Alpha",
                    publicKey = testPublicKey,
                    appData = testAppData,
                    hops = 4,
                    timestamp = timestamp,
                    nodeType = "PROPAGATION_NODE",
                    receivingInterface = "RNodeInterface[Radio]",
                    receivingInterfaceType = null,
                    aspect = "lxmf.propagation",
                    stampCost = 16,
                    stampCostFlexibility = 3,
                    peeringCost = 18,
                    propagationTransferLimitKb = 256,
                    announcePacketHash = packetHash,
                    isPathResponse = false,
                ),
            )

            val saved = announceDao.getAnnounce(destinationHash)
            assertNotNull(saved)
            assertEquals("Relay Alpha", saved?.peerName)
            assertEquals("PROPAGATION_NODE", saved?.nodeType)
            assertEquals("lxmf.propagation", saved?.aspect)
            assertEquals(4, saved?.hops)
            assertEquals(16, saved?.stampCost)
            assertEquals(3, saved?.stampCostFlexibility)
            assertEquals(18, saved?.peeringCost)
            assertEquals(256, saved?.propagationTransferLimitKb)
            assertEquals("RNodeInterface[Radio]", saved?.receivingInterface)
            assertEquals(InterfaceType.RNODE.storageName, saved?.receivingInterfaceType)
            assertEquals(timestamp, saved?.lastSeenTimestamp)
            assertEquals(HashUtils.computeIdentityHash(testPublicKey), saved?.computedIdentityHash)

            val activity = database.peerActivityDao().getActivity(destinationHash)
            assertEquals(timestamp, activity?.lastReceivedAt)
            assertEquals("ANNOUNCE", activity?.activityType)
            assertEquals(timestamp, peerIdentityDao.getPeerIdentity(HashUtils.computeIdentityHash(testPublicKey))?.lastSeenTimestamp)

            val sightings = announceDao.getRecentInterfaceSightings(destinationHash, Long.MIN_VALUE).first()
            assertEquals(1, sightings.size)
            assertEquals(InterfaceType.RNODE.storageName, sightings.single().interfaceType)
            assertEquals("RNodeInterface[Radio]", sightings.single().receivingInterface)
            assertEquals(4, sightings.single().hops)
            assertEquals(timestamp, sightings.single().lastSeenTimestamp)
        }

    @Test
    fun `missing announce metadata preserves learned name limit favorites and favorite timestamp`() =
        testScope.runTest {
            insertTestIdentity()
            val destinationHash = "preserved_metadata_peer"

            assertTrue(
                persistenceManager.persistAnnounce(
                    destinationHash = destinationHash,
                    peerName = "Relay Alpha",
                    publicKey = testPublicKey,
                    appData = testAppData,
                    hops = 4,
                    timestamp = 2_000L,
                    nodeType = "PROPAGATION_NODE",
                    receivingInterface = "RNodeInterface[Radio]",
                    receivingInterfaceType = null,
                    aspect = "lxmf.propagation",
                    stampCost = 16,
                    stampCostFlexibility = 3,
                    peeringCost = 18,
                    propagationTransferLimitKb = 512,
                    announcePacketHash = "01020304",
                    isPathResponse = false,
                ),
            )
            announceDao.updateFavoriteStatus(destinationHash, true, 1_500L)

            assertTrue(
                persistenceManager.persistAnnounce(
                    destinationHash = destinationHash,
                    peerName = "Peer 01020304",
                    publicKey = testPublicKey,
                    appData = null,
                    hops = 2,
                    timestamp = 3_000L,
                    nodeType = "PROPAGATION_NODE",
                    receivingInterface = "Bluetooth_LE",
                    receivingInterfaceType = null,
                    aspect = "lxmf.propagation",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = "05060708",
                    isPathResponse = false,
                ),
            )

            val saved = announceDao.getAnnounce(destinationHash)
            assertNotNull(saved)
            assertEquals("Relay Alpha", saved?.peerName)
            assertEquals(512, saved?.propagationTransferLimitKb)
            assertTrue(saved?.isFavorite == true)
            assertEquals(1_500L, saved?.favoritedTimestamp)
            assertEquals(3_000L, saved?.lastSeenTimestamp)
            assertEquals(3_000L, peerIdentityDao.getPeerIdentity(HashUtils.computeIdentityHash(testPublicKey))?.lastSeenTimestamp)
            assertEquals(3_000L, database.peerActivityDao().getActivity(destinationHash)?.lastReceivedAt)
        }

    @Test
    fun `replay and stale packets do not erase a newer valid sighting`() =
        testScope.runTest {
            insertTestIdentity()
            val destinationHash = "stale_replay_peer"

            suspend fun persist(
                timestamp: Long,
                packetHash: String,
                peerName: String,
                hops: Int,
                receivingInterface: String,
                limitKb: Int,
            ): Boolean =
                persistenceManager.persistAnnounce(
                    destinationHash = destinationHash,
                    peerName = peerName,
                    publicKey = testPublicKey,
                    appData = testAppData,
                    hops = hops,
                    timestamp = timestamp,
                    nodeType = "PROPAGATION_NODE",
                    receivingInterface = receivingInterface,
                    receivingInterfaceType = null,
                    aspect = "lxmf.propagation",
                    stampCost = 16,
                    stampCostFlexibility = 3,
                    peeringCost = 18,
                    propagationTransferLimitKb = limitKb,
                    announcePacketHash = packetHash,
                    isPathResponse = false,
                )

            // Packet A is the older valid announce.
            assertTrue(persist(1_000L, "aaaa", "Old Packet", 5, "Bluetooth_LE", 128))
            // Packet B is newer and becomes the current announce/sighting.
            assertTrue(persist(2_000L, "bbbb", "Newest Packet", 2, "RNodeInterface[Radio]", 512))
            // Packet A is replayed after B; it must not overwrite B.
            assertTrue(persist(3_000L, "aaaa", "Old Packet", 5, "Bluetooth_LE", 128))
            // A different but stale packet C also arrives after B; it must not erase B.
            assertTrue(persist(1_500L, "cccc", "Stale Packet", 7, "TCPClientInterface[Backbone]", 64))
            assertTrue(database.peerActivityDao().hasEvent("announce:cccc"))
            // Replaying C later must also stay stale because its event ID was recorded.
            assertTrue(persist(3_000L, "cccc", "Stale Replay", 8, "TCPClientInterface[Backbone]", 32))

            val saved = announceDao.getAnnounce(destinationHash)
            assertNotNull(saved)
            assertEquals("Newest Packet", saved?.peerName)
            assertEquals(2, saved?.hops)
            assertEquals("RNodeInterface[Radio]", saved?.receivingInterface)
            assertEquals(InterfaceType.RNODE.storageName, saved?.receivingInterfaceType)
            assertEquals(512, saved?.propagationTransferLimitKb)
            assertEquals(2_000L, saved?.lastSeenTimestamp)

            val activity = database.peerActivityDao().getActivity(destinationHash)
            assertEquals(2_000L, activity?.lastReceivedAt)
            assertEquals("ANNOUNCE", activity?.activityType)
            val key = peerIdentityDao.getPeerIdentity(HashUtils.computeIdentityHash(testPublicKey))
            assertEquals(2_000L, key?.lastSeenTimestamp)
            val sender = Destination.hash(Hashes.truncatedHash(testPublicKey), "lxmf", "delivery").toHex()
            assertEquals(sender, key?.lxmfSenderHash)
            assertArrayEquals(testPublicKey, peerIdentityDao.findSenderKeys(listOf(sender)).single().publicKey)

            val sightings = announceDao.getRecentInterfaceSightings(destinationHash, 0L).first()
            assertEquals(2, sightings.size)
            val newestSighting = sightings.first { it.interfaceType == InterfaceType.RNODE.storageName }
            assertEquals("RNodeInterface[Radio]", newestSighting.receivingInterface)
            assertEquals(2, newestSighting.hops)
            assertEquals(2_000L, newestSighting.lastSeenTimestamp)
            val oldSighting = sightings.first { it.interfaceType == InterfaceType.BLE.storageName }
            assertEquals("Bluetooth_LE", oldSighting.receivingInterface)
            assertEquals(5, oldSighting.hops)
            assertEquals(1_000L, oldSighting.lastSeenTimestamp)
            assertNull(sightings.firstOrNull { it.interfaceType == InterfaceType.TCP_CLIENT.storageName })
        }

    @Test
    fun `same millisecond distinct packets across interfaces admit both and record each sighting once`() =
        testScope.runTest {
            insertTestIdentity()
            val destinationHash = "same_millisecond_interfaces"

            suspend fun persist(
                timestamp: Long,
                packetHash: String,
                peerName: String,
                hops: Int,
                receivingInterface: String,
                limitKb: Int,
            ): Boolean =
                persistenceManager.persistAnnounce(
                    destinationHash = destinationHash,
                    peerName = peerName,
                    publicKey = testPublicKey,
                    appData = testAppData,
                    hops = hops,
                    timestamp = timestamp,
                    nodeType = "PROPAGATION_NODE",
                    receivingInterface = receivingInterface,
                    receivingInterfaceType = null,
                    aspect = "lxmf.propagation",
                    stampCost = 16,
                    stampCostFlexibility = 3,
                    peeringCost = 18,
                    propagationTransferLimitKb = limitKb,
                    announcePacketHash = packetHash,
                    isPathResponse = false,
                )

            assertTrue(persist(2_000L, "11111111", "Newest Packet", 2, "Bluetooth_LE", 256))
            assertTrue(persist(2_000L, "22222222", "Other Interface", 1, "RNodeInterface[Radio]", 512))

            assertTrue(database.peerActivityDao().hasEvent("announce:11111111"))
            assertTrue(database.peerActivityDao().hasEvent("announce:22222222"))
            val saved = announceDao.getAnnounce(destinationHash)
            assertNotNull(saved)
            assertEquals("Newest Packet", saved?.peerName)
            assertEquals(2, saved?.hops)
            assertEquals("Bluetooth_LE", saved?.receivingInterface)
            assertEquals(InterfaceType.BLE.storageName, saved?.receivingInterfaceType)
            assertEquals(256, saved?.propagationTransferLimitKb)
            assertEquals(2_000L, saved?.lastSeenTimestamp)
            assertEquals(2_000L, database.peerActivityDao().getActivity(destinationHash)?.lastReceivedAt)
            assertEquals("ANNOUNCE", database.peerActivityDao().getActivity(destinationHash)?.activityType)
            assertEquals(
                2_000L,
                peerIdentityDao.getPeerIdentity(HashUtils.computeIdentityHash(testPublicKey))?.lastSeenTimestamp,
            )

            val sightings = announceDao.getRecentInterfaceSightings(destinationHash, 0L).first()
            assertEquals(2, sightings.size)
            val bleSighting = sightings.first { it.interfaceType == InterfaceType.BLE.storageName }
            assertEquals("Bluetooth_LE", bleSighting.receivingInterface)
            assertEquals(2, bleSighting.hops)
            assertEquals(2_000L, bleSighting.lastSeenTimestamp)
            val rnodeSighting = sightings.first { it.interfaceType == InterfaceType.RNODE.storageName }
            assertEquals("RNodeInterface[Radio]", rnodeSighting.receivingInterface)
            assertEquals(1, rnodeSighting.hops)
            assertEquals(2_000L, rnodeSighting.lastSeenTimestamp)
            assertNull(sightings.firstOrNull { it.interfaceType == InterfaceType.TCP_CLIENT.storageName })

            val eventCountBeforeReplay =
                database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM peer_activity_events").use { cursor ->
                    cursor.moveToFirst()
                    cursor.getInt(0)
                }
            assertEquals(2, eventCountBeforeReplay)
            assertTrue(persist(3_000L, "22222222", "Other Interface", 1, "RNodeInterface[Radio]", 512))
            assertEquals(
                eventCountBeforeReplay,
                database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM peer_activity_events").use { cursor ->
                    cursor.moveToFirst()
                    cursor.getInt(0)
                },
            )
            assertEquals(
                sightings,
                announceDao.getRecentInterfaceSightings(destinationHash, 0L).first(),
            )
            assertEquals(saved, announceDao.getAnnounce(destinationHash))
        }

    @Test
    fun `blocked and empty-key announces write no rows`() =
        testScope.runTest {
            insertTestIdentity()
            val blockedDestination = "blocked_announce_peer"
            database.blockedPeerDao().insertBlockedPeer(
                BlockedPeerEntity(
                    peerHash = blockedDestination,
                    identityHash = TEST_IDENTITY_HASH,
                    peerIdentityHash = null,
                    displayName = "Blocked",
                    blockedTimestamp = 1L,
                    isBlackholeEnabled = false,
                ),
            )

            assertFalse(
                persistenceManager.persistAnnounce(
                    destinationHash = blockedDestination,
                    peerName = "Blocked Peer",
                    publicKey = testPublicKey,
                    appData = testAppData,
                    hops = 1,
                    timestamp = 1_000L,
                    nodeType = "PEER",
                    receivingInterface = "TCP",
                    receivingInterfaceType = "TCP_CLIENT",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = "0a0b0c0d",
                    isPathResponse = false,
                ),
            )
            assertNull(announceDao.getAnnounce(blockedDestination))
            assertNull(database.peerActivityDao().getActivity(blockedDestination))
            assertNull(peerIdentityDao.getPeerIdentity(HashUtils.computeIdentityHash(testPublicKey)))
            assertNull(conversationDao.getConversation(blockedDestination, TEST_IDENTITY_HASH))

            val emptyKeyDestination = "empty_key_peer"
            assertFalse(
                persistenceManager.persistAnnounce(
                    destinationHash = emptyKeyDestination,
                    peerName = "Empty Key Peer",
                    publicKey = ByteArray(0),
                    appData = testAppData,
                    hops = 1,
                    timestamp = 2_000L,
                    nodeType = "PEER",
                    receivingInterface = "TCP",
                    receivingInterfaceType = "TCP_CLIENT",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = "1a2b3c4d",
                    isPathResponse = false,
                ),
            )
            assertNull(announceDao.getAnnounce(emptyKeyDestination))
            assertNull(database.peerActivityDao().getActivity(emptyKeyDestination))
            assertNull(peerIdentityDao.getPeerIdentity(HashUtils.computeIdentityHash(ByteArray(0))))
            assertNull(conversationDao.getConversation(emptyKeyDestination, TEST_IDENTITY_HASH))

            val admittedEvents =
                database.openHelper.readableDatabase
                    .query("SELECT COUNT(*) FROM peer_activity_events")
                    .use { cursor ->
                        cursor.moveToFirst()
                        cursor.getInt(0)
                    }
            assertEquals(0, admittedEvents)
        }

    // ========== Fault Injection / Rollback Tests ==========
    //
    // These tests wrap the real database in a spy and re-stub ServiceDatabaseProvider so the
    // manager resolves the spy. Unstubbed calls delegate to the real DAOs and the real
    // in-memory connection, so admission, activity, parent, sighting and identity writes
    // still run inside one genuine Room transaction; only the injected call fails.

    private fun countLedgerEvents(): Int =
        database.openHelper.readableDatabase
            .query("SELECT COUNT(*) FROM peer_activity_events")
            .use { cursor ->
                cursor.moveToFirst()
                cursor.getInt(0)
            }

    @Suppress("SleepInsteadOfDelay") // Room dispatches to IO, test dispatcher can't control it
    @Test
    fun `announce rollback after admission leaves no partial rows or ledger ids`() =
        testScope.runTest {
            insertTestIdentity()
            val destinationHash = "rollback_after_admission"
            val spyAnnounceDao = spyk(database.announceDao())
            val spyDatabase = spyk(database)
            every { spyDatabase.announceDao() } returns spyAnnounceDao
            every { ServiceDatabaseProvider.getDatabase(any()) } returns spyDatabase
            val manager = ServicePersistenceManager(context, testScope, settingsAccessor, false)
            // The fault lands after admission already wrote the ledger event and activity row.
            coEvery { spyAnnounceDao.upsertAnnounce(any()) } throws IOException("fault after admission")

            val persisted =
                manager.persistAnnounce(
                    destinationHash = destinationHash,
                    peerName = "Rollback Peer",
                    publicKey = testPublicKey,
                    appData = testAppData,
                    hops = 1,
                    timestamp = 1_000L,
                    nodeType = "PEER",
                    receivingInterface = "TCP",
                    receivingInterfaceType = "TCP_CLIENT",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = "deadbeef",
                    isPathResponse = false,
                )
            advanceUntilIdle()
            Thread.sleep(200)

            assertFalse(persisted)
            assertNull(announceDao.getAnnounce(destinationHash))
            assertNull(database.peerActivityDao().getActivity(destinationHash))
            assertNull(peerIdentityDao.getPeerIdentity(HashUtils.computeIdentityHash(testPublicKey)))
            assertFalse(database.peerActivityDao().hasEvent("announce:deadbeef"))
            assertTrue(announceDao.getRecentInterfaceSightings(destinationHash, 0L).first().isEmpty())
            assertEquals(0, countLedgerEvents())
        }

    @Suppress("SleepInsteadOfDelay") // Room dispatches to IO, test dispatcher can't control it
    @Test
    fun `announce rollback after child writes removes parent sighting ledger and activity`() =
        testScope.runTest {
            insertTestIdentity()
            val destinationHash = "rollback_after_children"
            val spyPeerIdentityDao = spyk(database.peerIdentityDao())
            val spyDatabase = spyk(database)
            every { spyDatabase.peerIdentityDao() } returns spyPeerIdentityDao
            every { ServiceDatabaseProvider.getDatabase(any()) } returns spyDatabase
            val manager = ServicePersistenceManager(context, testScope, settingsAccessor, false)
            // The fault lands after parent and sighting children were already written.
            coEvery { spyPeerIdentityDao.insertPeerIdentity(any()) } throws IOException("fault after child writes")

            val persisted =
                manager.persistAnnounce(
                    destinationHash = destinationHash,
                    peerName = "Rollback Peer",
                    publicKey = testPublicKey,
                    appData = testAppData,
                    hops = 1,
                    timestamp = 1_000L,
                    nodeType = "PEER",
                    receivingInterface = "TCP",
                    receivingInterfaceType = "TCP_CLIENT",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = "cafebabe",
                    isPathResponse = false,
                )
            advanceUntilIdle()
            Thread.sleep(200)

            assertFalse(persisted)
            assertNull(announceDao.getAnnounce(destinationHash))
            assertNull(database.peerActivityDao().getActivity(destinationHash))
            assertNull(peerIdentityDao.getPeerIdentity(HashUtils.computeIdentityHash(testPublicKey)))
            assertFalse(database.peerActivityDao().hasEvent("announce:cafebabe"))
            assertTrue(announceDao.getRecentInterfaceSightings(destinationHash, 0L).first().isEmpty())
            assertEquals(0, countLedgerEvents())
        }

    @Suppress("SleepInsteadOfDelay") // Room dispatches to IO, test dispatcher can't control it
    @Test
    fun `bounded retry commits announce exactly once after transient sighting fault`() =
        testScope.runTest {
            insertTestIdentity()
            val destinationHash = "retry_commits_once"
            val spyAnnounceDao = spyk(database.announceDao())
            val spyDatabase = spyk(database)
            every { spyDatabase.announceDao() } returns spyAnnounceDao
            every { ServiceDatabaseProvider.getDatabase(any()) } returns spyDatabase
            val manager = ServicePersistenceManager(context, testScope, settingsAccessor, false)
            var sightingAttempts = 0
            coEvery { spyAnnounceDao.upsertInterfaceSighting(any()) } coAnswers {
                sightingAttempts++
                if (sightingAttempts == 1) {
                    throw IOException("transient fault")
                }
                database.announceDao().upsertInterfaceSighting(firstArg())
            }

            val persisted =
                manager.persistAnnounce(
                    destinationHash = destinationHash,
                    peerName = "Retry Peer",
                    publicKey = testPublicKey,
                    appData = testAppData,
                    hops = 1,
                    timestamp = 1_000L,
                    nodeType = "PEER",
                    receivingInterface = "TCP",
                    receivingInterfaceType = "TCP_CLIENT",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = "retry0001",
                    isPathResponse = false,
                )
            advanceUntilIdle()
            Thread.sleep(300)

            assertTrue(persisted)
            assertEquals(2, sightingAttempts)
            assertNotNull(announceDao.getAnnounce(destinationHash))
            assertEquals(1, announceDao.getRecentInterfaceSightings(destinationHash, 0L).first().size)
            assertEquals(1_000L, database.peerActivityDao().getActivity(destinationHash)?.lastReceivedAt)
            assertTrue(database.peerActivityDao().hasEvent("announce:retry0001"))
            // The rolled-back first attempt must not leave a second ledger row behind.
            assertEquals(1, countLedgerEvents())
        }

    @Suppress("SleepInsteadOfDelay") // Room dispatches to IO, test dispatcher can't control it
    @Test
    fun `persistent storage failure stays bounded and does not consume ledger ids`() =
        testScope.runTest {
            insertTestIdentity()
            val destinationHash = "persistent_failure_peer"
            val spyAnnounceDao = spyk(database.announceDao())
            val spyDatabase = spyk(database)
            every { spyDatabase.announceDao() } returns spyAnnounceDao
            every { ServiceDatabaseProvider.getDatabase(any()) } returns spyDatabase
            val manager = ServicePersistenceManager(context, testScope, settingsAccessor, false)
            var sightingAttempts = 0
            coEvery { spyAnnounceDao.upsertInterfaceSighting(any()) } coAnswers {
                sightingAttempts++
                throw IOException("persistent fault")
            }

            val failed =
                manager.persistAnnounce(
                    destinationHash = destinationHash,
                    peerName = "Persistent Peer",
                    publicKey = testPublicKey,
                    appData = testAppData,
                    hops = 1,
                    timestamp = 1_000L,
                    nodeType = "PEER",
                    receivingInterface = "TCP",
                    receivingInterfaceType = "TCP_CLIENT",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = "persistent01",
                    isPathResponse = false,
                )
            advanceUntilIdle()
            Thread.sleep(300)

            assertFalse(failed)
            assertNull(announceDao.getAnnounce(destinationHash))
            assertNull(database.peerActivityDao().getActivity(destinationHash))
            assertFalse(database.peerActivityDao().hasEvent("announce:persistent01"))
            assertEquals(0, countLedgerEvents())
            // Bounded retry: the initial attempt plus the two ANNOUNCE_RETRY_DELAYS_MS retries,
            // each entering the faulted sighting call exactly once before giving up.
            assertEquals(3, sightingAttempts)

            // Rolled-back attempts must not consume the event ID: the same packet still
            // admits cleanly afterwards, which is what keeps app-side recovery possible.
            coEvery { spyAnnounceDao.upsertInterfaceSighting(any()) } coAnswers {
                database.announceDao().upsertInterfaceSighting(firstArg())
            }
            val recovered =
                manager.persistAnnounce(
                    destinationHash = destinationHash,
                    peerName = "Persistent Peer",
                    publicKey = testPublicKey,
                    appData = testAppData,
                    hops = 1,
                    timestamp = 1_000L,
                    nodeType = "PEER",
                    receivingInterface = "TCP",
                    receivingInterfaceType = "TCP_CLIENT",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = "persistent01",
                    isPathResponse = false,
                )
            advanceUntilIdle()
            Thread.sleep(300)

            assertTrue(recovered)
            assertNotNull(announceDao.getAnnounce(destinationHash))
            assertTrue(database.peerActivityDao().hasEvent("announce:persistent01"))
            assertEquals(1, countLedgerEvents())
        }

    @Suppress("SleepInsteadOfDelay") // Room dispatches to IO, test dispatcher can't control it
    @Test
    fun `cancellation mid-write rolls back atomically and is not retried`() =
        testScope.runTest {
            insertTestIdentity()
            val destinationHash = "cancel_midwrite_peer"
            val spyAnnounceDao = spyk(database.announceDao())
            val spyDatabase = spyk(database)
            every { spyDatabase.announceDao() } returns spyAnnounceDao
            every { ServiceDatabaseProvider.getDatabase(any()) } returns spyDatabase
            val manager = ServicePersistenceManager(context, testScope, settingsAccessor, false)

            // Park the writer inside the sighting call, which runs after the ledger, activity and
            // parent writes have already started in this transaction. await() on a deferred that
            // never completes is a cancellable suspension point: cancelling the job delivers
            // CancellationException right here, inside the still-open transaction.
            val entered = CompletableDeferred<Unit>()
            val neverCompletes = CompletableDeferred<Unit>()
            var sightingCalls = 0
            coEvery { spyAnnounceDao.upsertInterfaceSighting(any()) } coAnswers {
                sightingCalls++
                entered.complete(Unit)
                neverCompletes.await()
            }

            val returned = CompletableDeferred<Boolean>()
            val job =
                launch(Dispatchers.IO) {
                    val persisted =
                        manager.persistAnnounce(
                            destinationHash = destinationHash,
                            peerName = "Cancel Peer",
                            publicKey = testPublicKey,
                            appData = testAppData,
                            hops = 1,
                            timestamp = 1_000L,
                            nodeType = "PEER",
                            receivingInterface = "TCP",
                            receivingInterfaceType = "TCP_CLIENT",
                            aspect = "lxmf.delivery",
                            stampCost = null,
                            stampCostFlexibility = null,
                            peeringCost = null,
                            propagationTransferLimitKb = null,
                            announcePacketHash = "cancel01",
                            isPathResponse = false,
                        )
                    returned.complete(persisted)
                }
            // Wait until the writer is parked inside the transaction, then cancel it.
            entered.await()
            job.cancel()
            job.join()
            advanceUntilIdle()
            Thread.sleep(200)

            // Cancellation propagates: persistAnnounce never returned a value, so it was not
            // swallowed into a false STORAGE_FAILURE result.
            assertFalse("persistAnnounce must not return a value when cancelled", returned.isCompleted)
            // The retry loop never re-entered the faulted call: cancellation is not retried.
            assertEquals(1, sightingCalls)
            // The open transaction rolled back atomically: no partial row survived.
            assertNull(announceDao.getAnnounce(destinationHash))
            assertNull(database.peerActivityDao().getActivity(destinationHash))
            assertFalse(database.peerActivityDao().hasEvent("announce:cancel01"))
            assertTrue(announceDao.getRecentInterfaceSightings(destinationHash, 0L).first().isEmpty())
            assertNull(peerIdentityDao.getPeerIdentity(HashUtils.computeIdentityHash(testPublicKey)))
            assertEquals(0, countLedgerEvents())
        }

    @Suppress("SleepInsteadOfDelay") // Room dispatches to IO, test dispatcher can't control it
    @Test
    fun `message and announce writes converge on shared peer activity`() =
        testScope.runTest {
            insertTestIdentity()
            val destinationHash = "convergence_peer"

            suspend fun persistAnnounce(
                timestamp: Long,
                packetHash: String,
            ): Boolean =
                persistenceManager.persistAnnounce(
                    destinationHash = destinationHash,
                    peerName = "Convergence Peer",
                    publicKey = testPublicKey,
                    appData = testAppData,
                    hops = 1,
                    timestamp = timestamp,
                    nodeType = "PEER",
                    receivingInterface = "TCP",
                    receivingInterfaceType = "TCP_CLIENT",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = packetHash,
                    isPathResponse = false,
                )

            suspend fun persistMessage(
                messageHash: String,
                timestamp: Long,
            ): Boolean =
                persistenceManager.persistMessage(
                    messageHash = messageHash,
                    content = "message $messageHash",
                    sourceHash = destinationHash,
                    timestamp = timestamp,
                    fieldsJson = null,
                    publicKey = testPublicKey,
                    replyToMessageId = null,
                    deliveryMethod = "direct",
                )

            // Announce activity uses the packet timestamp.
            assertTrue(persistAnnounce(3_000L, "conv_announce_first"))
            var activity = database.peerActivityDao().getActivity(destinationHash)
            assertEquals(3_000L, activity?.lastReceivedAt)
            assertEquals("ANNOUNCE", activity?.activityType)

            // An older announce must not regress it.
            assertTrue(persistAnnounce(2_000L, "conv_announce_old"))
            activity = database.peerActivityDao().getActivity(destinationHash)
            assertEquals(3_000L, activity?.lastReceivedAt)
            assertEquals("ANNOUNCE", activity?.activityType)

            // Message activity is wall-clock at ingestion and advances past the announce.
            val beforeMessage = System.currentTimeMillis()
            assertTrue(persistMessage("conv_msg", 1_000L))
            activity = database.peerActivityDao().getActivity(destinationHash)
            assertNotNull(activity)
            assertTrue(
                "message activity must advance to ingestion wall clock",
                (activity?.lastReceivedAt ?: 0L) >= beforeMessage,
            )
            assertEquals("MESSAGE", activity?.activityType)

            // A newer announce advances over message activity through the update path.
            val newerThanMessage = System.currentTimeMillis() + 60_000
            assertTrue(persistAnnounce(newerThanMessage, "conv_announce_new"))
            activity = database.peerActivityDao().getActivity(destinationHash)
            assertEquals(newerThanMessage, activity?.lastReceivedAt)
            assertEquals("ANNOUNCE", activity?.activityType)

            // An older message must not regress the newer announce activity.
            assertTrue(persistMessage("conv_msg_old", 500L))
            activity = database.peerActivityDao().getActivity(destinationHash)
            assertEquals(newerThanMessage, activity?.lastReceivedAt)
            assertEquals("ANNOUNCE", activity?.activityType)

            // Every row survived; nothing was lost or duplicated.
            assertNotNull(announceDao.getAnnounce(destinationHash))
            assertNotNull(messageDao.getMessageById("conv_msg", TEST_IDENTITY_HASH))
            assertNotNull(messageDao.getMessageById("conv_msg_old", TEST_IDENTITY_HASH))
            assertTrue(database.peerActivityDao().hasEvent("announce:conv_announce_first"))
            assertTrue(database.peerActivityDao().hasEvent("announce:conv_announce_old"))
            assertTrue(database.peerActivityDao().hasEvent("announce:conv_announce_new"))
        }

    @Suppress("SleepInsteadOfDelay") // Room dispatches to IO, test dispatcher can't control it
    @Test
    fun `concurrent competing announces converge on the newer packet`() =
        testScope.runTest {
            insertTestIdentity()
            val destinationHash = "concurrent_compete_peer"
            val olderTimestamp = 2_000L
            val newerTimestamp = 5_000L

            suspend fun persist(
                timestamp: Long,
                packetHash: String,
            ): Boolean =
                persistenceManager.persistAnnounce(
                    destinationHash = destinationHash,
                    peerName = "Concurrent Peer",
                    publicKey = testPublicKey,
                    appData = testAppData,
                    hops = 1,
                    timestamp = timestamp,
                    nodeType = "PEER",
                    receivingInterface = "TCP",
                    receivingInterfaceType = "TCP_CLIENT",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = packetHash,
                    isPathResponse = false,
                )

            // Both writers race from a shared barrier. Room serializes the two transactions on the
            // single in-memory connection (the second waits for the first to commit; it does not
            // collide), so the commit order is non-deterministic but the convergence result is
            // not: the newer packet's timestamp must win regardless of which writer commits
            // first, and neither write may be lost or duplicated.
            val barrier = CyclicBarrier(2)
            val older =
                async(Dispatchers.IO) {
                    barrier.await()
                    persist(olderTimestamp, "concurrent_old")
                }
            val newer =
                async(Dispatchers.IO) {
                    barrier.await()
                    persist(newerTimestamp, "concurrent_new")
                }
            val olderResult = older.await()
            val newerResult = newer.await()
            advanceUntilIdle()
            Thread.sleep(200)

            // Both writers committed; neither hit a storage collision.
            assertTrue(olderResult)
            assertTrue(newerResult)

            // The newer packet wins the shared activity row in either commit order.
            val activity = database.peerActivityDao().getActivity(destinationHash)
            assertEquals(newerTimestamp, activity?.lastReceivedAt)
            assertEquals("ANNOUNCE", activity?.activityType)

            // The announce row and its interface sighting converge on the newer timestamp, with
            // exactly one sighting row (no duplicate, no lost write).
            val announce = announceDao.getAnnounce(destinationHash)
            assertNotNull(announce)
            assertEquals(newerTimestamp, announce?.lastSeenTimestamp)
            val sightings = announceDao.getRecentInterfaceSightings(destinationHash, 0L).first()
            assertEquals(1, sightings.size)
            assertEquals(newerTimestamp, sightings.first().lastSeenTimestamp)

            // Both packets were admitted exactly once through the ledger dedup.
            assertTrue(database.peerActivityDao().hasEvent("announce:concurrent_old"))
            assertTrue(database.peerActivityDao().hasEvent("announce:concurrent_new"))
        }

    // Note: "persistAnnounce preserves favorite status on update" test was removed.
    // The mock-based test in ServicePersistenceManagerTest verifies this logic.
    // Testing fire-and-forget coroutines with async Room operations is unreliable
    // since Room dispatches to Dispatchers.IO which isn't controlled by test dispatchers.

    // ========== persistMessage() Tests ==========

    @Test
    fun `persistMessage saves new message to database`() =
        testScope.runTest {
            // Setup: Insert active identity
            insertTestIdentity()

            val result =
                persistenceManager.persistMessage(
                    messageHash = "msg_new_123456789012345678901234",
                    content = "Hello, world!",
                    sourceHash = TEST_PEER_HASH,
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = testPublicKey,
                    replyToMessageId = null,
                    deliveryMethod = "direct",
                )
            advanceUntilIdle()

            assertTrue("persistMessage should return true", result)

            // Verify message was inserted
            val saved = messageDao.getMessageById("msg_new_123456789012345678901234", TEST_IDENTITY_HASH)
            assertNotNull("Message should exist", saved)
            assertEquals("Hello, world!", saved?.content)
            assertEquals(TEST_PEER_HASH, saved?.conversationHash)
            assertFalse("Message should be marked as received", saved?.isFromMe ?: true)
        }

    @Test
    fun `persistMessage creates new conversation when none exists`() =
        testScope.runTest {
            insertTestIdentity()

            // Verify no conversation exists
            assertNull(conversationDao.getConversation(TEST_PEER_HASH, TEST_IDENTITY_HASH))

            persistenceManager.persistMessage(
                messageHash = "msg_conv_create_12345678901234567",
                content = "First message",
                sourceHash = TEST_PEER_HASH,
                timestamp = 1000L,
                fieldsJson = null,
                publicKey = null,
                replyToMessageId = null,
                deliveryMethod = null,
            )
            advanceUntilIdle()

            // Verify conversation was created
            val conversation = conversationDao.getConversation(TEST_PEER_HASH, TEST_IDENTITY_HASH)
            assertNotNull("Conversation should be created", conversation)
            assertEquals("First message".take(100), conversation?.lastMessage)
            assertEquals(1, conversation?.unreadCount)
        }

    @Test
    fun `persistMessage updates existing conversation`() =
        testScope.runTest {
            insertTestIdentity()

            // Setup: Create existing conversation
            val existingConversation =
                ConversationEntity(
                    peerHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    peerName = "Existing Peer",
                    peerPublicKey = null,
                    lastMessage = "Previous message",
                    lastMessageTimestamp = 500L,
                    unreadCount = 2,
                    lastSeenTimestamp = 0L,
                )
            conversationDao.insertConversation(existingConversation)

            // Verify precondition
            assertEquals(2, conversationDao.getConversation(TEST_PEER_HASH, TEST_IDENTITY_HASH)?.unreadCount)

            persistenceManager.persistMessage(
                messageHash = "msg_update_conv_123456789012345678",
                content = "New message",
                sourceHash = TEST_PEER_HASH,
                timestamp = 1000L,
                fieldsJson = null,
                publicKey = testPublicKey,
                replyToMessageId = null,
                deliveryMethod = null,
            )
            advanceUntilIdle()

            // Verify conversation was updated
            val updated = conversationDao.getConversation(TEST_PEER_HASH, TEST_IDENTITY_HASH)
            assertEquals("New message", updated?.lastMessage)
            assertEquals(3, updated?.unreadCount) // 2 + 1
            // lastMessageTimestamp now uses local receive time (System.currentTimeMillis()),
            // not the sender's timestamp, to prevent clock-drift reordering.
            assertTrue(
                "lastMessageTimestamp should be recent wall-clock time",
                updated!!.lastMessageTimestamp > 500L,
            )
        }

    @Test
    fun `persistMessage does NOT insert duplicate message - key deduplication test`() =
        testScope.runTest {
            insertTestIdentity()

            val messageHash = "msg_dup_test_12345678901234567890"
            val originalTimestamp = 1000L
            val replayTimestamp = 5000L

            // Insert original message
            persistenceManager.persistMessage(
                messageHash = messageHash,
                content = "Original content",
                sourceHash = TEST_PEER_HASH,
                timestamp = originalTimestamp,
                fieldsJson = null,
                publicKey = null,
                replyToMessageId = null,
                deliveryMethod = null,
            )
            advanceUntilIdle()

            // Verify original was saved
            val afterFirst = messageDao.getMessageById(messageHash, TEST_IDENTITY_HASH)
            assertNotNull(afterFirst)
            assertEquals(originalTimestamp, afterFirst?.timestamp)
            assertEquals("Original content", afterFirst?.content)

            // Try to persist duplicate with different timestamp (simulating LXMF replay)
            val result =
                persistenceManager.persistMessage(
                    messageHash = messageHash, // Same ID
                    content = "Replayed content", // Different content
                    sourceHash = TEST_PEER_HASH,
                    timestamp = replayTimestamp, // Different timestamp
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )
            advanceUntilIdle()

            // Duplicate should return true (message exists)
            assertTrue("persistMessage should return true for duplicates", result)

            // Original message should be preserved
            val afterReplay = messageDao.getMessageById(messageHash, TEST_IDENTITY_HASH)
            assertEquals("Original timestamp preserved", originalTimestamp, afterReplay?.timestamp)
            assertEquals("Original content preserved", "Original content", afterReplay?.content)

            // Only one message should exist
            val allMessages = messageDao.getAllMessagesForIdentity(TEST_IDENTITY_HASH)
            assertEquals("Only 1 message should exist", 1, allMessages.size)
        }

    @Test
    fun `persistMessage returns false when no active identity`() =
        testScope.runTest {
            // No identity inserted

            val result =
                persistenceManager.persistMessage(
                    messageHash = "msg_no_identity_123456789012345",
                    content = "Hello",
                    sourceHash = TEST_PEER_HASH,
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )
            advanceUntilIdle()

            assertFalse("Should return false when no active identity", result)
        }

    // ========== Block Unknown Senders Tests ==========

    @Test
    fun `persistMessage blocks unknown sender when setting enabled`() =
        testScope.runTest {
            insertTestIdentity()

            // Enable blocking
            every { settingsAccessor.getBlockUnknownSenders() } returns true

            // No contact exists for this sender

            val result =
                persistenceManager.persistMessage(
                    messageHash = "msg_blocked_1234567890123456789",
                    content = "Hello from stranger",
                    sourceHash = "unknown_peer_hash_123456789012",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )
            advanceUntilIdle()

            assertFalse("Should return false when blocked", result)

            // Message should NOT be saved
            val saved = messageDao.getMessageById("msg_blocked_1234567890123456789", TEST_IDENTITY_HASH)
            assertNull("Blocked message should not be saved", saved)
        }

    @Test
    fun `persistMessage allows known contact when blocking enabled`() =
        testScope.runTest {
            insertTestIdentity()

            // Enable blocking
            every { settingsAccessor.getBlockUnknownSenders() } returns true

            // Add sender as a contact
            val contact =
                ContactEntity(
                    destinationHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    publicKey = testPublicKey,
                    customNickname = "My Friend",
                    addedTimestamp = System.currentTimeMillis(),
                    addedVia = "MANUAL",
                )
            contactDao.insertContact(contact)

            val result =
                persistenceManager.persistMessage(
                    messageHash = "msg_contact_12345678901234567890",
                    content = "Hello from friend",
                    sourceHash = TEST_PEER_HASH,
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )
            advanceUntilIdle()

            assertTrue("Should return true for known contacts", result)

            // Message should be saved
            val saved = messageDao.getMessageById("msg_contact_12345678901234567890", TEST_IDENTITY_HASH)
            assertNotNull("Message from contact should be saved", saved)
        }

    // ========== Blocked Peer Tests ==========

    @Test
    fun `persistMessage blocks message from blocked peer`() =
        testScope.runTest {
            insertTestIdentity()

            // Block the peer in the database
            val blockedPeerDao = database.blockedPeerDao()
            blockedPeerDao.insertBlockedPeer(
                network.columba.app.data.db.entity.BlockedPeerEntity(
                    peerHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    peerIdentityHash = null,
                    displayName = "Blocked User",
                    blockedTimestamp = System.currentTimeMillis(),
                    isBlackholeEnabled = false,
                ),
            )

            val result =
                persistenceManager.persistMessage(
                    messageHash = "msg_from_blocked_12345678901234",
                    content = "You should not see this",
                    sourceHash = TEST_PEER_HASH,
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )
            advanceUntilIdle()

            assertFalse("Should return false for blocked peer", result)

            val saved = messageDao.getMessageById("msg_from_blocked_12345678901234", TEST_IDENTITY_HASH)
            assertNull("Message from blocked peer should not be saved", saved)
        }

    @Test
    fun `persistMessage allows message from non-blocked peer`() =
        testScope.runTest {
            insertTestIdentity()

            // Block a different peer
            val blockedPeerDao = database.blockedPeerDao()
            blockedPeerDao.insertBlockedPeer(
                network.columba.app.data.db.entity.BlockedPeerEntity(
                    peerHash = "some_other_peer_hash_1234567890",
                    identityHash = TEST_IDENTITY_HASH,
                    peerIdentityHash = null,
                    displayName = "Other Blocked User",
                    blockedTimestamp = System.currentTimeMillis(),
                    isBlackholeEnabled = false,
                ),
            )

            val result =
                persistenceManager.persistMessage(
                    messageHash = "msg_from_allowed_12345678901234",
                    content = "Hello from unblocked peer",
                    sourceHash = TEST_PEER_HASH,
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )
            advanceUntilIdle()

            assertTrue("Should return true for non-blocked peer", result)

            val saved = messageDao.getMessageById("msg_from_allowed_12345678901234", TEST_IDENTITY_HASH)
            assertNotNull("Message from non-blocked peer should be saved", saved)
        }

    // ========== announceExists() Tests ==========

    @Test
    fun `announceExists returns true when announce exists`() =
        testScope.runTest {
            val destHash = "announce_exists_hash_12345678901"

            // Insert announce
            val announce =
                AnnounceEntity(
                    destinationHash = destHash,
                    peerName = "Test",
                    publicKey = testPublicKey,
                    appData = null,
                    hops = 1,
                    lastSeenTimestamp = System.currentTimeMillis(),
                    nodeType = "LXMF_PEER",
                    receivingInterface = null,
                    isFavorite = false,
                    favoritedTimestamp = null,
                )
            announceDao.upsertAnnounce(announce)

            val result = persistenceManager.announceExists(destHash)

            assertTrue("Should return true when announce exists", result)
        }

    @Test
    fun `announceExists returns false when announce does not exist`() =
        testScope.runTest {
            val result = persistenceManager.announceExists("nonexistent_announce_hash_1234")

            assertFalse("Should return false when announce doesn't exist", result)
        }

    // ========== messageExists() Tests ==========

    @Test
    fun `messageExists returns true when message exists`() =
        testScope.runTest {
            insertTestIdentity()

            val messageHash = "msg_exists_test_123456789012345"

            // Create conversation first (FK constraint requires it)
            val conversation =
                ConversationEntity(
                    peerHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    peerName = "Test Peer",
                    peerPublicKey = null,
                    lastMessage = "Test",
                    lastMessageTimestamp = System.currentTimeMillis(),
                    unreadCount = 0,
                    lastSeenTimestamp = 0L,
                )
            conversationDao.insertConversation(conversation)

            // Insert message
            val message =
                MessageEntity(
                    id = messageHash,
                    conversationHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    content = "Test",
                    timestamp = System.currentTimeMillis(),
                    isFromMe = false,
                    status = "delivered",
                    isRead = false,
                )
            messageDao.insertMessage(message)

            val result = persistenceManager.messageExists(messageHash)

            assertTrue("Should return true when message exists", result)
        }

    @Test
    fun `messageExists returns false when message does not exist`() =
        testScope.runTest {
            insertTestIdentity()

            val result = persistenceManager.messageExists("nonexistent_msg_hash_123456789")

            assertFalse("Should return false when message doesn't exist", result)
        }

    @Test
    fun `messageExists returns false when no active identity`() =
        testScope.runTest {
            // No identity inserted

            val result = persistenceManager.messageExists("any_msg_hash_12345678901234567")

            assertFalse("Should return false when no active identity", result)
        }

    // ========== lookupDisplayName() Tests ==========

    @Test
    fun `lookupDisplayName returns contact nickname first`() =
        testScope.runTest {
            insertTestIdentity()

            // Create both contact and announce
            val contact =
                ContactEntity(
                    destinationHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    publicKey = testPublicKey,
                    customNickname = "My Bestie",
                    addedTimestamp = System.currentTimeMillis(),
                    addedVia = "MANUAL",
                )
            contactDao.insertContact(contact)

            val announce =
                AnnounceEntity(
                    destinationHash = TEST_PEER_HASH,
                    peerName = "Network Name",
                    publicKey = testPublicKey,
                    appData = null,
                    hops = 1,
                    lastSeenTimestamp = System.currentTimeMillis(),
                    nodeType = "LXMF_PEER",
                    receivingInterface = null,
                    isFavorite = false,
                    favoritedTimestamp = null,
                )
            announceDao.upsertAnnounce(announce)

            val result = persistenceManager.lookupDisplayName(TEST_PEER_HASH)

            assertEquals("Contact nickname should take priority", "My Bestie", result)
        }

    @Test
    fun `lookupDisplayName returns announce name when no contact`() =
        testScope.runTest {
            insertTestIdentity()

            val announce =
                AnnounceEntity(
                    destinationHash = TEST_PEER_HASH,
                    peerName = "Network Name",
                    publicKey = testPublicKey,
                    appData = null,
                    hops = 1,
                    lastSeenTimestamp = System.currentTimeMillis(),
                    nodeType = "LXMF_PEER",
                    receivingInterface = null,
                    isFavorite = false,
                    favoritedTimestamp = null,
                )
            announceDao.upsertAnnounce(announce)

            val result = persistenceManager.lookupDisplayName(TEST_PEER_HASH)

            assertEquals("Network Name", result)
        }

    @Test
    fun `lookupDisplayName returns null when no contact or announce`() =
        testScope.runTest {
            insertTestIdentity()

            val result = persistenceManager.lookupDisplayName("unknown_hash_12345678901234567")

            assertNull("Should return null when no contact or announce", result)
        }

    // ========== computedIdentityHash Tests (COLUMBA-28) ==========

    @Suppress("SleepInsteadOfDelay") // Room dispatches to IO, test dispatcher can't control it
    @Test
    fun `persistAnnounce stores computedIdentityHash in database`() =
        testScope.runTest {
            val destinationHash = "announce_identity_hash_test_12345"

            persistenceManager.persistAnnounce(
                destinationHash = destinationHash,
                peerName = "Identity Test Peer",
                publicKey = testPublicKey,
                appData = null,
                hops = 1,
                timestamp = System.currentTimeMillis(),
                nodeType = "LXMF_PEER",
                receivingInterface = null,
                receivingInterfaceType = null,
                aspect = null,
                stampCost = null,
                stampCostFlexibility = null,
                peeringCost = null,
                propagationTransferLimitKb = null,
            )
            advanceUntilIdle()
            Thread.sleep(100) // Allow Room's IO dispatcher to complete

            val saved = announceDao.getAnnounce(destinationHash)
            assertNotNull("Announce should be saved", saved)
            assertNotNull("computedIdentityHash should be set", saved?.computedIdentityHash)
            assertEquals("computedIdentityHash should be 32 hex chars", 32, saved?.computedIdentityHash?.length)
            assertEquals(
                "computedIdentityHash should be lowercase",
                saved?.computedIdentityHash,
                saved?.computedIdentityHash?.lowercase(),
            )
        }

    @Suppress("SleepInsteadOfDelay") // Room dispatches to IO, test dispatcher can't control it
    @Test
    fun `persistAnnounce computedIdentityHash matches HashUtils output`() =
        testScope.runTest {
            val destinationHash = "announce_hash_match_test_12345678"

            persistenceManager.persistAnnounce(
                destinationHash = destinationHash,
                peerName = "Hash Match Test",
                publicKey = testPublicKey,
                appData = null,
                hops = 1,
                timestamp = System.currentTimeMillis(),
                nodeType = "LXMF_PEER",
                receivingInterface = null,
                receivingInterfaceType = null,
                aspect = null,
                stampCost = null,
                stampCostFlexibility = null,
                peeringCost = null,
                propagationTransferLimitKb = null,
            )
            advanceUntilIdle()
            Thread.sleep(100) // Allow Room's IO dispatcher to complete

            val saved = announceDao.getAnnounce(destinationHash)
            val expectedHash =
                network.columba.app.data.util.HashUtils
                    .computeIdentityHash(testPublicKey)
            assertEquals("computedIdentityHash should match HashUtils", expectedHash, saved?.computedIdentityHash)
        }

    @Test
    fun `lookupDisplayName finds announce by identity hash fallback`() =
        testScope.runTest {
            insertTestIdentity()

            // Insert announce with a computedIdentityHash
            val identityHash =
                network.columba.app.data.util.HashUtils
                    .computeIdentityHash(testPublicKey)
            val announce =
                AnnounceEntity(
                    destinationHash = "real_dest_hash_123456789012345678",
                    peerName = "Found Via Identity Hash",
                    publicKey = testPublicKey,
                    appData = null,
                    hops = 1,
                    lastSeenTimestamp = System.currentTimeMillis(),
                    nodeType = "LXMF_PEER",
                    receivingInterface = null,
                    isFavorite = false,
                    favoritedTimestamp = null,
                    computedIdentityHash = identityHash,
                )
            announceDao.upsertAnnounce(announce)

            // Look up by identity hash (NOT destination hash) — the LXST call path
            val result = persistenceManager.lookupDisplayName(identityHash)

            assertEquals("Should find peer name via identity hash", "Found Via Identity Hash", result)
        }

    @Test
    fun `lookupDisplayName returns null when identity hash not found`() =
        testScope.runTest {
            insertTestIdentity()

            val result = persistenceManager.lookupDisplayName("nonexistent_identity_hash_12345")

            assertNull("Should return null for unknown identity hash", result)
        }

    // ========== persistPeerIdentity() Tests ==========

    @Suppress("SleepInsteadOfDelay") // Room dispatches to IO, test dispatcher can't control it
    @Test
    fun `persistPeerIdentity saves peer identity to database`() =
        testScope.runTest {
            val peerHash = "peer_identity_hash_123456789012"

            persistenceManager.persistPeerIdentity(peerHash, testPublicKey)
            advanceUntilIdle()
            // Fire-and-forget coroutine dispatches to IO, so wait for it
            Thread.sleep(100)

            // Verify peer identity was saved
            val saved = peerIdentityDao.getPeerIdentity(peerHash)
            assertNotNull("Peer identity should be saved", saved)
            assertEquals(64, saved?.publicKey?.size)
        }

    // ========== Unread Count Edge Cases ==========

    @Test
    fun `persistMessage does not increment unread for duplicate`() =
        testScope.runTest {
            insertTestIdentity()

            // Setup conversation with 5 unread
            val conversation =
                ConversationEntity(
                    peerHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    peerName = "Peer",
                    peerPublicKey = null,
                    lastMessage = "Previous",
                    lastMessageTimestamp = 500L,
                    unreadCount = 5,
                    lastSeenTimestamp = 0L,
                )
            conversationDao.insertConversation(conversation)

            val messageHash = "msg_unread_test_1234567890123456"

            // First message
            persistenceManager.persistMessage(
                messageHash = messageHash,
                content = "Hello",
                sourceHash = TEST_PEER_HASH,
                timestamp = 1000L,
                fieldsJson = null,
                publicKey = null,
                replyToMessageId = null,
                deliveryMethod = null,
            )
            advanceUntilIdle()

            // Unread should be 6 (5 + 1)
            assertEquals(6, conversationDao.getConversation(TEST_PEER_HASH, TEST_IDENTITY_HASH)?.unreadCount)

            // Try duplicate
            persistenceManager.persistMessage(
                messageHash = messageHash, // Same hash
                content = "Hello again",
                sourceHash = TEST_PEER_HASH,
                timestamp = 2000L,
                fieldsJson = null,
                publicKey = null,
                replyToMessageId = null,
                deliveryMethod = null,
            )
            advanceUntilIdle()

            // Unread should STILL be 6 (duplicate doesn't increment)
            assertEquals(
                "Unread should not increment for duplicate",
                6,
                conversationDao.getConversation(TEST_PEER_HASH, TEST_IDENTITY_HASH)?.unreadCount,
            )
        }

    @Test
    fun `incoming message records local reception time instead of sender clock`() =
        testScope.runTest {
            insertTestIdentity()
            val before = System.currentTimeMillis()
            persistenceManager.persistMessage(
                messageHash = "clock-skew-message",
                content = "from the future",
                sourceHash = TEST_PEER_HASH,
                timestamp = Long.MAX_VALUE,
                fieldsJson = null,
                publicKey = null,
                replyToMessageId = null,
                deliveryMethod = "direct",
            )
            val after = System.currentTimeMillis()

            val activity = database.peerActivityDao().getActivity(TEST_PEER_HASH)
            assertNotNull(activity)
            assertTrue(activity!!.lastReceivedAt in before..after)
            assertEquals("MESSAGE", activity.activityType)
        }

    @Test
    fun `service-only received key survives database reopen in peer retrieval and restoration`() =
        testScope.runTest {
            val databaseName = "service-received-peer-key"
            database.close()
            context.deleteDatabase(databaseName)
            database = Room.databaseBuilder(context, ColumbaDatabase::class.java, databaseName).allowMainThreadQueries().build()
            try {
                every { ServiceDatabaseProvider.getDatabase(any()) } returns database
                persistenceManager = ServicePersistenceManager(context, testScope, settingsAccessor, false)
                val destination = ByteArray(16) { (it + 40).toByte() }
                localIdentityDao.insert(createTestIdentity().copy(destinationHash = destination.toHex()))
                val sender = Destination.hash(Hashes.truncatedHash(testPublicKey), "lxmf", "delivery")
                val identityHash = HashUtils.computeIdentityHash(testPublicKey)
                val received =
                    ReceivedMessage(
                        messageHash = "service-peer-key",
                        content = "Received without an app observer",
                        sourceHash = sender,
                        destinationHash = destination,
                        timestamp = 1_000L,
                        publicKey = testPublicKey,
                        signatureStatus = SignatureStatus.VERIFIED,
                    )

                assertInserted(persistenceManager.persistReceivedMessage(received))
                assertArrayEquals(testPublicKey, peerIdentityDao.getPeerIdentity(identityHash)?.publicKey)
                assertNull("restorable identities must not use destination-hash aliases", peerIdentityDao.getPeerIdentity(sender.toHex()))

                // Reopen the actual file, rather than retaining a manager or an in-memory DAO cache.
                database.close()
                database = Room.databaseBuilder(context, ColumbaDatabase::class.java, databaseName).allowMainThreadQueries().build()
                every { ServiceDatabaseProvider.getDatabase(any()) } returns database
                persistenceManager = ServicePersistenceManager(context, testScope, settingsAccessor, false)
                val repository =
                    ConversationRepository(
                        conversationDao = conversationDao,
                        messageDao = messageDao,
                        peerIdentityDao = peerIdentityDao,
                        localIdentityDao = localIdentityDao,
                        attachmentStorage = AttachmentStorageManager(context),
                        draftDao = draftDao,
                        threadDao = database.threadDao(),
                        database = database,
                    )
                assertArrayEquals(testPublicKey, repository.getPeerPublicKey(identityHash))
                val restored = repository.getPeerIdentitiesBatch(limit = 500, offset = 0).single()
                assertEquals(identityHash, restored.first)
                assertArrayEquals(testPublicKey, restored.second)
                assertArrayEquals(testPublicKey, repository.getAllPeerIdentities().single().second)
                // Redelivery of the same message id must not re-save the row: REPLACE would
                // reset notificationHandled and re-arm a second notification.
                assertDuplicate(persistenceManager.persistReceivedMessage(received))
                assertEquals(1, peerIdentityDao.getAllPeerIdentities().size)
            } finally {
                database.close()
                context.deleteDatabase(databaseName)
            }
        }

    @Test
    fun `received malformed or mismatched keys are not restorable but matching keys preserve enrichment`() =
        testScope.runTest {
            val destination = ByteArray(16) { (it + 40).toByte() }
            localIdentityDao.insert(createTestIdentity().copy(destinationHash = destination.toHex()))
            val sender = Destination.hash(Hashes.truncatedHash(testPublicKey), "lxmf", "delivery")
            val received =
                ReceivedMessage(
                    messageHash = "untrusted-peer-key",
                    content = "Retain the message, not an untrusted restorable key",
                    sourceHash = sender,
                    destinationHash = destination,
                    timestamp = 1_000L,
                    publicKey = testPublicKey,
                    signatureStatus = SignatureStatus.VERIFIED,
                )
            val rejectedKeys =
                listOf(
                    received.copy(messageHash = "mismatched-key", publicKey = ByteArray(64) { (it + 1).toByte() }),
                    received.copy(messageHash = "malformed-key", publicKey = byteArrayOf(1, 2, 3)),
                )
            for (message in rejectedKeys) {
                assertInserted(persistenceManager.persistReceivedMessage(message))
                assertNotNull(messageDao.getMessageById(message.messageHash, TEST_IDENTITY_HASH))
                assertTrue("untrusted key must not enter the global restoration/export table", peerIdentityDao.getAllPeerIdentities().isEmpty())
            }

            // Key/source binding is independent of whether this particular message's
            // signature verified. Preserve enrichment for pending, invalid and legacy messages.
            val statuses = listOf(null, SignatureStatus.VERIFIED, SignatureStatus.SOURCE_UNKNOWN, SignatureStatus.INVALID, SignatureStatus.UNVERIFIED)
            for (status in statuses) {
                assertInserted(persistenceManager.persistReceivedMessage(received.copy(messageHash = "matching-key-$status", signatureStatus = status)))
                assertArrayEquals(testPublicKey, peerIdentityDao.getPeerIdentity(HashUtils.computeIdentityHash(testPublicKey))?.publicKey)
            }
        }

    @Test
    fun `blocked and unaddressed service messages do not persist peer keys`() =
        testScope.runTest {
            val destination = ByteArray(16) { (it + 40).toByte() }
            localIdentityDao.insert(createTestIdentity().copy(destinationHash = destination.toHex()))
            val sender = Destination.hash(Hashes.truncatedHash(testPublicKey), "lxmf", "delivery")
            val received =
                ReceivedMessage(
                    messageHash = "blocked-peer-key",
                    content = "Must not persist",
                    sourceHash = sender,
                    destinationHash = destination,
                    timestamp = 1_000L,
                    publicKey = testPublicKey,
                    signatureStatus = SignatureStatus.VERIFIED,
                )
            database.blockedPeerDao().insertBlockedPeer(
                network.columba.app.data.db.entity.BlockedPeerEntity(
                    peerHash = sender.toHex(),
                    identityHash = TEST_IDENTITY_HASH,
                    peerIdentityHash = null,
                    displayName = "Blocked",
                    blockedTimestamp = 1L,
                    isBlackholeEnabled = false,
                ),
            )
            assertDropped(persistenceManager.persistReceivedMessage(received))
            assertTrue(peerIdentityDao.getAllPeerIdentities().isEmpty())
            assertNull(messageDao.getMessageById(received.messageHash, TEST_IDENTITY_HASH))

            val otherKey = ByteArray(64) { (it + 1).toByte() }
            val unknown =
                received.copy(
                    messageHash = "unknown-peer-key",
                    sourceHash = Destination.hash(Hashes.truncatedHash(otherKey), "lxmf", "delivery"),
                    publicKey = otherKey,
                )
            every { settingsAccessor.getBlockUnknownSenders() } returns true
            assertDropped(persistenceManager.persistReceivedMessage(unknown))
            assertTrue(peerIdentityDao.getAllPeerIdentities().isEmpty())
            assertNull(messageDao.getMessageById(unknown.messageHash, TEST_IDENTITY_HASH))

            every { settingsAccessor.getBlockUnknownSenders() } returns false
            val unaddressed = unknown.copy(messageHash = "unaddressed-peer-key", destinationHash = ByteArray(16))
            assertDropped(persistenceManager.persistReceivedMessage(unaddressed))
            assertTrue(peerIdentityDao.getAllPeerIdentities().isEmpty())
            assertNull(messageDao.getMessageById(unaddressed.messageHash, TEST_IDENTITY_HASH))
        }

    @Test
    fun `persistReceivedMessage stores icon and pending state without a UI observer`() =
        testScope.runTest {
            val destination = ByteArray(16) { (it + 40).toByte() }
            val destinationHex = destination.toHex()
            localIdentityDao.insert(
                network.columba.app.data.db.entity.LocalIdentityEntity(
                    identityHash = "service-identity",
                    displayName = "Service Identity",
                    destinationHash = destinationHex,
                    filePath = "/data/service-identity.key",
                    keyData = null,
                    createdTimestamp = 1L,
                    lastUsedTimestamp = 1L,
                    isActive = true,
                ),
            )
            val source = ByteArray(16) { (it + 60).toByte() }
            val sourceHex = source.toHex()

            assertInserted(
                persistenceManager.persistReceivedMessage(
                    network.columba.app.rns.api.model.ReceivedMessage(
                        messageHash = "service-icon-message",
                        content = "Icon arrives with the message",
                        sourceHash = source,
                        destinationHash = destination,
                        timestamp = 1_000L,
                        iconAppearance =
                            network.columba.app.rns.api.model.IconAppearance(
                                iconName = "account",
                                foregroundColor = "00FF00",
                                backgroundColor = "000000",
                            ),
                    ),
                ),
            )

            val stored =
                requireNotNull(
                    messageDao.getMessageById("service-icon-message", "service-identity"),
                )
            assertFalse("new inbound rows must start pending", stored.notificationHandled)
            assertEquals(
                "the service write alone must leave one pending delivery",
                1,
                messageDao.observePendingNotificationCount("service-identity").first(),
            )
            val icon = requireNotNull(database.peerIconDao().getIcon(sourceHex))
            assertEquals("account", icon.iconName)
            assertEquals("00FF00", icon.foregroundColor)
            assertEquals("000000", icon.backgroundColor)

            assertInserted(
                persistenceManager.persistReceivedMessage(
                    network.columba.app.rns.api.model.ReceivedMessage(
                        messageHash = "service-empty-icon",
                        content = "No icon on this one",
                        sourceHash = source,
                        destinationHash = destination,
                        timestamp = 2_000L,
                        iconAppearance =
                            network.columba.app.rns.api.model.IconAppearance(
                                iconName = "",
                                foregroundColor = "",
                                backgroundColor = "",
                            ),
                    ),
                ),
            )
            assertEquals(
                "invalid appearance must not overwrite the stored icon",
                "account",
                database.peerIconDao().getIcon(sourceHex)?.iconName,
            )
        }

    @Test
    fun `service received thread creates root and replay preserves verification notification and activity`() =
        testScope.runTest {
            val destination = ByteArray(16) { (it + 40).toByte() }
            val source = ByteArray(16) { (it + 60).toByte() }
            val sender = source.toHex()
            val threadId = ByteArray(16) { (it + 1).toByte() }
            val rootId = "aa".repeat(32)
            val evidence = byteArrayOf(1, 2, 3)
            localIdentityDao.insert(createTestIdentity().copy(destinationHash = destination.toHex()))
            val root =
                ReceivedMessage(
                    messageHash = rootId,
                    content = "Main root",
                    sourceHash = source,
                    destinationHash = destination,
                    timestamp = 1_000L,
                )
            assertInserted(persistenceManager.persistReceivedMessage(root))
            val threaded =
                root.copy(
                    messageHash = "threaded-service-message",
                    content = "First thread reply",
                    fieldsJson = """{"8":"${threadId.toHex()}","48":"$rootId"}""",
                    signatureStatus = SignatureStatus.SOURCE_UNKNOWN,
                    signatureEvidence = evidence,
                )
            assertInserted(persistenceManager.persistReceivedMessage(threaded))
            val stored = requireNotNull(messageDao.getMessageById(threaded.messageHash, TEST_IDENTITY_HASH))
            assertArrayEquals(threadId, stored.threadId)
            assertEquals(rootId, stored.replyToMessageId)
            assertFalse(stored.notificationHandled)
            assertArrayEquals(evidence, messageDao.readSignatureEvidence(threaded.messageHash, TEST_IDENTITY_HASH))
            val threadBefore = requireNotNull(database.threadDao().getThread(TEST_IDENTITY_HASH, sender, threadId))
            assertEquals(rootId, threadBefore.rootMessageId)
            assertEquals("First thread reply", threadBefore.title)
            assertEquals(stored.receivedAt, threadBefore.lastActivityAt)
            val conversationBefore = requireNotNull(conversationDao.getConversation(sender, TEST_IDENTITY_HASH))
            assertEquals(2, conversationBefore.unreadCount)

            messageDao.resolvePendingSignature(threaded.messageHash, TEST_IDENTITY_HASH, SignatureStatus.VERIFIED)
            messageDao.ackNotificationHandled(threaded.messageHash, TEST_IDENTITY_HASH)
            assertDuplicate(
                persistenceManager.persistReceivedMessage(
                    threaded.copy(content = "Stale replay", timestamp = 9_000L),
                ),
            )
            val replayed = requireNotNull(messageDao.getMessageById(threaded.messageHash, TEST_IDENTITY_HASH))
            assertEquals("First thread reply", replayed.content)
            assertEquals(SignatureStatus.VERIFIED, replayed.signatureStatus)
            assertTrue(replayed.notificationHandled)
            assertNull(messageDao.readSignatureEvidence(threaded.messageHash, TEST_IDENTITY_HASH))
            assertEquals(2, messageDao.getAllMessagesForIdentity(TEST_IDENTITY_HASH).size)
            val conversationAfter = requireNotNull(conversationDao.getConversation(sender, TEST_IDENTITY_HASH))
            assertEquals(conversationBefore.lastMessage, conversationAfter.lastMessage)
            assertEquals(conversationBefore.lastMessageTimestamp, conversationAfter.lastMessageTimestamp)
            assertEquals(2, conversationAfter.unreadCount)
            val threadAfter = requireNotNull(database.threadDao().getThread(TEST_IDENTITY_HASH, sender, threadId))
            assertEquals(threadBefore.lastActivityAt, threadAfter.lastActivityAt)
            assertEquals(rootId, threadAfter.rootMessageId)
            assertEquals("First thread reply", threadAfter.title)
        }

    @Test
    fun `outgoing undelivered message does not update peer activity`() =
        testScope.runTest {
            insertTestIdentity()
            conversationDao.insertConversation(
                ConversationEntity(
                    peerHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    peerName = "Peer",
                    lastMessage = "pending",
                    lastMessageTimestamp = 999L,
                ),
            )
            messageDao.insertMessage(
                MessageEntity(
                    id = "outgoing-pending",
                    conversationHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    content = "hello",
                    timestamp = 999L,
                    isFromMe = true,
                    status = "pending",
                    isRead = true,
                ),
            )

            assertNull(database.peerActivityDao().getActivity(TEST_PEER_HASH))
            assertFalse(
                persistenceManager.persistDeliveryProof(
                    DeliveryStatusUpdate("unknown-message", DeliveryStatus.DELIVERED, 1L, TEST_IDENTITY_HASH),
                    1_000L,
                ),
            )
            assertNull(database.peerActivityDao().getActivity(TEST_PEER_HASH))
        }

    @Test
    fun `pre-row lifecycle survives service manager restart and later canonical Room load`() =
        testScope.runTest {
            insertTestIdentity()
            assertTrue(
                persistenceManager.persistDeliveryStatus(
                    DeliveryStatusUpdate("late-outgoing", DeliveryStatus.DELIVERED, 1L, TEST_IDENTITY_HASH),
                ),
            )
            assertEquals(
                "delivered",
                database.pendingDeliveryStatusDao().get(TEST_IDENTITY_HASH, "late-outgoing")?.status,
            )

            conversationDao.insertConversation(
                ConversationEntity(
                    peerHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    peerName = "Peer",
                    lastMessage = "pending",
                    lastMessageTimestamp = 999L,
                ),
            )
            messageDao.insertMessage(
                MessageEntity(
                    id = "late-outgoing",
                    conversationHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    content = "hello",
                    timestamp = 999L,
                    isFromMe = true,
                    status = "pending",
                    isRead = true,
                    deliveryMethod = "direct",
                ),
            )

            ServicePersistenceManager(context, backgroundScope, settingsAccessor, true)

            // A later UI subscriber/rebind reads canonical Room state; no IPC replay is required.
            val canonical =
                withContext(Dispatchers.Default) {
                    withTimeout(5_000L) {
                        messageDao.observeMessageById("late-outgoing").first { it?.status == "delivered" }
                    }
                }
            assertEquals("delivered", canonical?.status)
            assertNull(database.pendingDeliveryStatusDao().get(TEST_IDENTITY_HASH, "late-outgoing"))
        }

    @Test
    fun `pre-row propagated retry then delivered reloads delivered with propagated method`() =
        testScope.runTest {
            insertTestIdentity()
            assertTrue(
                persistenceManager.persistDeliveryStatus(
                    DeliveryStatusUpdate(
                        "late-fallback",
                        DeliveryStatus.RETRYING_PROPAGATED,
                        1L,
                        TEST_IDENTITY_HASH,
                    ),
                ),
            )
            assertTrue(
                persistenceManager.persistDeliveryStatus(
                    DeliveryStatusUpdate("late-fallback", DeliveryStatus.DELIVERED, 2L, TEST_IDENTITY_HASH),
                ),
            )

            conversationDao.insertConversation(
                ConversationEntity(
                    peerHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    peerName = "Peer",
                    lastMessage = "pending",
                    lastMessageTimestamp = 999L,
                ),
            )
            messageDao.insertMessage(
                MessageEntity(
                    id = "late-fallback",
                    conversationHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    content = "hello",
                    timestamp = 999L,
                    isFromMe = true,
                    status = "pending",
                    isRead = true,
                    deliveryMethod = "direct",
                ),
            )

            ServicePersistenceManager(context, backgroundScope, settingsAccessor, true)
            val canonical =
                withContext(Dispatchers.Default) {
                    withTimeout(5_000L) {
                        messageDao.observeMessageById("late-fallback").first { it?.status == "delivered" }
                    }
                }
            assertEquals("delivered", canonical?.status)
            assertEquals("propagated", canonical?.deliveryMethod)
            assertNull(database.pendingDeliveryStatusDao().get(TEST_IDENTITY_HASH, "late-fallback"))
        }

    @Test
    fun `delayed callback uses attempt identity after switch with duplicate hashes`() =
        testScope.runTest {
            val identityA = TEST_IDENTITY_HASH
            val identityB = "other-identity"
            val duplicateHash = "duplicate-outgoing"
            insertTestIdentity(identityHash = identityA, isActive = true)
            insertTestIdentity(identityHash = identityB, displayName = "Other", isActive = false)
            listOf(identityA to "Peer A", identityB to "Peer B").forEachIndexed { index, (identity, name) ->
                conversationDao.insertConversation(
                    ConversationEntity(
                        peerHash = TEST_PEER_HASH,
                        identityHash = identity,
                        peerName = name,
                        lastMessage = "pending",
                        lastMessageTimestamp = 1_000L + index,
                    ),
                )
                messageDao.insertMessage(
                    MessageEntity(
                        id = duplicateHash,
                        conversationHash = TEST_PEER_HASH,
                        identityHash = identity,
                        content = "from $name",
                        timestamp = 1_000L + index,
                        isFromMe = true,
                        status = "pending",
                        isRead = true,
                    ),
                )
            }

            // Attempt A already owns its immutable event provenance when B becomes active.
            localIdentityDao.setActive(identityB)
            val delayedFromA =
                DeliveryStatusUpdate(duplicateHash, DeliveryStatus.DELIVERED, 2_000L, identityA)
            assertTrue(persistenceManager.persistDeliveryStatus(delayedFromA))

            assertEquals("delivered", messageDao.getMessageById(duplicateHash, identityA)?.status)
            assertEquals("pending", messageDao.getMessageById(duplicateHash, identityB)?.status)
            assertNull(database.pendingDeliveryStatusDao().get(identityA, duplicateHash))

            // A legacy/untrusted callback cannot borrow mutable active identity B.
            val missingOrigin = DeliveryStatusUpdate(duplicateHash, DeliveryStatus.FAILED, 3_000L)
            assertFalse(persistenceManager.persistDeliveryStatus(missingOrigin))
            assertEquals("delivered", messageDao.getMessageById(duplicateHash, identityA)?.status)
            assertEquals("pending", messageDao.getMessageById(duplicateHash, identityB)?.status)
            assertNull(database.pendingDeliveryStatusDao().get(identityB, duplicateHash))
        }

    @Test
    fun `collector scopes duplicate-hash delivery proof to originating identity peer`() =
        testScope.runTest {
            val identityA = TEST_IDENTITY_HASH
            val identityB = "collector-identity-b"
            val duplicateHash = "collector-duplicate-outgoing"
            val peerA = "collector-peer-a"
            val peerB = "collector-peer-b"
            insertTestIdentity(identityHash = identityA, isActive = true)
            insertTestIdentity(identityHash = identityB, displayName = "Other", isActive = false)
            listOf(identityA to peerA, identityB to peerB).forEachIndexed { index, (identity, peer) ->
                insertCollectorOutgoing(duplicateHash, identity, peer, index.toLong())
            }
            messageDao.insertMessage(
                MessageEntity(
                    id = "collector-barrier",
                    conversationHash = peerA,
                    identityHash = identityA,
                    content = "barrier",
                    timestamp = 10L,
                    isFromMe = true,
                    status = "pending",
                    isRead = true,
                ),
            )
            localIdentityDao.setActive(identityB)

            val statuses = MutableSharedFlow<DeliveryStatusUpdate>(extraBufferCapacity = 4)
            val telemetryEvents = MutableSharedFlow<network.columba.app.rns.api.model.LocationTelemetry>()
            val reactions = MutableSharedFlow<String>()
            val backend = mockk<RnsBackend>()
            val core = mockk<RnsCore>()
            val lxmf = mockk<RnsLxmf>()
            val telemetry = mockk<RnsTelemetry>()
            val transportAdmin = mockk<RnsTransportAdmin>()
            every { backend.core } returns core
            every { backend.lxmf } returns lxmf
            every { backend.telemetry } returns telemetry
            every { backend.transportAdmin } returns transportAdmin
            every { lxmf.observeMessages() } returns emptyFlow()
            every { lxmf.observeDeliveryStatus() } returns statuses
            every { core.observeAnnounces() } returns emptyFlow()
            every { core.observeLinks() } returns emptyFlow()
            every { telemetry.locationTelemetryFlow } returns telemetryEvents
            every { transportAdmin.reactionReceivedFlow } returns reactions
            // No messages flow in this test, so the notifier is never invoked.
            val collector =
                PeerActivityCollector(
                    backend = backend,
                    persistence = persistenceManager,
                    notifier = mockk<ServiceMessageNotifier>(),
                ) { 2_000L }
            val collectorJob = collector.start(this)
            runCurrent()

            // Delayed A callback arrives while B is active. Both rows share the hash.
            statuses.emit(DeliveryStatusUpdate(duplicateHash, DeliveryStatus.DELIVERED, 1L, identityA))
            awaitMessageStatus(duplicateHash, identityA, "delivered")
            awaitPeerActivity(peerA)
            assertEquals("delivered", messageDao.getMessageById(duplicateHash, identityA)?.status)
            assertEquals("pending", messageDao.getMessageById(duplicateHash, identityB)?.status)
            assertEquals(2_000L, database.peerActivityDao().getActivity(peerA)?.lastReceivedAt)
            assertNull(database.peerActivityDao().getActivity(peerB))

            // Missing or blank provenance fails closed for both lifecycle and peer activity.
            statuses.emit(DeliveryStatusUpdate(duplicateHash, DeliveryStatus.DELIVERED, 2L, null))
            statuses.emit(DeliveryStatusUpdate(duplicateHash, DeliveryStatus.DELIVERED, 2L, "   "))
            statuses.emit(DeliveryStatusUpdate("collector-barrier", DeliveryStatus.DELIVERED, 2L, identityA))
            awaitMessageStatus("collector-barrier", identityA, "delivered")
            assertEquals("pending", messageDao.getMessageById(duplicateHash, identityB)?.status)
            assertNull(database.peerActivityDao().getActivity(peerB))

            // The same hash under B remains a distinct proof event, not a dedup collision with A.
            statuses.emit(DeliveryStatusUpdate(duplicateHash, DeliveryStatus.DELIVERED, 3L, identityB))
            awaitMessageStatus(duplicateHash, identityB, "delivered")
            awaitPeerActivity(peerB)
            assertEquals("delivered", messageDao.getMessageById(duplicateHash, identityB)?.status)
            assertEquals(2_000L, database.peerActivityDao().getActivity(peerB)?.lastReceivedAt)

            collectorJob.cancel()
        }

    private suspend fun insertCollectorOutgoing(
        messageHash: String,
        identityHash: String,
        peerHash: String,
        timestamp: Long,
    ) {
        conversationDao.insertConversation(
            ConversationEntity(
                peerHash = peerHash,
                identityHash = identityHash,
                peerName = peerHash,
                lastMessage = "pending",
                lastMessageTimestamp = timestamp,
            ),
        )
        messageDao.insertMessage(
            MessageEntity(
                id = messageHash,
                conversationHash = peerHash,
                identityHash = identityHash,
                content = identityHash,
                timestamp = timestamp,
                isFromMe = true,
                status = "pending",
                isRead = true,
            ),
        )
    }

    private suspend fun awaitMessageStatus(
        messageHash: String,
        identityHash: String,
        expectedStatus: String,
    ) = withContext(Dispatchers.Default) {
        withTimeout(5_000L) {
            while (messageDao.getMessageById(messageHash, identityHash)?.status != expectedStatus) {
                kotlinx.coroutines.delay(10L)
            }
        }
    }

    private suspend fun awaitPeerActivity(peerHash: String) =
        withContext(Dispatchers.Default) {
            withTimeout(5_000L) {
                while (database.peerActivityDao().getActivity(peerHash) == null) {
                    kotlinx.coroutines.delay(10L)
                }
            }
        }

    @Test
    fun `incoming activity admission rejects replay blocked unknown and propagated messages`() =
        testScope.runTest {
            insertTestIdentity()

            assertTrue(persistenceManager.persistIncomingMessageActivity("fresh", TEST_PEER_HASH, "direct", 100L))
            assertFalse(persistenceManager.persistIncomingMessageActivity("fresh", TEST_PEER_HASH, "direct", 200L))
            assertEquals(100L, database.peerActivityDao().getActivity(TEST_PEER_HASH)?.lastReceivedAt)

            database.blockedPeerDao().insertBlockedPeer(
                network.columba.app.data.db.entity.BlockedPeerEntity(
                    peerHash = "blocked-peer",
                    identityHash = TEST_IDENTITY_HASH,
                    peerIdentityHash = null,
                    displayName = "Blocked",
                    blockedTimestamp = 1L,
                    isBlackholeEnabled = false,
                ),
            )
            assertFalse(persistenceManager.persistIncomingMessageActivity("blocked", "blocked-peer", "direct", 300L))
            assertNull(database.peerActivityDao().getActivity("blocked-peer"))

            every { settingsAccessor.getBlockUnknownSenders() } returns true
            assertFalse(persistenceManager.persistIncomingMessageActivity("unknown", "unknown-peer", "direct", 400L))
            assertNull(database.peerActivityDao().getActivity("unknown-peer"))

            every { settingsAccessor.getBlockUnknownSenders() } returns false
            assertFalse(persistenceManager.persistIncomingMessageActivity("propagated", "relay-peer", "propagated", 500L))
            assertNull(database.peerActivityDao().getActivity("relay-peer"))
        }

    @Test
    fun `incoming activity admission requires active identity`() =
        testScope.runTest {
            assertFalse(persistenceManager.persistIncomingMessageActivity("message", TEST_PEER_HASH, "direct", 100L))
            assertNull(database.peerActivityDao().getActivity(TEST_PEER_HASH))
        }

    @Test
    fun `verified delivery proof updates outgoing recipient activity`() =
        testScope.runTest {
            insertTestIdentity()
            conversationDao.insertConversation(
                ConversationEntity(
                    peerHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    peerName = "Peer",
                    lastMessage = "sent",
                    lastMessageTimestamp = 10L,
                ),
            )
            messageDao.insertMessage(
                MessageEntity(
                    id = "outgoing-delivered",
                    conversationHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    content = "hello",
                    timestamp = 10L,
                    isFromMe = true,
                    status = "sent",
                    isRead = true,
                ),
            )

            val proof =
                DeliveryStatusUpdate("outgoing-delivered", DeliveryStatus.DELIVERED, 1L, TEST_IDENTITY_HASH)
            assertTrue(persistenceManager.persistDeliveryProof(proof, 500L))
            assertFalse(persistenceManager.persistDeliveryProof(proof, 900L))
            val activity = database.peerActivityDao().getActivity(TEST_PEER_HASH)
            assertEquals(500L, activity?.lastReceivedAt)
            assertEquals("PROOF", activity?.activityType)
        }

    @Test
    fun `incoming message cannot be mistaken for outgoing proof`() =
        testScope.runTest {
            insertTestIdentity()
            persistenceManager.persistMessage(
                messageHash = "incoming-proof-candidate",
                content = "hello",
                sourceHash = TEST_PEER_HASH,
                timestamp = 1L,
                fieldsJson = null,
                publicKey = null,
                replyToMessageId = null,
                deliveryMethod = "direct",
            )
            val original = database.peerActivityDao().getActivity(TEST_PEER_HASH)

            assertFalse(
                persistenceManager.persistDeliveryProof(
                    DeliveryStatusUpdate(
                        "incoming-proof-candidate",
                        DeliveryStatus.DELIVERED,
                        1L,
                        TEST_IDENTITY_HASH,
                    ),
                    original!!.lastReceivedAt + 100L,
                ),
            )
            assertEquals(original, database.peerActivityDao().getActivity(TEST_PEER_HASH))
        }

    @Test
    fun `delivery proof resolves message after active identity changes`() =
        testScope.runTest {
            insertTestIdentity()
            conversationDao.insertConversation(
                ConversationEntity(
                    peerHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    peerName = "Peer",
                    lastMessage = "sent",
                    lastMessageTimestamp = 10L,
                ),
            )
            messageDao.insertMessage(
                MessageEntity(
                    id = "proof-after-switch",
                    conversationHash = TEST_PEER_HASH,
                    identityHash = TEST_IDENTITY_HASH,
                    content = "hello",
                    timestamp = 10L,
                    isFromMe = true,
                    status = "sent",
                    isRead = true,
                ),
            )
            database.localIdentityDao().insert(
                network.columba.app.data.db.entity.LocalIdentityEntity(
                    identityHash = "other-identity",
                    displayName = "Other",
                    destinationHash = "other-destination",
                    filePath = "/other",
                    createdTimestamp = 2L,
                    lastUsedTimestamp = 2L,
                    isActive = false,
                ),
            )
            database.localIdentityDao().setActive("other-identity")

            assertTrue(
                persistenceManager.persistDeliveryProof(
                    DeliveryStatusUpdate("proof-after-switch", DeliveryStatus.DELIVERED, 1L, TEST_IDENTITY_HASH),
                    700L,
                ),
            )
            assertEquals(700L, database.peerActivityDao().getActivity(TEST_PEER_HASH)?.lastReceivedAt)
        }

    @Test
    fun `direct telemetry applies provenance replay and privacy admission`() =
        testScope.runTest {
            insertTestIdentity()
            assertFalse(
                persistenceManager.persistTelemetryActivity(
                    TEST_PEER_HASH,
                    eventId = "frame-1",
                    receivedAt = 100L,
                    isDirect = false,
                ),
            )
            assertNull(database.peerActivityDao().getActivity(TEST_PEER_HASH))

            assertTrue(
                persistenceManager.persistTelemetryActivity(
                    TEST_PEER_HASH,
                    eventId = "frame-1",
                    receivedAt = 200L,
                    isDirect = true,
                ),
            )
            assertFalse(
                persistenceManager.persistTelemetryActivity(
                    TEST_PEER_HASH,
                    eventId = "frame-1",
                    receivedAt = 300L,
                    isDirect = true,
                ),
            )
            val activity = database.peerActivityDao().getActivity(TEST_PEER_HASH)
            assertEquals(200L, activity?.lastReceivedAt)
            assertEquals("TELEMETRY", activity?.activityType)

            database.blockedPeerDao().insertBlockedPeer(
                network.columba.app.data.db.entity.BlockedPeerEntity(
                    peerHash = "blocked-telemetry",
                    identityHash = TEST_IDENTITY_HASH,
                    peerIdentityHash = null,
                    displayName = "Blocked",
                    blockedTimestamp = 1L,
                    isBlackholeEnabled = false,
                ),
            )
            assertFalse(
                persistenceManager.persistTelemetryActivity(
                    "blocked-telemetry",
                    eventId = "blocked-frame",
                    receivedAt = 400L,
                    isDirect = true,
                ),
            )

            every { settingsAccessor.getBlockUnknownSenders() } returns true
            assertFalse(
                persistenceManager.persistTelemetryActivity(
                    "unknown-telemetry",
                    eventId = "unknown-frame",
                    receivedAt = 500L,
                    isDirect = true,
                ),
            )
        }

    @Test
    fun `replayed message is Duplicate and claims survive a conditional ack`() =
        testScope.runTest {
            val destination = ByteArray(16) { (it + 40).toByte() }
            localIdentityDao.insert(createTestIdentity().copy(destinationHash = destination.toHex()))
            val source = ByteArray(16) { (it + 60).toByte() }
            val received =
                ReceivedMessage(
                    messageHash = "duplicate-claim",
                    content = "Only once",
                    sourceHash = source,
                    destinationHash = destination,
                    timestamp = 1_000L,
                )

            val inserted = assertInserted(persistenceManager.persistReceivedMessage(received))
            assertEquals(TEST_IDENTITY_HASH, inserted.identityHash)
            assertEquals("duplicate-claim", inserted.messageId)
            assertEquals(source.toHex(), inserted.peerHash)
            assertEquals("Only once", inserted.preview)
            assertFalse(inserted.isSavedPeer)

            // Same message id again: never a second notification.
            assertDuplicate(
                persistenceManager.persistReceivedMessage(received.copy(content = "Replayed")),
            )

            // Claim is a compare-and-set: the first caller wins, everyone else learns it lost.
            assertTrue(persistenceManager.claimNotification("duplicate-claim", TEST_IDENTITY_HASH))
            assertFalse(persistenceManager.claimNotification("duplicate-claim", TEST_IDENTITY_HASH))
            assertTrue(messageDao.getMessageById("duplicate-claim", TEST_IDENTITY_HASH)?.notificationHandled == true)

            // Releasing a failed post re-arms exactly that row for a retry.
            persistenceManager.releaseNotification("duplicate-claim", TEST_IDENTITY_HASH)
            assertFalse(messageDao.getMessageById("duplicate-claim", TEST_IDENTITY_HASH)?.notificationHandled == true)
            assertTrue(persistenceManager.claimNotification("duplicate-claim", TEST_IDENTITY_HASH))
        }

    /** Persist outcome assertions: [ReceivedMessagePersist] replaced the old Boolean. */
    private fun assertInserted(result: ReceivedMessagePersist): ReceivedMessagePersist.Inserted {
        assertTrue("expected Inserted, was $result", result is ReceivedMessagePersist.Inserted)
        return result as ReceivedMessagePersist.Inserted
    }

    private fun assertDropped(result: ReceivedMessagePersist) {
        assertEquals(ReceivedMessagePersist.Dropped, result)
    }

    private fun assertDuplicate(result: ReceivedMessagePersist) {
        assertEquals(ReceivedMessagePersist.Duplicate, result)
    }
}
