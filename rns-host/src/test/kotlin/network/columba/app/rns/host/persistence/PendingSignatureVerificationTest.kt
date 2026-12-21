package network.columba.app.rns.host.persistence

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.entity.AnnounceEntity
import network.columba.app.data.db.entity.ConversationEntity
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.db.entity.MessageEntity
import network.columba.app.data.db.entity.PeerIdentityEntity
import network.columba.app.data.db.entity.SignatureEvidenceChunkEntity
import network.columba.app.domain.model.SignatureStatus
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.model.AnnounceEvent
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.NodeType
import network.columba.app.rns.api.model.ReceivedMessage
import network.columba.app.rns.host.di.ServiceDatabaseProvider
import network.reticulum.common.hexToByteArray
import network.reticulum.common.toHexString
import network.reticulum.crypto.Hashes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PendingSignatureVerificationTest {
    private lateinit var context: Context
    private lateinit var database: ColumbaDatabase
    private lateinit var scope: CoroutineScope

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(DATABASE_NAME)
        database = openDatabase()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        runBlocking { insertIdentityAndConversation(LOCAL_IDENTITY) }
    }

    @After
    fun teardown() {
        scope.cancel()
        database.close()
        context.deleteDatabase(DATABASE_NAME)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `empty pending evidence performs no signature work on announce or key writes`() =
        runTest {
            database.close()
            val queries = WorkerQueryCounts()
            database = openInlineDatabase(queries)
            val job = PendingSignatureVerification(database).startReconciliation(this)
            try {
                advanceUntilIdle()
                val baseline = queries.snapshot()
                repeat(25) { index ->
                    database.announceDao().upsertAnnounce(
                        announce().copy(
                            destinationHash = "peer-${index.toString().padStart(2, '0')}",
                            peerName = "Peer $index",
                        ),
                    )
                    database.peerIdentityDao().insertPeerIdentity(
                        PeerIdentityEntity(
                            "key-${index.toString().padStart(2, '0')}",
                            ByteArray(64),
                            index.toLong(),
                        ),
                    )
                }
                repeat(25) { index ->
                    database.announceDao().upsertAnnounce(
                        announce().copy(
                            destinationHash = "peer-${index.toString().padStart(2, '0')}",
                            peerName = "Updated $index",
                            lastSeenTimestamp = 2L,
                        ),
                    )
                    database.peerIdentityDao().updatePeerIdentity(
                        PeerIdentityEntity(
                            "key-${index.toString().padStart(2, '0')}",
                            ByteArray(64),
                            index.toLong() + 100L,
                        ),
                    )
                }
                advanceUntilIdle()
                val delta = queries.deltaSince(baseline)
                assertEquals(0, queries.senderLookups.get())
                assertEquals("announce/key writes must not trigger worker peer counts: $delta", 0, delta.peerCounts)
                assertEquals("announce/key writes must not trigger sender passes: $delta", 0, delta.pendingSenderPasses)
                assertEquals("announce/key writes must not trigger peer-key scans: $delta", 0, delta.peerScans)
                assertEquals("announce/key writes must not trigger announce counts: $delta", 0, delta.announceCounts)
                assertEquals("announce/key writes must not re-query pending counts: $delta", 0, delta.pendingCountReads)
            } finally {
                job.cancelAndJoin()
            }
        }

    @Test
    fun `service event collector persists and resolves an inactive recipient message without any UI observer`() =
        runBlocking {
            database.localIdentityDao().deactivateAll()
            database.localIdentityDao().insert(
                LocalIdentityEntity(
                    "different-active-identity", "Other", "00".repeat(16), "unused",
                    createdTimestamp = 1L, lastUsedTimestamp = 1L, isActive = true,
                ),
            )
            val incoming = MutableSharedFlow<ReceivedMessage>(extraBufferCapacity = 1)
            val announceEvents = MutableSharedFlow<AnnounceEvent>(extraBufferCapacity = 1)
            val backend = mockk<RnsBackend>()
            every { backend.lxmf.observeMessages() } returns incoming
            every { backend.lxmf.observeDeliveryStatus() } returns emptyFlow()
            every { backend.core.observeAnnounces() } returns announceEvents
            every { backend.core.observeLinks() } returns emptyFlow()
            every { backend.telemetry.locationTelemetryFlow } returns MutableSharedFlow()
            every { backend.transportAdmin.reactionReceivedFlow } returns MutableSharedFlow()
            val settings = mockk<ServiceSettingsAccessor>()
            every { settings.getBlockUnknownSenders() } returns false
            mockkObject(ServiceDatabaseProvider)
            try {
                every { ServiceDatabaseProvider.getDatabase(any()) } returns database
                val manager = ServicePersistenceManager(context, scope, settings)
                // This test is about persistence; notifications are a different layer.
                val notifier = mockk<network.columba.app.rns.host.notifications.ServiceMessageNotifier>()
                coEvery { notifier.notifyReceivedMessage(any()) } returns Unit
                PeerActivityCollector(backend, manager, notifier).start(scope)
                incoming.emit(
                    ReceivedMessage(
                        PythonLxmfFixture.messageHash, "Service received message",
                        PythonLxmfFixture.source.hexToByteArray(), PythonLxmfFixture.destination.hexToByteArray(), 1L,
                        signatureStatus = SignatureStatus.SOURCE_UNKNOWN,
                        signatureEvidence = PythonLxmfFixture.forgedWire,
                    ),
                )
                // No app MessageCollector or IPC message subscriber exists.
                awaitStatus(SignatureStatus.SOURCE_UNKNOWN)
                assertNull(database.messageDao().getMessageById(PythonLxmfFixture.messageHash, "different-active-identity"))
                announceEvents.emit(
                    AnnounceEvent(
                        destinationHash = PythonLxmfFixture.source.hexToByteArray(),
                        identity = Identity(Hashes.truncatedHash(PythonLxmfFixture.publicKey), PythonLxmfFixture.publicKey, null),
                        appData = null,
                        hops = 1,
                        timestamp = 1L,
                        nodeType = NodeType.PEER,
                        aspect = "lxmf.delivery",
                    ),
                )
                awaitStatus(SignatureStatus.INVALID)
                assertNull(database.messageDao().readSignatureEvidence(PythonLxmfFixture.messageHash, LOCAL_IDENTITY))
            } finally {
                scope.cancel()
                unmockkObject(ServiceDatabaseProvider)
            }
        }

    @Test
    fun `announce resolves genuine unknown message and emits a verified conversation update without UI`() =
        runBlocking {
            insertMessage(PythonLxmfFixture.wire)
            PendingSignatureVerification(database).startReconciliation(scope)
            assertEquals(SignatureStatus.SOURCE_UNKNOWN, message().signatureStatus)
            insertAnnounce()
            val resolved = awaitStatus(SignatureStatus.VERIFIED)
            assertNull(database.messageDao().readSignatureEvidence(resolved.id, resolved.identityHash))
            assertEquals("sanitized display text is not signed evidence", resolved.content)
        }

    @Test
    fun `announce resolves wrong-key signature to invalid without deleting message`() =
        runBlocking {
            insertMessage(PythonLxmfFixture.forgedWire)
            PendingSignatureVerification(database).startReconciliation(scope)
            insertAnnounce()
            val resolved = awaitStatus(SignatureStatus.INVALID)
            assertNull(database.messageDao().readSignatureEvidence(resolved.id, resolved.identityHash))
            assertEquals("sanitized display text is not signed evidence", resolved.content)
        }

    @Test
    fun `announce arriving before insertion still resolves the newly stored message`() =
        runBlocking<Unit> {
            insertAnnounce()
            PendingSignatureVerification(database).startReconciliation(scope)
            insertMessage(PythonLxmfFixture.stampedWire)
            awaitStatus(SignatureStatus.VERIFIED)
        }

    @Test
    fun `pending evidence and key survive database close and resolve on service restart`() =
        runBlocking<Unit> {
            insertMessage(PythonLxmfFixture.wire)
            insertAnnounce()
            database.close()
            database = openDatabase()
            PendingSignatureVerification(database).startReconciliation(scope)
            awaitStatus(SignatureStatus.VERIFIED)
        }

    @Test
    fun `another aspect identity key resolves messages for inactive local identities`() =
        runBlocking<Unit> {
            // A validated telephony announce has a different destination, but its
            // identity public key can verify the sender's LXMF messages as well.
            database.peerIdentityDao().insertPeerIdentity(
                PeerIdentityEntity("identity-key", PythonLxmfFixture.publicKey, 1L),
            )
            insertIdentityAndConversation("inactive-identity", isActive = false)
            insertMessage(PythonLxmfFixture.wire, identityHash = "inactive-identity")
            PendingSignatureVerification(database).startReconciliation(scope)
            awaitStatus(SignatureStatus.VERIFIED, "inactive-identity")
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `one persistent miss never walks peers and a lone replacement still resolves after restart`() =
        runTest {
            insertMessage(PythonLxmfFixture.wire)
            database.peerIdentityDao().insertPeerIdentities(
                List(1000) { PeerIdentityEntity("other-$it", ByteArray(64), it.toLong()) },
            )
            database.close()
            val queries = WorkerQueryCounts()
            database = openInlineDatabase(queries)
            val job = PendingSignatureVerification(database).startReconciliation(this)
            try {
                advanceUntilIdle()
                assertTrue(queries.senderLookups.get() > 0)
                val start = queries.senderLookups.get()
                repeat(100) { index ->
                    if (index % 2 == 0) {
                        database.peerIdentityDao().insertPeerIdentity(
                            PeerIdentityEntity("other-$index", ByteArray(64) { index.toByte() }, 3L),
                        )
                    } else {
                        database.announceDao().upsertAnnounce(
                            announce().copy(destinationHash = "unrelated-$index", publicKey = ByteArray(64)),
                        )
                    }
                    advanceUntilIdle()
                }
                assertEquals(100, queries.senderLookups.get() - start)
                assertEquals(0, queries.snapshot().peerScans)
                assertEquals(0, queries.snapshot().pendingSenderMatches)
                assertEquals(0, queries.snapshot().pendingMessagePages)
                assertEquals(SignatureStatus.SOURCE_UNKNOWN, message().signatureStatus)
                assertTrue(database.messageDao().readSignatureEvidence(PythonLxmfFixture.messageHash, LOCAL_IDENTITY) != null)
                database.peerIdentityDao().updatePeerIdentity(
                    PeerIdentityEntity("other-0", PythonLxmfFixture.publicKey, 4L),
                )
                advanceUntilIdle()
                assertEquals(SignatureStatus.VERIFIED, message().signatureStatus)
                assertTrue(queries.snapshot().pendingMessagePages > 0)
                assertEquals(0, queries.snapshot().peerScans)
            } finally {
                job.cancelAndJoin()
            }
        }

    @Test
    fun `many pending senders cost one indexed lookup per page and misses cannot block a match`() =
        runBlocking {
            database.close()
            val queries = WorkerQueryCounts()
            database = openInlineDatabase(queries)
            val senders = (1..100).map { forgedSender(it, "pending") }
            database.withTransaction {
                for (sender in senders) {
                    database.conversationDao().insertConversation(
                        ConversationEntity(sender.sender, LOCAL_IDENTITY, "Peer", lastMessage = "preview", lastMessageTimestamp = 1L),
                    )
                    database.messageDao().insertMessageWithSignatureEvidence(sender.message, sender.evidence)
                }
                repeat(100) {
                    database.messageDao().insertMessageWithSignatureEvidence(
                        senders.first().message.copy(id = "extra-$it"),
                        byteArrayOf(1),
                    )
                }
            }
            val worker = PendingSignatureVerification(database)
            worker.reconcile()
            assertEquals(4, queries.senderLookups.get())
            assertEquals(0, queries.snapshot().pendingMessagePages)
            assertEquals(0, queries.snapshot().peerScans)

            // One key matches unusable evidence, another has a terminal result.
            val stuck = senders.first()
            val match = senders.last()
            database.messageDao().insertMessageWithSignatureEvidence(stuck.message, byteArrayOf(1))
            database.peerIdentityDao().insertPeerIdentities(
                listOf(
                    PeerIdentityEntity("alias-1", stuck.publicKey, 1L),
                    PeerIdentityEntity("alias-2", match.publicKey, 2L),
                ),
            )
            worker.reconcile()
            assertEquals(SignatureStatus.SOURCE_UNKNOWN, stuck.status())
            assertEquals(SignatureStatus.INVALID, match.status())
            assertEquals(SignatureStatus.SOURCE_UNKNOWN, senders[1].status())
            assertEquals(0, queries.snapshot().peerScans)
        }

    @Test
    fun `failed import page rolls back the earlier sender entries`() =
        runBlocking {
            val db = database.openHelper.writableDatabase
            db.execSQL(
                """
                CREATE TRIGGER fail_last_peer BEFORE INSERT ON peer_identities
                WHEN NEW.peerHash = 'alias-512'
                BEGIN SELECT RAISE(ABORT, 'fixture abort'); END
                """.trimIndent(),
            )
            val peers = database.peerIdentityDao()
            val rows = List(513) { PeerIdentityEntity("alias-$it", PythonLxmfFixture.publicKey, it.toLong()) }
            val failure = runCatching { peers.insertPeerIdentities(rows) }.exceptionOrNull()
            assertTrue(failure.toString(), failure?.message?.contains("fixture abort") == true)
            assertNull(peers.getPeerIdentity("alias-0"))
            assertTrue(peers.findSenderKeys(listOf(PythonLxmfFixture.source)).isEmpty())
        }

    @Test
    fun `indexed keys agree with independent verifier and follow replacements through aliases`() =
        runBlocking {
            val peers = database.peerIdentityDao()
            val random = java.util.Random(42L)
            val rows = List(100) { PeerIdentityEntity("alias-$it", ByteArray(64).also(random::nextBytes), 1L) }
            peers.insertPeerIdentities(rows)
            for (row in rows) {
                val sender = requireNotNull(LxmfSignatureVerifier.senderHash(row.publicKey))
                assertTrue(row.publicKey.contentEquals(peers.findSenderKeys(listOf(sender)).single().publicKey))
            }
            val original = requireNotNull(peers.getPeerIdentity("alias-0"))
            val sender = requireNotNull(original.lxmfSenderHash)
            peers.insertPeerIdentity(original.copy(peerHash = "alias"))
            assertEquals(1, peers.findSenderKeys(listOf(sender)).size)
            peers.updatePeerIdentity(original.copy(publicKey = byteArrayOf(1)))
            assertNull(peers.getPeerIdentity("alias-0")?.lxmfSenderHash)
            peers.insertPeerIdentity(original.copy(peerHash = "alias", publicKey = PythonLxmfFixture.publicKey))
            assertTrue(peers.findSenderKeys(listOf(sender)).isEmpty())
            assertEquals(PythonLxmfFixture.source, peers.getPeerIdentity("alias")?.lxmfSenderHash)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `late peer-only key replacement resolves retained evidence without another message or announce`() =
        runTest {
            // Inline Room executors let the test scheduler drain the initial
            // reconciliation before the only subsequent write: a peer-key replacement.
            database.close()
            database =
                Room.databaseBuilder(context, ColumbaDatabase::class.java, DATABASE_NAME)
                    .allowMainThreadQueries()
                    .setQueryExecutor { it.run() }
                    .setTransactionExecutor { it.run() }
                    .build()
            insertMessage(PythonLxmfFixture.wire)
            insertIdentityAndConversation("inactive-identity", isActive = false)
            insertMessage(PythonLxmfFixture.forgedWire, "inactive-identity")
            val peers = database.peerIdentityDao()
            peers.insertPeerIdentity(PeerIdentityEntity("other-aspect-key", ByteArray(64), 1L))
            val job = PendingSignatureVerification(database).startReconciliation(this)
            try {
                advanceUntilIdle()
                assertEquals(SignatureStatus.SOURCE_UNKNOWN, message().signatureStatus)
                assertEquals(
                    SignatureStatus.SOURCE_UNKNOWN,
                    database.messageDao().getMessageById(PythonLxmfFixture.messageHash, "inactive-identity")?.signatureStatus,
                )
                // The peer count stays one. Neither messages nor announces change.
                peers.insertPeerIdentity(PeerIdentityEntity("other-aspect-key", PythonLxmfFixture.publicKey, 2L))
                advanceUntilIdle()
                assertEquals(SignatureStatus.VERIFIED, message().signatureStatus)
                assertEquals(
                    SignatureStatus.INVALID,
                    database.messageDao().getMessageById(PythonLxmfFixture.messageHash, "inactive-identity")?.signatureStatus,
                )
                assertNull(database.messageDao().readSignatureEvidence(PythonLxmfFixture.messageHash, LOCAL_IDENTITY))
                assertNull(database.messageDao().readSignatureEvidence(PythonLxmfFixture.messageHash, "inactive-identity"))
            } finally {
                job.cancelAndJoin()
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `peer-key resolution preserves notification ownership when verified recipient was claimed`() =
        runTest {
            verifyPeerKeyResolutionPreservesNotificationOwnership(LOCAL_IDENTITY)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `peer-key resolution preserves notification ownership when invalid recipient was claimed`() =
        runTest {
            verifyPeerKeyResolutionPreservesNotificationOwnership("inactive-identity")
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `key between held first pass and watcher registration resolves via initial observation`() =
        runTest {
            database.close()
            database = openInlineDatabase(null)
            insertMessage(PythonLxmfFixture.wire)
            val registrationStarted = CompletableDeferred<Unit>()
            val registrationGate = CompletableDeferred<Unit>()
            val finishedPasses = AtomicInteger()
            val verification =
                PendingSignatureVerification(
                    database,
                    instrumentation =
                        object : PendingSignatureVerification.WorkerInstrumentation {
                            override suspend fun beforeKeySubscription() {
                                registrationStarted.complete(Unit)
                                registrationGate.await()
                            }

                            override fun afterReconcile() {
                                finishedPasses.incrementAndGet()
                            }
                        },
                )
            val job = verification.startReconciliation(this)
            try {
                advanceUntilIdle()
                assertTrue(
                    "key subscription must be blocked before collecting the production flow",
                    registrationStarted.isCompleted,
                )
                assertFalse("key subscription must remain blocked on the gate", registrationGate.isCompleted)
                assertEquals("initial retained evidence resolves one pass", 1, finishedPasses.get())
                assertEquals(SignatureStatus.SOURCE_UNKNOWN, message().signatureStatus)
                assertByteContent(
                    PythonLxmfFixture.wire,
                    database.messageDao().readSignatureEvidence(PythonLxmfFixture.messageHash, LOCAL_IDENTITY),
                )
                // The key is written while the watcher is still unregistered; only
                // the post-registration initial observation can see it.
                insertAnnounce()
                advanceUntilIdle()
                assertTrue(
                    "key subscription must be blocked before collecting the production flow",
                    registrationStarted.isCompleted,
                )
                assertFalse("key subscription must remain blocked on the gate", registrationGate.isCompleted)
                assertEquals("announce write must not reach an unregistered watcher", 1, finishedPasses.get())
                assertEquals(SignatureStatus.SOURCE_UNKNOWN, message().signatureStatus)
                assertByteContent(
                    PythonLxmfFixture.wire,
                    database.messageDao().readSignatureEvidence(PythonLxmfFixture.messageHash, LOCAL_IDENTITY),
                )
                registrationGate.complete(Unit)
                advanceUntilIdle()
                assertEquals(
                    "post-registration initial observation adds one pass",
                    2,
                    finishedPasses.get(),
                )
                val resolved = message()
                assertEquals(SignatureStatus.VERIFIED, resolved.signatureStatus)
                assertEquals(PythonLxmfFixture.messageHash, resolved.id)
                assertEquals(LOCAL_IDENTITY, resolved.identityHash)
                assertNull(database.messageDao().readSignatureEvidence(PythonLxmfFixture.messageHash, LOCAL_IDENTITY))
            } finally {
                registrationGate.complete(Unit)
                job.cancelAndJoin()
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `evidence arriving separately resolves once the pending observer sees it`() =
        runTest {
            database.close()
            database = openInlineDatabase(null)
            insertAnnounce()
            val messages = database.messageDao()
            messages.insertMessage(
                MessageEntity(
                    id = PythonLxmfFixture.messageHash,
                    conversationHash = PythonLxmfFixture.source,
                    identityHash = LOCAL_IDENTITY,
                    content = "sanitized display text is not signed evidence",
                    timestamp = 1L,
                    isFromMe = false,
                    signatureStatus = SignatureStatus.SOURCE_UNKNOWN,
                ),
            )
            val conversationBefore =
                database.conversationDao().getConversation(PythonLxmfFixture.source, LOCAL_IDENTITY)
            val passStarts = AtomicInteger()
            val verification =
                PendingSignatureVerification(
                    database,
                    instrumentation =
                        object : PendingSignatureVerification.WorkerInstrumentation {
                            override suspend fun beforeReconcile() {
                                passStarts.incrementAndGet()
                            }
                        },
                )
            val job = verification.startReconciliation(this)
            try {
                advanceUntilIdle()
                assertEquals("message without evidence is not pending", 0, passStarts.get())
                assertEquals(SignatureStatus.SOURCE_UNKNOWN, message().signatureStatus)
                messages.insertSignatureEvidenceChunk(
                    SignatureEvidenceChunkEntity(
                        PythonLxmfFixture.messageHash,
                        LOCAL_IDENTITY,
                        0,
                        PythonLxmfFixture.wire,
                    ),
                )
                advanceUntilIdle()
                assertTrue(passStarts.get() > 0)
                val resolved = message()
                assertEquals(SignatureStatus.VERIFIED, resolved.signatureStatus)
                assertEquals("sanitized display text is not signed evidence", resolved.content)
                assertNull(messages.readSignatureEvidence(resolved.id, resolved.identityHash))
                assertEquals(
                    conversationBefore,
                    database.conversationDao().getConversation(PythonLxmfFixture.source, LOCAL_IDENTITY),
                )
            } finally {
                job.cancelAndJoin()
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `transaction replacing pending sender A with B keeps count one and resolves B`() =
        runTest {
            database.close()
            database = openInlineDatabase(null)
            insertMessage(PythonLxmfFixture.wire)
            val senderB = forgedSender(seed = 0x25, content = "sender B display text")
            database.conversationDao().insertConversation(
                ConversationEntity(
                    senderB.sender,
                    LOCAL_IDENTITY,
                    "Bob",
                    lastMessage = "preview",
                    lastMessageTimestamp = 2L,
                    unreadCount = 3,
                ),
            )
            val conversationB =
                database.conversationDao().getConversation(senderB.sender, LOCAL_IDENTITY)
            val conversationA =
                database.conversationDao().getConversation(PythonLxmfFixture.source, LOCAL_IDENTITY)
            database.announceDao().upsertAnnounce(
                AnnounceEntity(
                    senderB.sender,
                    "Bob",
                    senderB.publicKey,
                    null,
                    1,
                    1L,
                    "PEER",
                    null,
                    aspect = "lxmf.delivery",
                ),
            )
            val verification = PendingSignatureVerification(database)
            val job = verification.startReconciliation(this)
            try {
                advanceUntilIdle()
                assertEquals(1, database.messageDao().observePendingSignatureCount().first())
                assertEquals(SignatureStatus.SOURCE_UNKNOWN, message().signatureStatus)
                database.withTransaction {
                    assertEquals(
                        1,
                        database.messageDao().applyPendingSignatureResolution(
                            PythonLxmfFixture.messageHash,
                            LOCAL_IDENTITY,
                            SignatureStatus.VERIFIED,
                        ),
                    )
                    database.messageDao().deleteSignatureEvidence(
                        PythonLxmfFixture.messageHash,
                        LOCAL_IDENTITY,
                    )
                    database.messageDao().insertMessage(senderB.message)
                    database.messageDao().insertSignatureEvidenceChunk(
                        SignatureEvidenceChunkEntity(
                            senderB.message.id,
                            LOCAL_IDENTITY,
                            0,
                            senderB.evidence,
                        ),
                    )
                }
                assertEquals("pending count stays one across the transaction", 1, database.messageDao().observePendingSignatureCount().first())
                advanceUntilIdle()
                assertEquals(SignatureStatus.VERIFIED, message().signatureStatus)
                assertEquals(SignatureStatus.INVALID, senderB.status())
                assertNull(database.messageDao().readSignatureEvidence(PythonLxmfFixture.messageHash, LOCAL_IDENTITY))
                assertNull(database.messageDao().readSignatureEvidence(senderB.message.id, LOCAL_IDENTITY))
                assertEquals(conversationA, database.conversationDao().getConversation(PythonLxmfFixture.source, LOCAL_IDENTITY))
                assertEquals(conversationB, database.conversationDao().getConversation(senderB.sender, LOCAL_IDENTITY))
            } finally {
                job.cancelAndJoin()
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `held pass queues multiple invalidations and resolves serially after release`() =
        runTest {
            database.close()
            database = openInlineDatabase(null)
            insertMessage(PythonLxmfFixture.wire)
            val passStarts = AtomicInteger()
            val activePasses = AtomicInteger()
            val maxActivePasses = AtomicInteger()
            val finishedPasses = AtomicInteger()
            val heldStarted = CompletableDeferred<Unit>()
            val heldGate = CompletableDeferred<Unit>()
            val verification =
                PendingSignatureVerification(
                    database,
                    instrumentation =
                        object : PendingSignatureVerification.WorkerInstrumentation {
                            override suspend fun beforeReconcile() {
                                passStarts.incrementAndGet()
                                val active = activePasses.incrementAndGet()
                                maxActivePasses.set(maxOf(maxActivePasses.get(), active))
                            }

                            override suspend fun afterDirectSenderScan() {
                                if (heldStarted.isCompleted) return
                                heldStarted.complete(Unit)
                                heldGate.await()
                            }

                            override fun afterReconcile() {
                                activePasses.decrementAndGet()
                                finishedPasses.incrementAndGet()
                            }
                        },
                )
            val job = verification.startReconciliation(this)
            try {
                advanceUntilIdle()
                assertTrue(heldStarted.isCompleted)
                assertEquals(1, passStarts.get())
                assertEquals(1, activePasses.get())
                assertEquals(1, maxActivePasses.get())
                assertEquals(SignatureStatus.SOURCE_UNKNOWN, message().signatureStatus)

                val peers = database.peerIdentityDao()
                database.announceDao().upsertAnnounce(
                    announce().copy(
                        destinationHash = "unrelated-announce-peer",
                        peerName = "Unrelated",
                        publicKey = ByteArray(64) { (it + 3).toByte() },
                    ),
                )
                peers.insertPeerIdentity(PeerIdentityEntity("peer-key", ByteArray(64) { (it + 11).toByte() }, 1L))
                peers.updatePeerIdentity(PeerIdentityEntity("peer-key", ByteArray(64) { (it + 13).toByte() }, 2L))
                insertAnnounce()
                advanceUntilIdle()

                assertEquals("no second pass while the first is held", 1, passStarts.get())
                assertEquals(1, activePasses.get())
                assertEquals(1, maxActivePasses.get())
                assertEquals(SignatureStatus.SOURCE_UNKNOWN, message().signatureStatus)

                heldGate.complete(Unit)
                advanceUntilIdle()
                assertEquals("queued invalidation runs exactly one follow-up pass", 2, passStarts.get())
                assertEquals("passes execute serially", 1, maxActivePasses.get())
                assertEquals(0, activePasses.get())
                assertEquals(2, finishedPasses.get())
                assertEquals(SignatureStatus.VERIFIED, message().signatureStatus)
                assertNull(database.messageDao().readSignatureEvidence(PythonLxmfFixture.messageHash, LOCAL_IDENTITY))
            } finally {
                heldGate.complete(Unit)
                job.cancelAndJoin()
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `pending zero pending restarts one watcher and cancellation stops observers`() =
        runTest {
            database.close()
            database = openInlineDatabase(null)
            val watcherStarts = AtomicInteger()
            val activeWatchers = AtomicInteger()
            val passStarts = AtomicInteger()
            val verification =
                PendingSignatureVerification(
                    database,
                    keyObservation = trackingKeyObservation(database, watcherStarts, activeWatchers),
                    instrumentation =
                        object : PendingSignatureVerification.WorkerInstrumentation {
                            override suspend fun beforeReconcile() {
                                passStarts.incrementAndGet()
                            }
                        },
                )
            val job = verification.startReconciliation(this)
            try {
                advanceUntilIdle()
                assertEquals(0, watcherStarts.get())
                assertEquals(0, activeWatchers.get())

                insertAnnounce()
                insertMessage(PythonLxmfFixture.wire)
                advanceUntilIdle()
                assertEquals(1, watcherStarts.get())
                assertEquals(0, activeWatchers.get())
                assertEquals(SignatureStatus.VERIFIED, message().signatureStatus)

                database.messageDao().insertMessageWithSignatureEvidence(
                    MessageEntity(
                        id = PythonLxmfFixture.messageHash,
                        conversationHash = PythonLxmfFixture.source,
                        identityHash = LOCAL_IDENTITY,
                        content = "again",
                        timestamp = 2L,
                        isFromMe = false,
                        signatureStatus = SignatureStatus.SOURCE_UNKNOWN,
                    ),
                    PythonLxmfFixture.wire,
                )
                advanceUntilIdle()
                assertEquals("pending to zero to pending starts one new watcher", 2, watcherStarts.get())
                assertEquals(0, activeWatchers.get())
                assertEquals(SignatureStatus.VERIFIED, message().signatureStatus)

                val unresolved = forgedSender(seed = 0x55, content = "unresolved B")
                database.conversationDao().insertConversation(
                    ConversationEntity(unresolved.sender, LOCAL_IDENTITY, "Other", lastMessage = "preview", lastMessageTimestamp = 3L),
                )
                database.messageDao().insertMessageWithSignatureEvidence(unresolved.message, unresolved.evidence)
                advanceUntilIdle()
                assertEquals(3, watcherStarts.get())
                assertEquals(1, activeWatchers.get())
                assertEquals(SignatureStatus.SOURCE_UNKNOWN, unresolved.status())

                job.cancelAndJoin()
                assertEquals(0, activeWatchers.get())
                val passesAtCancel = passStarts.get()
                database.announceDao().upsertAnnounce(
                    AnnounceEntity(
                        unresolved.sender,
                        "Other",
                        unresolved.publicKey,
                        null,
                        1,
                        1L,
                        "PEER",
                        null,
                        aspect = "lxmf.delivery",
                    ),
                )
                advanceUntilIdle()
                assertEquals("no watcher starts after cancellation", 3, watcherStarts.get())
                assertEquals(0, activeWatchers.get())
                assertEquals("no passes after cancellation", passesAtCancel, passStarts.get())
                assertEquals(SignatureStatus.SOURCE_UNKNOWN, unresolved.status())
            } finally {
                job.cancelAndJoin()
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `transient key observer failure retries with backoff and still resolves`() =
        runTest {
            database.close()
            database = openInlineDatabase(null)
            insertMessage(PythonLxmfFixture.wire)
            val attempts = AtomicInteger()
            val attemptTimes = mutableListOf<Long>()
            val verification =
                PendingSignatureVerification(
                    database,
                    keyObservation = {
                        val attempt = attempts.incrementAndGet()
                        attemptTimes += testScheduler.currentTime
                        check(attempt != 1) { "transient observer failure" }
                        database.invalidationTracker.createFlow(
                            "announces",
                            "peer_identities",
                            emitInitialState = true,
                        )
                    },
                )
            val job = verification.startReconciliation(this)
            try {
                runCurrent()
                assertEquals("first observer attempt failed", 1, attempts.get())
                assertEquals(SignatureStatus.SOURCE_UNKNOWN, message().signatureStatus)
                insertAnnounce()
                runCurrent()
                assertEquals("failed observer is not retried tightly", 1, attempts.get())
                assertEquals(SignatureStatus.SOURCE_UNKNOWN, message().signatureStatus)
                advanceUntilIdle()
                assertEquals(2, attempts.get())
                assertTrue(
                    "retry waits for backoff instead of spinning",
                    attemptTimes[1] - attemptTimes[0] >= 100L,
                )
                assertEquals(SignatureStatus.VERIFIED, message().signatureStatus)
                assertNull(database.messageDao().readSignatureEvidence(PythonLxmfFixture.messageHash, LOCAL_IDENTITY))
            } finally {
                job.cancelAndJoin()
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `transient pending observer failure retries and reconciles evidence arriving during backoff`() =
        runTest {
            database.close()
            database = openInlineDatabase(null)
            val attempts = AtomicInteger()
            val attemptTimes = mutableListOf<Long>()
            val watcherStarts = AtomicInteger()
            val activeWatchers = AtomicInteger()
            val verification =
                PendingSignatureVerification(
                    database,
                    pendingObservation = {
                        val attempt = attempts.incrementAndGet()
                        attemptTimes += testScheduler.currentTime
                        check(attempt != 1) { "transient pending observer failure" }
                        database.messageDao().observePendingSignatureCount()
                    },
                    keyObservation = trackingKeyObservation(database, watcherStarts, activeWatchers),
                )
            val job = verification.startReconciliation(this)
            try {
                runCurrent()
                assertEquals("first pending observer attempt failed", 1, attempts.get())
                assertEquals(0, watcherStarts.get())

                insertAnnounce()
                insertMessage(PythonLxmfFixture.wire)
                runCurrent()
                assertEquals("failed pending observer is not retried tightly", 1, attempts.get())
                assertEquals("evidence arrives while the pending observer is backing off", SignatureStatus.SOURCE_UNKNOWN, message().signatureStatus)
                assertEquals("no watcher starts before pending observation recovers", 0, watcherStarts.get())

                advanceUntilIdle()
                assertEquals(2, attempts.get())
                assertTrue(
                    "retry waits for backoff instead of spinning",
                    attemptTimes[1] - attemptTimes[0] >= 100L,
                )
                assertEquals("fresh pending subscription starts one watcher", 1, watcherStarts.get())
                assertEquals(0, activeWatchers.get())
                assertEquals(SignatureStatus.VERIFIED, message().signatureStatus)
                assertNull(database.messageDao().readSignatureEvidence(PythonLxmfFixture.messageHash, LOCAL_IDENTITY))
            } finally {
                job.cancelAndJoin()
            }
        }

    @Test
    fun `foreign aspect keys resolve multiple sender batches across identities after reload`() =
        runBlocking {
            insertIdentityAndConversation("inactive-identity", isActive = false)
            insertMessage(PythonLxmfFixture.wire)
            insertMessage(PythonLxmfFixture.forgedWire, "inactive-identity")
            // Distractors fill multiple key pages, all with the same timestamp.
            // A malformed key and stale direct lookups must not hide a later match.
            database.peerIdentityDao().insertPeerIdentities(
                (0 until 65).map { index ->
                    PeerIdentityEntity("a-${index.toString().padStart(3, '0')}", ByteArray(64), 1L)
                } +
                    listOf(
                        PeerIdentityEntity("b-malformed", byteArrayOf(1), 1L),
                        PeerIdentityEntity(PythonLxmfFixture.source, ByteArray(64), 1L),
                        PeerIdentityEntity("z-foreign-aspect", PythonLxmfFixture.publicKey, 1L),
                    ),
            )
            database.announceDao().upsertAnnounce(announce().copy(publicKey = ByteArray(64)))
            // Each packet claims a different source, but retains the original
            // signature. Matching its persisted key must therefore yield INVALID,
            // not SOURCE_UNKNOWN. More than 32 sources also crosses sender pages.
            val forgedMessages =
                (1..35).map { index ->
                    val publicKey = PythonLxmfFixture.publicKey.copyOf()
                    publicKey[0] = (publicKey[0].toInt() xor index).toByte()
                    val sender = requireNotNull(LxmfSignatureVerifier.senderHash(publicKey))
                    val evidence = PythonLxmfFixture.wire.copyOf()
                    sender.hexToByteArray().copyInto(evidence, destinationOffset = 16)
                    val digest = MessageDigest.getInstance("SHA-256")
                    digest.update(evidence, 0, 32)
                    digest.update(evidence, 96, evidence.size - 96)
                    val messageId = digest.digest().toHexString()
                    val identityHash = if (index % 2 == 0) LOCAL_IDENTITY else "inactive-identity"
                    database.conversationDao().insertConversation(
                        ConversationEntity(sender, identityHash, "Other aspect", lastMessage = "preview", lastMessageTimestamp = 1L),
                    )
                    database.peerIdentityDao().insertPeerIdentity(
                        PeerIdentityEntity("z-other-aspect-${index.toString().padStart(3, '0')}", publicKey, 1L),
                    )
                    database.messageDao().insertMessageWithSignatureEvidence(
                        MessageEntity(
                            id = messageId,
                            conversationHash = sender,
                            identityHash = identityHash,
                            content = "display text is not evidence",
                            timestamp = 1L,
                            isFromMe = false,
                            signatureStatus = SignatureStatus.SOURCE_UNKNOWN,
                        ),
                        evidence,
                    )
                    messageId to identityHash
                }
            database.close()
            database = openDatabase()
            PendingSignatureVerification(database).reconcile()
            assertEquals(SignatureStatus.VERIFIED, message().signatureStatus)
            assertEquals(
                SignatureStatus.INVALID,
                database.messageDao().getMessageById(PythonLxmfFixture.messageHash, "inactive-identity")?.signatureStatus,
            )
            assertNull(database.messageDao().readSignatureEvidence(PythonLxmfFixture.messageHash, LOCAL_IDENTITY))
            assertNull(database.messageDao().readSignatureEvidence(PythonLxmfFixture.messageHash, "inactive-identity"))
            for ((messageId, identityHash) in forgedMessages) {
                assertEquals(SignatureStatus.INVALID, database.messageDao().getMessageById(messageId, identityHash)?.signatureStatus)
                assertNull(database.messageDao().readSignatureEvidence(messageId, identityHash))
            }
            assertEquals(emptyList<String>(), database.messageDao().getPendingSignatureSenders("", 32))
        }

    @Test
    fun `peer key cursor is deterministic despite tied or changing timestamps and earlier deletion`() =
        runBlocking {
            val peers = database.peerIdentityDao()
            peers.insertPeerIdentities(
                listOf("d", "b", "a", "c").map { PeerIdentityEntity(it, PythonLxmfFixture.publicKey, 1L) },
            )
            val firstPage = peers.getPeerIdentitiesAfter("", 2)
            assertEquals(listOf("a", "b"), firstPage.map { it.peerHash })
            peers.updatePeerIdentity(requireNotNull(peers.getPeerIdentity("a")).copy(lastSeenTimestamp = 100L))
            peers.updatePeerIdentity(requireNotNull(peers.getPeerIdentity("d")).copy(lastSeenTimestamp = 200L))
            peers.deletePeerIdentity("a")
            val secondPage = peers.getPeerIdentitiesAfter(firstPage.last().peerHash, 2)
            assertEquals(listOf("c", "d"), secondPage.map { it.peerHash })
            assertEquals(emptyList<PeerIdentityEntity>(), peers.getPeerIdentitiesAfter(secondPage.last().peerHash, 2))
        }

    @Test
    fun `unrelated announce does not promote unknown sender or alter legacy unverified rows`() =
        runBlocking {
            insertMessage(PythonLxmfFixture.wire)
            database.messageDao().insertMessage(message().copy(id = "old-message", signatureStatus = SignatureStatus.UNVERIFIED))
            database.announceDao().upsertAnnounce(announce().copy(publicKey = ByteArray(64)))
            PendingSignatureVerification(database).reconcile()
            assertEquals(SignatureStatus.SOURCE_UNKNOWN, message().signatureStatus)
            assertEquals(SignatureStatus.UNVERIFIED, database.messageDao().getMessageById("old-message", LOCAL_IDENTITY)?.signatureStatus)
        }

    @Test
    fun `candidate key lookup includes only inbound unknown senders with retained evidence across identities`() =
        runBlocking {
            insertMessage(PythonLxmfFixture.wire)
            insertIdentityAndConversation("inactive-identity", isActive = false)
            insertMessage(PythonLxmfFixture.wire, "inactive-identity")
            val original = message()
            val ignoredSenders = listOf("outgoing", "legacy", "no-evidence")
            for (sender in ignoredSenders) {
                database.conversationDao().insertConversation(
                    ConversationEntity(sender, LOCAL_IDENTITY, sender, lastMessage = "ignored", lastMessageTimestamp = 1L),
                )
                val ignored =
                    original.copy(
                        id = sender,
                        conversationHash = sender,
                        isFromMe = sender == "outgoing",
                        signatureStatus = if (sender == "legacy") SignatureStatus.UNVERIFIED else SignatureStatus.SOURCE_UNKNOWN,
                    )
                if (sender == "no-evidence") {
                    database.messageDao().insertMessage(ignored)
                } else {
                    database.messageDao().insertMessageWithSignatureEvidence(ignored, PythonLxmfFixture.wire)
                }
            }
            assertEquals(
                listOf(PythonLxmfFixture.source),
                database.messageDao().getPendingSignatureSendersMatching(
                    ignoredSenders + listOf(PythonLxmfFixture.source, "absent"),
                ),
            )
            assertEquals(
                emptyList<String>(),
                database.messageDao().getPendingSignatureSendersMatching(ignoredSenders),
            )
        }

    private fun openDatabase(): ColumbaDatabase =
        Room
            .databaseBuilder(context, ColumbaDatabase::class.java, DATABASE_NAME)
            .allowMainThreadQueries()
            .build()

    private data class ForgedSender(
        val sender: String,
        val publicKey: ByteArray,
        val message: MessageEntity,
        val evidence: ByteArray,
    )

    private fun openInlineDatabase(queries: WorkerQueryCounts?): ColumbaDatabase {
        val builder =
            Room
                .databaseBuilder(context, ColumbaDatabase::class.java, DATABASE_NAME)
                .allowMainThreadQueries()
                .setQueryExecutor { it.run() }
                .setTransactionExecutor { it.run() }
        if (queries != null) {
            builder.setQueryCallback(
                { sql, _ -> queries.record(sql) },
                Executor { it.run() },
            )
        }
        return builder.build()
    }

    private class WorkerQueryCounts {
        private val announceCounts = AtomicInteger()
        private val peerCounts = AtomicInteger()
        private val pendingSenderPasses = AtomicInteger()
        private val pendingSenderMatches = AtomicInteger()
        private val pendingMessagePages = AtomicInteger()
        val senderLookups = AtomicInteger()
        private val peerScans = AtomicInteger()
        private val pendingCountReads = AtomicInteger()

        fun record(rawSql: String) {
            val sql = rawSql.lowercase().replace(Regex("\\s+"), " ")
            if (sql.contains("count(*) from announces")) announceCounts.incrementAndGet()
            if (sql.contains("count(*) from peer_identities")) peerCounts.incrementAndGet()
            if (sql.contains("count(*) from messages") && sql.contains("message_signature_evidence")) {
                pendingCountReads.incrementAndGet()
            }
            if (sql.contains("select distinct conversationhash from messages")) {
                if (sql.contains("conversationhash >")) pendingSenderPasses.incrementAndGet()
                if (sql.contains("conversationhash in")) pendingSenderMatches.incrementAndGet()
            }
            if (sql.contains("select id, identityhash from messages")) pendingMessagePages.incrementAndGet()
            if (sql.contains("where lxmfsenderhash in")) senderLookups.incrementAndGet()
            if (sql.contains("from peer_identities") && !sql.contains("where peerhash =") &&
                !sql.contains("where lxmfsenderhash in")
            ) peerScans.incrementAndGet()
        }

        fun snapshot(): QuerySnapshot =
            QuerySnapshot(
                announceCounts.get(),
                peerCounts.get(),
                pendingSenderPasses.get(),
                pendingSenderMatches.get(),
                pendingMessagePages.get(),
                peerScans.get(),
                pendingCountReads.get(),
            )

        private fun snapshotCounts(): QuerySnapshot =
            QuerySnapshot(
                announceCounts.get(),
                peerCounts.get(),
                pendingSenderPasses.get(),
                pendingSenderMatches.get(),
                pendingMessagePages.get(),
                peerScans.get(),
                pendingCountReads.get(),
            )

        fun deltaSince(baseline: QuerySnapshot): QuerySnapshot {
            val now = snapshotCounts()
            return QuerySnapshot(
                now.announceCounts - baseline.announceCounts,
                now.peerCounts - baseline.peerCounts,
                now.pendingSenderPasses - baseline.pendingSenderPasses,
                now.pendingSenderMatches - baseline.pendingSenderMatches,
                now.pendingMessagePages - baseline.pendingMessagePages,
                now.peerScans - baseline.peerScans,
                now.pendingCountReads - baseline.pendingCountReads,
            )
        }
    }

    private data class QuerySnapshot(
        val announceCounts: Int,
        val peerCounts: Int,
        val pendingSenderPasses: Int,
        val pendingSenderMatches: Int,
        val pendingMessagePages: Int,
        val peerScans: Int,
        val pendingCountReads: Int,
    )

    private suspend fun insertIdentityAndConversation(
        identityHash: String,
        isActive: Boolean = true,
    ) {
        database.localIdentityDao().insert(
            LocalIdentityEntity(
                identityHash,
                "Local",
                PythonLxmfFixture.destination,
                "unused",
                createdTimestamp = 1L,
                lastUsedTimestamp = 1L,
                isActive = isActive,
            ),
        )
        database.conversationDao().insertConversation(
            ConversationEntity(PythonLxmfFixture.source, identityHash, "Alice", lastMessage = "hello", lastMessageTimestamp = 1L),
        )
    }

    private fun forgedSender(
        seed: Int,
        content: String,
    ): ForgedSender {
        val publicKey = PythonLxmfFixture.publicKey.copyOf()
        publicKey[0] = (publicKey[0].toInt() xor seed).toByte()
        val sender = requireNotNull(LxmfSignatureVerifier.senderHash(publicKey))
        val payload = PythonLxmfFixture.wire.copyOfRange(96, PythonLxmfFixture.wire.size)
        val evidence = ByteArray(96 + payload.size)
        PythonLxmfFixture.destination.hexToByteArray().copyInto(evidence)
        sender.hexToByteArray().copyInto(evidence, destinationOffset = 16)
        PythonLxmfFixture.wire.copyOfRange(32, 96).copyInto(evidence, destinationOffset = 32)
        payload.copyInto(evidence, destinationOffset = 96)
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(evidence, 0, 32)
        digest.update(evidence, 96, evidence.size - 96)
        val messageId = digest.digest().toHexString()
        val message =
            MessageEntity(
                id = messageId,
                conversationHash = sender,
                identityHash = LOCAL_IDENTITY,
                content = content,
                timestamp = 2L,
                isFromMe = false,
                signatureStatus = SignatureStatus.SOURCE_UNKNOWN,
            )
        return ForgedSender(sender, publicKey, message, evidence)
    }

    private suspend fun insertMessage(
        evidence: ByteArray,
        identityHash: String = LOCAL_IDENTITY,
        notificationHandled: Boolean = true,
        threadId: ByteArray? = null,
    ) {
        database.messageDao().insertMessageWithSignatureEvidence(
            MessageEntity(
                id = PythonLxmfFixture.messageHash,
                conversationHash = PythonLxmfFixture.source,
                identityHash = identityHash,
                content = "sanitized display text is not signed evidence",
                timestamp = 1L,
                isFromMe = false,
                signatureStatus = SignatureStatus.SOURCE_UNKNOWN,
                notificationHandled = notificationHandled,
                threadId = threadId,
            ),
            evidence,
        )
    }

    /**
     * Shared-message-ID fixture: the genuine wire resolves VERIFIED for recipient A,
     * the forged wire resolves INVALID for recipient B, and neither resolution may
     * consume or re-arm either recipient's durable notification claim.
     */
    private suspend fun TestScope.verifyPeerKeyResolutionPreservesNotificationOwnership(
        claimedIdentity: String,
    ) {
        val fixture = claimSharedMessageFixture(openSharedMessageFixture(), claimedIdentity)
        val peers = database.peerIdentityDao()
        val job = PendingSignatureVerification(database).startReconciliation(this)
        try {
            advanceUntilIdle()
            assertInitialSharedMessageState(fixture)

            peers.insertPeerIdentity(
                PeerIdentityEntity("other-aspect-key", PythonLxmfFixture.publicKey.copyOf(), 2L),
            )
            advanceUntilIdle()
            assertResolvedSharedMessageState(fixture)

            peers.insertPeerIdentity(
                PeerIdentityEntity("other-aspect-key", PythonLxmfFixture.publicKey.copyOf(), 3L),
            )
            advanceUntilIdle()
            assertKeyRewriteSharedMessageState(fixture)
            assertNotificationClaims(fixture)
        } finally {
            job.cancelAndJoin()
        }
    }

    private data class SharedMessageFixture(
        val recipientA: String,
        val recipientB: String,
        val messageId: String,
    )

    private data class PeerResolutionFixture(
        val shared: SharedMessageFixture,
        val claimedIdentity: String,
        val unclaimedIdentity: String,
        val messagesBefore: Map<String, MessageEntity>,
        val flagsBefore: Map<String, Boolean>,
        val conversationsBefore: Map<String, ConversationEntity>,
    )

    private suspend fun openSharedMessageFixture(): SharedMessageFixture {
        val recipientA = LOCAL_IDENTITY
        val recipientB = "inactive-identity"
        val messageId = PythonLxmfFixture.messageHash

        database.close()
        context.deleteDatabase(DATABASE_NAME)
        database = openInlineDatabase(null)
        insertIdentityAndConversation(recipientA)
        insertIdentityAndConversation(recipientB, isActive = false)
        database.conversationDao().insertConversation(
            ConversationEntity(
                peerHash = PythonLxmfFixture.source,
                identityHash = recipientA,
                peerName = "Alice A",
                peerPublicKey = PythonLxmfFixture.publicKey.copyOf(),
                lastMessage = "preview A",
                lastMessageTimestamp = 11L,
                unreadCount = 2,
                lastSeenTimestamp = 7L,
                lastMessageThreadId = byteArrayOf(0x0A, 0x0B),
            ),
        )
        database.conversationDao().insertConversation(
            ConversationEntity(
                peerHash = PythonLxmfFixture.source,
                identityHash = recipientB,
                peerName = "Bob B",
                peerPublicKey = PythonLxmfFixture.publicKey.copyOf(),
                lastMessage = "preview B",
                lastMessageTimestamp = 12L,
                unreadCount = 1,
                lastSeenTimestamp = 5L,
                lastMessageThreadId = byteArrayOf(0x0C),
            ),
        )
        insertMessage(
            PythonLxmfFixture.wire,
            recipientA,
            notificationHandled = false,
            threadId = byteArrayOf(0x0A, 0x0B),
        )
        insertMessage(
            PythonLxmfFixture.forgedWire,
            recipientB,
            notificationHandled = false,
            threadId = byteArrayOf(0x0C),
        )
        val messages = database.messageDao()
        val insertedA = requireNotNull(messages.getMessageById(messageId, recipientA))
        val insertedB = requireNotNull(messages.getMessageById(messageId, recipientB))
        assertEquals("recipient A must start explicitly unhandled", false, insertedA.notificationHandled)
        assertEquals("recipient B must start explicitly unhandled", false, insertedB.notificationHandled)
        database.peerIdentityDao().insertPeerIdentity(
            PeerIdentityEntity("other-aspect-key", ByteArray(64), 1L),
        )
        return SharedMessageFixture(recipientA, recipientB, messageId)
    }

    private suspend fun claimSharedMessageFixture(
        shared: SharedMessageFixture,
        claimedIdentity: String,
    ): PeerResolutionFixture {
        val messages = database.messageDao()
        val unclaimedIdentity =
            if (claimedIdentity == shared.recipientA) shared.recipientB else shared.recipientA
        assertEquals(
            "claiming one recipient must update exactly one shared-message row",
            1,
            messages.ackNotificationHandled(shared.messageId, claimedIdentity),
        )
        val messagesBefore = mapOf(
            shared.recipientA to requireNotNull(messages.getMessageById(shared.messageId, shared.recipientA)),
            shared.recipientB to requireNotNull(messages.getMessageById(shared.messageId, shared.recipientB)),
        )
        assertEquals(SignatureStatus.SOURCE_UNKNOWN, messagesBefore.getValue(shared.recipientA).signatureStatus)
        assertEquals(SignatureStatus.SOURCE_UNKNOWN, messagesBefore.getValue(shared.recipientB).signatureStatus)
        val flagsBefore = mapOf(
            shared.recipientA to messagesBefore.getValue(shared.recipientA).notificationHandled,
            shared.recipientB to messagesBefore.getValue(shared.recipientB).notificationHandled,
        )
        assertEquals("claimed recipient must be handled", true, flagsBefore.getValue(claimedIdentity))
        assertEquals("unclaimed recipient must stay pending", false, flagsBefore.getValue(unclaimedIdentity))
        val conversationsBefore = mapOf(
            shared.recipientA to requireNotNull(
                database.conversationDao().getConversation(PythonLxmfFixture.source, shared.recipientA),
            ),
            shared.recipientB to requireNotNull(
                database.conversationDao().getConversation(PythonLxmfFixture.source, shared.recipientB),
            ),
        )
        return PeerResolutionFixture(
            shared,
            claimedIdentity,
            unclaimedIdentity,
            messagesBefore,
            flagsBefore,
            conversationsBefore,
        )
    }

    private suspend fun assertInitialSharedMessageState(fixture: PeerResolutionFixture) {
        val messages = database.messageDao()
        val shared = fixture.shared
        assertEquals(
            SignatureStatus.SOURCE_UNKNOWN,
            messages.getMessageById(shared.messageId, shared.recipientA)?.signatureStatus,
        )
        assertEquals(
            SignatureStatus.SOURCE_UNKNOWN,
            messages.getMessageById(shared.messageId, shared.recipientB)?.signatureStatus,
        )
        assertEquals(
            "initial pass must not clear claimed notification ownership",
            fixture.flagsBefore,
            mapOf(
                shared.recipientA to requireNotNull(
                    messages.getMessageById(shared.messageId, shared.recipientA),
                ).notificationHandled,
                shared.recipientB to requireNotNull(
                    messages.getMessageById(shared.messageId, shared.recipientB),
                ).notificationHandled,
            ),
        )
    }

    private suspend fun assertResolvedSharedMessageState(fixture: PeerResolutionFixture) {
        val messages = database.messageDao()
        val shared = fixture.shared
        val resolvedA = requireNotNull(messages.getMessageById(shared.messageId, shared.recipientA))
        val resolvedB = requireNotNull(messages.getMessageById(shared.messageId, shared.recipientB))
        assertEquals(SignatureStatus.VERIFIED, resolvedA.signatureStatus)
        assertEquals(SignatureStatus.INVALID, resolvedB.signatureStatus)
        assertNull(messages.readSignatureEvidence(shared.messageId, shared.recipientA))
        assertNull(messages.readSignatureEvidence(shared.messageId, shared.recipientB))
        assertMessagePayloadUnchanged(fixture.messagesBefore.getValue(shared.recipientA), resolvedA)
        assertMessagePayloadUnchanged(fixture.messagesBefore.getValue(shared.recipientB), resolvedB)
        assertEquals(
            "recipient A notification ownership must survive resolution",
            fixture.flagsBefore.getValue(shared.recipientA),
            resolvedA.notificationHandled,
        )
        assertEquals(
            "recipient B notification ownership must survive resolution",
            fixture.flagsBefore.getValue(shared.recipientB),
            resolvedB.notificationHandled,
        )
        assertConversationUnchanged(
            fixture.conversationsBefore.getValue(shared.recipientA),
            requireNotNull(
                database.conversationDao().getConversation(PythonLxmfFixture.source, shared.recipientA),
            ),
        )
        assertConversationUnchanged(
            fixture.conversationsBefore.getValue(shared.recipientB),
            requireNotNull(
                database.conversationDao().getConversation(PythonLxmfFixture.source, shared.recipientB),
            ),
        )
    }

    private suspend fun assertKeyRewriteSharedMessageState(fixture: PeerResolutionFixture) {
        val messages = database.messageDao()
        val shared = fixture.shared
        val rewrittenA = requireNotNull(messages.getMessageById(shared.messageId, shared.recipientA))
        val rewrittenB = requireNotNull(messages.getMessageById(shared.messageId, shared.recipientB))
        assertEquals(
            "rewriting the key must not re-arm the claimed recipient",
            fixture.flagsBefore.getValue(shared.recipientA),
            rewrittenA.notificationHandled,
        )
        assertEquals(
            "rewriting the key must not consume the pending recipient",
            fixture.flagsBefore.getValue(shared.recipientB),
            rewrittenB.notificationHandled,
        )
        assertMessagePayloadUnchanged(fixture.messagesBefore.getValue(shared.recipientA), rewrittenA)
        assertMessagePayloadUnchanged(fixture.messagesBefore.getValue(shared.recipientB), rewrittenB)
        assertConversationUnchanged(
            fixture.conversationsBefore.getValue(shared.recipientA),
            requireNotNull(
                database.conversationDao().getConversation(PythonLxmfFixture.source, shared.recipientA),
            ),
        )
        assertConversationUnchanged(
            fixture.conversationsBefore.getValue(shared.recipientB),
            requireNotNull(
                database.conversationDao().getConversation(PythonLxmfFixture.source, shared.recipientB),
            ),
        )
    }

    private suspend fun assertNotificationClaims(fixture: PeerResolutionFixture) {
        val messages = database.messageDao()
        val messageId = fixture.shared.messageId
        assertEquals(
            "a previously claimed row cannot be claimed again",
            0,
            messages.ackNotificationHandled(messageId, fixture.claimedIdentity),
        )
        assertEquals(
            "an unclaimed row must still claim once",
            1,
            messages.ackNotificationHandled(messageId, fixture.unclaimedIdentity),
        )
        assertEquals(
            "another claim on the now-handled row must be a no-op",
            0,
            messages.ackNotificationHandled(messageId, fixture.unclaimedIdentity),
        )
    }

    private fun assertByteContent(
        expected: ByteArray,
        actual: ByteArray?,
    ) {
        assertTrue(
            "expected ${expected.size} bytes, got ${actual?.size ?: "null"}",
            actual != null && expected.contentEquals(actual),
        )
    }

    private fun assertNullableBytesEqual(
        expected: ByteArray?,
        actual: ByteArray?,
    ) {
        if (expected == null) {
            assertNull(actual)
        } else {
            assertByteContent(expected, actual)
        }
    }

    private fun assertMessagePayloadUnchanged(
        before: MessageEntity,
        after: MessageEntity,
    ) {
        assertEquals(before.id, after.id)
        assertEquals(before.conversationHash, after.conversationHash)
        assertEquals(before.identityHash, after.identityHash)
        assertEquals(before.content, after.content)
        assertEquals(before.timestamp, after.timestamp)
        assertEquals(before.isFromMe, after.isFromMe)
        assertEquals(before.status, after.status)
        assertEquals(before.isRead, after.isRead)
        assertEquals(before.fieldsJson, after.fieldsJson)
        assertEquals(before.reactionsJson, after.reactionsJson)
        assertEquals(before.deliveryMethod, after.deliveryMethod)
        assertEquals(before.errorMessage, after.errorMessage)
        assertEquals(before.replyToMessageId, after.replyToMessageId)
        assertEquals(before.receivedHopCount, after.receivedHopCount)
        assertEquals(before.receivedInterface, after.receivedInterface)
        assertEquals(before.receivedRssi, after.receivedRssi)
        assertEquals(before.receivedSnr, after.receivedSnr)
        assertEquals(before.receivedAt, after.receivedAt)
        assertEquals(before.sentInterface, after.sentInterface)
        assertNullableBytesEqual(before.threadId, after.threadId)
    }

    private fun assertConversationUnchanged(
        before: ConversationEntity,
        after: ConversationEntity,
    ) {
        assertEquals(before.peerHash, after.peerHash)
        assertEquals(before.identityHash, after.identityHash)
        assertEquals(before.peerName, after.peerName)
        assertNullableBytesEqual(before.peerPublicKey, after.peerPublicKey)
        assertEquals(before.lastMessage, after.lastMessage)
        assertEquals(before.lastMessageTimestamp, after.lastMessageTimestamp)
        assertEquals(before.unreadCount, after.unreadCount)
        assertEquals(before.lastSeenTimestamp, after.lastSeenTimestamp)
        assertNullableBytesEqual(before.lastMessageThreadId, after.lastMessageThreadId)
    }

    private fun announce() = AnnounceEntity(PythonLxmfFixture.source, "Alice", PythonLxmfFixture.publicKey, null, 1, 1L, "PEER", null, aspect = "lxmf.delivery")

    private suspend fun insertAnnounce() = database.announceDao().upsertAnnounce(announce())

    private suspend fun message() = database.messageDao().getMessageById(PythonLxmfFixture.messageHash, LOCAL_IDENTITY)!!

    private suspend fun ForgedSender.status(): SignatureStatus =
        requireNotNull(
            requireNotNull(database.messageDao().getMessageById(message.id, message.identityHash)).signatureStatus,
        )

    private fun trackingKeyObservation(
        database: ColumbaDatabase,
        watcherStarts: AtomicInteger,
        activeWatchers: AtomicInteger,
    ): () -> Flow<Set<String>> =
        {
            watcherStarts.incrementAndGet()
            flow {
                activeWatchers.incrementAndGet()
                try {
                    emitAll(
                        database.invalidationTracker.createFlow(
                            "announces",
                            "peer_identities",
                            emitInitialState = true,
                        ),
                    )
                } finally {
                    activeWatchers.decrementAndGet()
                }
            }
        }

    private suspend fun awaitStatus(
        status: SignatureStatus,
        identityHash: String = LOCAL_IDENTITY,
    ): MessageEntity =
        withTimeout(10_000L) {
            database
                .messageDao()
                .getMessagesForConversation(PythonLxmfFixture.source, identityHash)
                .first { rows -> rows.any { it.id == PythonLxmfFixture.messageHash && it.signatureStatus == status } }
                .first { it.id == PythonLxmfFixture.messageHash }
        }

    private companion object {
        const val DATABASE_NAME = "signature-resolution-test.db"
        const val LOCAL_IDENTITY = "local-identity"
    }
}
