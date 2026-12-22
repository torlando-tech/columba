package network.columba.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import network.columba.app.data.db.entity.PeerActivityEntity
import network.columba.app.data.db.entity.PeerActivityEventEntity

@Dao
interface PeerActivityDao {
    /**
     * Atomically advances or inserts a peer's activity timestamp. Older and
     * duplicate callbacks are ignored, so out-of-order service events cannot
     * move last-seen backwards or change the winning event type.
     *
     * The guarded advance runs first so the common existing-row case is a
     * single UPDATE; the insert fallback only fires when no row was advanced.
     *
     * This deliberately avoids SQLite's newer `ON CONFLICT DO UPDATE` syntax:
     * Columba supports API 24, whose bundled SQLite predates that syntax.
     */
    @Transaction
    suspend fun recordActivity(
        destinationHash: String,
        receivedAt: Long,
        activityType: String,
    ) {
        val normalizedHash = destinationHash.lowercase()
        val updated = advanceActivity(normalizedHash, receivedAt, activityType)
        if (updated == 0) {
            insertIfMissing(
                PeerActivityEntity(
                    destinationHash = normalizedHash,
                    lastReceivedAt = receivedAt,
                    activityType = activityType,
                ),
            )
        }
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfMissing(activity: PeerActivityEntity)

    /** Admit a protocol event once, then advance activity in the same writer transaction. */
    @Transaction
    suspend fun recordActivityOnce(
        eventId: String,
        destinationHash: String,
        receivedAt: Long,
        activityType: String,
    ): Boolean {
        if (insertEventIfMissing(PeerActivityEventEntity(eventId.lowercase())) == -1L) return false
        recordActivity(destinationHash, receivedAt, activityType)
        return true
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEventIfMissing(event: PeerActivityEventEntity): Long

    @Query("SELECT EXISTS(SELECT 1 FROM peer_activity_events WHERE eventId = LOWER(:eventId))")
    suspend fun hasEvent(eventId: String): Boolean

    @Query(
        """
        UPDATE peer_activity
        SET lastReceivedAt = :receivedAt, activityType = :activityType
        WHERE destinationHash = :destinationHash
          AND lastReceivedAt < :receivedAt
        """,
    )
    suspend fun advanceActivity(destinationHash: String, receivedAt: Long, activityType: String): Int

    @Query("SELECT * FROM peer_activity WHERE destinationHash = LOWER(:destinationHash)")
    fun observeActivity(destinationHash: String): Flow<PeerActivityEntity?>

    @Query("SELECT * FROM peer_activity WHERE destinationHash = LOWER(:destinationHash)")
    suspend fun getActivity(destinationHash: String): PeerActivityEntity?
}
