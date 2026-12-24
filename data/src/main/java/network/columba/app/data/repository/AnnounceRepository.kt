package network.columba.app.data.repository

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import network.columba.app.data.db.dao.AnnounceArrivalMarker
import network.columba.app.data.db.dao.AnnounceDao
import network.columba.app.data.db.entity.AnnounceEntity
import network.columba.app.data.db.entity.AnnounceInterfaceSightingEntity
import network.columba.app.data.model.EnrichedAnnounce
import network.columba.app.data.model.InterfaceType
import network.columba.app.data.util.HashUtils
import network.columba.app.data.util.PeerNameFallback
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Data class representing an announce for UI layer
 */
@androidx.compose.runtime.Stable
data class Announce(
    val destinationHash: String,
    val peerName: String,
    val publicKey: ByteArray,
    val appData: ByteArray?,
    val hops: Int,
    val lastSeenTimestamp: Long,
    val nodeType: String,
    val receivingInterface: String? = null,
    val receivingInterfaceType: String? = null,
    val aspect: String? = null, // Destination aspect (e.g., "lxmf.delivery", "lxst.telephony")
    val isFavorite: Boolean = false,
    val favoritedTimestamp: Long? = null,
    val stampCost: Int? = null, // Stamp cost for message delivery
    val stampCostFlexibility: Int? = null, // Flexibility range for propagation nodes
    val peeringCost: Int? = null, // Peering cost for propagation nodes
    val iconName: String? = null, // Icon name (e.g., Material icon name)
    val iconForegroundColor: String? = null, // Hex RGB e.g., "FFFFFF"
    val iconBackgroundColor: String? = null, // Hex RGB e.g., "1E88E5"
    val propagationTransferLimitKb: Int? = null, // Per-message size limit for propagation nodes (in KB)
    val recentInterfaceTypes: Set<InterfaceType> = emptySet(),
) {
    @Suppress("CyclomaticComplexMethod")
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as Announce

        if (destinationHash != other.destinationHash) return false
        if (peerName != other.peerName) return false
        if (!publicKey.contentEquals(other.publicKey)) return false
        if (appData != null) {
            if (other.appData == null) return false
            if (!appData.contentEquals(other.appData)) return false
        } else if (other.appData != null) {
            return false
        }
        if (hops != other.hops) return false
        if (lastSeenTimestamp != other.lastSeenTimestamp) return false
        if (nodeType != other.nodeType) return false
        if (receivingInterface != other.receivingInterface) return false
        if (receivingInterfaceType != other.receivingInterfaceType) return false
        if (isFavorite != other.isFavorite) return false
        if (favoritedTimestamp != other.favoritedTimestamp) return false
        if (stampCost != other.stampCost) return false
        if (stampCostFlexibility != other.stampCostFlexibility) return false
        if (peeringCost != other.peeringCost) return false
        if (iconName != other.iconName) return false
        if (iconForegroundColor != other.iconForegroundColor) return false
        if (iconBackgroundColor != other.iconBackgroundColor) return false
        if (propagationTransferLimitKb != other.propagationTransferLimitKb) return false
        if (recentInterfaceTypes != other.recentInterfaceTypes) return false

        return true
    }

    override fun hashCode(): Int {
        var result = destinationHash.hashCode()
        result = 31 * result + peerName.hashCode()
        result = 31 * result + publicKey.contentHashCode()
        result = 31 * result + (appData?.contentHashCode() ?: 0)
        result = 31 * result + hops
        result = 31 * result + lastSeenTimestamp.hashCode()
        result = 31 * result + nodeType.hashCode()
        result = 31 * result + (receivingInterface?.hashCode() ?: 0)
        result = 31 * result + (receivingInterfaceType?.hashCode() ?: 0)
        result = 31 * result + isFavorite.hashCode()
        result = 31 * result + (favoritedTimestamp?.hashCode() ?: 0)
        result = 31 * result + (stampCost?.hashCode() ?: 0)
        result = 31 * result + (stampCostFlexibility?.hashCode() ?: 0)
        result = 31 * result + (peeringCost?.hashCode() ?: 0)
        result = 31 * result + (iconName?.hashCode() ?: 0)
        result = 31 * result + (iconForegroundColor?.hashCode() ?: 0)
        result = 31 * result + (iconBackgroundColor?.hashCode() ?: 0)
        result = 31 * result + (propagationTransferLimitKb?.hashCode() ?: 0)
        result = 31 * result + recentInterfaceTypes.hashCode()
        return result
    }
}

/** A recent Reticulum-selected path for a destination and interface type. */
data class AnnounceInterfaceSighting(
    val interfaceType: InterfaceType,
    val receivingInterface: String?,
    val lastSeenTimestamp: Long,
    val hops: Int,
)

/**
 * Repository for managing network announces.
 * Announces are global (not identity-scoped) since they represent
 * other peers on the network regardless of which local identity is active.
 */
@Singleton
class AnnounceRepository
    @Inject
    constructor(
        private val announceDao: AnnounceDao,
    ) {
        companion object {
            const val RECENT_INTERFACE_WINDOW_MS = 30L * 24 * 60 * 60 * 1000
            private const val LXST_TELEPHONY_ASPECT = "lxst.telephony"
        }

        /**
         * Get all announces as a Flow, sorted by most recently seen.
         * Automatically updates UI when announces are added or updated.
         * Includes icon data from peer_icons table (LXMF message appearances).
         */
        fun getAnnounces(): Flow<List<Announce>> =
            announceDao.getEnrichedAnnounces().map { enriched ->
                enriched.map { it.toAnnounce() }
            }

        /**
         * Search announces by peer name or destination hash.
         * Automatically updates UI when matching announces are added or updated.
         * Includes icon data from peer_icons table.
         */
        fun searchAnnounces(query: String): Flow<List<Announce>> =
            announceDao.searchEnrichedAnnounces(query).map { enriched ->
                enriched.map { it.toAnnounce() }
            }

        /**
         * Search announces of [aspects] by peer name or destination hash.
         * The row cap is applied in SQL and results include icon data from peer_icons.
         */
        fun searchAnnouncesByAspects(
            query: String,
            aspects: List<String>,
            limit: Int,
        ): Flow<List<Announce>> =
            announceDao.searchEnrichedAnnouncesByAspects(query, aspects, limit).map { enriched ->
                enriched.map { it.toAnnounce() }
            }

        /**
         * Get announces filtered by node types as a Flow, sorted by most recently seen.
         * Automatically updates UI when announces are added or updated.
         * Includes icon data from peer_icons table.
         * @param nodeTypes List of node types to include (e.g., ["PEER", "NODE"])
         */
        fun getAnnouncesByTypes(nodeTypes: List<String>): Flow<List<Announce>> =
            announceDao.getEnrichedAnnouncesByTypes(nodeTypes).map { enriched ->
                enriched.map { it.toAnnounce() }
            }

        /**
         * Get top propagation nodes sorted by hop count (ascending).
         * Optimized query with LIMIT in SQL - only fetches the requested number of rows.
         * Used for relay selection UI. Includes icon data from peer_icons table.
         *
         * @param limit Maximum number of nodes to return (default 10)
         * @return Flow of propagation node announces sorted by nearest first
         */
        fun getTopPropagationNodes(limit: Int = 10): Flow<List<Announce>> =
            announceDao.getEnrichedTopPropagationNodes(limit).map { enriched ->
                enriched.map { it.toAnnounce() }
            }

        /**
         * Get the propagation nodes the given identity has saved as contacts (starred via the
         * "Save peer" button), for the preferred-nodes "Saved relays" tab. Scoped to that
         * identity's saved relays rather than the nearest anonymous nodes.
         */
        fun getSavedPropagationNodes(identityHash: String): Flow<List<Announce>> =
            announceDao.getEnrichedSavedPropagationNodes(identityHash).map { enriched ->
                enriched.map { it.toAnnounce() }
            }

        /**
         * Get announces with pagination support, combining node type filtering, search
         * query, and interface filtering. Initial load: 30 items, page size: 30 items,
         * prefetch distance: 10 items. Includes icon data from peer_icons table.
         *
         * Backed by [AnnouncePagingSource], which does not self-invalidate: the list only
         * reloads when the caller starts a new generation. That keeps the loaded pages
         * (and therefore the scroll position) intact while announces keep arriving.
         *
         * @param nodeTypes List of node types to filter by (empty = all types)
         * @param searchQuery Search query (empty = no search filter)
         * @param interfaceTypes Interface storage names to filter by (empty = no filter)
         * @return Flow of PagingData for infinite scroll
         */
        fun getAnnouncesPaged(
            nodeTypes: List<String>,
            searchQuery: String,
            interfaceTypes: List<String> = emptyList(),
        ): Flow<PagingData<Announce>> =
            Pager(
                config =
                    PagingConfig(
                        pageSize = 30,
                        initialLoadSize = 30,
                        prefetchDistance = 10,
                        enablePlaceholders = false,
                    ),
                pagingSourceFactory = {
                    AnnouncePagingSource(
                        announceDao = announceDao,
                        nodeTypes = nodeTypes,
                        searchQuery = searchQuery,
                        interfaceTypes = interfaceTypes,
                    )
                },
            ).flow.map { pagingData ->
                pagingData.map { enriched -> enriched.toAnnounce() }
            }

        /**
         * Sort key of the row at the top of the filtered stream, used as the floor for the
         * "N new announces" counter. Null when the filtered stream is empty.
         */
        suspend fun getArrivalFloor(
            nodeTypes: List<String>,
            searchQuery: String,
            interfaceTypes: List<String>,
        ): AnnounceArrivalMarker? =
            announceDao.getArrivalFloor(
                nodeTypes = nodeTypes,
                nodeTypeCount = nodeTypes.size,
                query = searchQuery,
                interfaceTypes = interfaceTypes,
                interfaceTypeCount = interfaceTypes.size,
            )

        /**
         * Live count of announces that sort above the floor and that the current filters can
         * show. Re-emits on announce writes so the UI can advertise arrivals while frozen.
         * A null [sinceTimestamp] counts every matching row, including metadata-only rows
         * whose last-seen timestamp stays 0.
         */
        @Suppress("LongParameterList") // Filter halves plus the floor key are bind params
        fun observeAnnounceCountNewerThan(
            sinceTimestamp: Long?,
            sinceHash: String,
            nodeTypes: List<String>,
            searchQuery: String,
            interfaceTypes: List<String>,
        ): Flow<Int> =
            announceDao.observeAnnounceCountNewerThan(
                sinceTimestamp = sinceTimestamp,
                sinceHash = sinceHash,
                nodeTypes = nodeTypes,
                nodeTypeCount = nodeTypes.size,
                query = searchQuery,
                interfaceTypes = interfaceTypes,
                interfaceTypeCount = interfaceTypes.size,
            )

        /**
         * Get a specific announce by destination hash
         */
        suspend fun getAnnounce(destinationHash: String): Announce? = announceDao.getAnnounce(destinationHash)?.toAnnounce()

        /**
         * Find an announce by identity hash.
         * Identity hash is the first 16 bytes of SHA256(public_key).
         * This is useful for LXST calls where we receive identity hash instead of destination hash.
         */
        suspend fun findByIdentityHash(identityHash: String): Announce? = announceDao.getAnnounceByIdentityHash(identityHash.lowercase())?.toAnnounce()

        /**
         * Most recently seen announce of [aspect] for [identityHash].
         */
        suspend fun findAnnounceByIdentityHash(
            identityHash: String,
            aspect: String,
        ): Announce? {
            val entity = announceDao.getAnnounceByIdentityHashAndAspect(identityHash.lowercase(), aspect) ?: return null
            return announceDao
                .getEnrichedAnnounceFlow(entity.destinationHash)
                .firstOrNull()
                ?.toAnnounce()
                ?: entity.toAnnounce()
        }

        suspend fun findAnnounceByDestinationHashAndAspect(
            destinationHash: String,
            aspect: String,
        ): Announce? = getAnnounceFlow(destinationHash.lowercase()).firstOrNull()?.takeIf { it.aspect == aspect }

        /** Telephony announce for a caller identity hash; used to cross-link call details. */
        suspend fun findTelephonyByIdentityHash(identityHash: String): Announce? =
            findAnnounceByIdentityHash(identityHash, LXST_TELEPHONY_ASPECT)

        /**
         * Save or update an announce. If an announce with the same destinationHash
         * already exists, it will be updated with the new timestamp, effectively
         * moving it to the top of the list. Preserves favorite status when updating.
         *
         * @param destinationHash Hex string of the destination hash
         * @param peerName Display name for this peer
         * @param publicKey Public key bytes
         * @param appData App data from announce
         * @param hops Number of hops to reach this peer
         * @param timestamp When this announce was seen
         * @param nodeType Type of node ("NODE", "PEER", or "PROPAGATION_NODE")
         * @param receivingInterface Name of the interface through which the announce was received
         */
        @Suppress("LongParameterList")
        suspend fun saveAnnounce(
            destinationHash: String,
            peerName: String?,
            publicKey: ByteArray,
            appData: ByteArray?,
            hops: Int,
            timestamp: Long,
            nodeType: String,
            receivingInterface: String? = null,
            receivingInterfaceType: String? = null,
            aspect: String? = null,
            stampCost: Int? = null,
            stampCostFlexibility: Int? = null,
            peeringCost: Int? = null,
            propagationTransferLimitKb: Int? = null,
        ) {
            val normalizedHash = destinationHash.lowercase()
            // Favorite status is preserved inside the DAO transaction against the latest row.
            val canonicalInterfaceType = canonicalInterfaceType(receivingInterfaceType, receivingInterface)
            val entity =
                buildAnnounceEntity(
                    normalizedHash = normalizedHash,
                    peerName = peerName,
                    publicKey = publicKey,
                    appData = appData,
                    hops = hops,
                    lastSeenTimestamp = timestamp,
                    nodeType = nodeType,
                    receivingInterface = receivingInterface,
                    canonicalInterfaceType = canonicalInterfaceType,
                    aspect = aspect,
                    stampCost = stampCost,
                    stampCostFlexibility = stampCostFlexibility,
                    peeringCost = peeringCost,
                    propagationTransferLimitKb = propagationTransferLimitKb,
                )
            val sighting =
                AnnounceInterfaceSightingEntity(
                    destinationHash = normalizedHash,
                    interfaceType = canonicalInterfaceType.storageName,
                    receivingInterface = receivingInterface,
                    lastSeenTimestamp = timestamp,
                    hops = hops,
                )
            announceDao.upsertAnnounceWithSighting(entity, sighting, peerName)
        }

        /**
         * Save announce metadata without admitting a newer peer sighting.
         * Used for path responses and hashless announces: activity and sighting
         * last-seen timestamps stay unchanged. Preserves favorites and learned limits.
         */
        @Suppress("LongParameterList")
        suspend fun saveAnnounceMetadata(
            destinationHash: String,
            peerName: String?,
            publicKey: ByteArray,
            appData: ByteArray?,
            hops: Int,
            timestamp: Long,
            nodeType: String,
            receivingInterface: String? = null,
            receivingInterfaceType: String? = null,
            aspect: String? = null,
            stampCost: Int? = null,
            stampCostFlexibility: Int? = null,
            peeringCost: Int? = null,
            propagationTransferLimitKb: Int? = null,
        ): Unit =
            announceDao.upsertAnnounceMetadata(
                buildAnnounceEntity(
                    normalizedHash = destinationHash.lowercase(),
                    peerName = peerName,
                    publicKey = publicKey,
                    appData = appData,
                    hops = hops,
                    lastSeenTimestamp = 0L,
                    nodeType = nodeType,
                    receivingInterface = receivingInterface,
                    canonicalInterfaceType = canonicalInterfaceType(receivingInterfaceType, receivingInterface),
                    aspect = aspect,
                    stampCost = stampCost,
                    stampCostFlexibility = stampCostFlexibility,
                    peeringCost = peeringCost,
                    propagationTransferLimitKb = propagationTransferLimitKb,
                ),
                timestamp,
                peerName,
            )

        private fun canonicalInterfaceType(
            receivingInterfaceType: String?,
            receivingInterface: String?,
        ): InterfaceType {
            val declaredInterfaceType = InterfaceType.fromName(receivingInterfaceType)
            return declaredInterfaceType.takeUnless { it == InterfaceType.UNKNOWN }
                ?: InterfaceType.fromName(receivingInterface)
        }

        @Suppress("LongParameterList")
        private fun buildAnnounceEntity(
            normalizedHash: String,
            peerName: String?,
            publicKey: ByteArray,
            appData: ByteArray?,
            hops: Int,
            lastSeenTimestamp: Long,
            nodeType: String,
            receivingInterface: String?,
            canonicalInterfaceType: InterfaceType,
            aspect: String?,
            stampCost: Int?,
            stampCostFlexibility: Int?,
            peeringCost: Int?,
            propagationTransferLimitKb: Int?,
        ): AnnounceEntity =
            AnnounceEntity(
                destinationHash = normalizedHash,
                peerName = peerName ?: PeerNameFallback.formatHashAsFallback(normalizedHash),
                publicKey = publicKey,
                appData = appData,
                hops = hops,
                lastSeenTimestamp = lastSeenTimestamp,
                nodeType = nodeType,
                receivingInterface = receivingInterface,
                receivingInterfaceType = canonicalInterfaceType.storageName,
                aspect = aspect,
                isFavorite = false,
                favoritedTimestamp = null,
                stampCost = stampCost,
                stampCostFlexibility = stampCostFlexibility,
                peeringCost = peeringCost,
                propagationTransferLimitKb = propagationTransferLimitKb,
                computedIdentityHash = HashUtils.computeIdentityHash(publicKey),
            )

        fun getRecentInterfaceSightings(destinationHash: String): Flow<List<AnnounceInterfaceSighting>> =
            announceDao
                .getRecentInterfaceSightings(
                    destinationHash = destinationHash.lowercase(),
                    cutoffTime = System.currentTimeMillis() - RECENT_INTERFACE_WINDOW_MS,
                ).map { sightings ->
                    sightings.map { it.toInterfaceSighting() }
                }

        /**
         * Find all announces for the same identity, excluding a given destination hash.
         * Used for cross-linking telephony and messaging destinations of the same peer.
         */
        suspend fun getLinkedAnnounces(
            identityHash: String,
            excludeHash: String,
        ): List<Announce> = announceDao.getAnnouncesByIdentityHashExcluding(identityHash, excludeHash).map { it.toAnnounce() }

        /**
         * Reactive version: emits whenever linked announces for the same identity change.
         */
        fun getLinkedAnnouncesFlow(
            identityHash: String,
            excludeHash: String,
        ): Flow<List<Announce>> =
            announceDao.getAnnouncesByIdentityHashExcludingFlow(identityHash, excludeHash).map { entities ->
                entities.map { it.toAnnounce() }
            }

        /**
         * Delete an announce
         */
        suspend fun deleteAnnounce(destinationHash: String) {
            announceDao.deleteAnnounce(destinationHash)
        }

        /**
         * Check if an announce exists
         */
        suspend fun announceExists(destinationHash: String): Boolean = announceDao.announceExists(destinationHash)

        /**
         * Get total count of announces
         */
        suspend fun getAnnounceCount(): Int = announceDao.getAnnounceCount()

        /**
         * Get total count of announces as a Flow for reactive UI updates.
         */
        fun getAnnounceCountFlow(): Flow<Int> = announceDao.getAnnounceCountFlow()

        /**
         * Count announces that match the given path table hashes.
         * Filters to only count PEER and NODE types (excludes PROPAGATION_NODE).
         *
         * @param pathTableHashes List of destination hashes from RNS path table
         * @return Count of matching announces
         */
        suspend fun countReachableAnnounces(pathTableHashes: List<String>): Int {
            if (pathTableHashes.isEmpty()) {
                return 0
            }
            return announceDao.countReachableAnnounces(pathTableHashes)
        }

        /**
         * Set favorite status for an announce explicitly
         */
        suspend fun setFavorite(
            destinationHash: String,
            isFavorite: Boolean,
        ) {
            val timestamp = if (isFavorite) System.currentTimeMillis() else null
            announceDao.updateFavoriteStatus(destinationHash, isFavorite, timestamp)
        }

        /**
         * Get a specific announce as Flow (for observing favorite status changes).
         * Includes icon data from peer_icons table.
         */
        fun getAnnounceFlow(destinationHash: String): Flow<Announce?> =
            announceDao.getEnrichedAnnounceFlow(destinationHash).map { enriched ->
                enriched?.toAnnounce()
            }

        /**
         * Emit the announce of [aspect] for [destinationHash] as it lands; other aspects are ignored.
         */
        fun getAnnounceFlowByAspect(
            destinationHash: String,
            aspect: String,
        ): Flow<Announce> =
            getAnnounceFlow(destinationHash.lowercase()).mapNotNull { announce ->
                announce?.takeIf { it.aspect == aspect }
            }

        /**
         * Delete all announces (for testing/debugging)
         */
        suspend fun deleteAllAnnounces() {
            announceDao.deleteAllAnnounces()
        }

        /**
         * Delete all announces except those belonging to contacts of the specified identity.
         * Preserves contact announces so users can still open conversations with saved contacts.
         *
         * @param identityHash The identity hash to filter contacts by
         */
        suspend fun deleteAllAnnouncesExceptContacts(identityHash: String) {
            announceDao.deleteAllAnnouncesExceptContacts(identityHash)
        }

        /**
         * Delete announces older than [maxAgeMillis], preserving favorites and contacts.
         *
         * @param maxAgeMillis Maximum age in milliseconds; announces last seen longer ago than this are deleted
         * @return Number of deleted rows
         */
        suspend fun deleteStaleAnnounces(maxAgeMillis: Long): Int = announceDao.deleteStaleAnnounces(System.currentTimeMillis() - maxAgeMillis)

        /**
         * Get count of announces grouped by nodeType.
         * Used for debugging relay selection issues.
         * Returns list of (nodeType, count) pairs.
         */
        suspend fun getNodeTypeCounts(): List<Pair<String, Int>> = announceDao.getNodeTypeCounts().map { it.nodeType to it.count }

        // Note: This mapping is only used for non-UI operations (export, toggle favorite, etc.)
        // For UI display, use enriched queries that join peer_icons for icon data
        private fun AnnounceEntity.toAnnounce() =
            Announce(
                destinationHash = destinationHash,
                peerName = peerName,
                publicKey = publicKey,
                appData = appData,
                hops = hops,
                lastSeenTimestamp = lastSeenTimestamp,
                nodeType = nodeType,
                receivingInterface = receivingInterface,
                receivingInterfaceType = receivingInterfaceType,
                aspect = aspect,
                isFavorite = isFavorite,
                favoritedTimestamp = favoritedTimestamp,
                stampCost = stampCost,
                stampCostFlexibility = stampCostFlexibility,
                peeringCost = peeringCost,
                iconName = null, // Icon data now comes from peer_icons table via enriched queries
                iconForegroundColor = null,
                iconBackgroundColor = null,
                propagationTransferLimitKb = propagationTransferLimitKb,
                recentInterfaceTypes = setOf(InterfaceType.fromName(receivingInterfaceType ?: receivingInterface)),
            )

        private fun EnrichedAnnounce.toAnnounce() =
            Announce(
                destinationHash = destinationHash,
                peerName = peerName,
                publicKey = publicKey,
                appData = appData,
                hops = hops,
                lastSeenTimestamp = lastSeenTimestamp,
                nodeType = nodeType,
                receivingInterface = receivingInterface,
                receivingInterfaceType = receivingInterfaceType,
                aspect = aspect,
                isFavorite = isFavorite,
                favoritedTimestamp = favoritedTimestamp,
                stampCost = stampCost,
                stampCostFlexibility = stampCostFlexibility,
                peeringCost = peeringCost,
                iconName = iconName,
                iconForegroundColor = iconForegroundColor,
                iconBackgroundColor = iconBackgroundColor,
                propagationTransferLimitKb = propagationTransferLimitKb,
                recentInterfaceTypes =
                    recentInterfaceTypes
                        ?.split(',')
                        ?.filter(String::isNotBlank)
                        ?.mapTo(linkedSetOf(), InterfaceType::fromName)
                        .orEmpty(),
            )

        private fun AnnounceInterfaceSightingEntity.toInterfaceSighting() =
            AnnounceInterfaceSighting(
                interfaceType = InterfaceType.fromName(interfaceType),
                receivingInterface = receivingInterface,
                lastSeenTimestamp = lastSeenTimestamp,
                hops = hops,
            )
    }
