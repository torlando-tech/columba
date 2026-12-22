package network.columba.app.service

import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import network.columba.app.data.crypto.IdentityKeyEncryptor
import network.columba.app.data.crypto.IdentityKeyMigrator
import network.columba.app.data.crypto.IdentityKeyProvider
import network.columba.app.data.db.dao.ContactDao
import network.columba.app.data.db.dao.ConversationDao
import network.columba.app.data.db.entity.BlockedPeerEntity
import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.db.entity.ContactStatus
import network.columba.app.data.db.entity.ConversationEntity
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.db.entity.PeerActivityEventEntity
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.ContactRepository
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.data.storage.AttachmentStorageManager
import network.columba.app.notifications.NotificationHelper
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.model.AnnounceEvent
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.ReceivedMessage
import network.columba.app.rns.api.util.toHex
import network.columba.app.rns.host.util.PeerNameResolver
import network.columba.app.test.DatabaseTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Announce-path coverage over a real Room database: owner resolution at
 * statement-execution time, identity-switch barriers, and collector-level edge
 * cases around the scoped rename and pending-contact reads.
 *
 * The backend flows (observeAnnounces/observeMessages) are the only faked
 * boundary; repositories, DAOs, and the database are real, so assertions observe
 * committed rows rather than call counts.
 */
class MessageCollectorAnnounceIdentityTest : DatabaseTest() {
    private lateinit var notificationHelper: NotificationHelper
    private lateinit var identityRepository: IdentityRepository
    private lateinit var rnsCore: RnsCore
    private lateinit var rnsLxmf: RnsLxmf
    private lateinit var announceFlow: MutableSharedFlow<AnnounceEvent>
    private lateinit var messageFlow: MutableSharedFlow<ReceivedMessage>
    private var collector: MessageCollector? = null

    private val peerBytes = ByteArray(16) { 0x41 }
    private val peerHash = peerBytes.toHex()
    private val peerPublicKey = ByteArray(32) { (it + 1).toByte() }
    private val packetBytes = ByteArray(16) { 0x61 }
    private val packetHex = packetBytes.toHex()
    private val ownDestBytes = ByteArray(16) { 0x77 }
    private val ownDestHashHex = ownDestBytes.toHex()

    @Before
    fun setupAnnounceCollector() {
        notificationHelper = mockk()
        coEvery { notificationHelper.notifyAnnounceHeard(any(), any(), any(), any(), any()) } just Runs
        coEvery { notificationHelper.notifyMessageReceived(any(), any(), any(), any()) } just Runs

        identityRepository =
            IdentityRepository(
                identityDao = localIdentityDao,
                database = database,
                context = context,
                ioDispatcher = Dispatchers.IO,
                keyEncryptor = mockk<IdentityKeyEncryptor>(),
                keyMigrator = mockk<IdentityKeyMigrator>(),
                keyProvider = mockk<IdentityKeyProvider>(),
            )

        announceFlow = MutableSharedFlow(extraBufferCapacity = 16)
        messageFlow = MutableSharedFlow(extraBufferCapacity = 16)
        rnsCore = mockk()
        every { rnsCore.observeAnnounces() } returns announceFlow
        rnsLxmf = mockk()
        every { rnsLxmf.observeMessages() } returns messageFlow
    }

    @After
    fun teardownAnnounceCollector() {
        collector?.stopCollecting()
        collector = null
    }

    @Test
    fun `named announce renames the active identity conversation and notifies once`() =
        runBlocking {
            seedIdentity(IDENTITY_A)
            seedConversation(IDENTITY_A, "Old")
            startCollector()

            assertTrue(announceFlow.tryEmit(announce(name = "Announce Name")))
            awaitCondition("conversation renamed") {
                conversationDao.getConversation(peerHash, IDENTITY_A)?.peerName == "Announce Name"
            }
            awaitCondition("announce stored") {
                announceRepository().getAnnounce(peerHash) != null
            }
            coVerify(timeout = 2_000) {
                notificationHelper.notifyAnnounceHeard(peerHash, "Announce Name", 1, any(), any())
            }
            // Single-shot: one announce, exactly one notification.
            delay(300)
            coVerify(exactly = 1) { notificationHelper.notifyAnnounceHeard(any(), any(), any(), any(), any()) }
        }

    @Test
    fun `unnamed announce keeps conversation name and notifies with fallback`() =
        runBlocking {
            seedIdentity(IDENTITY_A)
            seedConversation(IDENTITY_A, "Old")
            startCollector()

            assertTrue(announceFlow.tryEmit(announce(name = null)))
            awaitCondition("announce stored") { announceRepository().getAnnounce(peerHash) != null }

            assertEquals("Old", conversationDao.getConversation(peerHash, IDENTITY_A)?.peerName)
            val fallbackName = PeerNameResolver.formatHashAsFallback(peerHash)
            assertEquals(fallbackName, announceRepository().getAnnounce(peerHash)?.peerName)
            coVerify(timeout = 2_000) { notificationHelper.notifyAnnounceHeard(peerHash, fallbackName, 1, any(), any()) }
        }

    @Test
    fun `invalid announce name does not rename`() =
        runBlocking {
            seedIdentity(IDENTITY_A)
            seedConversation(IDENTITY_A, "Old")
            startCollector()

            assertTrue(announceFlow.tryEmit(announce(name = "Peer 12345678")))
            awaitCondition("announce stored") { announceRepository().getAnnounce(peerHash) != null }

            assertEquals("Old", conversationDao.getConversation(peerHash, IDENTITY_A)?.peerName)
        }

    @Test
    fun `blocked peer announce is fully ignored`() =
        runBlocking {
            seedIdentity(IDENTITY_A)
            seedConversation(IDENTITY_A, "Old")
            database.blockedPeerDao()
                .insertBlockedPeer(
                    BlockedPeerEntity(
                        peerHash = peerHash,
                        identityHash = IDENTITY_A,
                        peerIdentityHash = null,
                        displayName = null,
                        blockedTimestamp = 1_000L,
                    ),
                )
            startCollector()

            assertTrue(announceFlow.tryEmit(announce(name = "Announce Name")))
            delay(300)

            assertEquals("Old", conversationDao.getConversation(peerHash, IDENTITY_A)?.peerName)
            assertNull(announceRepository().getAnnounce(peerHash))
            coVerify(exactly = 0) { notificationHelper.notifyAnnounceHeard(any(), any(), any(), any(), any()) }
        }

    @Test
    fun `announce without public key is skipped`() =
        runBlocking {
            seedIdentity(IDENTITY_A)
            seedConversation(IDENTITY_A, "Old")
            startCollector()

            assertTrue(announceFlow.tryEmit(announce(publicKey = ByteArray(0))))
            delay(300)

            assertEquals("Old", conversationDao.getConversation(peerHash, IDENTITY_A)?.peerName)
            assertNull(announceRepository().getAnnounce(peerHash))
            coVerify(exactly = 0) { notificationHelper.notifyAnnounceHeard(any(), any(), any(), any(), any()) }
        }

    @Test
    fun `pending contact resolves once and keeps its nickname`() =
        runBlocking {
            seedIdentity(IDENTITY_A)
            seedConversation(IDENTITY_A, "Old")
            seedContact(IDENTITY_A, ContactStatus.PENDING_IDENTITY, nickname = "Saved Nick")
            startCollector()

            assertTrue(announceFlow.tryEmit(announce(name = "Announce Name")))
            awaitCondition("pending contact resolved") {
                contactDao.getContact(peerHash, IDENTITY_A)?.status == ContactStatus.ACTIVE
            }

            val resolved = contactDao.getContact(peerHash, IDENTITY_A)
            assertNotNull(resolved)
            assertArrayEquals(peerPublicKey, resolved?.publicKey)
            assertEquals("Saved Nick", resolved?.customNickname)
            assertEquals("Announce Name", conversationDao.getConversation(peerHash, IDENTITY_A)?.peerName)
            coVerify(timeout = 2_000) {
                notificationHelper.notifyAnnounceHeard(peerHash, "Announce Name", 1, any(), any())
            }

            // A second announce with a different key must not re-resolve an ACTIVE contact.
            val otherKey = ByteArray(32) { (it + 100).toByte() }
            assertTrue(
                announceFlow.tryEmit(
                    announce(name = "Announce Name", packet = ByteArray(16) { 0x62 }, timestamp = 2_001L, publicKey = otherKey),
                ),
            )
            delay(300)

            assertArrayEquals(peerPublicKey, contactDao.getContact(peerHash, IDENTITY_A)?.publicKey)
            assertEquals(ContactStatus.ACTIVE, contactDao.getContact(peerHash, IDENTITY_A)?.status)
        }

    @Test
    fun `path response renames but persists metadata only`() =
        runBlocking {
            seedIdentity(IDENTITY_A)
            seedConversation(IDENTITY_A, "Old")
            startCollector()

            assertTrue(announceFlow.tryEmit(announce(name = "Path Peer", isPathResponse = true)))
            awaitCondition("announce metadata stored") { announceRepository().getAnnounce(peerHash) != null }

            assertEquals("Path Peer", conversationDao.getConversation(peerHash, IDENTITY_A)?.peerName)
            val stored = announceRepository().getAnnounce(peerHash)
            assertNotNull(stored)
            assertEquals("Path Peer", stored?.peerName)
            assertEquals(0L, stored?.lastSeenTimestamp)
            coVerify(timeout = 2_000) {
                notificationHelper.notifyAnnounceHeard(peerHash, "Path Peer", 1, any(), any())
            }
        }

    @Test
    fun `replayed packet does not re-persist the announce`() =
        runBlocking {
            seedIdentity(IDENTITY_A)
            seedConversation(IDENTITY_A, "Old")
            startCollector()

            assertTrue(announceFlow.tryEmit(announce(name = "Announce Name", timestamp = 1_000L)))
            awaitCondition("announce stored") { announceRepository().getAnnounce(peerHash)?.lastSeenTimestamp == 1_000L }

            // Simulate the service having already admitted this exact packet.
            database.peerActivityDao().insertEventIfMissing(PeerActivityEventEntity("announce:$packetHex"))

            assertTrue(announceFlow.tryEmit(announce(name = "Announce Name", timestamp = 1_000L)))
            delay(300)

            val stored = announceRepository().getAnnounce(peerHash)
            assertNotNull(stored)
            assertEquals(1_000L, stored?.lastSeenTimestamp)
            assertEquals("Announce Name", conversationDao.getConversation(peerHash, IDENTITY_A)?.peerName)
        }

    @Test
    fun `rename failure does not stop announce fallback`() =
        runBlocking {
            seedIdentity(IDENTITY_A)
            seedConversation(IDENTITY_A, "Old")
            val failingDao =
                BarrierConversationDao(conversationDao) {
                    throw IOException("name write failed")
                }
            startCollector(conversationDao = failingDao)

            assertTrue(announceFlow.tryEmit(announce(name = "Announce Name")))
            awaitCondition("announce stored despite rename failure") { announceRepository().getAnnounce(peerHash) != null }

            assertEquals("Old", conversationDao.getConversation(peerHash, IDENTITY_A)?.peerName)
            coVerify(timeout = 2_000) {
                notificationHelper.notifyAnnounceHeard(peerHash, "Announce Name", 1, any(), any())
            }
        }

    @Test
    fun `rename cancellation stops the announce collector`() =
        runBlocking {
            seedIdentity(IDENTITY_A)
            seedConversation(IDENTITY_A, "Old")
            val renameAttempted = AtomicBoolean(false)
            val cancellingDao =
                BarrierConversationDao(conversationDao) {
                    renameAttempted.set(true)
                    throw CancellationException("announce cancellation must propagate")
                }
            startCollector(conversationDao = cancellingDao)

            assertTrue(announceFlow.tryEmit(announce(name = "First Peer", timestamp = 2_000L)))
            awaitCondition("rename attempted") { renameAttempted.get() }
            delay(200)

            announceFlow.tryEmit(announce(name = "Second Peer", packet = ByteArray(16) { 0x62 }, timestamp = 2_001L))
            delay(300)

            // The announce loop is dead: neither announce reached persistence.
            assertNull(announceRepository().getAnnounce(peerHash))
            coVerify(exactly = 0) { notificationHelper.notifyAnnounceHeard(any(), any(), any(), any(), any()) }
        }

    @Test
    fun `conversation created by an in-flight message is renamed by a later announce`() =
        runBlocking {
            seedIdentity(IDENTITY_A)
            startCollector()

            messageFlow.tryEmit(
                ReceivedMessage(
                    messageHash = "msg-1",
                    content = "hi",
                    sourceHash = peerBytes,
                    destinationHash = ownDestBytes,
                    timestamp = 1_000L,
                ),
            )
            awaitCondition("conversation created by message") {
                conversationDao.getConversation(peerHash, IDENTITY_A) != null
            }

            assertTrue(announceFlow.tryEmit(announce(name = "Announce Name")))
            awaitCondition("announce renamed the message-created conversation") {
                conversationDao.getConversation(peerHash, IDENTITY_A)?.peerName == "Announce Name"
            }
        }

    @Test
    fun `identity switched before the rename lands it on the new owner`() =
        runBlocking {
            seedIdentity(IDENTITY_A)
            seedIdentity(IDENTITY_B, isActive = false)
            seedConversation(IDENTITY_A, "A-label")
            seedConversation(IDENTITY_B, "B-label")
            val switchingDao =
                BarrierConversationDao(conversationDao) { localIdentityDao.setActive(IDENTITY_B) }
            startCollector(conversationDao = switchingDao)

            // The block check already ran under identity A; the rename resolves B at execution time.
            assertTrue(announceFlow.tryEmit(announce(name = "Announce Name")))
            awaitCondition("rename landed on identity B") {
                conversationDao.getConversation(peerHash, IDENTITY_B)?.peerName == "Announce Name"
            }

            assertEquals("A-label", conversationDao.getConversation(peerHash, IDENTITY_A)?.peerName)
            coVerify(timeout = 2_000) {
                notificationHelper.notifyAnnounceHeard(peerHash, "Announce Name", 1, any(), any())
            }
        }

    @Test
    fun `identity switched before the pending read resolves under the new owner`() =
        runBlocking {
            seedIdentity(IDENTITY_A)
            seedIdentity(IDENTITY_B, isActive = false)
            seedConversation(IDENTITY_A, "Old")
            seedContact(IDENTITY_A, ContactStatus.PENDING_IDENTITY, nickname = "A-nick")
            seedContact(IDENTITY_B, ContactStatus.PENDING_IDENTITY, nickname = "B-nick")
            val switchingDao =
                BarrierContactDao(contactDao) { localIdentityDao.setActive(IDENTITY_B) }
            startCollector(contactDao = switchingDao)

            // The rename already committed under identity A; the pending read resolves B.
            assertTrue(announceFlow.tryEmit(announce(name = "Announce Name")))
            awaitCondition("pending contact resolved under identity B") {
                contactDao.getContact(peerHash, IDENTITY_B)?.status == ContactStatus.ACTIVE
            }

            assertEquals("Announce Name", conversationDao.getConversation(peerHash, IDENTITY_A)?.peerName)
            assertEquals(ContactStatus.PENDING_IDENTITY, contactDao.getContact(peerHash, IDENTITY_A)?.status)
            assertEquals("B-nick", contactDao.getContact(peerHash, IDENTITY_B)?.customNickname)
            assertArrayEquals(peerPublicKey, contactDao.getContact(peerHash, IDENTITY_B)?.publicKey)
        }

    @Test
    fun `removing the active identity mid-announce makes rename and pending read no-ops`() =
        runBlocking {
            seedIdentity(IDENTITY_A)
            seedConversation(IDENTITY_A, "Old")
            seedContact(IDENTITY_A, ContactStatus.PENDING_IDENTITY, nickname = "Saved Nick")
            val deactivatingDao =
                BarrierConversationDao(conversationDao) { localIdentityDao.deactivateAll() }
            startCollector(conversationDao = deactivatingDao)

            assertTrue(announceFlow.tryEmit(announce(name = "Announce Name")))
            awaitCondition("announce stored") { announceRepository().getAnnounce(peerHash) != null }
            delay(300)

            assertEquals("Old", conversationDao.getConversation(peerHash, IDENTITY_A)?.peerName)
            assertEquals(ContactStatus.PENDING_IDENTITY, contactDao.getContact(peerHash, IDENTITY_A)?.status)
            coVerify(timeout = 2_000) {
                notificationHelper.notifyAnnounceHeard(peerHash, "Announce Name", 1, any(), any())
            }
        }

    private suspend fun startCollector(
        conversationDao: ConversationDao = this.conversationDao,
        contactDao: ContactDao = this.contactDao,
    ) {
        collector =
            MessageCollector(
                rnsCore = rnsCore,
                rnsLxmf = rnsLxmf,
                conversationRepository =
                    ConversationRepository(
                        conversationDao = conversationDao,
                        messageDao = messageDao,
                        peerIdentityDao = peerIdentityDao,
                        localIdentityDao = localIdentityDao,
                        attachmentStorage = AttachmentStorageManager(context),
                        draftDao = draftDao,
                        threadDao = database.threadDao(),
                        database = database,
                    ),
                announceRepository = AnnounceRepository(announceDao),
                contactRepository =
                    ContactRepository(
                        contactDao = contactDao,
                        localIdentityDao = localIdentityDao,
                        announceDao = announceDao,
                    ),
                identityRepository = identityRepository,
                notificationHelper = notificationHelper,
                peerIconDao = database.peerIconDao(),
                messageDao = messageDao,
            ).also { it.startCollecting() }
        // The collector runs on Dispatchers.IO; wait until it has actually subscribed
        // before emitting, or a replay-0 SharedFlow silently drops the event.
        withTimeout(5_000) {
            announceFlow.subscriptionCount.first { it > 0 }
            messageFlow.subscriptionCount.first { it > 0 }
        }
    }

    private fun announceRepository() = AnnounceRepository(announceDao)

    private fun announce(
        destination: ByteArray = peerBytes,
        packet: ByteArray? = packetBytes,
        timestamp: Long = 2_000L,
        name: String? = "Announce Name",
        publicKey: ByteArray = peerPublicKey,
        isPathResponse: Boolean = false,
    ) = AnnounceEvent(
        destinationHash = destination,
        identity = Identity(hash = destination, publicKey = publicKey, privateKey = null),
        appData = null,
        hops = 1,
        timestamp = timestamp,
        displayName = name,
        announcePacketHash = packet,
        isPathResponse = isPathResponse,
    )

    private suspend fun seedIdentity(
        identityHash: String,
        isActive: Boolean = true,
    ) {
        localIdentityDao.insert(
            LocalIdentityEntity(
                identityHash = identityHash,
                displayName = "Identity $identityHash",
                destinationHash = ownDestHashHex,
                filePath = "/data/identity/$identityHash",
                keyData = null,
                createdTimestamp = 0L,
                lastUsedTimestamp = 0L,
                isActive = isActive,
            ),
        )
    }

    private suspend fun seedConversation(
        identityHash: String,
        peerName: String,
    ) {
        conversationDao.insertConversation(
            ConversationEntity(
                peerHash = peerHash,
                identityHash = identityHash,
                peerName = peerName,
                lastMessage = "",
                lastMessageTimestamp = 0L,
            ),
        )
    }

    private suspend fun seedContact(
        identityHash: String,
        status: ContactStatus,
        nickname: String?,
    ) {
        contactDao.insertContact(
            ContactEntity(
                destinationHash = peerHash,
                identityHash = identityHash,
                publicKey = null,
                customNickname = nickname,
                notes = null,
                tags = null,
                addedTimestamp = 500L,
                addedVia = "TEST",
                lastInteractionTimestamp = 0L,
                isPinned = false,
                status = status,
                isMyRelay = false,
            ),
        )
    }

    private suspend fun awaitCondition(
        what: String,
        condition: suspend () -> Boolean,
    ) {
        try {
            withTimeout(5_000) {
                while (!condition()) {
                    delay(20)
                }
            }
        } catch (e: TimeoutCancellationException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    private companion object {
        const val IDENTITY_A = "collector-identity-a"
        const val IDENTITY_B = "collector-identity-b"
    }
}

/**
 * Delegates every statement to [delegate] but runs [beforeRename] first, so a test
 * can switch or remove the active identity between the collector's earlier checks
 * and the rename's execution.
 */
private class BarrierConversationDao(
    private val delegate: ConversationDao,
    private val beforeRename: suspend () -> Unit,
) : ConversationDao by delegate {
    override suspend fun updatePeerNameForActiveIdentity(
        peerHash: String,
        peerName: String,
    ) {
        beforeRename()
        delegate.updatePeerNameForActiveIdentity(peerHash, peerName)
    }
}

/**
 * Delegates every statement to [delegate] but runs [beforePendingRead] first, so a
 * test can switch the active identity between the committed rename and the
 * pending-contact read.
 */
private class BarrierContactDao(
    private val delegate: ContactDao,
    private val beforePendingRead: suspend () -> Unit,
) : ContactDao by delegate {
    override suspend fun getContactForActiveIdentity(destinationHash: String): ContactEntity? {
        beforePendingRead()
        return delegate.getContactForActiveIdentity(destinationHash)
    }
}
