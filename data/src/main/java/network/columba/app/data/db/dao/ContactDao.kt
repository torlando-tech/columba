package network.columba.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.model.EnrichedContact
import kotlinx.coroutines.flow.Flow

@Dao
@Suppress("TooManyFunctions") // DAOs naturally have many functions for CRUD + queries
interface ContactDao {
    /**
     * Insert or replace a contact
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertContact(contact: ContactEntity)

    /**
     * Get all contacts for an identity, sorted by pinned status then nickname
     */
    @Query(
        """
        SELECT * FROM contacts WHERE identityHash = :identityHash
        ORDER BY isPinned DESC, customNickname ASC, destinationHash ASC
        """,
    )
    fun getAllContacts(identityHash: String): Flow<List<ContactEntity>>

    /**
     * Get enriched contacts with data from announces, conversations, location sharing, and peer icons.
     * Combines contact data with network status, conversation info, location sharing status, and icons.
     * Icons come from peer_icons table (populated from LXMF messages), not from announces.
     * Filters by identity hash to ensure data isolation between identities.
     */
    @Query(
        """
        SELECT DISTINCT
            c.destinationHash,
            c.publicKey,
            c.customNickname,
            COALESCE(c.customNickname, a.peerName, c.destinationHash) as displayName,
            a.peerName as announceName,
            CASE
                WHEN pa.lastReceivedAt IS NULL THEN
                    CASE WHEN a.lastSeenTimestamp BETWEEN 1 AND (:currentTime + 300000) THEN a.lastSeenTimestamp ELSE NULL END
                WHEN a.lastSeenTimestamp IS NULL OR a.lastSeenTimestamp NOT BETWEEN 1 AND (:currentTime + 300000) THEN pa.lastReceivedAt
                ELSE MAX(pa.lastReceivedAt, a.lastSeenTimestamp)
            END as lastSeenTimestamp,
            a.hops,
            0 as isOnline,
            CASE WHEN conv.peerHash IS NOT NULL THEN 1 ELSE 0 END as hasConversation,
            COALESCE(conv.unreadCount, 0) as unreadCount,
            conv.lastMessageTimestamp,
            c.notes,
            c.tags,
            c.addedTimestamp,
            c.addedVia,
            c.isPinned,
            c.status,
            c.isMyRelay,
            a.nodeType,
            CASE WHEN loc.senderHash IS NOT NULL THEN 1 ELSE 0 END as isReceivingLocationFrom,
            loc.expiresAt as locationSharingExpiresAt,
            pi.iconName as iconName,
            pi.foregroundColor as iconForegroundColor,
            pi.backgroundColor as iconBackgroundColor
        FROM contacts c
        LEFT JOIN announces a ON c.destinationHash = a.destinationHash
        LEFT JOIN peer_activity pa ON LOWER(c.destinationHash) = pa.destinationHash
        LEFT JOIN conversations conv ON c.destinationHash = conv.peerHash AND c.identityHash = conv.identityHash
        LEFT JOIN peer_icons pi ON c.destinationHash = pi.destinationHash
        LEFT JOIN (
            SELECT rl.senderHash, rl.expiresAt
            FROM received_locations rl
            WHERE rl.timestamp = (
                SELECT MAX(rl2.timestamp) FROM received_locations rl2
                WHERE rl2.senderHash = rl.senderHash
            )
            AND (rl.expiresAt IS NULL OR rl.expiresAt > :currentTime)
        ) loc ON c.destinationHash = loc.senderHash
        WHERE c.identityHash = :identityHash
        ORDER BY c.isPinned DESC, displayName ASC
    """,
    )
    fun getEnrichedContacts(
        identityHash: String,
        currentTime: Long = System.currentTimeMillis(),
    ): Flow<List<EnrichedContact>>

    /**
     * Get a specific contact by destination hash and identity
     */
    @Query("SELECT * FROM contacts WHERE destinationHash = :destinationHash AND identityHash = :identityHash")
    suspend fun getContact(
        destinationHash: String,
        identityHash: String,
    ): ContactEntity?

    /**
     * Announce-path contact read scoped to the active identity inside the statement.
     *
     * The subquery mirrors [LocalIdentityDao.getActiveIdentitySync]'s predicate
     * (`isActive = 1 LIMIT 1`), so the owner is resolved when this statement executes —
     * the caller never carries an identity across suspensions. With no active identity
     * the subquery matches nothing and this returns null, preserving the repository's
     * early-return semantics while saving a standalone identity SELECT per announce.
     */
    @Query(
        """
        SELECT * FROM contacts
        WHERE destinationHash = :destinationHash
          AND identityHash = (SELECT identityHash FROM local_identities WHERE isActive = 1 LIMIT 1)
        """,
    )
    suspend fun getContactForActiveIdentity(destinationHash: String): ContactEntity?

    /**
     * Get a specific contact as Flow (for observing changes)
     */
    @Query("SELECT * FROM contacts WHERE destinationHash = :destinationHash AND identityHash = :identityHash")
    fun getContactFlow(
        destinationHash: String,
        identityHash: String,
    ): Flow<ContactEntity?>

    /**
     * Check if a contact exists for this identity
     */
    @Query(
        """
        SELECT EXISTS(SELECT 1 FROM contacts
        WHERE destinationHash = :destinationHash AND identityHash = :identityHash)
        """,
    )
    suspend fun contactExists(
        destinationHash: String,
        identityHash: String,
    ): Boolean

    /**
     * Check if a contact exists for ANY destination owned by the peer
     * whose RNS identity hash matches [callerIdentityHash], scoped to the
     * given local-owner [ownerIdentityHash].
     *
     * Same peer can have multiple announce rows — typically one
     * `lxmf.delivery` destination and one `lxst.telephony` destination
     * — sharing a single `computedIdentityHash`. Contact-add flows
     * (`addContactFromConversation`, etc.) only store the LXMF
     * destination, but inbound LXST calls identify by the same RNS
     * identity. A "do I know this peer?" check must therefore consider
     * any destination cross-linked under that identity hash, not just
     * the first row that happens to come back.
     *
     * Used by `CallsFromContactsGate.shouldSilentlyDrop` (`:rns-host`).
     */
    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM contacts c
            INNER JOIN announces a ON a.destinationHash = c.destinationHash
            WHERE a.computedIdentityHash = :callerIdentityHash
              AND c.identityHash = :ownerIdentityHash
        )
        """,
    )
    suspend fun contactExistsByIdentityHash(
        callerIdentityHash: String,
        ownerIdentityHash: String,
    ): Boolean

    /**
     * Get contact existence as Flow (for observing star button state)
     */
    @Query(
        """
        SELECT EXISTS(SELECT 1 FROM contacts
        WHERE destinationHash = :destinationHash AND identityHash = :identityHash)
        """,
    )
    fun contactExistsFlow(
        destinationHash: String,
        identityHash: String,
    ): Flow<Boolean>

    /**
     * Delete a contact
     */
    @Query("DELETE FROM contacts WHERE destinationHash = :destinationHash AND identityHash = :identityHash")
    suspend fun deleteContact(
        destinationHash: String,
        identityHash: String,
    )

    /**
     * Update nickname
     */
    @Query(
        """
        UPDATE contacts SET customNickname = :nickname
        WHERE destinationHash = :destinationHash AND identityHash = :identityHash
        """,
    )
    suspend fun updateNickname(
        destinationHash: String,
        identityHash: String,
        nickname: String?,
    )

    /**
     * Update notes
     */
    @Query(
        """
        UPDATE contacts SET notes = :notes
        WHERE destinationHash = :destinationHash AND identityHash = :identityHash
        """,
    )
    suspend fun updateNotes(
        destinationHash: String,
        identityHash: String,
        notes: String?,
    )

    /**
     * Update tags
     */
    @Query(
        """
        UPDATE contacts SET tags = :tags
        WHERE destinationHash = :destinationHash AND identityHash = :identityHash
        """,
    )
    suspend fun updateTags(
        destinationHash: String,
        identityHash: String,
        tags: String?,
    )

    /**
     * Update pinned status
     */
    @Query(
        """
        UPDATE contacts SET isPinned = :isPinned
        WHERE destinationHash = :destinationHash AND identityHash = :identityHash
        """,
    )
    suspend fun updatePinned(
        destinationHash: String,
        identityHash: String,
        isPinned: Boolean,
    )

    /**
     * Update last interaction timestamp
     */
    @Query(
        """
        UPDATE contacts SET lastInteractionTimestamp = :timestamp
        WHERE destinationHash = :destinationHash AND identityHash = :identityHash
        """,
    )
    suspend fun updateLastInteraction(
        destinationHash: String,
        identityHash: String,
        timestamp: Long,
    )

    /**
     * Get contact count for an identity
     */
    @Query("SELECT COUNT(*) FROM contacts WHERE identityHash = :identityHash")
    suspend fun getContactCount(identityHash: String): Int

    /**
     * Get contact count as Flow
     */
    @Query("SELECT COUNT(*) FROM contacts WHERE identityHash = :identityHash")
    fun getContactCountFlow(identityHash: String): Flow<Int>

    /**
     * Search contacts by nickname, announce name, or hash
     */
    @Query(
        """
        SELECT * FROM contacts
        WHERE identityHash = :identityHash
        AND (customNickname LIKE '%' || :query || '%'
        OR destinationHash LIKE '%' || :query || '%')
        ORDER BY isPinned DESC, customNickname ASC
    """,
    )
    fun searchContacts(
        identityHash: String,
        query: String,
    ): Flow<List<ContactEntity>>

    /**
     * Get all pinned contacts for an identity
     */
    @Query("SELECT * FROM contacts WHERE identityHash = :identityHash AND isPinned = 1 ORDER BY customNickname ASC")
    fun getPinnedContacts(identityHash: String): Flow<List<ContactEntity>>

    /**
     * Delete all contacts for an identity (for testing/debugging)
     */
    @Query("DELETE FROM contacts WHERE identityHash = :identityHash")
    suspend fun deleteAllContacts(identityHash: String)

    /**
     * Get all contacts for an identity (sync, for export)
     */
    @Query("SELECT * FROM contacts WHERE identityHash = :identityHash")
    suspend fun getAllContactsSync(identityHash: String): List<ContactEntity>

    @Query(
        """
        SELECT * FROM contacts
        WHERE identityHash = :identityHash
        AND status = :activeStatus
        AND publicKey IS NOT NULL
        ORDER BY isMyRelay DESC, isPinned DESC, lastInteractionTimestamp DESC, addedTimestamp DESC
        """,
    )
    suspend fun getRestorableContactsForIdentity(
        identityHash: String,
        activeStatus: String,
    ): List<ContactEntity>

    /**
     * Bulk insert contacts (for import).
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertContacts(contacts: List<ContactEntity>)

    // ========== PENDING IDENTITY RESOLUTION ==========

    /**
     * Update contact identity when resolved from network.
     * Sets public key and changes status to ACTIVE.
     */
    @Query(
        """
        UPDATE contacts
        SET publicKey = :publicKey, status = :status
        WHERE destinationHash = :destinationHash AND identityHash = :identityHash
        """,
    )
    suspend fun updateContactIdentity(
        destinationHash: String,
        identityHash: String,
        publicKey: ByteArray,
        status: String,
    )

    /**
     * Update contact status (e.g., PENDING_IDENTITY -> UNRESOLVED after timeout)
     */
    @Query(
        """
        UPDATE contacts SET status = :status
        WHERE destinationHash = :destinationHash AND identityHash = :identityHash
        """,
    )
    suspend fun updateContactStatus(
        destinationHash: String,
        identityHash: String,
        status: String,
    )

    /**
     * Reset contact for retry: updates both status and addedTimestamp.
     * Used when user retries identity resolution so the 48-hour timeout restarts.
     */
    @Query(
        """
        UPDATE contacts
        SET status = :status, addedTimestamp = :addedTimestamp
        WHERE destinationHash = :destinationHash AND identityHash = :identityHash
        """,
    )
    suspend fun resetContactForRetry(
        destinationHash: String,
        identityHash: String,
        status: String,
        addedTimestamp: Long,
    )

    /**
     * Get all contacts with specified statuses (for background identity resolution)
     */
    @Query("SELECT * FROM contacts WHERE status IN (:statuses)")
    suspend fun getContactsByStatus(statuses: List<String>): List<ContactEntity>

    /**
     * Get all contacts with specified statuses for a specific identity
     */
    @Query("SELECT * FROM contacts WHERE identityHash = :identityHash AND status IN (:statuses)")
    suspend fun getContactsByStatusForIdentity(
        identityHash: String,
        statuses: List<String>,
    ): List<ContactEntity>

    // ========== PROPAGATION NODE RELAY MANAGEMENT ==========

    /**
     * Set a contact as the user's relay (propagation node).
     * Note: Application layer should call clearMyRelay first to ensure only one relay is set.
     * Relay contacts appear in their own "My Relay" section, separate from pinned contacts.
     */
    @Query(
        """
        UPDATE contacts SET isMyRelay = 1
        WHERE destinationHash = :destinationHash AND identityHash = :identityHash
        """,
    )
    suspend fun setAsMyRelay(
        destinationHash: String,
        identityHash: String,
    )

    /**
     * Clear all relay flags for an identity (ensures only one relay at a time).
     */
    @Query("UPDATE contacts SET isMyRelay = 0 WHERE identityHash = :identityHash AND isMyRelay = 1")
    suspend fun clearMyRelay(identityHash: String)

    /**
     * Get the current relay contact for an identity
     */
    @Query("SELECT * FROM contacts WHERE identityHash = :identityHash AND isMyRelay = 1 LIMIT 1")
    suspend fun getMyRelay(identityHash: String): ContactEntity?

    @Query("SELECT identityHash FROM local_identities WHERE isActive = 1 LIMIT 1")
    suspend fun activeRelayIdentity(): String?

    @Query(
        """
        UPDATE contacts SET isMyRelay = 0
        WHERE identityHash = :identity AND destinationHash = :expectedRelay AND isMyRelay = 1
        AND identityHash = (SELECT identityHash FROM local_identities WHERE isActive = 1 LIMIT 1)
        """,
    )
    suspend fun clearAutomaticRelay(identity: String, expectedRelay: String)

    /** Compare and set the captured identity's relay without replacing an existing contact. */
    @Transaction
    suspend fun commitAutomaticRelay(candidate: ContactEntity, expectedRelay: String?): Boolean {
        val identity = candidate.identityHash
        val current = getMyRelay(identity)?.destinationHash
        if (activeRelayIdentity() != identity || current != expectedRelay) return false
        if (current != candidate.destinationHash) {
            if (getContact(candidate.destinationHash, identity) == null) insertContact(candidate)
            clearMyRelay(identity)
            setAsMyRelay(candidate.destinationHash, identity)
        }
        return true
    }

    /**
     * Get the current relay contact as Flow for observing changes
     */
    @Query("SELECT * FROM contacts WHERE identityHash = :identityHash AND isMyRelay = 1 LIMIT 1")
    fun getMyRelayFlow(identityHash: String): Flow<ContactEntity?>

    /**
     * Check if a specific contact is the user's relay
     */
    @Query(
        """
        SELECT isMyRelay FROM contacts
        WHERE destinationHash = :destinationHash AND identityHash = :identityHash
        """,
    )
    fun isMyRelayFlow(
        destinationHash: String,
        identityHash: String,
    ): Flow<Boolean?>

    /**
     * Get any relay contact (not filtered by identity).
     * Used during initialization before active identity is available.
     * Returns the first contact with isMyRelay = true, regardless of identity.
     */
    @Query("SELECT * FROM contacts WHERE isMyRelay = 1 LIMIT 1")
    suspend fun getAnyMyRelay(): ContactEntity?
}
