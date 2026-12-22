package network.columba.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import network.columba.app.data.db.entity.PeerIdentityEntity
import network.columba.app.data.util.LxmfSender

data class PendingSenderKey(
    val sender: String,
    val publicKey: ByteArray,
)

// Keep the direct announce and direct peer precedence. The last arm collapses
// aliases of one key. The verifier independently derives and checks each sender.
internal const val PENDING_KEYS_SQL = """
    SELECT sender, publicKey FROM (
        SELECT destinationHash AS sender, publicKey, 1 AS priority
        FROM announces WHERE destinationHash IN (:senders)
        UNION ALL
        SELECT peerHash, publicKey, 2 FROM peer_identities WHERE peerHash IN (:senders)
        UNION ALL
        SELECT lxmfSenderHash, MIN(publicKey), 3 FROM peer_identities
        WHERE lxmfSenderHash IN (:senders) GROUP BY lxmfSenderHash
    ) ORDER BY priority
"""

@Dao
abstract class PeerIdentityDao {
    // Derive at the write boundary, including copies, updates and imported batches.
    // Own the bytes until Room binds them so the key and its index cannot diverge.
    private fun indexed(peer: PeerIdentityEntity): PeerIdentityEntity =
        peer.copy(publicKey = peer.publicKey.copyOf()).apply {
            lxmfSenderHash = LxmfSender.fromKey(publicKey)
        }

    suspend fun insertPeerIdentity(peerIdentity: PeerIdentityEntity) = insertRow(indexed(peerIdentity))

    // Imports can contain the entire peer directory. Bound the additional key
    // snapshots and sender strings while retaining all-or-nothing semantics.
    @Transaction
    open suspend fun insertPeerIdentities(peerIdentities: List<PeerIdentityEntity>) {
        for (page in peerIdentities.asSequence().chunked(512)) {
            insertRows(page.map(::indexed))
        }
    }

    suspend fun updatePeerIdentity(peerIdentity: PeerIdentityEntity) = updateRow(indexed(peerIdentity))

    /** At most three candidates per sender, with no announce metadata or message payloads. */
    @Query(PENDING_KEYS_SQL)
    abstract suspend fun findSenderKeys(senders: List<String>): List<PendingSenderKey>

    @Query("SELECT * FROM peer_identities WHERE peerHash = :peerHash")
    abstract suspend fun getPeerIdentity(peerHash: String): PeerIdentityEntity?

    /** Only after matching the stored public key inside the announce transaction. */
    @Query("UPDATE peer_identities SET lastSeenTimestamp = :timestamp WHERE peerHash = :peerHash")
    abstract suspend fun updateSightingTimestamp(
        peerHash: String,
        timestamp: Long,
    )

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertRow(peerIdentity: PeerIdentityEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertRows(peerIdentities: List<PeerIdentityEntity>)

    @Update
    protected abstract suspend fun updateRow(peerIdentity: PeerIdentityEntity)

    @Query("SELECT * FROM peer_identities")
    abstract suspend fun getAllPeerIdentities(): List<PeerIdentityEntity>

    /**
     * Get peer identities in batches to prevent OOM when loading large amounts of data.
     * Used for identity restoration with pagination.
     *
     * @param limit Number of peer identities to return in this batch
     * @param offset Number of peer identities to skip (for pagination)
     * @return List of peer identities sorted by most recently seen
     */
    @Query("SELECT * FROM peer_identities ORDER BY lastSeenTimestamp DESC LIMIT :limit OFFSET :offset")
    abstract suspend fun getPeerIdentitiesBatch(
        limit: Int,
        offset: Int,
    ): List<PeerIdentityEntity>

    /** Primary-key paging for bounded key discovery, independent of mutable last-seen timestamps. */
    @Query("SELECT * FROM peer_identities WHERE peerHash > :afterPeerHash ORDER BY peerHash LIMIT :limit")
    abstract suspend fun getPeerIdentitiesAfter(
        afterPeerHash: String,
        limit: Int,
    ): List<PeerIdentityEntity>

    @Query("DELETE FROM peer_identities WHERE peerHash = :peerHash")
    abstract suspend fun deletePeerIdentity(peerHash: String)
}
