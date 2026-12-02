package network.columba.app.data.db.dao

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import network.columba.app.data.db.entity.ConversationEntity
import network.columba.app.data.model.EnrichedConversation
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations WHERE identityHash = :identityHash ORDER BY lastMessageTimestamp DESC")
    fun getAllConversations(identityHash: String): Flow<List<ConversationEntity>>

    /**
     * Get enriched conversations with profile icon data and display names.
     * Combines conversation data with icon appearance from peer_icons table and nicknames from contacts.
     *
     * Display name priority (via COALESCE):
     * 1. contacts.customNickname - User-set nickname (highest priority)
     * 2. announces.peerName - Network broadcast name
     * 3. conversations.peerName - Snapshot from conversation creation
     * 4. conversations.peerHash - Fallback to hash (never null)
     *
     * Icons come from peer_icons table (populated from LXMF messages), not from announces
     * (which are a Reticulum concept and don't contain icon data).
     */
    @Query(
        """
        SELECT
            c.peerHash,
            c.peerName,
            COALESCE(ct.customNickname, a.peerName, c.peerName, c.peerHash) as displayName,
            c.peerPublicKey,
            c.lastMessage,
            c.lastMessageTimestamp,
            c.unreadCount,
            c.lastMessageThreadId,
            pi.iconName as iconName,
            pi.foregroundColor as iconForegroundColor,
            pi.backgroundColor as iconBackgroundColor
        FROM conversations c
        LEFT JOIN announces a ON c.peerHash = a.destinationHash
        LEFT JOIN contacts ct ON c.peerHash = ct.destinationHash AND c.identityHash = ct.identityHash
        LEFT JOIN peer_icons pi ON c.peerHash = pi.destinationHash
        WHERE c.identityHash = :identityHash
            AND NOT EXISTS (
                SELECT 1 FROM blocked_peers bp
                WHERE bp.peerHash = c.peerHash AND bp.identityHash = c.identityHash
            )
        ORDER BY c.lastMessageTimestamp DESC
        """,
    )
    fun getEnrichedConversations(identityHash: String): Flow<List<EnrichedConversation>>

    /**
     * Search enriched conversations by display name (nickname, announce name, or peer name).
     * Searches across all name sources for better discoverability.
     */
    @Query(
        """
        SELECT
            c.peerHash,
            c.peerName,
            COALESCE(ct.customNickname, a.peerName, c.peerName, c.peerHash) as displayName,
            c.peerPublicKey,
            c.lastMessage,
            c.lastMessageTimestamp,
            c.unreadCount,
            c.lastMessageThreadId,
            pi.iconName as iconName,
            pi.foregroundColor as iconForegroundColor,
            pi.backgroundColor as iconBackgroundColor
        FROM conversations c
        LEFT JOIN announces a ON c.peerHash = a.destinationHash
        LEFT JOIN contacts ct ON c.peerHash = ct.destinationHash AND c.identityHash = ct.identityHash
        LEFT JOIN peer_icons pi ON c.peerHash = pi.destinationHash
        WHERE c.identityHash = :identityHash
            AND NOT EXISTS (
                SELECT 1 FROM blocked_peers bp
                WHERE bp.peerHash = c.peerHash AND bp.identityHash = c.identityHash
            )
            AND (ct.customNickname LIKE '%' || :query || '%'
                OR a.peerName LIKE '%' || :query || '%'
                OR c.peerName LIKE '%' || :query || '%'
                OR c.peerHash LIKE '%' || :query || '%')
        ORDER BY c.lastMessageTimestamp DESC
        """,
    )
    fun searchEnrichedConversations(
        identityHash: String,
        query: String,
    ): Flow<List<EnrichedConversation>>

    @Query(
        """
        SELECT * FROM conversations
        WHERE identityHash = :identityHash AND peerName LIKE '%' || :query || '%'
        ORDER BY lastMessageTimestamp DESC
        """,
    )
    fun searchConversations(
        identityHash: String,
        query: String,
    ): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE peerHash = :peerHash AND identityHash = :identityHash")
    suspend fun getConversation(
        peerHash: String,
        identityHash: String,
    ): ConversationEntity?

    /**
     * All (peerHash, peerName) pairs across every identity — used by the
     * map screen to resolve display names for peers we have a chat row
     * for but who aren't in contacts and don't have a current announce.
     *
     * Not scoped to identity because the map surface shows locations
     * from any identity's peers (mirroring `getLatestLocationsPerSenderUnfiltered`).
     * One row per (peerHash, identityHash) tuple — callers dedupe on
     * peerHash. Excludes rows with blank peerNames since those are
     * placeholders not worth surfacing.
     */
    @Query(
        """
        SELECT DISTINCT peerHash, peerName FROM conversations
        WHERE peerName IS NOT NULL AND TRIM(peerName) != ''
        """,
    )
    fun getAllPeerNameLookups(): Flow<List<ConversationPeerNameLookup>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversation(conversation: ConversationEntity)

    /**
     * Insert a conversation only when it does not exist yet.
     *
     * Used before creating a `threads` row on a peer that has no conversation
     * yet (`Start Chat` opens the message screen without one, and `threads`
     * has a composite FK onto `conversations`). IGNORE — not REPLACE — so a
     * message landing at the same time keeps its name, preview and unread
     * count instead of being overwritten by the placeholder row.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertConversationIgnore(conversation: ConversationEntity)

    @Update
    suspend fun updateConversation(conversation: ConversationEntity)

    /**
     * Point every conversation's preview thread at its own newest message.
     *
     * `lastMessageThreadId` is written together with the preview by the message
     * in `ConversationRepository`; a bulk import lands conversation rows and
     * message rows separately, so the pairing only becomes knowable after the
     * messages exist. Save order is unrecoverable here, so newest-timestamp is
     * the proxy, and Main (NULL) stays the result when Main owns it.
     */
    @Query(
        """
        UPDATE conversations SET lastMessageThreadId = (
            SELECT m.threadId FROM messages m
            WHERE m.conversationHash = conversations.peerHash
                AND m.identityHash = conversations.identityHash
            ORDER BY COALESCE(m.receivedAt, m.timestamp) DESC LIMIT 1
        )
        """,
    )
    suspend fun backfillLastMessageThreadIds()

    @Delete
    suspend fun deleteConversation(conversation: ConversationEntity)

    @Query("DELETE FROM conversations WHERE peerHash = :peerHash AND identityHash = :identityHash")
    suspend fun deleteConversationByKey(
        peerHash: String,
        identityHash: String,
    )

    @Query(
        """
        UPDATE conversations SET unreadCount = 0, lastSeenTimestamp = :timestamp
        WHERE peerHash = :peerHash AND identityHash = :identityHash
        """,
    )
    suspend fun markAsRead(
        peerHash: String,
        identityHash: String,
        timestamp: Long = System.currentTimeMillis(),
    )

    @Query(
        """
        UPDATE conversations SET unreadCount = unreadCount + 1
        WHERE peerHash = :peerHash AND identityHash = :identityHash
        """,
    )
    suspend fun incrementUnreadCount(
        peerHash: String,
        identityHash: String,
    )

    @Query(
        """
        UPDATE conversations SET peerName = :peerName
        WHERE peerHash = :peerHash AND identityHash = :identityHash
        """,
    )
    suspend fun updatePeerName(
        peerHash: String,
        identityHash: String,
        peerName: String,
    )

    @Query("SELECT * FROM conversations WHERE identityHash = :identityHash")
    suspend fun getAllConversationsList(identityHash: String): List<ConversationEntity>

    @Query(
        """
        SELECT peerHash FROM conversations
        WHERE identityHash = :identityHash
        ORDER BY lastMessageTimestamp DESC
        LIMIT :limit
        """,
    )
    suspend fun getRecentPeerHashes(
        identityHash: String,
        limit: Int,
    ): List<String>

    /**
     * Bulk insert conversations (for import).
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversations(conversations: List<ConversationEntity>)
}

/**
 * Lightweight projection used by [ConversationDao.getAllPeerNameLookups].
 * Public-by-design — the map screen ingests the flow directly through the
 * DAO without a repository layer (mirrors how contacts and announces feed
 * the same `combine` block).
 */
data class ConversationPeerNameLookup(
    val peerHash: String,
    val peerName: String,
)
