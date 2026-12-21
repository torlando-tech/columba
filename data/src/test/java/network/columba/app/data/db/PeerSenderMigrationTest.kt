package network.columba.app.data.db

import android.app.Application
import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import network.columba.app.data.db.dao.PENDING_KEYS_SQL
import network.columba.app.data.util.LxmfSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class PeerSenderMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), ColumbaDatabase::class.java)

    @Test
    fun backfillPreservesAliasesMalformedKeysAndPageBoundaries() {
        val name = "sender-upgrade"
        val key = ByteArray(64) { it.toByte() }
        helper.createDatabase(name, 14).use { before ->
            for (i in -1..1025) {
                before.execSQL(
                    "INSERT INTO peer_identities(rowid, peerHash, publicKey, lastSeenTimestamp) VALUES(?, ?, ?, ?)",
                    arrayOf(i, "alias-$i", if (i == 511) byteArrayOf(1) else key, i),
                )
            }
        }
        helper.runMigrationsAndValidate(name, 15, true, *ColumbaDatabase.MIGRATIONS).use { db ->
            db.query("SELECT peerHash, publicKey, lastSeenTimestamp, lxmfSenderHash FROM peer_identities ORDER BY rowid").use {
                assertEquals(1027, it.count)
                for (i in -1..1025) {
                    assertTrue(it.moveToNext())
                    assertEquals("alias-$i", it.getString(0))
                    assertTrue(it.getBlob(1).contentEquals(if (i == 511) byteArrayOf(1) else key))
                    assertEquals(i, it.getInt(2))
                    if (i == 511) assertTrue(it.isNull(3)) else assertEquals(LxmfSender.fromKey(key), it.getString(3))
                }
            }
            val sql = PENDING_KEYS_SQL.replace(":senders", "?, ?")
            val plan = mutableListOf<String>()
            db.query("EXPLAIN QUERY PLAN $sql", Array(6) { "missing-$it" }).use {
                while (it.moveToNext()) plan.add(it.getString(3))
            }
            assertTrue(plan.toString(), plan.any { "SEARCH" in it && "index_peer_identities_lxmfSenderHash" in it })
            assertTrue(plan.toString(), plan.none { "SCAN TABLE peer_identities" in it || "SCAN peer_identities" in it })
        }
    }

    @Test
    fun interruptedUpgradeRollsBackAndRetries() {
        val name = "sender-rollback"
        helper.createDatabase(name, 14).use { db ->
            db.execSQL("INSERT INTO peer_identities VALUES ('alias', zeroblob(64), 1)")
            db.beginTransaction()
            try {
                ColumbaDatabase.MIGRATION_14_15.migrate(db)
                // Simulate a later failure in the outer Room upgrade transaction.
            } finally {
                db.endTransaction()
            }
            db.query("SELECT * FROM peer_identities").use {
                assertTrue(it.moveToFirst())
                assertEquals(-1, it.getColumnIndex("lxmfSenderHash"))
            }
        }
        helper.runMigrationsAndValidate(name, 15, true, *ColumbaDatabase.MIGRATIONS).use { db ->
            db.query("SELECT lxmfSenderHash FROM peer_identities").use {
                assertTrue(it.moveToFirst())
                assertEquals(LxmfSender.fromKey(ByteArray(64)), it.getString(0))
            }
        }
    }
}
