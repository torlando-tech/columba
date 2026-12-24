package network.columba.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import network.columba.app.data.db.entity.AnnounceEntity
import network.columba.app.data.db.entity.AnnounceInterfaceSightingEntity
import network.columba.app.data.model.EnrichedAnnounce
import network.columba.app.data.model.InterfaceType
import network.columba.app.data.model.MapAnnounceLookup
import network.columba.app.data.util.PeerNameFallback

@Dao
@Suppress("TooManyFunctions") // DAO provides comprehensive query interface for announces + icon enrichment
interface AnnounceDao {
    /**
     * Insert or update an announce. If the destinationHash already exists,
     * the row is updated in place (updating the timestamp and other fields).
     * This implements the "move to top" behavior when a peer re-announces.
     */
    suspend fun upsertAnnounce(announce: AnnounceEntity) = upsertAnnounceRow(announce)

    /**
     * Atomically apply a metadata-only observation: reject stale input against the
     * latest committed row, merge incoming and learned fields, update the announce,
     * and update the interface sighting metadata in one Room transaction.
     */
    @Transaction
    suspend fun upsertAnnounceMetadata(
        announce: AnnounceEntity,
        observationTimestamp: Long,
        incomingPeerName: String?,
    ) {
        val existing = getAnnounce(announce.destinationHash)
        if (existing != null && observationTimestamp <= existing.lastSeenTimestamp) return
        upsertAnnounceRow(
            mergePersistedMetadata(announce, existing, incomingPeerName).copy(
                lastSeenTimestamp = existing?.lastSeenTimestamp ?: announce.lastSeenTimestamp,
            ),
        )
        val declaredInterfaceType = InterfaceType.fromName(announce.receivingInterfaceType)
        val canonicalInterfaceType =
            declaredInterfaceType.takeUnless { it == InterfaceType.UNKNOWN }
                ?: InterfaceType.fromName(announce.receivingInterface)
        upsertInterfaceSightingMetadata(
            AnnounceInterfaceSightingEntity(
                destinationHash = announce.destinationHash,
                interfaceType = canonicalInterfaceType.storageName,
                receivingInterface = announce.receivingInterface,
                lastSeenTimestamp = 0L,
                hops = announce.hops,
            ),
        )
    }

    @Upsert
    suspend fun upsertAnnounceRow(announce: AnnounceEntity)

    /**
     * In-place update for an announce row already loaded by the writer
     * transaction. Unlike [upsertAnnounce] it never inserts, so callers must
     * have confirmed the row exists; the insert/upsert path still handles
     * missing parents.
     */
    @Update
    suspend fun updateAnnounce(announce: AnnounceEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertInterfaceSighting(sighting: AnnounceInterfaceSightingEntity)

    @Query(
        """
        UPDATE announce_interface_sightings
        SET receivingInterface = :receivingInterface,
            lastSeenTimestamp = :lastSeenTimestamp,
            hops = :hops
        WHERE destinationHash = :destinationHash
          AND interfaceType = :interfaceType
          AND lastSeenTimestamp < :lastSeenTimestamp
        """,
    )
    suspend fun updateInterfaceSightingIfNewer(
        destinationHash: String,
        interfaceType: String,
        receivingInterface: String?,
        lastSeenTimestamp: Long,
        hops: Int,
    ): Int

    @Query(
        """
        UPDATE announce_interface_sightings
        SET receivingInterface = :receivingInterface,
            hops = :hops
        WHERE destinationHash = :destinationHash
          AND interfaceType = :interfaceType
        """,
    )
    suspend fun updateInterfaceSightingMetadata(
        destinationHash: String,
        interfaceType: String,
        receivingInterface: String?,
        hops: Int,
    ): Int

    /** Equal or older observations retain the existing newest metadata. */
    @Transaction
    suspend fun upsertInterfaceSighting(sighting: AnnounceInterfaceSightingEntity) {
        val updated =
            updateInterfaceSightingIfNewer(
                destinationHash = sighting.destinationHash,
                interfaceType = sighting.interfaceType,
                receivingInterface = sighting.receivingInterface,
                lastSeenTimestamp = sighting.lastSeenTimestamp,
                hops = sighting.hops,
            )
        if (updated == 0) {
            insertInterfaceSighting(sighting)
        }
    }

    /** Update path metadata without claiming a newer peer sighting. */
    @Transaction
    suspend fun upsertInterfaceSightingMetadata(sighting: AnnounceInterfaceSightingEntity) {
        val updated =
            updateInterfaceSightingMetadata(
                destinationHash = sighting.destinationHash,
                interfaceType = sighting.interfaceType,
                receivingInterface = sighting.receivingInterface,
                hops = sighting.hops,
            )
        if (updated == 0) {
            insertInterfaceSighting(sighting.copy(lastSeenTimestamp = 0L))
        }
    }

    /** Atomically update the current announce and its accepted-path history. */
    @Transaction
    suspend fun upsertAnnounceWithSighting(
        announce: AnnounceEntity,
        sighting: AnnounceInterfaceSightingEntity,
        incomingPeerName: String?,
    ) {
        val existing = getAnnounce(announce.destinationHash)
        if (existing == null || announce.lastSeenTimestamp > existing.lastSeenTimestamp) {
            upsertAnnounceRow(mergePersistedMetadata(announce, existing, incomingPeerName))
        }
        upsertInterfaceSighting(sighting)
    }

    @Query(
        """
        SELECT * FROM announce_interface_sightings
        WHERE destinationHash = :destinationHash
        AND lastSeenTimestamp >= :cutoffTime
        ORDER BY lastSeenTimestamp DESC
        """,
    )
    fun getRecentInterfaceSightings(
        destinationHash: String,
        cutoffTime: Long,
    ): Flow<List<AnnounceInterfaceSightingEntity>>

    @Query("DELETE FROM announce_interface_sightings WHERE lastSeenTimestamp < :cutoffTime")
    suspend fun deleteStaleInterfaceSightings(cutoffTime: Long): Int

    /**
     * Get all announces, sorted by most recently seen (descending).
     * Returns a Flow that emits updated lists whenever the database changes.
     */
    @Query("SELECT * FROM announces ORDER BY lastSeenTimestamp DESC")
    fun getAllAnnounces(): Flow<List<AnnounceEntity>>

    /**
     * Get all announces synchronously (for export).
     */
    @Query("SELECT * FROM announces ORDER BY lastSeenTimestamp DESC")
    suspend fun getAllAnnouncesSync(): List<AnnounceEntity>

    /**
     * Get announces in batches to prevent OOM when loading large amounts of data.
     * Used for identity restoration with pagination.
     *
     * @param limit Number of announces to return in this batch
     * @param offset Number of announces to skip (for pagination)
     * @return List of announces sorted by most recently seen
     */
    @Query("SELECT * FROM announces ORDER BY lastSeenTimestamp DESC LIMIT :limit OFFSET :offset")
    suspend fun getAnnouncesBatch(
        limit: Int,
        offset: Int,
    ): List<AnnounceEntity>

    @Upsert
    suspend fun upsertAnnounceRows(announces: List<AnnounceEntity>)

    /**
     * Insert multiple announces for import and seed their current interfaces
     * as sightings. Updating in place avoids REPLACE cascading away history.
     */
    @Transaction
    suspend fun insertAnnounces(announces: List<AnnounceEntity>) {
        val canonicalizedAnnounces =
            announces.map { announce ->
                val declaredInterfaceType = InterfaceType.fromName(announce.receivingInterfaceType)
                val interfaceType =
                    declaredInterfaceType.takeUnless { it == InterfaceType.UNKNOWN }
                        ?: InterfaceType.fromName(announce.receivingInterface)
                announce.copy(receivingInterfaceType = interfaceType.storageName)
            }
        upsertAnnounceRows(canonicalizedAnnounces)
        canonicalizedAnnounces.forEach { announce ->
            upsertInterfaceSighting(
                AnnounceInterfaceSightingEntity(
                    destinationHash = announce.destinationHash,
                    interfaceType = requireNotNull(announce.receivingInterfaceType),
                    receivingInterface = announce.receivingInterface,
                    lastSeenTimestamp = announce.lastSeenTimestamp,
                    hops = announce.hops,
                ),
            )
        }
    }

    /**
     * Search announces by peer name or destination hash.
     * Returns a Flow that emits updated lists whenever the database changes.
     */
    @Query(
        """
        SELECT * FROM announces
        WHERE (peerName LIKE '%' || :query || '%' OR destinationHash LIKE '%' || :query || '%')
        ORDER BY lastSeenTimestamp DESC
        """,
    )
    fun searchAnnounces(query: String): Flow<List<AnnounceEntity>>

    /**
     * Get a specific announce by destination hash
     */
    @Query("SELECT * FROM announces WHERE destinationHash = :destinationHash")
    suspend fun getAnnounce(destinationHash: String): AnnounceEntity?

    /**
     * Find an announce by its pre-computed identity hash.
     * Identity hash = first 16 bytes of SHA-256(publicKey) as hex string.
     * Uses indexed column for O(1) lookup instead of full-table scan + hash computation.
     */
    @Query(
        """
        SELECT * FROM announces
        WHERE computedIdentityHash = :identityHash
          AND aspect IN ('lxmf.delivery', 'lxst.telephony')
        ORDER BY CASE aspect WHEN 'lxmf.delivery' THEN 0 ELSE 1 END, lastSeenTimestamp DESC
        """,
    )
    suspend fun getApprovedPeerAnnounces(identityHash: String): List<AnnounceEntity>

    @Query(
        """
        SELECT * FROM announces
        WHERE computedIdentityHash = :identityHash AND aspect = 'lxst.telephony'
        ORDER BY lastSeenTimestamp DESC LIMIT 1
        """,
    )
    suspend fun getTelephonyAnnounceByIdentityHash(identityHash: String): AnnounceEntity?

    @Query("SELECT * FROM announces WHERE computedIdentityHash = :identityHash LIMIT 1")
    suspend fun getAnnounceByIdentityHash(identityHash: String): AnnounceEntity?

    @Query(
        """
        SELECT * FROM announces
        WHERE computedIdentityHash = :identityHash AND aspect = 'lxmf.delivery'
        ORDER BY lastSeenTimestamp DESC LIMIT 1
        """,
    )
    suspend fun getLxmfAnnounceByIdentityHash(identityHash: String): AnnounceEntity?

    /**
     * Find all announces sharing the same identity hash, excluding one destination.
     * Used for cross-linking telephony and messaging destinations of the same peer.
     */
    @Query("SELECT * FROM announces WHERE computedIdentityHash = :identityHash AND destinationHash != :excludeHash")
    suspend fun getAnnouncesByIdentityHashExcluding(
        identityHash: String,
        excludeHash: String,
    ): List<AnnounceEntity>

    /**
     * Reactive version: emits whenever announces sharing the same identity hash change.
     * Used for live cross-link buttons on the announce detail screen.
     */
    @Query("SELECT * FROM announces WHERE computedIdentityHash = :identityHash AND destinationHash != :excludeHash")
    fun getAnnouncesByIdentityHashExcludingFlow(
        identityHash: String,
        excludeHash: String,
    ): Flow<List<AnnounceEntity>>

    /**
     * Check if an announce exists for a given destination hash
     */
    @Query("SELECT EXISTS(SELECT 1 FROM announces WHERE destinationHash = :destinationHash)")
    suspend fun announceExists(destinationHash: String): Boolean

    /**
     * Toggle favorite status for an announce.
     * If favoriting, sets current timestamp. If unfavoriting, clears timestamp.
     */
    @Query("UPDATE announces SET isFavorite = :isFavorite, favoritedTimestamp = :timestamp WHERE destinationHash = :destinationHash")
    suspend fun updateFavoriteStatus(
        destinationHash: String,
        isFavorite: Boolean,
        timestamp: Long?,
    )

    /**
     * Get a specific announce as Flow (for observing favorite status changes)
     */
    @Query("SELECT * FROM announces WHERE destinationHash = :destinationHash")
    fun getAnnounceFlow(destinationHash: String): Flow<AnnounceEntity?>

    /**
     * Delete an announce
     */
    @Query("DELETE FROM announces WHERE destinationHash = :destinationHash")
    suspend fun deleteAnnounce(destinationHash: String)

    /**
     * Delete all announces (for testing/debugging)
     */
    @Query("DELETE FROM announces")
    suspend fun deleteAllAnnounces()

    /**
     * Delete all announces except those belonging to contacts of the specified identity.
     * Preserves contact announces so users can still open conversations with saved contacts.
     *
     * @param identityHash The identity hash to filter contacts by
     */
    @Query(
        """
        DELETE FROM announces
        WHERE destinationHash NOT IN (
            SELECT destinationHash
            FROM contacts
            WHERE identityHash = :identityHash
        )
    """,
    )
    suspend fun deleteAllAnnouncesExceptContacts(identityHash: String)

    /**
     * Delete announces older than a cutoff time, preserving favorites and contacts.
     * Contacts are protected across all identities (not scoped to a single identity).
     *
     * @param cutoffTime Epoch millis; announces with lastSeenTimestamp < this are eligible for deletion
     * @return Number of deleted rows
     */
    @Query(
        """
        DELETE FROM announces
        WHERE lastSeenTimestamp < :cutoffTime
        AND isFavorite = 0
        AND destinationHash NOT IN (SELECT destinationHash FROM contacts)
    """,
    )
    suspend fun deleteStaleAnnounces(cutoffTime: Long): Int

    /**
     * Get count of all announces
     */
    @Query("SELECT COUNT(*) FROM announces")
    suspend fun getAnnounceCount(): Int

    /**
     * Get count of all announces as a Flow for reactive UI updates.
     */
    @Query("SELECT COUNT(*) FROM announces")
    fun getAnnounceCountFlow(): Flow<Int>

    /**
     * Get announces filtered by node types.
     * Returns a Flow that emits updated lists whenever the database changes.
     */
    @Query(
        """
        SELECT * FROM announces
        WHERE nodeType IN (:nodeTypes)
        AND (nodeType != 'PROPAGATION_NODE' OR stampCostFlexibility IS NOT NULL)
        ORDER BY lastSeenTimestamp DESC
        """,
    )
    fun getAnnouncesByTypes(nodeTypes: List<String>): Flow<List<AnnounceEntity>>

    /**
     * Get top propagation nodes sorted for optimal relay selection.
     * Priority: fewer hops (better connectivity), higher transfer limit (larger messages),
     * more recently seen (still active). Nodes with unknown limits sorted last.
     * Optimized query with LIMIT in SQL to avoid fetching all rows.
     *
     * @param limit Maximum number of nodes to return (default 10)
     * @return Flow of propagation node announces sorted by best candidates first
     */
    @Query(
        """
        SELECT * FROM announces
        WHERE nodeType = 'PROPAGATION_NODE'
        AND stampCostFlexibility IS NOT NULL
        ORDER BY
            hops ASC,
            CASE WHEN propagationTransferLimitKb IS NULL THEN 1 ELSE 0 END,
            propagationTransferLimitKb DESC,
            lastSeenTimestamp DESC
        LIMIT :limit
    """,
    )
    fun getTopPropagationNodes(limit: Int = 10): Flow<List<AnnounceEntity>>

    /**
     * Count announces that are reachable via RNS path table.
     * Filters to only count PEER and NODE types (excludes PROPAGATION_NODE).
     *
     * @param pathTableHashes List of destination hashes from RNS path table
     * @return Count of reachable peer/node announces
     */
    @Query(
        """
        SELECT COUNT(*) FROM announces
        WHERE destinationHash IN (:pathTableHashes)
        AND nodeType IN ('PEER', 'NODE')
    """,
    )
    suspend fun countReachableAnnounces(pathTableHashes: List<String>): Int

    // ==================== ENRICHED QUERIES (with peer_icons JOIN) ====================
    // These queries include icon data from peer_icons table for UI display.
    // Icons are an LXMF concept (Field 4 in messages), not part of Reticulum announces.

    /**
     * Get all announces with icon data, sorted by most recently seen.
     * Joins peer_icons to get icon appearance from LXMF messages.
     */
    @Query(
        """
        SELECT
            a.destinationHash,
            a.peerName,
            a.publicKey,
            a.appData,
            a.hops,
            a.lastSeenTimestamp,
            a.nodeType,
            a.receivingInterface,
            a.receivingInterfaceType,
            a.aspect,
            a.isFavorite,
            a.favoritedTimestamp,
            a.stampCost,
            a.stampCostFlexibility,
            a.peeringCost,
            a.propagationTransferLimitKb,
            (
                SELECT GROUP_CONCAT(DISTINCT s.interfaceType)
                FROM announce_interface_sightings s
                WHERE s.destinationHash = a.destinationHash
                AND s.lastSeenTimestamp >= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 - 2592000000)
            ) AS recentInterfaceTypes,
            pi.iconName as iconName,
            pi.foregroundColor as iconForegroundColor,
            pi.backgroundColor as iconBackgroundColor
        FROM announces a
        LEFT JOIN peer_icons pi ON a.destinationHash = pi.destinationHash
        ORDER BY a.lastSeenTimestamp DESC
        """,
    )
    fun getEnrichedAnnounces(): Flow<List<EnrichedAnnounce>>

    /**
     * Get lightweight announce data only for peers that have location entries.
     *
     * Used by MapViewModel to resolve display names and icons for map markers
     * without loading the full announce table. Scoped via subquery on
     * received_locations to avoid CursorWindow overflow on large databases.
     */
    @Query(
        """
        SELECT
            a.destinationHash,
            a.peerName,
            a.publicKey,
            pi.iconName as iconName,
            pi.foregroundColor as iconForegroundColor,
            pi.backgroundColor as iconBackgroundColor
        FROM announces a
        LEFT JOIN peer_icons pi ON a.destinationHash = pi.destinationHash
        WHERE lower(a.destinationHash) IN (SELECT DISTINCT lower(senderHash) FROM received_locations)
        """,
    )
    fun getAnnouncesForLocationSenders(): Flow<List<MapAnnounceLookup>>

    /**
     * Search announces with icon data by peer name or destination hash.
     */
    @Query(
        """
        SELECT
            a.destinationHash,
            a.peerName,
            a.publicKey,
            a.appData,
            a.hops,
            a.lastSeenTimestamp,
            a.nodeType,
            a.receivingInterface,
            a.receivingInterfaceType,
            a.aspect,
            a.isFavorite,
            a.favoritedTimestamp,
            a.stampCost,
            a.stampCostFlexibility,
            a.peeringCost,
            a.propagationTransferLimitKb,
            (
                SELECT GROUP_CONCAT(DISTINCT s.interfaceType)
                FROM announce_interface_sightings s
                WHERE s.destinationHash = a.destinationHash
                AND s.lastSeenTimestamp >= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 - 2592000000)
            ) AS recentInterfaceTypes,
            pi.iconName as iconName,
            pi.foregroundColor as iconForegroundColor,
            pi.backgroundColor as iconBackgroundColor
        FROM announces a
        LEFT JOIN peer_icons pi ON a.destinationHash = pi.destinationHash
        WHERE (a.peerName LIKE '%' || :query || '%' OR a.destinationHash LIKE '%' || :query || '%')
        ORDER BY a.lastSeenTimestamp DESC
        """,
    )
    fun searchEnrichedAnnounces(query: String): Flow<List<EnrichedAnnounce>>

    /**
     * Search only LXMF delivery announces by peer name or destination hash,
     * with icon data and the row cap applied in SQL.
     */
    @Query(
        """
        SELECT
            a.destinationHash,
            a.peerName,
            a.publicKey,
            a.appData,
            a.hops,
            a.lastSeenTimestamp,
            a.nodeType,
            a.receivingInterface,
            a.receivingInterfaceType,
            a.aspect,
            a.isFavorite,
            a.favoritedTimestamp,
            a.stampCost,
            a.stampCostFlexibility,
            a.peeringCost,
            a.propagationTransferLimitKb,
            (
                SELECT GROUP_CONCAT(DISTINCT s.interfaceType)
                FROM announce_interface_sightings s
                WHERE s.destinationHash = a.destinationHash
                AND s.lastSeenTimestamp >= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 - 2592000000)
            ) AS recentInterfaceTypes,
            pi.iconName as iconName,
            pi.foregroundColor as iconForegroundColor,
            pi.backgroundColor as iconBackgroundColor
        FROM announces a
        LEFT JOIN peer_icons pi ON a.destinationHash = pi.destinationHash
        WHERE a.aspect = 'lxmf.delivery'
          AND (a.peerName LIKE '%' || :query || '%' OR a.destinationHash LIKE '%' || :query || '%')
        ORDER BY a.lastSeenTimestamp DESC, a.destinationHash ASC
        LIMIT :limit
        """,
    )
    fun searchEnrichedLxmfDeliveryAnnounces(
        query: String,
        limit: Int,
    ): Flow<List<EnrichedAnnounce>>

    /**
     * Get announces filtered by node types with icon data.
     */
    @Query(
        """
        SELECT
            a.destinationHash,
            a.peerName,
            a.publicKey,
            a.appData,
            a.hops,
            a.lastSeenTimestamp,
            a.nodeType,
            a.receivingInterface,
            a.receivingInterfaceType,
            a.aspect,
            a.isFavorite,
            a.favoritedTimestamp,
            a.stampCost,
            a.stampCostFlexibility,
            a.peeringCost,
            a.propagationTransferLimitKb,
            (
                SELECT GROUP_CONCAT(DISTINCT s.interfaceType)
                FROM announce_interface_sightings s
                WHERE s.destinationHash = a.destinationHash
                AND s.lastSeenTimestamp >= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 - 2592000000)
            ) AS recentInterfaceTypes,
            pi.iconName as iconName,
            pi.foregroundColor as iconForegroundColor,
            pi.backgroundColor as iconBackgroundColor
        FROM announces a
        LEFT JOIN peer_icons pi ON a.destinationHash = pi.destinationHash
        WHERE a.nodeType IN (:nodeTypes)
        AND (a.nodeType != 'PROPAGATION_NODE' OR a.stampCostFlexibility IS NOT NULL)
        ORDER BY a.lastSeenTimestamp DESC
        """,
    )
    fun getEnrichedAnnouncesByTypes(nodeTypes: List<String>): Flow<List<EnrichedAnnounce>>

    /**
     * Get a specific announce with icon data as Flow.
     */
    @Query(
        """
        SELECT
            a.destinationHash,
            a.peerName,
            a.publicKey,
            a.appData,
            a.hops,
            a.lastSeenTimestamp,
            a.nodeType,
            a.receivingInterface,
            a.receivingInterfaceType,
            a.aspect,
            a.isFavorite,
            a.favoritedTimestamp,
            a.stampCost,
            a.stampCostFlexibility,
            a.peeringCost,
            a.propagationTransferLimitKb,
            (
                SELECT GROUP_CONCAT(DISTINCT s.interfaceType)
                FROM announce_interface_sightings s
                WHERE s.destinationHash = a.destinationHash
                AND s.lastSeenTimestamp >= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 - 2592000000)
            ) AS recentInterfaceTypes,
            pi.iconName as iconName,
            pi.foregroundColor as iconForegroundColor,
            pi.backgroundColor as iconBackgroundColor
        FROM announces a
        LEFT JOIN peer_icons pi ON a.destinationHash = pi.destinationHash
        WHERE a.destinationHash = :destinationHash
        """,
    )
    fun getEnrichedAnnounceFlow(destinationHash: String): Flow<EnrichedAnnounce?>

    /**
     * Get top propagation nodes with icon data for relay selection.
     */
    @Query(
        """
        SELECT
            a.destinationHash,
            a.peerName,
            a.publicKey,
            a.appData,
            a.hops,
            a.lastSeenTimestamp,
            a.nodeType,
            a.receivingInterface,
            a.receivingInterfaceType,
            a.aspect,
            a.isFavorite,
            a.favoritedTimestamp,
            a.stampCost,
            a.stampCostFlexibility,
            a.peeringCost,
            a.propagationTransferLimitKb,
            (
                SELECT GROUP_CONCAT(DISTINCT s.interfaceType)
                FROM announce_interface_sightings s
                WHERE s.destinationHash = a.destinationHash
                AND s.lastSeenTimestamp >= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 - 2592000000)
            ) AS recentInterfaceTypes,
            pi.iconName as iconName,
            pi.foregroundColor as iconForegroundColor,
            pi.backgroundColor as iconBackgroundColor
        FROM announces a
        LEFT JOIN peer_icons pi ON a.destinationHash = pi.destinationHash
        WHERE a.nodeType = 'PROPAGATION_NODE'
        AND a.stampCostFlexibility IS NOT NULL
        ORDER BY
            a.hops ASC,
            CASE WHEN a.propagationTransferLimitKb IS NULL THEN 1 ELSE 0 END,
            a.propagationTransferLimitKb DESC,
            a.lastSeenTimestamp DESC
        LIMIT :limit
        """,
    )
    fun getEnrichedTopPropagationNodes(limit: Int = 10): Flow<List<EnrichedAnnounce>>

    /**
     * Get the propagation nodes the active identity has saved as contacts (starred via the
     * "Save peer" button), enriched exactly like [getEnrichedTopPropagationNodes] so the
     * preferred-nodes "Saved relays" tab can render them. Unlike the top-N query this is scoped
     * to the caller's saved contacts, so it surfaces the relays the user actually chose to keep
     * rather than only the nearest anonymous nodes.
     */
    @Query(
        """
        SELECT
            a.destinationHash,
            a.peerName,
            a.publicKey,
            a.appData,
            a.hops,
            a.lastSeenTimestamp,
            a.nodeType,
            a.receivingInterface,
            a.receivingInterfaceType,
            a.aspect,
            a.isFavorite,
            a.favoritedTimestamp,
            a.stampCost,
            a.stampCostFlexibility,
            a.peeringCost,
            a.propagationTransferLimitKb,
            (
                SELECT GROUP_CONCAT(DISTINCT s.interfaceType)
                FROM announce_interface_sightings s
                WHERE s.destinationHash = a.destinationHash
                AND s.lastSeenTimestamp >= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 - 2592000000)
            ) AS recentInterfaceTypes,
            pi.iconName as iconName,
            pi.foregroundColor as iconForegroundColor,
            pi.backgroundColor as iconBackgroundColor
        FROM contacts c
        INNER JOIN announces a ON a.destinationHash = c.destinationHash
        LEFT JOIN peer_icons pi ON a.destinationHash = pi.destinationHash
        WHERE c.identityHash = :identityHash
        AND a.nodeType = 'PROPAGATION_NODE'
        ORDER BY
            c.isMyRelay DESC,
            a.hops ASC,
            a.lastSeenTimestamp DESC
        """,
    )
    fun getEnrichedSavedPropagationNodes(identityHash: String): Flow<List<EnrichedAnnounce>>

    // Announce stream paging (keyset/seek pagination)
    //
    // Room-generated PagingSources invalidate themselves on every write to the observed
    // tables, and a Paging refresh always restarts at row 0 and replaces every loaded page.
    // For the announce stream that meant any incoming announce collapsed a deeply scrolled
    // list (GH issue #1166). These queries back the app-owned
    // [network.columba.app.data.repository.AnnouncePagingSource]: paging is keyset-based on
    // the list's total order (lastSeenTimestamp DESC, destinationHash ASC) and only re-runs
    // when the ViewModel explicitly starts a new generation.

    /**
     * One page below the cursor (older rows), in list order (newest first). A null cursor
     * is the first page.
     *
     * Keyset paging, not a Room `@Query` PagingSource: Room invalidates generated paging
     * sources on every announce write, which replaces all presented pages and loses the
     * viewport (GH #1166). Here rows that arrive at the top cannot move loaded pages.
     */
    @Query(
        """
        SELECT
            a.destinationHash,
            a.peerName,
            a.publicKey,
            a.appData,
            a.hops,
            a.lastSeenTimestamp,
            a.nodeType,
            a.receivingInterface,
            a.receivingInterfaceType,
            a.aspect,
            a.isFavorite,
            a.favoritedTimestamp,
            a.stampCost,
            a.stampCostFlexibility,
            a.peeringCost,
            a.propagationTransferLimitKb,
            (
                SELECT GROUP_CONCAT(DISTINCT s.interfaceType)
                FROM announce_interface_sightings s
                WHERE s.destinationHash = a.destinationHash
                AND s.lastSeenTimestamp >= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 - 2592000000)
            ) AS recentInterfaceTypes,
            pi.iconName as iconName,
            pi.foregroundColor as iconForegroundColor,
            pi.backgroundColor as iconBackgroundColor
        FROM announces a
        LEFT JOIN peer_icons pi ON a.destinationHash = pi.destinationHash
        WHERE (:nodeTypeCount = 0 OR a.nodeType IN (:nodeTypes))
        AND (:query = '' OR a.peerName LIKE '%' || :query || '%' OR a.destinationHash LIKE '%' || :query || '%')
        AND (a.nodeType != 'PROPAGATION_NODE' OR a.stampCostFlexibility IS NOT NULL)
        AND (
            :interfaceTypeCount = 0 OR
            a.receivingInterfaceType IN (:interfaceTypes) OR EXISTS (
                SELECT 1 FROM announce_interface_sightings filter_sighting
                WHERE filter_sighting.destinationHash = a.destinationHash
                AND filter_sighting.interfaceType IN (:interfaceTypes)
                AND filter_sighting.lastSeenTimestamp >= (strftime('%s', 'now') * 1000) - 2592000000
            )
        )
        AND (
            :cursorTimestamp IS NULL
            OR a.lastSeenTimestamp < :cursorTimestamp
            OR (a.lastSeenTimestamp = :cursorTimestamp AND a.destinationHash > :cursorHash)
        )
        ORDER BY a.lastSeenTimestamp DESC, a.destinationHash ASC
        LIMIT :limit
        """,
    )
    @Suppress("LongParameterList") // SQL keyset filter and cursor halves are all bind params
    suspend fun getAnnouncesOlderPage(
        nodeTypes: List<String>,
        nodeTypeCount: Int,
        query: String,
        interfaceTypes: List<String>,
        interfaceTypeCount: Int,
        cursorTimestamp: Long?,
        cursorHash: String?,
        limit: Int,
    ): List<EnrichedAnnounce>

    /**
     * One page above the cursor (newer rows), nearest first, so the LIMIT keeps the rows
     * adjacent to the cursor. The paging source reverses the page into list order.
     */
    @Query(
        """
        SELECT
            a.destinationHash,
            a.peerName,
            a.publicKey,
            a.appData,
            a.hops,
            a.lastSeenTimestamp,
            a.nodeType,
            a.receivingInterface,
            a.receivingInterfaceType,
            a.aspect,
            a.isFavorite,
            a.favoritedTimestamp,
            a.stampCost,
            a.stampCostFlexibility,
            a.peeringCost,
            a.propagationTransferLimitKb,
            (
                SELECT GROUP_CONCAT(DISTINCT s.interfaceType)
                FROM announce_interface_sightings s
                WHERE s.destinationHash = a.destinationHash
                AND s.lastSeenTimestamp >= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 - 2592000000)
            ) AS recentInterfaceTypes,
            pi.iconName as iconName,
            pi.foregroundColor as iconForegroundColor,
            pi.backgroundColor as iconBackgroundColor
        FROM announces a
        LEFT JOIN peer_icons pi ON a.destinationHash = pi.destinationHash
        WHERE (:nodeTypeCount = 0 OR a.nodeType IN (:nodeTypes))
        AND (:query = '' OR a.peerName LIKE '%' || :query || '%' OR a.destinationHash LIKE '%' || :query || '%')
        AND (a.nodeType != 'PROPAGATION_NODE' OR a.stampCostFlexibility IS NOT NULL)
        AND (
            :interfaceTypeCount = 0 OR
            a.receivingInterfaceType IN (:interfaceTypes) OR EXISTS (
                SELECT 1 FROM announce_interface_sightings filter_sighting
                WHERE filter_sighting.destinationHash = a.destinationHash
                AND filter_sighting.interfaceType IN (:interfaceTypes)
                AND filter_sighting.lastSeenTimestamp >= (strftime('%s', 'now') * 1000) - 2592000000
            )
        )
        AND (
            a.lastSeenTimestamp > :cursorTimestamp
            OR (a.lastSeenTimestamp = :cursorTimestamp AND a.destinationHash < :cursorHash)
        )
        ORDER BY a.lastSeenTimestamp ASC, a.destinationHash DESC
        LIMIT :limit
        """,
    )
    @Suppress("LongParameterList") // SQL keyset filter and cursor halves are all bind params
    suspend fun getAnnouncesNewerPage(
        nodeTypes: List<String>,
        nodeTypeCount: Int,
        query: String,
        interfaceTypes: List<String>,
        interfaceTypeCount: Int,
        cursorTimestamp: Long,
        cursorHash: String,
        limit: Int,
    ): List<EnrichedAnnounce>

    /**
@@
     * The row that sorts first among the rows the current filters can show: the boundary of
     * the first page, using the paging order (`lastSeenTimestamp DESC, destinationHash ASC`).
     * Null when the filtered stream is empty. The "N new announces" counter compares against
     * this key, so every counted row provably belongs above it on the reloaded first page.
     */
    @Query(
        """
        SELECT a.lastSeenTimestamp AS lastSeenTimestamp, a.destinationHash AS destinationHash
        FROM announces a
        WHERE (:nodeTypeCount = 0 OR a.nodeType IN (:nodeTypes))
        AND (:query = '' OR a.peerName LIKE '%' || :query || '%' OR a.destinationHash LIKE '%' || :query || '%')
        AND (a.nodeType != 'PROPAGATION_NODE' OR a.stampCostFlexibility IS NOT NULL)
        AND (
            :interfaceTypeCount = 0 OR
            a.receivingInterfaceType IN (:interfaceTypes) OR EXISTS (
                SELECT 1 FROM announce_interface_sightings filter_sighting
                WHERE filter_sighting.destinationHash = a.destinationHash
                AND filter_sighting.interfaceType IN (:interfaceTypes)
                AND filter_sighting.lastSeenTimestamp >= (strftime('%s', 'now') * 1000) - 2592000000
            )
        )
        ORDER BY a.lastSeenTimestamp DESC, a.destinationHash ASC
        LIMIT 1
        """,
    )
    suspend fun getArrivalFloor(
        nodeTypes: List<String>,
        nodeTypeCount: Int,
        query: String,
        interfaceTypes: List<String>,
        interfaceTypeCount: Int,
    ): AnnounceArrivalMarker?

    /**
     * Live count of rows the current filters can show that sort strictly above the generation's
     * floor key. Same comparison as the paging order, so the count is exactly the set of cards
     * revealed at the top by a reload. Backs the "N new announces" affordance while frozen.
     */
    @Query(
        """
        SELECT COUNT(*)
        FROM announces a
        WHERE (
            a.lastSeenTimestamp > COALESCE(:sinceTimestamp, -1)
            OR (a.lastSeenTimestamp = :sinceTimestamp AND a.destinationHash < :sinceHash)
        )
        AND (:nodeTypeCount = 0 OR a.nodeType IN (:nodeTypes))
        AND (:query = '' OR a.peerName LIKE '%' || :query || '%' OR a.destinationHash LIKE '%' || :query || '%')
        AND (a.nodeType != 'PROPAGATION_NODE' OR a.stampCostFlexibility IS NOT NULL)
        AND (
            :interfaceTypeCount = 0 OR
            a.receivingInterfaceType IN (:interfaceTypes) OR EXISTS (
                SELECT 1 FROM announce_interface_sightings filter_sighting
                WHERE filter_sighting.destinationHash = a.destinationHash
                AND filter_sighting.interfaceType IN (:interfaceTypes)
                AND filter_sighting.lastSeenTimestamp >= (strftime('%s', 'now') * 1000) - 2592000000
            )
        )
        """,
    )
    fun observeAnnounceCountNewerThan(
        sinceTimestamp: Long?,
        sinceHash: String,
        nodeTypes: List<String>,
        nodeTypeCount: Int,
        query: String,
        interfaceTypes: List<String>,
        interfaceTypeCount: Int,
    ): Flow<Int>

    // Debug methods for troubleshooting

    /**
     * Get count of announces grouped by nodeType.
     * Used for debugging relay selection issues.
     * Returns Map with keys like "PEER", "NODE", "PROPAGATION_NODE"
     */
    @Query("SELECT nodeType, COUNT(*) as count FROM announces GROUP BY nodeType")
    suspend fun getNodeTypeCounts(): List<NodeTypeCount>
}

/**
 * Merge incoming metadata with the latest committed row while preserving favorites, a
 * previously learned name/limit and the distinction between supplied and missing fields.
 */
private fun mergePersistedMetadata(
    announce: AnnounceEntity,
    existing: AnnounceEntity?,
    incomingPeerName: String?,
): AnnounceEntity =
    announce.copy(
        peerName =
            PeerNameFallback.resolvePersistedName(
                incomingPeerName = incomingPeerName,
                existingPeerName = existing?.peerName,
                destinationHash = announce.destinationHash,
            ),
        isFavorite = existing?.isFavorite ?: announce.isFavorite,
        favoritedTimestamp = existing?.favoritedTimestamp ?: announce.favoritedTimestamp,
        propagationTransferLimitKb = announce.propagationTransferLimitKb ?: existing?.propagationTransferLimitKb,
    )

/**
 * Data class for nodeType count results.
 */
data class NodeTypeCount(
    val nodeType: String,
    val count: Int,
)

/**
 * Arrival floor of a paging generation: the sort key of the row at the top of the filtered
 * stream, i.e. the boundary of its first page.
 */
data class AnnounceArrivalMarker(
    val lastSeenTimestamp: Long,
    val destinationHash: String,
)
