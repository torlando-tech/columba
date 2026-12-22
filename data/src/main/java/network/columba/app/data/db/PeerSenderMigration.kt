package network.columba.app.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import network.columba.app.data.util.LxmfSender

internal object PeerSenderMigration : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE peer_identities ADD COLUMN lxmfSenderHash TEXT")
        // Keep the upgrade atomic. Materialize one page and close its cursor before writing.
        db.compileStatement("UPDATE peer_identities SET lxmfSenderHash = ? WHERE rowid = ?").use { update ->
            var after: Long? = null
            while (true) {
                val page = readPage(db, after)
                if (page.isEmpty()) break
                for ((id, key) in page) {
                    val sender = LxmfSender.fromKey(key) ?: continue
                    update.bindString(1, sender)
                    update.bindLong(2, id)
                    update.executeUpdateDelete()
                }
                after = page.last().first
            }
        }
        db.execSQL("CREATE INDEX index_peer_identities_lxmfSenderHash ON peer_identities(lxmfSenderHash)")
    }

    private fun readPage(
        db: SupportSQLiteDatabase,
        after: Long?,
    ): List<Pair<Long, ByteArray>> {
        // Skip malformed rows before copying blobs into a CursorWindow.
        val sql = "SELECT rowid, publicKey FROM peer_identities WHERE length(publicKey) = 64"
        val order = "ORDER BY rowid LIMIT 512"
        val cursor =
            if (after == null) {
                db.query("$sql $order")
            } else {
                db.query("$sql AND rowid > ? $order", arrayOf(after))
            }
        return cursor.use {
            val page = mutableListOf<Pair<Long, ByteArray>>()
            while (it.moveToNext()) page.add(it.getLong(0) to it.getBlob(1))
            page
        }
    }
}
