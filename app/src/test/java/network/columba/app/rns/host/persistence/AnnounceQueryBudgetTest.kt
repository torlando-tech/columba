package network.columba.app.rns.host.persistence

import androidx.room.RoomDatabase
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.test.runTest
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.rns.host.di.ServiceDatabaseProvider
import network.columba.app.test.DatabaseTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor

/** Count Room requests, including result queries, independently of Android dbinfo. */
class AnnounceQueryBudgetTest : DatabaseTest() {
    private val queries = CopyOnWriteArrayList<String>()

    override fun configureDatabase(builder: RoomDatabase.Builder<ColumbaDatabase>) =
        builder.setQueryCallback(
            { sql, _ ->
                val shape = sql.trim().lowercase().replace(Regex("\\s+"), " ")
                // Invalidation is asynchronous and can span two measurement windows.
                if (shape.substringBefore(' ') in setOf("select", "insert", "update", "delete", "with", "replace") &&
                    "room_table_modification_log" !in shape
                ) {
                    queries.add(shape)
                }
            },
            Executor { it.run() },
        )

    @Test
    fun freshKnownAndReplayHaveIndependentBudgets() =
        runTest {
            insertTestIdentity()
            mockkObject(ServiceDatabaseProvider)
            try {
                every { ServiceDatabaseProvider.getDatabase(any()) } returns database
                val manager = ServicePersistenceManager(context, backgroundScope, mockk(), false)

                suspend fun measure(
                    label: String,
                    time: Long,
                    packet: String,
                    budget: Int,
                ) {
                    queries.clear()
                    val success =
                        manager.persistAnnounce(
                            destinationHash = TEST_PEER_HASH,
                            peerName = label,
                            publicKey = ByteArray(64) { it.toByte() },
                            appData = byteArrayOf(1),
                            hops = 2,
                            timestamp = time,
                            nodeType = "PROPAGATION_NODE",
                            receivingInterface = "TCPClientInterface[Lab]",
                            receivingInterfaceType = null,
                            aspect = "lxmf.propagation",
                            stampCost = 16,
                            stampCostFlexibility = 3,
                            peeringCost = 18,
                            propagationTransferLimitKb = 128,
                            announcePacketHash = packet,
                            isPathResponse = false,
                        )
                    assertTrue(label, success)
                    val calls = queries.toList()
                    assertTrue("Missing admission SQL", calls.any { "peer_activity_events" in it })
                    val counts = calls.groupingBy { it }.eachCount()
                    assertTrue("$label ${calls.size} exceeds $budget $counts", calls.size <= budget)
                }

                measure("Fresh", 1000L, "aaaa", 15)
                assertEquals("Fresh", announceDao.getAnnounce(TEST_PEER_HASH)?.peerName)
                assertTrue(database.peerActivityDao().hasEvent("announce:aaaa"))
                measure("Known", 2000L, "bbbb", 19)
                assertEquals("Known", announceDao.getAnnounce(TEST_PEER_HASH)?.peerName)
                measure("Replay", 3000L, "aaaa", 5)
                assertEquals("Known", announceDao.getAnnounce(TEST_PEER_HASH)?.peerName)
                assertTrue(database.peerActivityDao().hasEvent("announce:bbbb"))
            } finally {
                unmockkObject(ServiceDatabaseProvider)
            }
        }
}
