package network.columba.app.rns.host.persistence

import android.content.Context
import androidx.room.withTransaction
import io.mockk.Runs
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.dao.AnnounceDao
import network.columba.app.data.db.dao.BlockedPeerDao
import network.columba.app.data.db.dao.ContactDao
import network.columba.app.data.db.dao.ConversationDao
import network.columba.app.data.db.dao.LocalIdentityDao
import network.columba.app.data.db.dao.MessageDao
import network.columba.app.data.db.dao.PeerActivityDao
import network.columba.app.data.db.dao.PeerIconDao
import network.columba.app.data.db.dao.PeerIdentityDao
import network.columba.app.data.db.dao.PendingDeliveryStatusDao
import network.columba.app.data.db.entity.AnnounceEntity
import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.db.entity.ConversationEntity
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.db.entity.MessageEntity
import network.columba.app.data.db.entity.PeerActivityType
import network.columba.app.data.db.entity.PendingDeliveryStatusEntity
import network.columba.app.data.util.HashUtils
import network.columba.app.rns.api.model.AnnounceEvent
import network.columba.app.rns.api.model.DeliveryStatus
import network.columba.app.rns.api.model.DeliveryStatusUpdate
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.LinkEvent
import network.columba.app.rns.api.model.LocationTelemetry
import network.columba.app.rns.api.model.NodeType
import network.columba.app.rns.api.model.ReceivedMessage
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelemetry
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.util.toHex
import network.columba.app.rns.host.di.ServiceDatabaseProvider
import network.columba.app.rns.host.notifications.ServiceMessageNotifier
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unit tests for ServicePersistenceManager.
 *
 * Tests persistence of announces and messages from the service process,
 * including de-duplication, identity scoping, unknown sender filtering, and error handling.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ServicePersistenceManagerTest {
    private lateinit var context: Context
    private lateinit var testScope: TestScope
    private lateinit var database: ColumbaDatabase
    private lateinit var announceDao: AnnounceDao
    private lateinit var blockedPeerDao: BlockedPeerDao
    private lateinit var contactDao: ContactDao
    private lateinit var messageDao: MessageDao
    private lateinit var conversationDao: ConversationDao
    private lateinit var localIdentityDao: LocalIdentityDao
    private lateinit var peerIdentityDao: PeerIdentityDao
    private lateinit var peerActivityDao: PeerActivityDao
    private lateinit var threadDao: network.columba.app.data.db.dao.ThreadDao
    private lateinit var peerIconDao: PeerIconDao
    private lateinit var pendingDeliveryStatusDao: PendingDeliveryStatusDao
    private lateinit var settingsAccessor: ServiceSettingsAccessor
    private lateinit var persistenceManager: ServicePersistenceManager

    private val testDestinationHash = "0102030405060708"
    private val testPublicKey = ByteArray(32) { it.toByte() }
    private val testAppData = "Test App Data".toByteArray()
    private val testIdentityHash = "test_identity_hash"

    @Suppress("NoRelaxedMocks") // Android Context and test fixture DAOs - each test adds specific stubs
    @Before
    fun setup() {
        context = mockk(relaxed = true)
        testScope = TestScope(UnconfinedTestDispatcher())
        database = mockk()
        announceDao = mockk()
        blockedPeerDao = mockk()
        contactDao = mockk()
        messageDao = mockk()
        conversationDao = mockk()
        localIdentityDao = mockk()
        peerIdentityDao = mockk()
        peerActivityDao = mockk()
        threadDao = mockk()
        peerIconDao = mockk()
        pendingDeliveryStatusDao = mockk()
        settingsAccessor = mockk()

        // Mock database DAOs
        every { database.announceDao() } returns announceDao
        every { database.blockedPeerDao() } returns blockedPeerDao
        every { database.contactDao() } returns contactDao
        every { database.messageDao() } returns messageDao
        every { database.conversationDao() } returns conversationDao
        every { database.localIdentityDao() } returns localIdentityDao
        every { database.peerIdentityDao() } returns peerIdentityDao
        every { database.peerActivityDao() } returns peerActivityDao
        every { database.peerIconDao() } returns peerIconDao
        every { database.pendingDeliveryStatusDao() } returns pendingDeliveryStatusDao
        every { database.threadDao() } returns threadDao
        coEvery { peerActivityDao.recordActivity(any(), any(), any()) } just Runs
        coEvery { peerActivityDao.recordActivityOnce(any(), any(), any(), any()) } returns false
        coEvery { announceDao.upsertAnnounce(any()) } just Runs
        coEvery { announceDao.updateAnnounce(any()) } just Runs
        coEvery { announceDao.upsertInterfaceSighting(any()) } just Runs
        coEvery { announceDao.upsertInterfaceSightingMetadata(any()) } just Runs
        coEvery { peerIdentityDao.getPeerIdentity(any()) } returns null
        coEvery { peerIdentityDao.insertPeerIdentity(any()) } just Runs
        coEvery { localIdentityDao.getActiveIdentitySync() } returns null
        // New deliveries pass both the preflight and transactional dedupe checks.
        // Duplicate fixtures override getMessageById and return before the latter.
        coEvery { messageDao.messageExists(any(), any()) } returns false

        // Mock ServiceDatabaseProvider singleton
        mockkObject(ServiceDatabaseProvider)
        every { ServiceDatabaseProvider.getDatabase(any()) } returns database
        mockkStatic("androidx.room.RoomDatabaseKt")
        coEvery { database.withTransaction<Unit>(any()) } coAnswers {
            secondArg<suspend () -> Unit>().invoke()
        }

        // Default: don't block unknown senders
        every { settingsAccessor.getBlockUnknownSenders() } returns false

        persistenceManager = ServicePersistenceManager(context, testScope, settingsAccessor, false)
    }

    @After
    fun tearDown() {
        unmockkStatic("androidx.room.RoomDatabaseKt")
        unmockkObject(ServiceDatabaseProvider)
        clearAllMocks()
    }

    // ========== persistAnnounce() Tests ==========

    @Test
    fun `persistDeliveryStatus durably queues until row appears and survives manager restart`() =
        runTest {
            val message = mockk<MessageEntity>()
            every { message.isFromMe } returns true
            val identity = mockk<LocalIdentityEntity>()
            every { identity.identityHash } returns "owning-identity"
            coEvery { localIdentityDao.getActiveIdentitySync() } returns identity
            var pending: PendingDeliveryStatusEntity? = null
            coEvery { pendingDeliveryStatusDao.reduce(any(), any(), any(), any(), any()) } coAnswers {
                pending = PendingDeliveryStatusEntity(firstArg(), secondArg(), thirdArg(), arg(3), arg(4))
            }
            coEvery { pendingDeliveryStatusDao.oldest(any()) } coAnswers { listOfNotNull(pending) }
            coEvery { pendingDeliveryStatusDao.delete(any(), any()) } coAnswers { pending = null }
            coEvery { pendingDeliveryStatusDao.deleteOlderThan(any()) } returns 0
            coEvery { pendingDeliveryStatusDao.trimToNewest(any()) } returns 0
            coEvery { messageDao.getMessageById("message-hash", "owning-identity") } returns null
            coEvery {
                messageDao.applyDeliveryStatus("message-hash", "owning-identity", "delivered", null)
            } returns 1

            val update = DeliveryStatusUpdate("message-hash", DeliveryStatus.DELIVERED, 1L, "owning-identity")
            assertTrue(persistenceManager.persistDeliveryStatus(update))
            assertTrue(pending != null)

            coEvery { messageDao.getMessageById("message-hash", "owning-identity") } returns message
            val restarted = ServicePersistenceManager(context, testScope, settingsAccessor, false)
            assertTrue(restarted.reconcilePendingDeliveryStatuses())

            coVerify(exactly = 1) {
                messageDao.applyDeliveryStatus("message-hash", "owning-identity", "delivered", null)
            }
            assertTrue(pending == null)
            coVerify { pendingDeliveryStatusDao.deleteOlderThan(any()) }
            coVerify { pendingDeliveryStatusDao.trimToNewest(512) }
        }

    @Test
    fun `persistDeliveryStatus retries transient DAO failure without losing durable event`() =
        runTest {
            val message = mockk<MessageEntity>()
            every { message.isFromMe } returns true
            val identity = mockk<LocalIdentityEntity>()
            every { identity.identityHash } returns "owning-identity"
            coEvery { localIdentityDao.getActiveIdentitySync() } returns identity
            val pending = PendingDeliveryStatusEntity("owning-identity", "message-hash", "failed", null, 1L)
            coEvery { pendingDeliveryStatusDao.reduce(any(), any(), any(), any(), any()) } just Runs
            coEvery { pendingDeliveryStatusDao.deleteOlderThan(any()) } returns 0
            coEvery { pendingDeliveryStatusDao.trimToNewest(any()) } returns 0
            coEvery { pendingDeliveryStatusDao.oldest(any()) } returns listOf(pending) andThen listOf(pending)
            coEvery { messageDao.getMessageById("message-hash", "owning-identity") } returns message
            coEvery { messageDao.applyDeliveryStatus(any(), any(), any(), any()) } throws
                IllegalStateException("busy") andThen 1
            coEvery { pendingDeliveryStatusDao.delete("owning-identity", "message-hash") } just Runs

            val update = DeliveryStatusUpdate("message-hash", DeliveryStatus.FAILED, 1L, "owning-identity")
            assertTrue(persistenceManager.persistDeliveryStatus(update))

            coVerify(exactly = 2) {
                messageDao.applyDeliveryStatus("message-hash", "owning-identity", "failed", null)
            }
            coVerify(exactly = 1) { pendingDeliveryStatusDao.delete("owning-identity", "message-hash") }
        }

    @Test
    fun `persistAnnounce saves new announce to database`() =
        runTest {
            coEvery { announceDao.getAnnounce(testDestinationHash) } returns null
            coEvery { announceDao.upsertAnnounce(any()) } just Runs

            val result =
                runCatching {
                    persistenceManager.persistAnnounce(
                        destinationHash = testDestinationHash,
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
                    )
                }

            testScope.advanceUntilIdle()

            assertTrue("persistAnnounce should complete without throwing", result.isSuccess)
            coVerify(exactly = 1) { database.withTransaction<Unit>(any()) }
            coVerify { announceDao.upsertAnnounce(any()) }
        }

    @Test
    fun `persistAnnounce preserves existing favorite status`() =
        runTest {
            val existingAnnounce =
                AnnounceEntity(
                    destinationHash = testDestinationHash,
                    peerName = "Old Name",
                    publicKey = testPublicKey,
                    appData = null,
                    hops = 1,
                    lastSeenTimestamp = System.currentTimeMillis() - 10000,
                    nodeType = "LXMF_PEER",
                    receivingInterface = "BLE",
                    isFavorite = true,
                    favoritedTimestamp = System.currentTimeMillis() - 5000,
                )

            coEvery { announceDao.getAnnounce(testDestinationHash) } returns existingAnnounce
            coEvery { announceDao.updateAnnounce(any()) } just Runs

            val result =
                runCatching {
                    persistenceManager.persistAnnounce(
                        destinationHash = testDestinationHash,
                        peerName = "New Name",
                        publicKey = testPublicKey,
                        appData = testAppData,
                        hops = 3,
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
                }

            testScope.advanceUntilIdle()

            assertTrue("persistAnnounce should complete without throwing", result.isSuccess)
            coVerify {
                announceDao.updateAnnounce(
                    match { entity ->
                        entity.isFavorite &&
                            entity.favoritedTimestamp == existingAnnounce.favoritedTimestamp &&
                            entity.peerName == "New Name"
                    },
                )
            }
        }

    @Test
    fun `persistAnnounce sets computedIdentityHash from publicKey`() =
        runTest {
            coEvery { announceDao.getAnnounce(testDestinationHash) } returns null
            coEvery { announceDao.upsertAnnounce(any()) } just Runs

            val result =
                runCatching {
                    persistenceManager.persistAnnounce(
                        destinationHash = testDestinationHash,
                        peerName = "Test Peer",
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
                }

            testScope.advanceUntilIdle()

            assertTrue("persistAnnounce should complete without throwing", result.isSuccess)
            coVerify {
                announceDao.upsertAnnounce(
                    match { entity ->
                        entity.computedIdentityHash != null &&
                            entity.computedIdentityHash!!.length == 32 &&
                            entity.computedIdentityHash == entity.computedIdentityHash!!.lowercase()
                    },
                )
            }
            coVerify {
                peerIdentityDao.insertPeerIdentity(
                    match { identity ->
                        identity.peerHash == HashUtils.computeIdentityHash(testPublicKey) &&
                            identity.publicKey.contentEquals(testPublicKey)
                    },
                )
            }
        }

    @Test
    fun `persistAnnounce handles database exception gracefully`() =
        runTest {
            coEvery { announceDao.getAnnounce(any()) } throws RuntimeException("Database error")

            // Should not throw
            val result =
                runCatching {
                    persistenceManager.persistAnnounce(
                        destinationHash = testDestinationHash,
                        peerName = "Test Peer",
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
                }

            testScope.advanceUntilIdle()

            // Verify exception was handled (no crash)
            assertTrue("persistAnnounce should handle exception gracefully", result.isSuccess)
        }

    @Test
    fun `persistAnnounce preserves valid name and propagation limit when omitted`() =
        runTest {
            val existing =
                AnnounceEntity(
                    destinationHash = testDestinationHash,
                    peerName = "Known Peer",
                    publicKey = testPublicKey,
                    appData = null,
                    hops = 1,
                    lastSeenTimestamp = 100L,
                    nodeType = "PROPAGATION_NODE",
                    receivingInterface = "BLE",
                    propagationTransferLimitKb = 512,
                )
            coEvery { announceDao.getAnnounce(testDestinationHash) } returns existing
            coEvery { announceDao.updateAnnounce(any()) } just Runs

            val persisted =
                persistenceManager.persistAnnounce(
                    destinationHash = testDestinationHash,
                    peerName = "Peer 01020304",
                    publicKey = testPublicKey,
                    appData = null,
                    hops = 2,
                    timestamp = 200L,
                    nodeType = "PROPAGATION_NODE",
                    receivingInterface = "BLE",
                    receivingInterfaceType = "BLE",
                    aspect = "lxmf.propagation",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                )

            assertTrue(persisted)
            coVerify {
                announceDao.updateAnnounce(
                    match { it.peerName == "Known Peer" && it.propagationTransferLimitKb == 512 },
                )
            }
        }

    @Test
    fun `persistAnnounce rejects peers blocked for the active identity`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "local_destination",
                    filePath = "/test/path",
                    createdTimestamp = 1L,
                    lastUsedTimestamp = 1L,
                    isActive = true,
                )
            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { blockedPeerDao.isBlocked(testDestinationHash, testIdentityHash) } returns true

            val persisted =
                persistenceManager.persistAnnounce(
                    destinationHash = testDestinationHash,
                    peerName = "Blocked Peer",
                    publicKey = testPublicKey,
                    appData = null,
                    hops = 1,
                    timestamp = 200L,
                    nodeType = "PEER",
                    receivingInterface = "BLE",
                    receivingInterfaceType = "BLE",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                )

            assertFalse(persisted)
            coVerify(exactly = 1) { database.withTransaction<Unit>(any()) }
            coVerify(exactly = 1) { localIdentityDao.getActiveIdentitySync() }
            coVerify(exactly = 0) { announceDao.upsertAnnounce(any()) }
            coVerify(exactly = 0) { announceDao.updateAnnounce(any()) }
            coVerify(exactly = 0) { peerIdentityDao.insertPeerIdentity(any()) }
        }

    @Test
    fun `persistAnnounce retries transient after-write storage failure with original timestamp and packet hash`() =
        runTest {
            coEvery { announceDao.getAnnounce(any()) } returns null
            coEvery { peerActivityDao.recordActivityOnce(any(), any(), any(), any()) } returns true
            var upsertAttempts = 0
            coEvery { announceDao.upsertAnnounce(any()) } coAnswers {
                upsertAttempts++
                if (upsertAttempts == 1) throw IOException("transient storage failure")
                Unit
            }

            val persisted =
                persistenceManager.persistAnnounce(
                    destinationHash = testDestinationHash,
                    peerName = "Retry Peer",
                    publicKey = testPublicKey,
                    appData = null,
                    hops = 1,
                    timestamp = 777L,
                    nodeType = "PEER",
                    receivingInterface = "BLE",
                    receivingInterfaceType = "BLE",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = "a1b2c3d4",
                    isPathResponse = false,
                )

            assertTrue(persisted)
            assertEquals(2, upsertAttempts)
            assertEquals(0, persistenceManager.announcePersistenceFailureCount)
            coVerify(exactly = 2) { database.withTransaction<Unit>(any()) }
            coVerify(exactly = 2) {
                peerActivityDao.recordActivityOnce(
                    eventId = "announce:a1b2c3d4",
                    destinationHash = testDestinationHash,
                    receivedAt = 777L,
                    activityType = PeerActivityType.ANNOUNCE,
                )
            }
            coVerify(exactly = 1) { peerIdentityDao.insertPeerIdentity(any()) }
        }

    @Test
    fun `persistAnnounce bounds persistent after-write storage failure and records aggregate`() =
        runTest {
            coEvery { announceDao.getAnnounce(any()) } returns null
            coEvery { peerActivityDao.recordActivityOnce(any(), any(), any(), any()) } returns true
            var upsertAttempts = 0
            coEvery { announceDao.upsertAnnounce(any()) } coAnswers {
                upsertAttempts++
                throw IOException("persistent storage failure")
            }

            val persisted =
                persistenceManager.persistAnnounce(
                    destinationHash = testDestinationHash,
                    peerName = "Retry Peer",
                    publicKey = testPublicKey,
                    appData = null,
                    hops = 1,
                    timestamp = 888L,
                    nodeType = "PEER",
                    receivingInterface = "BLE",
                    receivingInterfaceType = "BLE",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = "d4c3b2a1",
                    isPathResponse = false,
                )

            assertFalse(persisted)
            assertEquals(3, upsertAttempts)
            assertEquals(1, persistenceManager.announcePersistenceFailureCount)
            coVerify(exactly = 3) { database.withTransaction<Unit>(any()) }
            coVerify(exactly = 0) { peerIdentityDao.insertPeerIdentity(any()) }
        }

    @Test
    fun `persistAnnounce cancels during the retry delay without another attempt`() =
        runTest {
            coEvery { announceDao.getAnnounce(any()) } returns null
            coEvery { peerActivityDao.recordActivityOnce(any(), any(), any(), any()) } returns true
            var upsertAttempts = 0
            coEvery { announceDao.upsertAnnounce(any()) } coAnswers {
                upsertAttempts++
                throw IOException("transient storage failure")
            }
            val thrown = kotlinx.coroutines.CompletableDeferred<Throwable>()
            val job =
                launch {
                    try {
                        persistenceManager.persistAnnounce(
                            destinationHash = testDestinationHash,
                            peerName = "Cancel Retry Peer",
                            publicKey = testPublicKey,
                            appData = null,
                            hops = 1,
                            timestamp = 600L,
                            nodeType = "PEER",
                            receivingInterface = "BLE",
                            receivingInterfaceType = "BLE",
                            aspect = "lxmf.delivery",
                            stampCost = null,
                            stampCostFlexibility = null,
                            peeringCost = null,
                            propagationTransferLimitKb = null,
                            announcePacketHash = "12345678",
                            isPathResponse = false,
                        )
                    } catch (e: Throwable) {
                        thrown.complete(e)
                    }
                }
            runCurrent()
            assertEquals(1, upsertAttempts)
            job.cancel()
            runCurrent()
            assertTrue("Cancellation during retry delay must propagate", thrown.await() is CancellationException)
            assertEquals(1, upsertAttempts)
            assertEquals(0, persistenceManager.announcePersistenceFailureCount)
            coVerify(exactly = 1) { database.withTransaction<Unit>(any()) }
        }

    @Test
    fun `persistAnnounce propagates cancellation from a controllable DAO`() =
        runTest {
            coEvery { announceDao.getAnnounce(any()) } returns null
            coEvery { peerActivityDao.recordActivityOnce(any(), any(), any(), any()) } returns true
            coEvery { announceDao.upsertAnnounce(any()) } throws CancellationException("cancel while writing")

            val thrown =
                runCatching {
                    persistenceManager.persistAnnounce(
                        destinationHash = testDestinationHash,
                        peerName = "Cancel Peer",
                        publicKey = testPublicKey,
                        appData = null,
                        hops = 1,
                        timestamp = 500L,
                        nodeType = "PEER",
                        receivingInterface = "BLE",
                        receivingInterfaceType = "BLE",
                        aspect = "lxmf.delivery",
                        stampCost = null,
                        stampCostFlexibility = null,
                        peeringCost = null,
                        propagationTransferLimitKb = null,
                        announcePacketHash = "01020304",
                        isPathResponse = false,
                    )
                }.exceptionOrNull()

            assertTrue("CancellationException must propagate", thrown is CancellationException)
            assertEquals("cancel while writing", thrown?.message)
            coVerify(exactly = 1) { database.withTransaction<Unit>(any()) }
            coVerify(exactly = 0) { peerIdentityDao.insertPeerIdentity(any()) }
        }

    @Suppress("LongMethod")
    @Test
    fun `collector skips failed first identity read then persists next event on same subscription`() =
        runTest {
            coEvery { announceDao.getAnnounce(any()) } returns null
            coEvery { peerActivityDao.recordActivityOnce(any(), any(), any(), any()) } returns true
            var identityReads = 0
            coEvery { localIdentityDao.getActiveIdentitySync() } coAnswers {
                identityReads++
                if (identityReads == 1) {
                    throw IOException("active identity read failed")
                }
                null
            }

            val announces = MutableSharedFlow<AnnounceEvent>(extraBufferCapacity = 4)
            val (backend, core) = announceBackend(announces)
            val collector =
                PeerActivityCollector(
                    backend = backend,
                    persistence = persistenceManager,
                    notifier = mockk<ServiceMessageNotifier>(),
                    now = { 500L },
                )
            val collectionJob = collector.start(this)
            runCurrent()
            assertEquals(1, announces.subscriptionCount.value)

            val first = validAnnounceEvent(0x01, 0x11, "First Peer")
            announces.emit(first)
            runCurrent()

            coVerify(exactly = 1) { database.withTransaction<Unit>(any()) }
            assertEquals(1, persistenceManager.announcePersistenceFailureCount)
            coVerify(exactly = 0) { announceDao.getAnnounce(any()) }
            coVerify(exactly = 0) { peerActivityDao.recordActivityOnce(any(), any(), any(), any()) }
            coVerify(exactly = 0) { announceDao.upsertAnnounce(any()) }
            coVerify(exactly = 0) { announceDao.updateAnnounce(any()) }
            coVerify(exactly = 0) { peerIdentityDao.insertPeerIdentity(any()) }
            assertEquals(1, announces.subscriptionCount.value)

            val second = validAnnounceEvent(0x02, 0x22, "Second Peer")
            announces.emit(second)
            runCurrent()

            val secondDestination = second.destinationHash.toHex()
            coVerify(exactly = 1) {
                peerActivityDao.recordActivityOnce(
                    eventId = "announce:${second.announcePacketHash!!.toHex()}",
                    destinationHash = secondDestination,
                    receivedAt = 500L,
                    activityType = PeerActivityType.ANNOUNCE,
                )
            }
            coVerify(exactly = 1) {
                announceDao.upsertAnnounce(
                    match {
                        it.destinationHash == secondDestination &&
                            it.peerName == "Second Peer" &&
                            it.lastSeenTimestamp == 500L &&
                            it.computedIdentityHash == HashUtils.computeIdentityHash(second.identity.publicKey)
                    },
                )
            }
            coVerify(exactly = 1) {
                announceDao.upsertInterfaceSighting(
                    match { sighting ->
                        sighting.destinationHash == secondDestination &&
                            sighting.lastSeenTimestamp == 500L
                    },
                )
            }
            coVerify(exactly = 1) {
                peerIdentityDao.insertPeerIdentity(
                    match { identity ->
                        identity.peerHash == HashUtils.computeIdentityHash(second.identity.publicKey) &&
                            identity.lastSeenTimestamp == 500L
                    },
                )
            }
            assertEquals(2, identityReads)
            assertEquals(1, announces.subscriptionCount.value)
            coVerify(exactly = 1) { core.observeAnnounces() }
            coVerify(exactly = 2) { database.withTransaction<Unit>(any()) }
            assertEquals(1, persistenceManager.announcePersistenceFailureCount)
            assertTrue(collectionJob.isActive)

            collectionJob.cancel()
            advanceUntilIdle()
        }

    @Suppress("LongMethod")
    @Test
    fun `collector cancellation unsubscribes the announce stream instead of being swallowed`() =
        runTest {
            coEvery { announceDao.getAnnounce(any()) } throws CancellationException("cancel collector")
            coEvery { peerActivityDao.recordActivityOnce(any(), any(), any(), any()) } returns true

            val announces = MutableSharedFlow<AnnounceEvent>(extraBufferCapacity = 4)
            val (backend, _) = announceBackend(announces)
            val collector =
                PeerActivityCollector(
                    backend = backend,
                    persistence = persistenceManager,
                    notifier = mockk<ServiceMessageNotifier>(),
                    now = { 500L },
                )
            val collectionJob = collector.start(this)
            runCurrent()
            assertEquals(1, announces.subscriptionCount.value)

            announces.emit(validAnnounceEvent(0x03, 0x33, "Cancel Peer"))
            runCurrent()
            assertEquals(0, announces.subscriptionCount.value)

            // The supervisor parent survives one child cancellation; the subscription
            // count is the actual proof that cancellation propagated out of persistAnnounce.
            assertTrue(collectionJob.isActive)
            announces.emit(validAnnounceEvent(0x04, 0x44, "After Cancel"))
            runCurrent()
            coVerify(exactly = 1) { announceDao.getAnnounce(any()) }

            collectionJob.cancel()
            advanceUntilIdle()
        }

    @Test
    fun `burst over sixty-four announcements reports upstream drops and commits separately`() =
        runTest {
            val attempts = 200
            val announces = MutableSharedFlow<AnnounceEvent>(extraBufferCapacity = 64)
            val (backend, _) = announceBackend(announces)
            val collector =
                PeerActivityCollector(
                    backend = backend,
                    persistence = persistenceManager,
                    notifier = mockk<ServiceMessageNotifier>(),
                    now = { 500L },
                )
            val collectionJob = collector.start(this)
            runCurrent()
            assertEquals(1, announces.subscriptionCount.value)

            val persistenceAttempts = AtomicInteger(0)
            val activityAttempts = AtomicInteger(0)
            val committedDestinations = mutableSetOf<String>()
            val announceSlot = slot<AnnounceEntity>()
            coEvery { announceDao.getAnnounce(any()) } coAnswers {
                persistenceAttempts.incrementAndGet()
                null
            }
            coEvery { peerActivityDao.recordActivityOnce(any(), any(), any(), any()) } coAnswers {
                activityAttempts.incrementAndGet()
                delay(5)
                true
            }
            coEvery { announceDao.upsertAnnounce(capture(announceSlot)) } coAnswers {
                committedDestinations.add(announceSlot.captured.destinationHash)
                Unit
            }

            var acceptedByTryEmit = 0
            var rejectedByTryEmit = 0
            repeat(attempts) { index ->
                val event = validAnnounceEvent(index, index, "Burst Peer $index")
                if (announces.tryEmit(event)) {
                    acceptedByTryEmit++
                } else {
                    rejectedByTryEmit++
                }
            }
            advanceUntilIdle()

            assertEquals(attempts, acceptedByTryEmit + rejectedByTryEmit)
            assertEquals(64, acceptedByTryEmit)
            assertEquals(136, rejectedByTryEmit)
            assertEquals(1, announces.subscriptionCount.value)
            assertEquals(64, persistenceAttempts.get())
            assertEquals(64, activityAttempts.get())
            assertEquals(64, committedDestinations.size)
            coVerify(exactly = 64) { announceDao.upsertAnnounce(any()) }
            coVerify(exactly = 64) { peerIdentityDao.insertPeerIdentity(any()) }

            collectionJob.cancel()
            advanceUntilIdle()
        }

    @Test
    fun `zero-subscriber tryEmit accepts events while delivering none after subscribe`() =
        runTest {
            val announces = MutableSharedFlow<AnnounceEvent>(extraBufferCapacity = 64)
            var acceptedByTryEmit = 0
            repeat(200) { index ->
                if (announces.tryEmit(validAnnounceEvent(index, index, "Dropped Peer $index"))) {
                    acceptedByTryEmit++
                }
            }
            assertEquals(200, acceptedByTryEmit)
            assertEquals(0, announces.subscriptionCount.value)

            val received = mutableListOf<AnnounceEvent>()
            val collectJob =
                launch {
                    announces.collect { received.add(it) }
                }
            runCurrent()
            assertEquals(1, announces.subscriptionCount.value)
            assertTrue(received.isEmpty())
            collectJob.cancel()
            advanceUntilIdle()
        }

    private fun validAnnounceEvent(
        destinationByte: Int,
        packetByte: Int,
        displayName: String,
    ) = AnnounceEvent(
        destinationHash = ByteArray(16) { destinationByte.toByte() },
        identity =
            Identity(
                hash = ByteArray(16) { (destinationByte + 0x20).toByte() },
                publicKey = ByteArray(32) { (packetByte + it).toByte() },
                privateKey = null,
            ),
        appData = null,
        hops = 2,
        timestamp = 500L,
        nodeType = NodeType.PEER,
        receivingInterface = "Bluetooth_LE",
        aspect = "lxmf.delivery",
        displayName = displayName,
        announcePacketHash = ByteArray(4) { (packetByte + it).toByte() },
        isPathResponse = false,
    )

    private fun announceBackend(announces: MutableSharedFlow<AnnounceEvent>): Pair<RnsBackend, RnsCore> {
        val backend = mockk<RnsBackend>()
        val core = mockk<RnsCore>()
        val lxmf = mockk<RnsLxmf>()
        val telemetry = mockk<RnsTelemetry>()
        val transportAdmin = mockk<RnsTransportAdmin>()
        every { backend.core } returns core
        every { backend.lxmf } returns lxmf
        every { backend.telemetry } returns telemetry
        every { backend.transportAdmin } returns transportAdmin
        every { core.observeAnnounces() } returns announces
        every { core.observeLinks() } returns emptyFlow<LinkEvent>()
        every { lxmf.observeMessages() } returns emptyFlow<ReceivedMessage>()
        every { lxmf.observeDeliveryStatus() } returns emptyFlow<DeliveryStatusUpdate>()
        every { telemetry.locationTelemetryFlow } returns MutableSharedFlow<LocationTelemetry>()
        every { transportAdmin.reactionReceivedFlow } returns MutableSharedFlow<String>()
        return backend to core
    }

    @Test
    fun `persistAnnounce rejects empty validated public key before touching storage`() =
        runTest {
            val persisted =
                persistenceManager.persistAnnounce(
                    destinationHash = testDestinationHash,
                    peerName = "Test Peer",
                    publicKey = ByteArray(0),
                    appData = null,
                    hops = 1,
                    timestamp = 200L,
                    nodeType = "PEER",
                    receivingInterface = "BLE",
                    receivingInterfaceType = "BLE",
                    aspect = "lxmf.delivery",
                    stampCost = null,
                    stampCostFlexibility = null,
                    peeringCost = null,
                    propagationTransferLimitKb = null,
                    announcePacketHash = "0a0b0c0d",
                    isPathResponse = false,
                )

            assertFalse(persisted)
            coVerify(exactly = 0) { database.withTransaction<Unit>(any()) }
            coVerify(exactly = 0) { announceDao.getAnnounce(any()) }
            coVerify(exactly = 0) { announceDao.upsertAnnounce(any()) }
            coVerify(exactly = 0) { announceDao.updateAnnounce(any()) }
            coVerify(exactly = 0) { peerIdentityDao.insertPeerIdentity(any()) }
        }

    // ========== persistPeerIdentity() Tests ==========

    @Test
    fun `persistPeerIdentity saves peer identity to database`() =
        runTest {
            coEvery { peerIdentityDao.insertPeerIdentity(any()) } just Runs

            val result = runCatching { persistenceManager.persistPeerIdentity(testDestinationHash, testPublicKey) }

            testScope.advanceUntilIdle()

            assertTrue("persistPeerIdentity should complete without throwing", result.isSuccess)
            coVerify { peerIdentityDao.insertPeerIdentity(any()) }
        }

    @Test
    fun `persistPeerIdentity handles exception gracefully`() =
        runTest {
            coEvery { peerIdentityDao.insertPeerIdentity(any()) } throws RuntimeException("Insert error")

            // Should not throw
            val result = runCatching { persistenceManager.persistPeerIdentity(testDestinationHash, testPublicKey) }

            testScope.advanceUntilIdle()

            assertTrue("persistPeerIdentity should handle exception gracefully", result.isSuccess)
        }

    // ========== persistMessage() Tests ==========

    @Test
    fun `persistMessage saves new message to database`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { messageDao.getMessageById(any(), any()) } returns null
            coEvery { conversationDao.getConversation(any(), any()) } returns null
            coEvery { conversationDao.insertConversation(any()) } just Runs
            coEvery { messageDao.insertMessage(any()) } just Runs
            coEvery { peerIdentityDao.insertPeerIdentity(any()) } just Runs

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello, world!",
                    sourceHash = "sender_hash",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = testPublicKey,
                    replyToMessageId = null,
                    deliveryMethod = "direct",
                )

            testScope.advanceUntilIdle()

            assertTrue("persistMessage should return true on success", result)
            coVerify { messageDao.insertMessage(any()) }
            coVerify { conversationDao.insertConversation(any()) }
        }

    @Test
    fun `persistMessage parses field 8 into threadId and implicitly creates the thread`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )
            val threadBytes = ByteArray(16) { (it + 1).toByte() }
            val threadHex = threadBytes.joinToString("") { "%02x".format(it) }
            val messageSlot = slot<MessageEntity>()
            val threadSlot = slot<network.columba.app.data.db.entity.ThreadEntity>()

            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { messageDao.getMessageById(any(), any()) } returns null
            coEvery { conversationDao.getConversation(any(), any()) } returns null
            coEvery { conversationDao.insertConversation(any()) } just Runs
            coEvery { messageDao.insertMessage(capture(messageSlot)) } just Runs
            coEvery { threadDao.getThread(testIdentityHash, "sender_hash", threadBytes) } returns null
            coEvery { threadDao.insertThreadIgnore(capture(threadSlot)) } returns 1L

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_threaded_message_hash",
                    content = "threaded hello",
                    sourceHash = "sender_hash",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = """{"8": "$threadHex"}""",
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = "direct",
                )

            testScope.advanceUntilIdle()

            assertTrue(result)
            assertArrayEquals(threadBytes, messageSlot.captured.threadId)
            assertArrayEquals(threadBytes, threadSlot.captured.threadId)
            assertEquals("threaded hello", threadSlot.captured.title)
            assertEquals(testIdentityHash, threadSlot.captured.identityHash)
            assertEquals("sender_hash", threadSlot.captured.conversationHash)
        }

    @Test
    fun `persistMessage without field 8 keeps threadId null and touches no thread dao`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )
            val messageSlot = slot<MessageEntity>()

            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { messageDao.getMessageById(any(), any()) } returns null
            coEvery { conversationDao.getConversation(any(), any()) } returns null
            coEvery { conversationDao.insertConversation(any()) } just Runs
            coEvery { messageDao.insertMessage(capture(messageSlot)) } just Runs

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_main_message_hash",
                    content = "plain hello",
                    sourceHash = "sender_hash",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = """{"48": "abcd"}""",
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = "direct",
                )

            testScope.advanceUntilIdle()

            assertTrue(result)
            assertNull(messageSlot.captured.threadId)
            coVerify(exactly = 0) { threadDao.insertThreadIgnore(any()) }
            coVerify(exactly = 0) { threadDao.touchThread(any(), any(), any(), any()) }
        }

    @Test
    fun `persistMessage updates existing conversation`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            val existingConversation =
                ConversationEntity(
                    peerHash = "sender_hash",
                    identityHash = testIdentityHash,
                    peerName = "Sender",
                    peerPublicKey = null,
                    lastMessage = "Previous message",
                    lastMessageTimestamp = System.currentTimeMillis() - 10000,
                    unreadCount = 2,
                    lastSeenTimestamp = 0,
                )

            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { messageDao.getMessageById(any(), any()) } returns null
            coEvery { conversationDao.getConversation("sender_hash", testIdentityHash) } returns existingConversation
            coEvery { conversationDao.updateConversation(any()) } just Runs
            coEvery { messageDao.insertMessage(any()) } just Runs
            coEvery { peerIdentityDao.insertPeerIdentity(any()) } just Runs

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "New message",
                    sourceHash = "sender_hash",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = testPublicKey,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            testScope.advanceUntilIdle()

            assertTrue("persistMessage should return true on success", result)
            coVerify {
                conversationDao.updateConversation(
                    match { conv ->
                        conv.unreadCount == 3 && conv.lastMessage == "New message"
                    },
                )
            }
        }

    @Test
    fun `persistMessage skips duplicate message`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            val existingMessage =
                MessageEntity(
                    id = "test_message_hash",
                    conversationHash = "sender_hash",
                    identityHash = testIdentityHash,
                    content = "Existing message",
                    timestamp = System.currentTimeMillis(),
                    isFromMe = false,
                    status = "delivered",
                    isRead = false,
                    fieldsJson = null,
                )

            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { messageDao.getMessageById("test_message_hash", testIdentityHash) } returns existingMessage

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello",
                    sourceHash = "sender_hash",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            testScope.advanceUntilIdle()

            // Should return true (message exists) but NOT insert new message (duplicate)
            assertTrue("persistMessage should return true for duplicate", result)
            coVerify(exactly = 0) { messageDao.insertMessage(any()) }
        }

    @Test
    fun `persistMessage skips when no active identity`() =
        runTest {
            coEvery { localIdentityDao.getActiveIdentitySync() } returns null

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello",
                    sourceHash = "sender_hash",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            testScope.advanceUntilIdle()

            // Should return false and NOT attempt to insert message
            assertFalse("persistMessage should return false when no active identity", result)
            coVerify(exactly = 0) { messageDao.insertMessage(any()) }
        }

    @Test
    fun `persistMessage stores peer public key when provided`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { messageDao.getMessageById(any(), any()) } returns null
            coEvery { conversationDao.getConversation(any(), any()) } returns null
            coEvery { conversationDao.insertConversation(any()) } just Runs
            coEvery { messageDao.insertMessage(any()) } just Runs
            coEvery { peerIdentityDao.insertPeerIdentity(any()) } just Runs

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello",
                    sourceHash = "sender_hash",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = testPublicKey,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            testScope.advanceUntilIdle()

            assertTrue("persistMessage should return true on success", result)
            coVerify { peerIdentityDao.insertPeerIdentity(any()) }
        }

    @Test
    fun `persistMessage does not store peer identity when no public key`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { messageDao.getMessageById(any(), any()) } returns null
            coEvery { conversationDao.getConversation(any(), any()) } returns null
            coEvery { conversationDao.insertConversation(any()) } just Runs
            coEvery { messageDao.insertMessage(any()) } just Runs

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello",
                    sourceHash = "sender_hash",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            testScope.advanceUntilIdle()

            assertTrue("persistMessage should return true on success", result)
            coVerify(exactly = 0) { peerIdentityDao.insertPeerIdentity(any()) }
        }

    @Test
    fun `persistMessage handles exception gracefully`() =
        runTest {
            coEvery { localIdentityDao.getActiveIdentitySync() } throws RuntimeException("Database error")

            // Should not throw
            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello",
                    sourceHash = "sender_hash",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            testScope.advanceUntilIdle()

            assertFalse("persistMessage should return false on exception", result)
        }

    @Test
    fun `persistMessage creates new conversation with formatted peer name`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { messageDao.getMessageById(any(), any()) } returns null
            coEvery { conversationDao.getConversation(any(), any()) } returns null
            coEvery { conversationDao.insertConversation(any()) } just Runs
            coEvery { messageDao.insertMessage(any()) } just Runs

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello",
                    sourceHash = "abcdef12345678",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            testScope.advanceUntilIdle()

            assertTrue("persistMessage should return true on success", result)
            coVerify {
                conversationDao.insertConversation(
                    match { conv ->
                        conv.peerName == "Peer ABCDEF12"
                    },
                )
            }
        }

    // ========== announceExists() Tests ==========

    @Test
    fun `announceExists returns true when announce exists`() =
        runTest {
            coEvery { announceDao.announceExists(testDestinationHash) } returns true

            val result = persistenceManager.announceExists(testDestinationHash)

            assertTrue(result)
        }

    @Test
    fun `announceExists returns false when announce does not exist`() =
        runTest {
            coEvery { announceDao.announceExists(testDestinationHash) } returns false

            val result = persistenceManager.announceExists(testDestinationHash)

            assertFalse(result)
        }

    @Test
    fun `announceExists returns false on exception`() =
        runTest {
            coEvery { announceDao.announceExists(any()) } throws RuntimeException("Database error")

            val result = persistenceManager.announceExists(testDestinationHash)

            assertFalse(result)
        }

    // ========== messageExists() Tests ==========

    @Test
    fun `messageExists returns true when message exists`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            val existingMessage =
                MessageEntity(
                    id = "test_message_hash",
                    conversationHash = "sender_hash",
                    identityHash = testIdentityHash,
                    content = "Test",
                    timestamp = System.currentTimeMillis(),
                    isFromMe = false,
                    status = "delivered",
                    isRead = false,
                )

            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { messageDao.getMessageById("test_message_hash", testIdentityHash) } returns existingMessage

            val result = persistenceManager.messageExists("test_message_hash")

            assertTrue(result)
        }

    @Test
    fun `messageExists returns false when message does not exist`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { messageDao.getMessageById(any(), any()) } returns null

            val result = persistenceManager.messageExists("test_message_hash")

            assertFalse(result)
        }

    @Test
    fun `messageExists returns false when no active identity`() =
        runTest {
            coEvery { localIdentityDao.getActiveIdentitySync() } returns null

            val result = persistenceManager.messageExists("test_message_hash")

            assertFalse(result)
        }

    @Test
    fun `messageExists returns false on exception`() =
        runTest {
            coEvery { localIdentityDao.getActiveIdentitySync() } throws RuntimeException("Database error")

            val result = persistenceManager.messageExists("test_message_hash")

            assertFalse(result)
        }

    // ========== close() Tests ==========

    @Test
    fun `close calls ServiceDatabaseProvider close`() {
        every { ServiceDatabaseProvider.close() } just Runs

        val result = runCatching { persistenceManager.close() }

        assertTrue("close should complete without throwing", result.isSuccess)
        io.mockk.verify { ServiceDatabaseProvider.close() }
    }

    // ========== Block Unknown Senders Tests ==========

    @Test
    fun `persistMessage blocks unknown sender when setting enabled`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            // Enable block unknown senders
            every { settingsAccessor.getBlockUnknownSenders() } returns true
            // Sender is NOT in contacts
            coEvery { contactDao.contactExists("unknown_sender", testIdentityHash) } returns false
            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello from unknown",
                    sourceHash = "unknown_sender",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            testScope.advanceUntilIdle()

            // Should return false and NOT persist message (blocked)
            assertFalse("persistMessage should return false when blocked", result)
            coVerify(exactly = 0) { messageDao.insertMessage(any()) }
            coVerify(exactly = 0) { conversationDao.insertConversation(any()) }
        }

    @Test
    fun `persistMessage allows known contact when setting enabled`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            // Enable block unknown senders
            every { settingsAccessor.getBlockUnknownSenders() } returns true
            // Sender IS in contacts
            coEvery { contactDao.contactExists("known_sender", testIdentityHash) } returns true
            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { messageDao.getMessageById(any(), any()) } returns null
            coEvery { conversationDao.getConversation(any(), any()) } returns null
            coEvery { conversationDao.insertConversation(any()) } just Runs
            coEvery { messageDao.insertMessage(any()) } just Runs

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello from contact",
                    sourceHash = "known_sender",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            testScope.advanceUntilIdle()

            // Should return true and persist message (contact is known)
            assertTrue("persistMessage should return true for known contact", result)
            coVerify { messageDao.insertMessage(any()) }
        }

    @Test
    fun `persistMessage allows all messages when setting disabled`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            // Disable block unknown senders (default)
            every { settingsAccessor.getBlockUnknownSenders() } returns false
            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { messageDao.getMessageById(any(), any()) } returns null
            coEvery { conversationDao.getConversation(any(), any()) } returns null
            coEvery { conversationDao.insertConversation(any()) } just Runs
            coEvery { messageDao.insertMessage(any()) } just Runs

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello from anyone",
                    sourceHash = "random_sender",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            testScope.advanceUntilIdle()

            // Should return true and persist message (setting is disabled)
            assertTrue("persistMessage should return true when setting disabled", result)
            coVerify { messageDao.insertMessage(any()) }
            // Should NOT check contact existence when setting is disabled
            coVerify(exactly = 0) { contactDao.contactExists(any(), any()) }
        }

    @Test
    fun `persistMessage fails open on contact check error`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            // Enable block unknown senders
            every { settingsAccessor.getBlockUnknownSenders() } returns true
            // Contact check throws exception
            coEvery { contactDao.contactExists(any(), any()) } throws RuntimeException("Database error")
            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { messageDao.getMessageById(any(), any()) } returns null
            coEvery { conversationDao.getConversation(any(), any()) } returns null
            coEvery { conversationDao.insertConversation(any()) } just Runs
            coEvery { messageDao.insertMessage(any()) } just Runs

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello",
                    sourceHash = "any_sender",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            testScope.advanceUntilIdle()

            // Should return true and still persist message (fail-open on error)
            assertTrue("persistMessage should fail-open on contact check error", result)
            coVerify { messageDao.insertMessage(any()) }
        }

    // ========== persistMessage() Return Value Tests ==========
    // These tests verify that persistMessage() returns the correct Boolean value
    // to allow EventHandler to conditionally broadcast messages.

    @Test
    fun `persistMessage returns true on successful persistence`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { messageDao.getMessageById(any(), any()) } returns null
            coEvery { conversationDao.getConversation(any(), any()) } returns null
            coEvery { conversationDao.insertConversation(any()) } just Runs
            coEvery { messageDao.insertMessage(any()) } just Runs

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello",
                    sourceHash = "sender_hash",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            assertTrue("persistMessage should return true on success", result)
        }

    @Test
    fun `persistMessage returns false when blocked by privacy setting`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            // Enable block unknown senders
            every { settingsAccessor.getBlockUnknownSenders() } returns true
            // Sender is NOT in contacts
            coEvery { contactDao.contactExists("unknown_sender", testIdentityHash) } returns false
            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello from unknown",
                    sourceHash = "unknown_sender",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            assertFalse("persistMessage should return false when blocked", result)
        }

    @Test
    fun `persistMessage returns true for duplicate message`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            val existingMessage =
                MessageEntity(
                    id = "test_message_hash",
                    conversationHash = "sender_hash",
                    identityHash = testIdentityHash,
                    content = "Existing message",
                    timestamp = System.currentTimeMillis(),
                    isFromMe = false,
                    status = "delivered",
                    isRead = false,
                    fieldsJson = null,
                )

            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { messageDao.getMessageById("test_message_hash", testIdentityHash) } returns existingMessage

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello",
                    sourceHash = "sender_hash",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            // Duplicates should return true - message exists, app should still show notification
            assertTrue("persistMessage should return true for duplicates (message exists)", result)
        }

    @Test
    fun `persistMessage returns false when no active identity`() =
        runTest {
            coEvery { localIdentityDao.getActiveIdentitySync() } returns null

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello",
                    sourceHash = "sender_hash",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            assertFalse("persistMessage should return false when no active identity", result)
        }

    @Test
    fun `persistMessage returns false on database exception`() =
        runTest {
            coEvery { localIdentityDao.getActiveIdentitySync() } throws RuntimeException("Database error")

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello",
                    sourceHash = "sender_hash",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            assertFalse("persistMessage should return false on exception", result)
        }

    @Test
    fun `persistMessage returns true for known contact when blocking enabled`() =
        runTest {
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "dest_hash",
                    filePath = "/test/path",
                    createdTimestamp = System.currentTimeMillis(),
                    lastUsedTimestamp = System.currentTimeMillis(),
                    isActive = true,
                )

            // Enable block unknown senders
            every { settingsAccessor.getBlockUnknownSenders() } returns true
            // Sender IS in contacts
            coEvery { contactDao.contactExists("known_sender", testIdentityHash) } returns true
            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { messageDao.getMessageById(any(), any()) } returns null
            coEvery { conversationDao.getConversation(any(), any()) } returns null
            coEvery { conversationDao.insertConversation(any()) } just Runs
            coEvery { messageDao.insertMessage(any()) } just Runs

            val result =
                persistenceManager.persistMessage(
                    messageHash = "test_message_hash",
                    content = "Hello from contact",
                    sourceHash = "known_sender",
                    timestamp = System.currentTimeMillis(),
                    fieldsJson = null,
                    publicKey = null,
                    replyToMessageId = null,
                    deliveryMethod = null,
                )

            assertTrue("persistMessage should return true for known contacts", result)
        }

    @Test
    fun `lookupDisplayName prefers the nickname of the announce behind an identity hash`() =
        runTest {
            // LXST calls carry identity hashes; contacts are keyed by destination hash.
            // The announce is the only bridge, so the identity-hash branch must run the
            // nickname -> announce-name chain against the announce's destination too -
            // otherwise a caller shown under a saved nickname while ringing flips to the
            // advertised name once answered.
            val callerIdentityHash = "6f39d645c9936fe08159cd76bc646751"
            val callerDestinationHash = "aaaa1111bbbb2222cccc3333dddd4444"
            val activeIdentity =
                LocalIdentityEntity(
                    identityHash = testIdentityHash,
                    displayName = "Test",
                    destinationHash = "local_destination",
                    filePath = "/test/path",
                    createdTimestamp = 1L,
                    lastUsedTimestamp = 1L,
                    isActive = true,
                )
            val announce =
                AnnounceEntity(
                    destinationHash = callerDestinationHash,
                    peerName = "Maya Okafor",
                    publicKey = testPublicKey,
                    appData = null,
                    hops = 1,
                    lastSeenTimestamp = 0L,
                    nodeType = "LXMF_PEER",
                    receivingInterface = "BLE",
                )
            val contact =
                ContactEntity(
                    destinationHash = callerDestinationHash,
                    identityHash = testIdentityHash,
                    publicKey = null,
                    customNickname = "Saved Nickname",
                    addedTimestamp = 1L,
                    addedVia = "MANUAL",
                )

            coEvery { localIdentityDao.getActiveIdentitySync() } returns activeIdentity
            coEvery { announceDao.getAnnounce(callerIdentityHash) } returns null
            coEvery { announceDao.getAnnounceByIdentityHash(callerIdentityHash.lowercase()) } returns announce
            coEvery { contactDao.getContact(callerDestinationHash, testIdentityHash) } returns contact

            assertEquals("Saved Nickname", persistenceManager.lookupDisplayName(callerIdentityHash))
        }
}
