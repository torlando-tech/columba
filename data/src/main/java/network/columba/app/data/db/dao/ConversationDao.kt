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
     * Point restored conversations' preview at the thread of the message that
     * preview came from, for bundles that did not carry the pairing themselves
     * (`ConversationExport.lastMessageThreadId`, bundles before v10).
     *
     * The preview text is the link a bundle preserves: `lastMessage` is the
     * content of the previewing message, so the row carrying that text carries
     * the thread. A save stores the whole content and a delete rebuilds the
     * preview with `sanitizePreview`, keeping its first
     * `TextSanitizer.MAX_PREVIEW_LENGTH` characters. Kotlin counts those in
     * UTF-16 code units while SQLite `substr` counts characters, and an emoji
     * is two code units but one character, so a preview truncated across an
     * emoji is shorter than the limit in characters. The match therefore
     * truncates content to the preview's own length instead of a fixed 100, so
     * a row matches when the preview is a prefix of its content.
     *
     * Candidates are ranked, not filtered. The stored preview timestamp cannot
     * be the key - bundles export `timestamp` only, while the preview
     * timestamp is `receivedAt ?: timestamp`, so a received preview's instant
     * exists on no imported row - so it only ranks: an identical content row
     * outranks a prefix row (a brief preview like `OK` binds to its own
     * message rather than a newer thread reply that merely starts with `OK`),
     * a row landing on the stored instant outranks the rest, and the newest
     * row breaks what is left. Ranking rather than filtering is what keeps a
     * restored card off Main: filtering let a Main row that happens to land on
     * the preview's instant veto the identical thread row, while the
     * identical-row rule vetoed that Main row, rejecting every candidate. A
     * chat whose preview is a Main message matches its Main message and keeps
     * NULL (Main) - exactly what newest-message ordering gets wrong.
     *
     * Scope is the caller's: only the conversations a bundle restored may be
     * rewritten. Everywhere else the stored pair is the sole authority, because
     * a preview is whichever message *saved* last - an older message can own it
     * after a newer thread reply, and re-deriving would send the card somewhere
     * its preview is not.
     *
     * SQLite cannot resolve outer references in a subquery `ORDER BY`, so the
     * rank columns are computed in the inner select and the ordering sorts the
     * candidates' own columns.
     *
     * Returns the number of conversations rewritten.
     */
    @Query(
        """
        UPDATE conversations SET lastMessageThreadId = (
            SELECT ranked.threadId
            FROM (
                SELECT m.threadId AS threadId,
                    (m.content = conversations.lastMessage) AS exactMatch,
                    (COALESCE(m.receivedAt, m.timestamp) = conversations.lastMessageTimestamp) AS onPreviewTime,
                    COALESCE(m.receivedAt, m.timestamp) AS occurredAt,
                    m.id AS id
                FROM messages m
                WHERE m.conversationHash = conversations.peerHash
                    AND m.identityHash = conversations.identityHash
                    AND length(conversations.lastMessage) > 0
                    AND substr(m.content, 1, length(conversations.lastMessage)) = conversations.lastMessage
            ) ranked
            ORDER BY exactMatch DESC, onPreviewTime DESC, occurredAt DESC, id DESC
            LIMIT 1
        )
        WHERE identityHash = :identityHash AND peerHash IN (:peerHashes)
        """,
    )
    suspend fun repairPreviewThreadsFor(
        identityHash: String,
        peerHashes: List<String>,
    ): Int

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

    /**
     * Announce-path rename scoped to the active identity inside the statement.
     *
     * The subquery mirrors [LocalIdentityDao.getActiveIdentitySync]'s predicate
     * (`isActive = 1 LIMIT 1`), so the owner is resolved when this statement executes —
     * the caller never carries an identity across suspensions. With no active identity
     * the subquery matches nothing and no row is renamed, preserving the repository's
     * early-return semantics while saving a standalone identity SELECT per announce.
     *
     * Same-name updates are intentionally not filtered out: skipping them would change
     * Room invalidation behavior.
     */
    @Query(
        """
        UPDATE conversations SET peerName = :peerName
        WHERE peerHash = :peerHash
          AND identityHash = (SELECT identityHash FROM local_identities WHERE isActive = 1 LIMIT 1)
        """,
    )
    suspend fun updatePeerNameForActiveIdentity(
        peerHash: String,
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
