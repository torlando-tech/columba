package network.columba.app.rns.host.persistence

import android.content.Context
import android.os.SystemClock
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.entity.AnnounceEntity
import network.columba.app.data.db.entity.ConversationEntity
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.db.entity.MessageEntity
import network.columba.app.data.db.entity.PeerIdentityEntity
import network.columba.app.domain.model.SignatureStatus
import network.reticulum.common.hexToByteArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/** File-backed multi-instance checks on an actual Android device. */
@RunWith(AndroidJUnit4::class)
class PendingSignatureVerificationInstrumentedTest {
    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(DATABASE_NAME)
    }

    @After
    fun teardown() {
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun secondConnectionKeyResolvesAndPostResolutionIdleStaysSilent() = checkLateKey(peerOnly = false)

    @Test
    fun secondConnectionAliasResolvesAndPostResolutionIdleStaysSilent() = checkLateKey(peerOnly = true)

    private fun checkLateKey(peerOnly: Boolean) =
        runBlocking {
            val queries = WorkerQueryCounts()
            val first = openDatabase(context, queries)
            val second = openDatabase(context, null)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            var job: Job? = null
            try {
                insertIdentityAndConversation(first)
                first.messageDao().insertMessageWithSignatureEvidence(
                    MessageEntity(
                        id = Fixture.messageHash,
                        conversationHash = Fixture.source,
                        identityHash = LOCAL_IDENTITY,
                        content = "sanitized display text is not signed evidence",
                        timestamp = 1L,
                        isFromMe = false,
                        signatureStatus = SignatureStatus.SOURCE_UNKNOWN,
                    ),
                    Fixture.wire,
                )
                val watcherStarts = AtomicInteger()
                val activeWatchers = AtomicInteger()
                val verification =
                    PendingSignatureVerification(
                        first,
                        keyObservation = {
                            watcherStarts.incrementAndGet()
                            flow {
                                activeWatchers.incrementAndGet()
                                try {
                                    emitAll(
                                        first.invalidationTracker.createFlow(
                                            "announces",
                                            "peer_identities",
                                            emitInitialState = true,
                                        ),
                                    )
                                } finally {
                                    activeWatchers.decrementAndGet()
                                }
                            }
                        },
                    )
                job = verification.startReconciliation(scope)
                awaitUntil("announce/key watcher registration") { activeWatchers.get() == 1 }
                delay(SERVICE_SETTLE_MS)

                if (peerOnly) {
                    second.peerIdentityDao().insertPeerIdentity(
                        PeerIdentityEntity("other-aspect", Fixture.publicKey, 1L),
                    )
                } else {
                    second.announceDao().upsertAnnounce(announce())
                }
                awaitUntil("second connection key resolution") {
                    first.messageDao().getMessageById(Fixture.messageHash, LOCAL_IDENTITY)?.signatureStatus == SignatureStatus.VERIFIED
                }
                awaitUntil("watcher stop after resolution") { activeWatchers.get() == 0 }
                assertNull(first.messageDao().readSignatureEvidence(Fixture.messageHash, LOCAL_IDENTITY))
                assertEquals(1, watcherStarts.get())
                assertEquals(0, activeWatchers.get())

                val baseline = queries.snapshot()
                repeat(25) { index ->
                    val target = if (index % 2 == 0) first else second
                    target.announceDao().upsertAnnounce(
                        announce().copy(
                            destinationHash = "peer-$index",
                            peerName = "Peer $index",
                            publicKey = ByteArray(64),
                        ),
                    )
                    target.peerIdentityDao().insertPeerIdentity(
                        PeerIdentityEntity("key-$index", ByteArray(64), index.toLong()),
                    )
                }
                repeat(25) { index ->
                    val target = if (index % 2 == 0) first else second
                    target.announceDao().upsertAnnounce(
                        announce().copy(
                            destinationHash = "peer-$index",
                            peerName = "Updated $index",
                            publicKey = ByteArray(64),
                            lastSeenTimestamp = 2L,
                        ),
                    )
                    target.peerIdentityDao().updatePeerIdentity(
                        PeerIdentityEntity("key-$index", ByteArray(64), index.toLong() + 100L),
                    )
                }
                delay(SERVICE_SETTLE_MS)
                val delta = queries.deltaSince(baseline)
                assertEquals("post-resolution peer counts: $delta", 0, delta.peerCounts)
                assertEquals("post-resolution sender passes: $delta", 0, delta.pendingSenderPasses)
                assertEquals("post-resolution peer scans: $delta", 0, delta.peerScans)
                assertEquals("post-resolution announce counts: $delta", 0, delta.announceCounts)
                assertEquals(1, watcherStarts.get())
                assertEquals(0, activeWatchers.get())
                assertEquals(
                    SignatureStatus.VERIFIED,
                    first.messageDao().getMessageById(Fixture.messageHash, LOCAL_IDENTITY)?.signatureStatus,
                )
            } finally {
                job?.cancelAndJoin()
                second.close()
                first.close()
            }
        }

    @Test
    fun emptyPendingEvidenceGeneratesNoAnnounceDrivenSqlOverTwoMinuteSample() =
        runBlocking {
            val queries = WorkerQueryCounts()
            val first = openDatabase(context, queries)
            val second = openDatabase(context, null)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val job = PendingSignatureVerification(first).startReconciliation(scope)
            try {
                insertIdentityAndConversation(first)
                awaitUntil("initial pending-count observation") { queries.snapshot().pendingCountReads > 0 }
                val baseline = queries.snapshot()
                val deadline = SystemClock.elapsedRealtime() + SAMPLE_DURATION_MS
                var index = 0
                while (SystemClock.elapsedRealtime() < deadline) {
                    val target = if (index % 2 == 0) first else second
                    val row = index % 50
                    target.announceDao().upsertAnnounce(
                        announce().copy(
                            destinationHash = "sample-peer-$row",
                            peerName = "Sample $index",
                            publicKey = ByteArray(64),
                            lastSeenTimestamp = index.toLong(),
                        ),
                    )
                    target.peerIdentityDao().insertPeerIdentity(
                        PeerIdentityEntity(
                            "sample-key-$row",
                            ByteArray(64),
                            index.toLong(),
                        ),
                    )
                    index++
                    delay(SAMPLE_WRITE_INTERVAL_MS)
                }
                delay(SERVICE_SETTLE_MS)
                val delta = queries.deltaSince(baseline)
                assertEquals("sample peer counts: $delta", 0, delta.peerCounts)
                assertEquals("sample sender passes: $delta", 0, delta.pendingSenderPasses)
                assertEquals("sample peer scans: $delta", 0, delta.peerScans)
                assertEquals("sample announce counts: $delta", 0, delta.announceCounts)
                assertEquals("sample pending-count reads: $delta", 0, delta.pendingCountReads)
                assertEquals(0, delta.pendingSenderMatches)
                assertEquals(0, delta.pendingMessagePages)
            } finally {
                job.cancelAndJoin()
                second.close()
                first.close()
            }
        }

    private suspend fun awaitUntil(
        description: String,
        condition: suspend () -> Boolean,
    ) {
        withTimeout(15_000L) {
            while (!condition()) {
                delay(10L)
            }
        }
    }

    private fun openDatabase(
        context: Context,
        queries: WorkerQueryCounts?,
    ): ColumbaDatabase {
        val builder =
            Room
                .databaseBuilder(context, ColumbaDatabase::class.java, DATABASE_NAME)
                .allowMainThreadQueries()
                .enableMultiInstanceInvalidation()
        if (queries != null) {
            builder.setQueryCallback({ sql, _ -> queries.record(sql) }, Executor { it.run() })
        }
        return builder.build()
    }

    private suspend fun insertIdentityAndConversation(database: ColumbaDatabase) {
        database.localIdentityDao().insert(
            LocalIdentityEntity(
                LOCAL_IDENTITY,
                "Local",
                Fixture.destination,
                "unused",
                createdTimestamp = 1L,
                lastUsedTimestamp = 1L,
                isActive = true,
            ),
        )
        database.conversationDao().insertConversation(
            ConversationEntity(
                Fixture.source,
                LOCAL_IDENTITY,
                "Alice",
                lastMessage = "hello",
                lastMessageTimestamp = 1L,
            ),
        )
    }

    private fun announce() =
        AnnounceEntity(
            Fixture.source,
            "Alice",
            Fixture.publicKey,
            null,
            1,
            1L,
            "PEER",
            null,
            aspect = "lxmf.delivery",
        )

    private class WorkerQueryCounts {
        private val announceCounts = AtomicInteger()
        private val peerCounts = AtomicInteger()
        private val pendingSenderPasses = AtomicInteger()
        private val pendingSenderMatches = AtomicInteger()
        private val pendingMessagePages = AtomicInteger()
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
            if (sql.contains("from peer_identities where peerhash >")) peerScans.incrementAndGet()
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

        fun deltaSince(baseline: QuerySnapshot): QuerySnapshot {
            val now = snapshot()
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

    private object Fixture {
        const val source = "a76a06c1b6eec2d0cf28166d48cf2b0e"
        const val destination = "4ffbf6dbb1f44a76fc9d75bc1cc0808b"
        const val messageHash = "ba0eda4bad65502c3eb956650857f539443916aeeb38ce4b0dee4d0b56d1e9fb"
        val publicKey =
            (
                "794ebfa0e88eb13e9635e592871dbd1fb03f0bc820cdf45e921281ddd6e1fc632b" +
                    "e1d8e5e58a9a347da87abedc861a21a429a99089ab3ec3dcb058eb5e84805f"
            ).hexToByteArray()
        private const val signature =
            "52957ea694318f9f6eabb5adaf69c172b82cfec34292d5ef941f147fd38f6764" +
                "0d26f894c96cffcd29b75ce5ebf6fdb696b57715796e2736ff4384d846e47004"
        private const val payload = "cb41dabbe18413320ac400c40568656c6c6f80"
        val wire = (destination + source + signature + "94" + payload).hexToByteArray()
    }

    private companion object {
        const val DATABASE_NAME = "pending-signature-instrumented.db"
        const val LOCAL_IDENTITY = "local-identity"
        const val SERVICE_SETTLE_MS = 500L
        const val SAMPLE_DURATION_MS = 120_000L
        const val SAMPLE_WRITE_INTERVAL_MS = 100L
    }
}
