package network.columba.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import network.columba.app.data.db.entity.RelayHealthEntity
import kotlinx.coroutines.flow.Flow

/**
 * DAO for per-identity propagation-node health records.
 *
 * One row per (identity, node). Writes are upserts keyed on the unique
 * (identityHash, destinationHash) index so recording an attempt never
 * duplicates a row.
 */
@Dao
interface RelayHealthDao {
    /** All health records for an identity, most recently successful first. */
    @Query(
        "SELECT * FROM relay_health WHERE identityHash = :identityHash " +
            "ORDER BY lastSuccessAt DESC, lastAttemptAt DESC",
    )
    fun observeByIdentity(identityHash: String): Flow<List<RelayHealthEntity>>

    /** Snapshot of all health records for an identity. */
    @Query("SELECT * FROM relay_health WHERE identityHash = :identityHash")
    suspend fun getByIdentity(identityHash: String): List<RelayHealthEntity>

    /** Look up one node's record under an identity. */
    @Query(
        "SELECT * FROM relay_health WHERE identityHash = :identityHash AND destinationHash = :destinationHash LIMIT 1",
    )
    suspend fun find(identityHash: String, destinationHash: String): RelayHealthEntity?

    /** Insert or replace by primary key (upsert). */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: RelayHealthEntity): Long

    /**
     * The most recently verified node for an identity (latest `lastSuccessAt`),
     * or null when no retrieval has ever completed successfully.
     */
    @Query(
        "SELECT * FROM relay_health WHERE identityHash = :identityHash AND lastSuccessAt IS NOT NULL " +
            "ORDER BY lastSuccessAt DESC LIMIT 1",
    )
    suspend fun lastVerified(identityHash: String): RelayHealthEntity?

    /** Live view of the most recently verified node for an identity. */
    @Query(
        "SELECT * FROM relay_health WHERE identityHash = :identityHash AND lastSuccessAt IS NOT NULL " +
            "ORDER BY lastSuccessAt DESC LIMIT 1",
    )
    fun observeLastVerified(identityHash: String): Flow<RelayHealthEntity?>
}
