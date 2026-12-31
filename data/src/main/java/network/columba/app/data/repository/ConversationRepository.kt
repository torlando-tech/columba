package network.columba.app.data.repository

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.ThreadGrouping
import network.columba.app.data.db.dao.ConversationDao
import network.columba.app.data.db.dao.DraftDao
import network.columba.app.data.db.dao.LocalIdentityDao
import network.columba.app.data.db.dao.MessageDao
import network.columba.app.data.db.dao.PeerIdentityDao
import network.columba.app.data.db.dao.ThreadDao
import network.columba.app.data.db.dao.ThreadFirstMessage
import network.columba.app.data.db.dao.ThreadUnreadCount
import network.columba.app.data.db.dao.ThreadLastMessage
import network.columba.app.data.db.dao.ThreadMessageCount
import network.columba.app.data.db.entity.ConversationEntity
import network.columba.app.data.db.entity.DraftEntity
import network.columba.app.data.db.entity.MessageEntity
import network.columba.app.data.db.entity.PeerIdentityEntity
import network.columba.app.data.db.entity.ThreadEntity
import network.columba.app.data.model.EnrichedConversation
import network.columba.app.data.storage.AttachmentStorageManager
import network.columba.app.data.util.TextSanitizer
import network.columba.app.data.util.ThreadPolicy
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton
import network.columba.app.domain.model.SignatureStatus
import network.columba.app.domain.util.HexCodec

data class Conversation(
    val peerHash: String,
    val peerName: String,
    // Display name with priority: customNickname > announceName > peerName > peerHash
    val displayName: String,
    val peerPublicKey: ByteArray? = null,
    val lastMessage: String,
    val lastMessageTimestamp: Long,
    val unreadCount: Int,
    // Profile icon (from announces table)
    val iconName: String? = null,
    val iconForegroundColor: String? = null,
    val iconBackgroundColor: String? = null,
    // Thread that owns lastMessage (null = Main). The chat list opens this
    // target so a card tap lands where the preview came from.
    val lastMessageThreadId: ByteArray? = null,
)

data class Message(
    val id: String,
    val destinationHash: String,
    val content: String,
    val timestamp: Long,
    val isFromMe: Boolean,
    val status: String = "sent",
    val fieldsJson: String? = null,
    val deliveryMethod: String? = null,
    val errorMessage: String? = null,
    val replyToMessageId: String? = null,
    val receivedHopCount: Int? = null,
    val receivedInterface: String? = null,
    val receivedRssi: Int? = null,
    val receivedSnr: Float? = null,
    // Local reception timestamp (our clock), for sort ordering.
    // Null for messages received before this feature was added.
    val receivedAt: Long? = null,
    // Interface name through which message was sent (null for received messages or pre-feature messages)
    val sentInterface: String? = null,
    // Null means no recorded result; only INVALID proves a failed signature check.
    val signatureStatus: SignatureStatus? = null,
    // Original packed LXMF bytes for deferred verification, never part of MessageUi.
    val signatureEvidence: ByteArray? = null,
    // DB-local per-target-message reactions aggregation. Flat shape:
    //   {"👍": ["sender_hex_1", ...], "❤️": [...]}
    // Never appears on the wire — the LXMF reaction wire format is
    // a per-event `fields[0x10] = {reaction_to, emoji, sender}` that
    // the receiver routes into this field on the *target* message.
    val reactionsJson: String? = null,
    // LXMF FIELD_THREAD (0x08) raw bytes; null = Main conversation.
    // Producers parse it from `fieldsJson` key "8" (ThreadFieldCodec);
    // `saveMessage` persists it and applies the §4.3 grouping algorithm.
    val threadId: ByteArray? = null,
)

/**
 * Lightweight data class for reply preview information.
 * Contains only the fields needed to display a reply preview in the UI.
 */
data class ReplyPreview(
    val messageId: String,
    val senderName: String, // "You" or peer display name
    val contentPreview: String, // Truncated to ~100 chars
    val hasImage: Boolean,
    val hasFileAttachment: Boolean,
    val firstFileName: String?, // For file attachment preview
)

@Suppress("LargeClass")
@Singleton
class ConversationRepository
    @Inject
    constructor(
        private val conversationDao: ConversationDao,
        private val messageDao: MessageDao,
        private val peerIdentityDao: PeerIdentityDao,
        private val localIdentityDao: LocalIdentityDao,
        private val attachmentStorage: AttachmentStorageManager,
        private val draftDao: DraftDao,
        private val threadDao: ThreadDao,
        private val database: ColumbaDatabase,
    ) {
        /**
         * Get all conversations for the active identity, sorted by most recent activity.
         * Includes profile icon data from announces table.
         * Automatically switches when identity changes.
         */
        fun getConversations(): Flow<List<Conversation>> =
            localIdentityDao.getActiveIdentity().flatMapLatest { identity ->
                android.util.Log.d(
                    "ConversationRepository",
                    "getConversations: Active identity changed to " +
                        "${identity?.displayName} (${identity?.identityHash?.take(8)})",
                )
                if (identity == null) {
                    android.util.Log.d(
                        "ConversationRepository",
                        "getConversations: No active identity, returning empty list",
                    )
                    flowOf(emptyList())
                } else {
                    conversationDao.getEnrichedConversations(identity.identityHash).map { enriched ->
                        android.util.Log.d(
                            "ConversationRepository",
                            "getConversations: Loaded ${enriched.size} conversations " +
                                "for identity ${identity.identityHash.take(8)}",
                        )
                        enriched.map { it.toConversation() }
                    }
                }
            }

        /**
         * Search conversations by peer name for the active identity.
         * Includes profile icon data from announces table.
         * Automatically switches when identity changes.
         */
        fun searchConversations(query: String): Flow<List<Conversation>> =
            localIdentityDao.getActiveIdentity().flatMapLatest { identity ->
                if (identity == null) {
                    flowOf(emptyList())
                } else {
                    conversationDao.searchEnrichedConversations(identity.identityHash, query).map { enriched ->
                        enriched.map { it.toConversation() }
                    }
                }
            }

        /**
         * Get a single conversation by peer hash for the active identity
         */
        suspend fun getConversation(peerHash: String): Conversation? {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return null
            return conversationDao.getConversation(peerHash, activeIdentity.identityHash)?.toConversation()
        }

        /**
         * Get the peer hashes of the N most recent conversations (by last message time).
         */
        suspend fun getRecentPeerHashes(limit: Int): List<String> {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return emptyList()
            return conversationDao.getRecentPeerHashes(activeIdentity.identityHash, limit)
        }

        /**
         * Get all messages for a specific conversation for the active identity.
         * Automatically switches when identity changes.
         */
        fun getMessages(peerHash: String): Flow<List<Message>> =
            localIdentityDao.getActiveIdentity().flatMapLatest { identity ->
                if (identity == null) {
                    flowOf(emptyList())
                } else {
                    messageDao.getMessagesForConversation(peerHash, identity.identityHash).map { entities ->
                        entities.map { it.toMessage() }
                    }
                }
            }

        /**
         * Get messages for a specific conversation with pagination support for the active identity.
         * Initial load: 30 messages, Page size: 30 messages.
         * Messages ordered DESC (newest first) for efficient pagination.
         * Note: Paging source requires a fresh identityHash - doesn't auto-switch on identity change.
         */
        @Suppress("SuspendFunWithFlowReturnType") // Suspend is needed to fetch active identity before creating Flow
        suspend fun getMessagesPaged(peerHash: String): Flow<PagingData<Message>> {
            val activeIdentity =
                localIdentityDao.getActiveIdentitySync()
                    ?: return emptyFlow()
            val identityHash = activeIdentity.identityHash

            return Pager(
                config =
                    PagingConfig(
                        pageSize = 30,
                        initialLoadSize = 30,
                        prefetchDistance = 20,
                        enablePlaceholders = false,
                    ),
                pagingSourceFactory = {
                    messageDao.getMessagesForConversationPaged(peerHash, identityHash)
                },
            ).flow.map { pagingData ->
                pagingData.map { entity -> entity.toMessage() }
            }
        }

        /**
         * Get paged messages sorted by sender's timestamp (original LXMF timestamp).
         * Used when user selects "Sort by sent time" preference.
         */
        @Suppress("SuspendFunWithFlowReturnType") // Suspend is needed to fetch active identity before creating Flow
        suspend fun getMessagesPagedBySentTime(peerHash: String): Flow<PagingData<Message>> {
            val activeIdentity =
                localIdentityDao.getActiveIdentitySync()
                    ?: return emptyFlow()
            val identityHash = activeIdentity.identityHash

            return Pager(
                config =
                    PagingConfig(
                        pageSize = 30,
                        initialLoadSize = 30,
                        prefetchDistance = 20,
                        enablePlaceholders = false,
                    ),
                pagingSourceFactory = {
                    messageDao.getMessagesForConversationPagedBySentTime(peerHash, identityHash)
                },
            ).flow.map { pagingData ->
                pagingData.map { entity -> entity.toMessage() }
            }
        }

        /**
         * Save a message and update the conversation
         * Creates the conversation, deduplicates and persists evidence in one database transaction.
         * Received callbacks may pin the original local identity instead of consulting mutable UI state.
         * [attachmentsPrepared] is for the service's encompassing message/key/icon
         * transaction: it must call [extractLargeAttachments] before taking that lock.
         */
        @Suppress("LongMethod") // Conversation, message/evidence and thread state commit together
        suspend fun saveMessage(
            peerHash: String,
            peerName: String,
            message: Message,
            peerPublicKey: ByteArray? = null,
            localIdentityHash: String? = null,
            attachmentsPrepared: Boolean = false,
        ) {
            // VALIDATION: Sanitize message content before storage
            val sanitizedContent = TextSanitizer.sanitizeMessage(message.content)

            // VALIDATION: Sanitize peer name
            val sanitizedPeerName = TextSanitizer.sanitizePeerName(peerName)

            val identityHash =
                localIdentityHash
                    ?: localIdentityDao.getActiveIdentitySync()?.identityHash
                    ?: throw IllegalStateException("No active identity found")

            // Extract large attachments before opening the transaction: file I/O
            // must not hold the database lock. Recheck deduplication under that
            // lock before changing any message, unread, preview or thread state.
            val messageEntity =
                if (messageDao.messageExists(message.id, identityHash)) {
                    null
                } else {
                    buildMessageEntity(
                        message = message,
                        conversationHash = peerHash,
                        identityHash = identityHash,
                        sanitizedContent = sanitizedContent,
                        attachmentsPrepared = attachmentsPrepared,
                    )
                }

            // One real Room transaction (this class is not an @Dao, so a
            // @Transaction annotation would be inert). The conversation row the
            // message's foreign key points at, the message row, and the thread
            // bookkeeping commit together or not at all, so a reader can never
            // observe a message whose thread bump or preview is still pending.
            database.withTransaction {
                val messageExists = messageDao.messageExists(message.id, identityHash)
                // CRITICAL: Create/update conversation FIRST (before message insert)
                // This ensures foreign key constraint is satisfied
                val existingConversation = conversationDao.getConversation(peerHash, identityHash)

                // Use receivedAt for conversation ordering (immune to sender clock skew)
                val conversationTimestamp = message.receivedAt ?: message.timestamp

                if (existingConversation != null) {
                    // Update existing conversation
                    // Only increment unread if: NOT from us, AND message is NEW (not duplicate)
                    val shouldIncrementUnread = !message.isFromMe && !messageExists

                    val updatedConversation =
                        existingConversation
                            .withPreview(
                                threadId = message.threadId,
                                sanitizedContent = sanitizedContent,
                                conversationTimestamp = conversationTimestamp,
                                isDuplicate = messageExists,
                            )
                            .copy(
                                peerName = sanitizedPeerName, // Update name (SANITIZED) in case it changed from new announce
                                peerPublicKey = peerPublicKey ?: existingConversation.peerPublicKey, // Update public key if provided
                                unreadCount =
                                    if (shouldIncrementUnread) {
                                        existingConversation.unreadCount + 1 // Increment only for NEW received messages
                                    } else {
                                        existingConversation.unreadCount // Keep existing count for duplicates/own messages
                                    },
                            )
                    conversationDao.updateConversation(updatedConversation)
                } else {
                    // Create new conversation
                    // Note: We look up public key from peer_identities, but this must be done
                    // OUTSIDE of this transaction to avoid nested transaction issues
                    // The caller should pass peerPublicKey if available
                    val newConversation =
                        ConversationEntity(
                            peerHash = peerHash,
                            identityHash = identityHash,
                            peerName = sanitizedPeerName, // Use SANITIZED name
                            peerPublicKey = peerPublicKey, // Use provided key or null
                            lastMessage = sanitizedContent, // Store SANITIZED content
                            lastMessageTimestamp = conversationTimestamp,
                            lastMessageThreadId = message.threadId,
                            unreadCount = if (message.isFromMe) 0 else 1,
                            lastSeenTimestamp = 0,
                        )
                    conversationDao.insertConversation(newConversation)

                    if (peerPublicKey != null) {
                        android.util.Log.d("ConversationRepository", "Created new conversation with public key: $peerHash")
                    } else {
                        android.util.Log.w("ConversationRepository", "Created new conversation without public key: $peerHash")
                    }
                }

                // NOW insert the message (after conversation exists) with SANITIZED content
                // Only insert if message doesn't already exist - prevents LXMF replay from
                // overwriting imported messages with new timestamps (fixes ordering bug)
                if (!messageExists && messageEntity != null) {
                    messageDao.insertMessageWithSignatureEvidence(messageEntity, message.signatureEvidence)

                    // Threads-spec §4.3: implicit thread creation / activity bump
                    // / first-sighting root hook, inside this transaction so the
                    // first-sighting check is race-free. Null threadId (Main) is
                    // a no-op; an unresolved 0x30 target degrades to no root and
                    // never affects message persistence.
                    ThreadGrouping.applyMessageActivity(
                        threadDao = threadDao,
                        messageDao = messageDao,
                        identityHash = identityHash,
                        conversationHash = peerHash,
                        threadId = message.threadId,
                        replyToMessageId = message.replyToMessageId,
                        content = sanitizedContent,
                        activityAt = conversationTimestamp,
                    )

                    // Supersede a matching pending notification for this file
                    // message in the same transaction: the superseded flag and
                    // the message it refers to become visible together.
                    if (!message.isFromMe && message.fieldsJson != null) {
                        supersedePendingFileNotifications(
                            peerHash,
                            identityHash,
                            message.id,
                            message.fieldsJson,
                        )
                    }
                }
            }
        }

        /**
         * Mark conversation as read (clears unread count) for the active identity
         */
        suspend fun markConversationAsRead(peerHash: String) {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return
            android.util.Log.d("ConversationRepository", "Marking conversation $peerHash as read")
            conversationDao.markAsRead(peerHash, activeIdentity.identityHash)
            messageDao.markMessagesAsRead(peerHash, activeIdentity.identityHash)
            android.util.Log.d("ConversationRepository", "Conversation marked as read, unread count should be 0")
        }

        /**
         * Mark conversation as unread (sets unread count to 1) for the active identity
         * Useful for flagging important conversations
         */
        suspend fun markConversationAsUnread(peerHash: String) {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return
            val conversation = conversationDao.getConversation(peerHash, activeIdentity.identityHash)
            conversation?.let {
                val updatedConversation = it.copy(unreadCount = 1)
                conversationDao.updateConversation(updatedConversation)
                android.util.Log.d("ConversationRepository", "Marked conversation $peerHash as unread")
            }
        }

        /**
         * Delete a conversation and all its messages for the active identity
         */
        suspend fun deleteConversation(peerHash: String) {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return
            val conversation = conversationDao.getConversation(peerHash, activeIdentity.identityHash)
            conversation?.let {
                conversationDao.deleteConversation(it)
                // Messages will be cascade-deleted due to foreign key
            }
        }

        /**
         * Update peer name for a conversation (e.g., from fresh announce) for the active identity
         */
        suspend fun updatePeerName(
            peerHash: String,
            peerName: String,
        ) {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return
            conversationDao.updatePeerName(peerHash, activeIdentity.identityHash, peerName)
        }

        /**
         * Announce-path rename scoped to the active identity by the DAO statement (see
         * [ConversationDao.updatePeerNameForActiveIdentity]).
         *
         * Resolves the owner at statement-execution time instead of issuing a standalone
         * identity lookup per announce. Does nothing when no identity is active.
         */
        suspend fun updatePeerNameForActiveIdentity(
            peerHash: String,
            peerName: String,
        ) {
            conversationDao.updatePeerNameForActiveIdentity(peerHash, peerName)
        }

        /**
         * Store or update a peer's public key in the peer_identities table.
         * Peer identities are global (not identity-scoped) since they represent
         * other nodes on the network.
         * This does NOT create a conversation - that only happens when the user initiates chat.
         */
        suspend fun updatePeerPublicKey(
            peerHash: String,
            publicKey: ByteArray,
            timestamp: Long = System.currentTimeMillis(),
        ) {
            try {
                database.withTransaction {
                    val existing = peerIdentityDao.getPeerIdentity(peerHash)
                    if (existing != null &&
                        existing.lastSeenTimestamp > timestamp &&
                        !existing.publicKey.contentEquals(publicKey)
                    ) {
                        // A stale packet must not replace the identity of a newer sighting.
                        return@withTransaction
                    }
                    val peerIdentity =
                        PeerIdentityEntity(
                            peerHash = peerHash,
                            publicKey = publicKey,
                            lastSeenTimestamp =
                                maxOf(timestamp, existing?.lastSeenTimestamp ?: Long.MIN_VALUE),
                        )
                    peerIdentityDao.insertPeerIdentity(peerIdentity)
                    android.util.Log.d("ConversationRepository", "Stored public key for peer: $peerHash (${publicKey.size} bytes)")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("ConversationRepository", "Error storing peer public key", e)
            }
        }

        /** Block-list policy for the app-side announce fallback; mirrors the service's check. */
        suspend fun isBlockedPeer(
            peerHash: String,
            identityHash: String,
        ): Boolean =
            database
                .blockedPeerDao()
                .isBlocked(peerHash.lowercase(), identityHash)

        /** Durable admission marker written by the service's announce transaction. */
        suspend fun isAnnouncePacketAdmitted(eventId: String): Boolean =
            database
                .peerActivityDao()
                .hasEvent(eventId)

        /**
         * Update an existing conversation's public key for the active identity.
         * This is separate from updatePeerPublicKey to avoid transaction conflicts.
         */
        suspend fun updateConversationPublicKey(
            peerHash: String,
            publicKey: ByteArray,
        ) {
            try {
                val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return
                val conversation = conversationDao.getConversation(peerHash, activeIdentity.identityHash)
                conversation?.let {
                    val updatedConversation = it.copy(peerPublicKey = publicKey)
                    conversationDao.updateConversation(updatedConversation)
                    android.util.Log.d("ConversationRepository", "Updated public key for existing conversation: $peerHash")
                }
            } catch (e: Exception) {
                android.util.Log.e("ConversationRepository", "Error updating conversation public key", e)
            }
        }

        /**
         * Get a peer's public key from the peer_identities table.
         * Peer identities are global (not identity-scoped).
         */
        suspend fun getPeerPublicKey(peerHash: String): ByteArray? = peerIdentityDao.getPeerIdentity(peerHash)?.publicKey

        /**
         * Get all known peer identities for identity restoration.
         * Peer identities are global (not identity-scoped) since they represent
         * other nodes on the network.
         */
        suspend fun getAllPeerIdentities(): List<Pair<String, ByteArray>> {
            val allPeerIdentities = peerIdentityDao.getAllPeerIdentities()
            android.util.Log.d("ConversationRepository", "Found ${allPeerIdentities.size} peer identities")

            val identitiesWithKeys =
                allPeerIdentities.map { peerIdentity ->
                    peerIdentity.peerHash to peerIdentity.publicKey
                }

            android.util.Log.d("ConversationRepository", "Returning ${identitiesWithKeys.size} peer identities for restoration")
            return identitiesWithKeys
        }

        /**
         * Get peer identities in batches to prevent OOM when loading large amounts of data.
         * Used for batched identity restoration.
         *
         * @param limit Number of peer identities to return in this batch
         * @param offset Number of peer identities to skip (for pagination)
         * @return List of peer identities as (peerHash, publicKey) pairs
         */
        suspend fun getPeerIdentitiesBatch(
            limit: Int,
            offset: Int,
        ): List<Pair<String, ByteArray>> {
            val peerIdentitiesBatch = peerIdentityDao.getPeerIdentitiesBatch(limit, offset)

            val identitiesWithKeys =
                peerIdentitiesBatch.map { peerIdentity ->
                    peerIdentity.peerHash to peerIdentity.publicKey
                }

            return identitiesWithKeys
        }

        /**
         * Delete a single message by ID for the active identity.
         * After deletion, updates the conversation's last message preview
         * to reflect the previous message (or clears it if no messages remain).
         *
         * @param messageId The ID of the message to delete
         * @param conversationHash The peer hash of the conversation containing the message
         */
        suspend fun deleteMessage(
            messageId: String,
            conversationHash: String,
        ) {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return
            val identityHash = activeIdentity.identityHash

            // Real Room transaction: a `@Transaction` annotation on this class
            // would be inert (it is not a @Dao), and the preview rebuild must be
            // consistent with the delete it describes.
            database.withTransaction {
                // Delete the message
                messageDao.deleteMessageById(messageId, identityHash)
                android.util.Log.d("ConversationRepository", "Deleted message $messageId")

                // Update conversation's last message preview
                val conversation = conversationDao.getConversation(conversationHash, identityHash)
                    ?: return@withTransaction
                val lastMessage = messageDao.getLastMessage(conversationHash, identityHash)

                val updatedConversation =
                    if (lastMessage != null) {
                        conversation.copy(
                            lastMessage = TextSanitizer.sanitizePreview(lastMessage.content),
                            lastMessageTimestamp = lastMessage.timestamp,
                            lastMessageThreadId = lastMessage.threadId,
                        )
                    } else {
                        conversation.copy(
                            lastMessage = "",
                            lastMessageTimestamp = 0L,
                            lastMessageThreadId = null,
                        )
                    }
                conversationDao.updateConversation(updatedConversation)
                android.util.Log.d(
                    "ConversationRepository",
                    "Updated conversation $conversationHash last message after deletion",
                )
            }
        }

        suspend fun getMessageById(messageId: String): MessageEntity? {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return null
            return messageDao.getMessageById(messageId, activeIdentity.identityHash)
        }

        /** Resolve a message under immutable local-identity provenance. */
        suspend fun getMessageById(
            messageId: String,
            originatingIdentityHash: String,
        ): MessageEntity? {
            if (originatingIdentityHash.isBlank()) return null
            return messageDao.getMessageById(messageId, originatingIdentityHash)
        }

        /**
         * Observe a message by ID for real-time updates (e.g., status changes from pending → delivered).
         * Returns a Flow that emits whenever the message changes in the database.
         */
        fun observeMessageById(messageId: String): Flow<MessageEntity?> = messageDao.observeMessageById(messageId)

        suspend fun updateMessageStatus(
            messageId: String,
            status: String,
        ) {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return
            messageDao.updateMessageStatus(messageId, activeIdentity.identityHash, status)
            android.util.Log.d("ConversationRepository", "Updated message $messageId status to $status")
        }

        suspend fun applyDeliveryStatus(
            messageId: String,
            status: String,
        ): Boolean {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return false
            return messageDao.applyDeliveryStatus(messageId, activeIdentity.identityHash, status) > 0
        }

        /**
         * Atomically applies an advisory callback to its immutable originating identity and
         * returns the exact resulting outgoing row for identity-scoped UI side effects.
         */
        suspend fun applyDeliveryStatus(
            messageId: String,
            status: String,
            originatingIdentityHash: String,
        ): MessageEntity? =
            messageDao.applyDeliveryStatusAndGet(
                messageId = messageId,
                identityHash = originatingIdentityHash,
                status = status,
            )

        /**
         * Move the conversation's preview to [sanitizedContent], together with the
         * thread id that owns it.
         *
         * Both halves travel as one unit because the chat list opens the thread the
         * preview came from: `lastMessage` is the message that saved last, which is
         * not the newest one (an outgoing message can finish saving after a newer
         * reply), so the preview's thread cannot be re-derived from timestamps. A
         * duplicate save must not move the preview, exactly as before.
         */
        private fun ConversationEntity.withPreview(
            threadId: ByteArray?,
            sanitizedContent: String,
            conversationTimestamp: Long,
            isDuplicate: Boolean,
        ): ConversationEntity =
            if (isDuplicate) {
                this
            } else {
                copy(
                    lastMessage = sanitizedContent,
                    lastMessageTimestamp = conversationTimestamp,
                    lastMessageThreadId = threadId,
                )
            }

        private fun ConversationEntity.toConversation() =
            Conversation(
                peerHash = peerHash,
                peerName = peerName,
                displayName = peerName, // Entity doesn't have enriched displayName, use peerName
                peerPublicKey = peerPublicKey,
                lastMessage = lastMessage,
                lastMessageTimestamp = lastMessageTimestamp,
                unreadCount = unreadCount,
                lastMessageThreadId = lastMessageThreadId,
            )

        private fun EnrichedConversation.toConversation() =
            Conversation(
                peerHash = peerHash,
                peerName = peerName,
                displayName = displayName,
                peerPublicKey = peerPublicKey,
                lastMessage = lastMessage,
                lastMessageTimestamp = lastMessageTimestamp,
                unreadCount = unreadCount,
                lastMessageThreadId = lastMessageThreadId,
                iconName = iconName,
                iconForegroundColor = iconForegroundColor,
                iconBackgroundColor = iconBackgroundColor,
            )

        private fun MessageEntity.toMessage() =
            Message(
                id = id,
                destinationHash = conversationHash,
                content = content,
                timestamp = timestamp,
                isFromMe = isFromMe,
                status = status,
                fieldsJson = fieldsJson,
                deliveryMethod = deliveryMethod,
                errorMessage = errorMessage,
                replyToMessageId = replyToMessageId,
                receivedHopCount = receivedHopCount,
                receivedInterface = receivedInterface,
                receivedAt = receivedAt,
                sentInterface = sentInterface,
                signatureStatus = signatureStatus,
                reactionsJson = reactionsJson,
                threadId = threadId,
            )

        /**
         * Build a [MessageEntity] for persistence. Extracted from [saveMessage]
         * (which is at the detekt LongMethod budget) — the caller supplies the
         * resolved conversation/identity hashes plus already-sanitized content.
         * Prepare attachments here before the caller takes the write lock. Received-side routing /
         * signal metadata and signature status are carried through. Original signed evidence
         * is stored separately, never reconstructed from display fields or loaded by UI queries.
         */
        private fun buildMessageEntity(
            message: Message,
            conversationHash: String,
            identityHash: String,
            sanitizedContent: String,
            attachmentsPrepared: Boolean,
        ) = MessageEntity(
            id = message.id,
            conversationHash = conversationHash,
            identityHash = identityHash,
            content = sanitizedContent,
            timestamp = message.timestamp,
            isFromMe = message.isFromMe,
            status = message.status,
            isRead = message.isFromMe, // Our own messages are always "read"
            fieldsJson =
                if (attachmentsPrepared) message.fieldsJson else extractLargeAttachments(message.id, message.fieldsJson),
            deliveryMethod = message.deliveryMethod,
            errorMessage = message.errorMessage,
            replyToMessageId = message.replyToMessageId,
            receivedHopCount = message.receivedHopCount,
            receivedInterface = message.receivedInterface,
            receivedRssi = message.receivedRssi,
            receivedSnr = message.receivedSnr,
            receivedAt = message.receivedAt,
            sentInterface = message.sentInterface,
            signatureStatus = message.signatureStatus,
            notificationHandled = message.isFromMe,
            threadId = message.threadId, // FIELD_THREAD bytes; null = Main
        )

        /**
         * Update the sent interface name for a message (active identity scoped).
         */
        suspend fun updateMessageSentInterface(
            messageId: String,
            sentInterface: String?,
        ) {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return
            messageDao.updateSentInterface(messageId, activeIdentity.identityHash, sentInterface)
        }

        /**
         * Update the sent interface for an advisory event's immutable originating identity.
         */
        suspend fun updateMessageSentInterface(
            messageId: String,
            sentInterface: String?,
            originatingIdentityHash: String,
        ) {
            if (originatingIdentityHash.isBlank()) return
            messageDao.updateSentInterface(messageId, originatingIdentityHash, sentInterface)
        }

        /**
         * Update message delivery details (method and error) for the active identity
         */
        suspend fun updateMessageDeliveryDetails(
            messageId: String,
            deliveryMethod: String?,
            errorMessage: String?,
        ) {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return
            messageDao.updateMessageDeliveryDetails(
                messageId,
                activeIdentity.identityHash,
                deliveryMethod,
                errorMessage,
            )
            android.util.Log.d(
                "ConversationRepository",
                "Updated message $messageId delivery details: method=$deliveryMethod, error=$errorMessage",
            )
        }

        /**
         * Update the per-target-message reactions aggregation column.
         * Caller passes the full new `reactionsJson` blob (flat shape
         * `{emoji: [senderHex, ...]}`). Used when adding/updating
         * emoji reactions on a message.
         *
         * As of DB v2 this writes to the dedicated `reactionsJson`
         * column — no longer overloaded onto `fieldsJson.field16`.
         *
         * @param messageId The ID of the message to update
         * @param updatedReactionsJson The new reactions blob, or null to clear
         */
        suspend fun updateMessageReactions(
            messageId: String,
            updatedReactionsJson: String?,
        ) {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return
            messageDao.updateMessageReactionsJson(
                messageId,
                activeIdentity.identityHash,
                updatedReactionsJson,
            )
            android.util.Log.d(
                "ConversationRepository",
                "Updated message $messageId reactions",
            )
        }

        /**
         * Update a message's ID (for retry scenarios where the message hash changes).
         * Since Room doesn't allow updating primary keys, this deletes the old message
         * and inserts a new one with the updated ID.
         *
         * @param oldMessageId The current message ID
         * @param newMessageId The new message ID to use
         */
        suspend fun updateMessageId(
            oldMessageId: String,
            newMessageId: String,
        ) {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return

            // Atomic rename: the delete + insert must run in one transaction so an
            // interruption (app stop, OOM, failed insert) between the two cannot drop
            // the only saved copy. Required because automatic relay failover (not just
            // the manual retry) re-keys the row on every hop. This class is not a
            // @Dao, so the previous `@Transaction` annotation never took effect.
            database.withTransaction {
                val oldMessage = messageDao.getMessageById(oldMessageId, activeIdentity.identityHash)
                    ?: return@withTransaction

                // Create new message with updated ID
                val newMessage = oldMessage.copy(id = newMessageId, status = "pending")
                messageDao.deleteMessageById(oldMessageId, activeIdentity.identityHash)
                messageDao.insertMessage(newMessage)

                android.util.Log.d(
                    "ConversationRepository",
                    "Updated message ID from $oldMessageId to $newMessageId",
                )
            }
        }

        /**
         * Get reply preview data for a message.
         * Used when displaying a reply to another message.
         *
         * @param messageId The ID of the message being replied to
         * @param peerName The display name of the peer (used when message is from them)
         * @return ReplyPreview or null if message not found
         */
        suspend fun getReplyPreview(
            messageId: String,
            peerName: String,
        ): ReplyPreview? {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return null
            val previewEntity =
                messageDao.getReplyPreviewData(messageId, activeIdentity.identityHash)
                    ?: return null

            // Parse fieldsJson to detect attachments
            val hasImage = previewEntity.fieldsJson?.contains("\"6\"") == true
            val hasFileAttachment = previewEntity.fieldsJson?.contains("\"5\"") == true

            // Extract first filename if file attachment exists
            val firstFileName =
                if (hasFileAttachment && previewEntity.fieldsJson != null) {
                    extractFirstFileName(previewEntity.fieldsJson)
                } else {
                    null
                }

            // Truncate content for preview
            val contentPreview =
                previewEntity.content.take(TextSanitizer.MAX_PREVIEW_LENGTH).let {
                    if (previewEntity.content.length > TextSanitizer.MAX_PREVIEW_LENGTH) "$it..." else it
                }

            return ReplyPreview(
                messageId = previewEntity.id,
                senderName = if (previewEntity.isFromMe) "You" else peerName,
                contentPreview = contentPreview,
                hasImage = hasImage,
                hasFileAttachment = hasFileAttachment,
                firstFileName = firstFileName,
            )
        }

        /** Includes queued and failed submissions. A receipt is never required for first use. */
        fun observeOnlyOutboundId(identityHash: String): Flow<String?> =
            messageDao.observeOutboundSample(identityHash).map { it.singleOrNull() }

        // --- Draft operations ---

        /**
         * Save a draft for one (conversation, thread) target.
         * [threadId] null or empty = Main (stored as the empty-blob sentinel).
         * If content is blank, the draft is deleted instead.
         */
        suspend fun saveDraft(
            peerHash: String,
            content: String,
            threadId: ByteArray? = null,
            localIdentityHash: String? = null,
        ) {
            val identityHash = localIdentityHash ?: localIdentityDao.getActiveIdentitySync()?.identityHash ?: return
            val isThread = threadId != null && threadId.isNotEmpty()

            if (content.isBlank()) {
                draftDao.deleteDraft(peerHash, identityHash, threadId.orMainThreadId())
                if (isThread && threadDao.getThread(identityHash, peerHash, threadId) != null) {
                    // Atomic delete-if-empty: a first send completing right now
                    // has already inserted its message, so the row survives and
                    // the reply can never be orphaned outside Main. Any title is
                    // kept: an unnamed message-less row has nothing to preserve,
                    // while a named one is a thread the user created (Greptile
                    // P1).
                    threadDao.deleteThreadIfEmpty(threadId, identityHash, peerHash)
                }
                return
            }

            // Drafts have a composite FK onto
            // `conversations`: a peer opened through `Start Chat` has no row
            // until the first message, and writing a draft for it would fail
            // the check and drop the typed text. This stays below the blank
            // branch so clearing a draft never conjures an empty chat for a
            // peer the user only opened (Greptile P2).
            ensureConversationRow(peerHash, identityHash, null)
            draftDao.insertOrReplaceDraft(
                DraftEntity(
                    conversationHash = peerHash,
                    identityHash = identityHash,
                    content = content,
                    updatedTimestamp = System.currentTimeMillis(),
                    threadId = threadId.orMainThreadId(),
                ),
            )
            // A draft never creates a thread: no thread row exists until a
            // message is sent in it (or the user names it), so a target the
            // user cancels leaves no hook, no sheet row and no chat-card
            // entry behind. The draft itself still lives in `drafts`, keyed by
            // thread id, so the open target keeps its text across a retarget.
        }

        /**
         * Get the saved draft for one (conversation, thread) target, if any.
         * [threadId] null or empty = Main.
         */
        suspend fun getDraft(
            peerHash: String,
            threadId: ByteArray? = null,
            localIdentityHash: String? = null,
        ): String? {
            val identityHash = localIdentityHash ?: localIdentityDao.getActiveIdentitySync()?.identityHash ?: return null
            return draftDao.getDraft(peerHash, identityHash, threadId.orMainThreadId())?.content
        }

        /**
         * Clear the draft for one (conversation, thread) target (e.g., after
         * sending a message). [threadId] null or empty = Main.
         */
        suspend fun clearDraft(
            peerHash: String,
            threadId: ByteArray? = null,
            localIdentityHash: String? = null,
        ) {
            val identityHash = localIdentityHash ?: localIdentityDao.getActiveIdentitySync()?.identityHash ?: return
            draftDao.deleteDraft(peerHash, identityHash, threadId.orMainThreadId())
        }

        /**
         * Observe Main-conversation drafts for the active identity as a map of
         * peerHash -> draft content. Used by the conversation list to show
         * draft previews. Per-thread drafts are loaded by the messaging
         * screen via [getDraft]; the chat list only ever previews Main.
         */
        fun observeDrafts(): Flow<Map<String, String>> =
            localIdentityDao.getActiveIdentity().flatMapLatest { identity ->
                if (identity == null) {
                    flowOf(emptyMap())
                } else {
                    draftDao.observeDraftsForIdentity(identity.identityHash).map { drafts ->
                        drafts.filter { DraftEntity.isMainThreadId(it.threadId) }
                            .associate { it.conversationHash to it.content }
                    }
                }
            }

        /**
         * Extract the first filename from LXMF file attachments field.
         *
         * Field 5 is a JSON array whose entries are either objects
         * ({"filename": ...}) or positional wire-format arrays
         * ([filename, data_hex, ...] from Sideband and other LXMF apps).
         */
        @Suppress("SwallowedException", "ReturnCount") // JSON parsing errors are expected
        private fun extractFirstFileName(fieldsJson: String): String? {
            return try {
                val json = org.json.JSONObject(fieldsJson)
                val field5 = json.optJSONArray("5") ?: return null
                if (field5.length() == 0) return null
                val rawName =
                    when (val firstAttachment = field5.opt(0)) {
                        is JSONObject -> firstAttachment.optString("filename", "")
                        is JSONArray -> firstAttachment.optString(0, "")
                        else -> ""
                    }
                val filename = decodeHexFilenameOrNull(rawName) ?: rawName
                filename.takeIf { it.isNotEmpty() }
            } catch (e: Exception) {
                null
            }
        }

        /**
         * Check if an incoming message with file attachments should supersede
         * a pending file notification, and mark it as superseded if so.
         *
         * Matches notifications by original_message_id (the hash of the file message).
         * This is the most reliable match since the message ID is unique.
         */
        @Suppress("SwallowedException", "TooGenericExceptionCaught", "NestedBlockDepth")
        private suspend fun supersedePendingFileNotifications(
            peerHash: String,
            identityHash: String,
            incomingMessageId: String,
            incomingFieldsJson: String,
        ) {
            try {
                // Check if incoming message has file attachments (field 5)
                if (!hasFileAttachments(incomingFieldsJson, incomingMessageId)) return

                android.util.Log.d(
                    "ConversationRepository",
                    "Checking for pending notifications to supersede for message $incomingMessageId",
                )

                // Find pending notifications in this conversation
                val pendingNotifications = messageDao.findPendingFileNotifications(peerHash, identityHash)
                android.util.Log.d(
                    "ConversationRepository",
                    "supersede: Found ${pendingNotifications.size} pending notifications",
                )
                if (pendingNotifications.isEmpty()) return

                // Find matching notification using functional approach
                val match =
                    pendingNotifications.firstNotNullOfOrNull { notification ->
                        tryParseNotificationMatch(notification, incomingMessageId)
                    }

                if (match != null) {
                    val (notification, notificationJson, field16) = match
                    android.util.Log.d(
                        "ConversationRepository",
                        "Superseding pending notification ${notification.id} for message $incomingMessageId",
                    )

                    // Mark as superseded by adding "superseded": true to field 16
                    field16.put("superseded", true)
                    notificationJson.put("16", field16)

                    messageDao.updateMessageFieldsJson(
                        notification.id,
                        identityHash,
                        notificationJson.toString(),
                    )
                }
            } catch (e: Exception) {
                android.util.Log.w(
                    "ConversationRepository",
                    "Error checking for pending notifications to supersede: ${e.message}",
                )
            }
        }

        /** Check if incoming message has file attachments (field 5). */
        private fun hasFileAttachments(
            incomingFieldsJson: String,
            incomingMessageId: String,
        ): Boolean {
            val incomingJson = JSONObject(incomingFieldsJson)
            val field5 = incomingJson.optJSONArray("5")
            if (field5 == null) {
                android.util.Log.d(
                    "ConversationRepository",
                    "supersede: No field 5 array in incoming message $incomingMessageId",
                )
                return false
            }
            if (field5.length() == 0) {
                android.util.Log.d(
                    "ConversationRepository",
                    "supersede: Empty field 5 array in incoming message $incomingMessageId",
                )
                return false
            }
            return true
        }

        /**
         * Try to parse a notification and check if it matches the incoming message ID.
         * Returns a Triple of (notification, json, field16) if matched, null otherwise.
         */
        @Suppress("SwallowedException", "TooGenericExceptionCaught")
        private fun tryParseNotificationMatch(
            notification: MessageEntity,
            incomingMessageId: String,
        ): Triple<MessageEntity, JSONObject, JSONObject>? {
            return try {
                val notificationFieldsJson = notification.fieldsJson ?: return null
                val notificationJson = JSONObject(notificationFieldsJson)
                val field16 = notificationJson.optJSONObject("16")
                val pendingInfo = field16?.optJSONObject("pending_file_notification")
                val originalMessageId = pendingInfo?.optString("original_message_id", "").orEmpty()

                android.util.Log.d(
                    "ConversationRepository",
                    "supersede: Comparing incoming=$incomingMessageId vs original=$originalMessageId",
                )

                if (field16 != null && originalMessageId.isNotEmpty() && originalMessageId == incomingMessageId) {
                    Triple(notification, notificationJson, field16)
                } else {
                    null
                }
            } catch (e: Exception) {
                android.util.Log.w(
                    "ConversationRepository",
                    "Failed to parse pending notification ${notification.id}: ${e.message}",
                )
                null
            }
        }

        /**
         * Extract large attachments from fieldsJson and save to disk.
         *
         * If the total fieldsJson size exceeds the threshold, large fields are saved to disk
         * and replaced with file references. This prevents SQLite CursorWindow overflow
         * when loading messages (~2MB row limit).
         * Service persistence also calls this before its encompassing message/key/icon
         * transaction; already-extracted file references are left intact.
         *
         * @param messageId Message identifier for storage path
         * @param fieldsJson Original fields JSON string
         * @return Modified fields JSON with file references for large attachments, or original if no extraction needed
         */
        @Suppress("SwallowedException", "TooGenericExceptionCaught", "NestedBlockDepth")
        fun extractLargeAttachments(
            messageId: String,
            fieldsJson: String?,
        ): String? {
            if (fieldsJson == null) return null

            val totalSize = fieldsJson.length
            if (totalSize < AttachmentStorageManager.SIZE_THRESHOLD) {
                return fieldsJson // No extraction needed
            }

            android.util.Log.d(
                "ConversationRepository",
                "Fields size ($totalSize chars) exceeds threshold, extracting large attachments for message $messageId",
            )

            return try {
                val fields = JSONObject(fieldsJson)
                val modifiedFields = JSONObject()
                val keys = fields.keys()

                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = fields.opt(key)
                    val handled = extractSpecialAttachmentField(messageId, key, value, modifiedFields)

                    if (!handled) {
                        // Get string representation of value for size check
                        val valueStr = value?.toString().orEmpty()

                        if (valueStr.length > AttachmentStorageManager.SIZE_THRESHOLD) {
                            // Save large field to disk
                            val filePath = attachmentStorage.saveAttachment(messageId, key, valueStr)
                            if (filePath != null) {
                                // Replace with file reference
                                val refObj =
                                    JSONObject().apply {
                                        put(AttachmentStorageManager.FILE_REF_KEY, filePath)
                                    }
                                modifiedFields.put(key, refObj)
                                android.util.Log.i(
                                    "ConversationRepository",
                                    "Extracted field '$key' (${valueStr.length} chars) to disk: $filePath",
                                )
                            } else {
                                // Save failed, keep original (may still fail at load, but at least try)
                                modifiedFields.put(key, value)
                                android.util.Log.w(
                                    "ConversationRepository",
                                    "Failed to extract field '$key', keeping inline",
                                )
                            }
                        } else {
                            // Keep small fields inline
                            modifiedFields.put(key, value)
                        }
                    }
                }

                val newSize = modifiedFields.toString().length
                android.util.Log.d(
                    "ConversationRepository",
                    "Fields size reduced from $totalSize to $newSize chars",
                )
                modifiedFields.toString()
            } catch (e: Exception) {
                android.util.Log.e("ConversationRepository", "Error extracting attachments", e)
                fieldsJson // Return original on error
            }
        }

        @Suppress("ReturnCount")
        private fun extractSpecialAttachmentField(
            messageId: String,
            key: String,
            value: Any?,
            modifiedFields: JSONObject,
        ): Boolean {
            if (key == "5" && value is JSONArray) {
                modifiedFields.put("5", extractFileAttachmentsForSent(messageId, value))
                return true
            }
            if (key == "6" && value is JSONArray) {
                modifiedFields.put("6", extractImageAttachmentForStorage(messageId, value))
                return true
            }
            if (key != "7") return false
            if (value !is JSONArray) return false
            if (value.length() < 2) return false

            val payload = value.optString(1, "")
            if (payload.length <= AttachmentStorageManager.SIZE_THRESHOLD) {
                modifiedFields.put("7", value)
                return true
            }
            val filePath = attachmentStorage.saveAttachment(messageId, "7_audio", payload)
            if (filePath == null) {
                modifiedFields.put("7", value)
                return true
            }
            modifiedFields.put(
                "7",
                JSONArray()
                    .put(value.optInt(0, -1))
                    .put(JSONObject().put(AttachmentStorageManager.FILE_REF_KEY, filePath)),
            )
            return true
        }

        /**
         * Extract a large array-format image (`[format, hex]`, the wire shape every
         * Columba sender produces for LXMF field 6) to disk, keeping the array
         * shape: `["jpg", {"_file_ref": path}]`.
         *
         * Mirrors the audio (field 7) handling. The generic extraction path would
         * instead store the whole array string and replace the field with a bare
         * `_file_ref` object; the message mapper hex-decodes file-ref payloads, so
         * an array payload there fails to decode and the UI shows "not available".
         */
        private fun extractImageAttachmentForStorage(
            messageId: String,
            imageArray: JSONArray,
        ): JSONArray {
            // Anything but a [format, hex] payload (already a file ref, null
            // payload, or staging-only shape) is kept as received.
            val hexPayload =
                if (imageArray.length() >= 2 && imageArray.opt(1) is String) {
                    imageArray.getString(1)
                } else {
                    ""
                }
            if (hexPayload.length <= AttachmentStorageManager.SIZE_THRESHOLD) return imageArray
            val filePath =
                attachmentStorage.saveAttachment(messageId, "6", hexPayload)
                    ?: return imageArray
            return JSONArray()
                .put(imageArray.opt(0))
                .put(JSONObject().put(AttachmentStorageManager.FILE_REF_KEY, filePath))
        }

        /**
         * Extract file attachment data to disk for sent messages, keeping metadata inline.
         *
         * Two entry shapes are accepted (see MessageMapper.parseFileAttachmentsArray):
         * 1. Object: {"filename": "doc.pdf", "size": 12345, "data": "hex..."}
         * 2. Positional wire format (Sideband and other LXMF apps): [filename, data_hex]
         *    with an optional element [2] carrying the size in bytes.
         *
         * Output format (normalized to objects):
         * [{"filename": "doc.pdf", "size": 12345, "_data_ref": "/path/to/file"}, ...]
         *
         * This matches the format used by EventHandler for received messages, ensuring
         * consistent handling in MessageMapper.
         *
         * @param messageId Message identifier for storage path
         * @param attachments Original file attachments array
         * @return Modified array with data extracted to disk
         */
        @Suppress("SwallowedException", "TooGenericExceptionCaught")
        private fun extractFileAttachmentsForSent(
            messageId: String,
            attachments: JSONArray,
        ): JSONArray {
            val result = JSONArray()

            for (i in 0 until attachments.length()) {
                val entry = attachments.opt(i)
                try {
                    val modifiedAttachment =
                        when (entry) {
                            is JSONObject -> extractObjectFileAttachment(messageId, i, entry)
                            is JSONArray -> extractPositionalFileAttachment(messageId, i, entry)
                            else -> null
                        }
                    if (modifiedAttachment == null) {
                        // Unrecognized entry shape; keep it as-is
                        result.put(entry)
                    } else {
                        result.put(modifiedAttachment)
                    }
                } catch (e: Exception) {
                    android.util.Log.w(
                        "ConversationRepository",
                        "Failed to process sent file attachment at index $i",
                        e,
                    )
                    // Keep original attachment if processing fails
                    result.put(entry)
                }
            }

            android.util.Log.i(
                "ConversationRepository",
                "Extracted ${attachments.length()} sent file attachment(s) to disk",
            )
            return result
        }

        /**
         * Extract data from an object-format attachment entry
         * ({"filename", "size", "data"} with optional "_data_ref"/"_binary_ref").
         */
        private fun extractObjectFileAttachment(
            messageId: String,
            index: Int,
            attachment: JSONObject,
        ): JSONObject {
            val filename = attachment.optString("filename", "unknown")
            val size = attachment.optInt("size", 0)
            val data = attachment.optString("data", "")

            val modifiedAttachment =
                JSONObject().apply {
                    put("filename", filename)
                    put("size", size)
                }

            // Pass through existing refs if data was already staged to disk
            if (data.isEmpty()) {
                if (attachment.has("_data_ref")) {
                    modifiedAttachment.put("_data_ref", attachment.getString("_data_ref"))
                } else if (attachment.has("_binary_ref")) {
                    modifiedAttachment.put("_binary_ref", attachment.getString("_binary_ref"))
                }
                return modifiedAttachment
            }

            saveFileAttachmentData(messageId, index, filename, data, modifiedAttachment)
            return modifiedAttachment
        }

        /**
         * Extract data from a positional wire-format attachment entry
         * ([filename, data_hex, size?] from Sideband and other LXMF apps).
         *
         * Normalizes to the object format so the stored row only ever holds
         * one shape, which MessageMapper and the read paths already accept.
         *
         * @return null when the entry is too short to be a positional pair,
         *         in which case the caller keeps the original entry.
         */
        @Suppress("ReturnCount")
        private fun extractPositionalFileAttachment(
            messageId: String,
            index: Int,
            entry: JSONArray,
        ): JSONObject? {
            if (entry.length() < 2) return null
            val rawFilename = entry.optString(0, "unknown").ifEmpty { "unknown" }
            val filename = decodeHexFilenameOrNull(rawFilename) ?: rawFilename
            val data = entry.optString(1, "")
            // Data is hex-encoded; each byte is 2 hex chars. Prefer an explicit
            // size element when present - matches MessageMapper.parsePositionalAttachment.
            val size = entry.optInt(2, data.length / 2)

            val modifiedAttachment =
                JSONObject().apply {
                    put("filename", filename)
                    put("size", size)
                }

            if (data.isNotEmpty()) {
                saveFileAttachmentData(messageId, index, filename, data, modifiedAttachment)
            }
            return modifiedAttachment
        }

        /** Save hex [data] to disk under key "5_$index", keeping it inline on failure. */
        private fun saveFileAttachmentData(
            messageId: String,
            index: Int,
            filename: String,
            data: String,
            target: JSONObject,
        ) {
            val filePath =
                attachmentStorage.saveAttachment(
                    messageId,
                    "5_$index", // Unique key per file: "5_0", "5_1", etc.
                    data,
                )
            if (filePath != null) {
                target.put("_data_ref", filePath)
                android.util.Log.d(
                    "ConversationRepository",
                    "Extracted sent file '$filename' data to: $filePath",
                )
            } else {
                // Keep data inline if save failed
                target.put("data", data)
                android.util.Log.w(
                    "ConversationRepository",
                    "Failed to extract sent file '$filename', keeping inline",
                )
            }
        }

        /**
         * If [s] looks like hex (even length, all hex digits) and decodes to
         * printable UTF-8, return the decoded string; else null.
         *
         * Columba backends hex-encode ByteArray filename fields while Sideband
         * sends plain strings; this mirrors MessageMapper's decoding behavior.
         */
        private fun decodeHexFilenameOrNull(s: String): String? {
            if (s.length < 2 || s.length % 2 != 0) return null
            if (!s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
            val bytes = HexCodec.decodeCharacterDigitStrictEven(s)
            val decoded = String(bytes, Charsets.UTF_8)
            // Filenames are practically always printable; reject if decode
            // produced control characters (other than tab/newline)
            return if (decoded.any { it.code in 0..31 && it != '\t' && it != '\n' }) null else decoded
        }

        // --- Threads (P1, threads-spec §5) ---

        /**
         * Threads of one contact's conversation, most recent activity first
         * (chip bar / thread sheet order). Archived threads excluded unless
         * [includeArchived]. Main is not a row here — it is always the first
         * chip by construction (P2 invariant).
         */
        @Suppress("SuspendFunWithFlowReturnType") // Suspend fetches the active identity before building the Flow
        suspend fun threadsForConversation(
            peerHash: String,
            includeArchived: Boolean = false,
        ): Flow<List<ThreadEntity>> {
            val identityHash = localIdentityDao.getActiveIdentitySync()?.identityHash
                ?: return flowOf(emptyList())
            return threadDao.threadsForConversation(identityHash, peerHash, includeArchived)
        }

        /** Oldest message of one thread (thread-view header); LIMIT 1 read. */
        suspend fun firstMessageInThread(
            peerHash: String,
            threadId: ByteArray,
        ): MessageEntity? {
            val identityHash = localIdentityDao.getActiveIdentitySync()?.identityHash ?: return null
            return messageDao.getFirstMessageForThread(peerHash, identityHash, threadId)
        }

        /** Paged thread messages (newest first), mirroring [getMessagesPaged] for Main. */
        @Suppress("SuspendFunWithFlowReturnType") // Suspend fetches the active identity before building the Flow
        suspend fun getThreadMessagesPaged(
            peerHash: String,
            threadId: ByteArray,
            sortBySent: Boolean = false,
        ): Flow<PagingData<MessageEntity>> {
            val identityHash =
                localIdentityDao.getActiveIdentitySync()?.identityHash
                    ?: return emptyFlow()
            return Pager(
                config =
                    PagingConfig(
                        pageSize = 30,
                        initialLoadSize = 30,
                        prefetchDistance = 20,
                        enablePlaceholders = false,
                    ),
                pagingSourceFactory = {
                    if (sortBySent) {
                        messageDao.getMessagesForThreadPagedBySentTime(peerHash, identityHash, threadId)
                    } else {
                        messageDao.getMessagesForThreadPaged(peerHash, identityHash, threadId)
                    }
                },
            ).flow
        }

        /** Unread received-message count for one thread (chip unread dot). */
        suspend fun unreadCountForThread(
            peerHash: String,
            threadId: ByteArray,
        ): Int {
            val identityHash = localIdentityDao.getActiveIdentitySync()?.identityHash ?: return 0
            return messageDao.getUnreadCountForThread(peerHash, identityHash, threadId)
        }

        /** Unread received-message count for Main (`threadId IS NULL`). */
        suspend fun unreadCountForMain(peerHash: String): Int {
            val identityHash = localIdentityDao.getActiveIdentitySync()?.identityHash ?: return 0
            return messageDao.getUnreadCountForMain(peerHash, identityHash)
        }

        /** Per-thread unread counts for a conversation; the null-threadId row is Main. */
        @Suppress("SuspendFunWithFlowReturnType") // Suspend fetches the active identity before building the Flow
        suspend fun observeUnreadCountsPerThread(peerHash: String): Flow<List<ThreadUnreadCount>> {
            val identityHash = localIdentityDao.getActiveIdentitySync()?.identityHash
                ?: return flowOf(emptyList())
            return messageDao.observeUnreadCountsPerThread(peerHash, identityHash)
        }

        /** Mark one thread's received messages read (opening a thread view). */
        suspend fun markThreadAsRead(
            peerHash: String,
            threadId: ByteArray,
        ) {
            val identityHash = localIdentityDao.getActiveIdentitySync()?.identityHash ?: return
            messageDao.markThreadMessagesAsRead(peerHash, identityHash, threadId)
        }

        /**
         * Drop the stored draft of a target that never became a thread.
         *
         * A thread row exists only after its first message (or an explicit
         * name), so leaving an unnamed, message-less target is a cancel: its
         * draft goes with it instead of lingering unreachable. A named target
         * has a row and keeps its draft for a later reopen.
         */
        suspend fun discardDraftIfUnsent(
            peerHash: String,
            threadId: ByteArray?,
            localIdentityHash: String? = null,
        ) {
            if (threadId == null || threadId.isEmpty()) return
            val identityHash = localIdentityHash ?: localIdentityDao.getActiveIdentitySync()?.identityHash ?: return
            if (threadDao.getThread(identityHash, peerHash, threadId) == null) {
                draftDao.deleteDraft(peerHash, identityHash, threadId)
            }
        }

        /** Thread row for one (conversation, thread) pair, or null. */
        suspend fun getThread(
            peerHash: String,
            threadId: ByteArray,
        ): ThreadEntity? {
            val identityHash = localIdentityDao.getActiveIdentitySync()?.identityHash ?: return null
            return threadDao.getThread(identityHash, peerHash, threadId)
        }

        /**
         * Insert the parent `conversations` row when it does not exist yet.
         *
         * `threads` has a composite FK onto `conversations`, and a peer reached
         * through `Start Chat` has no row until the first message. Naming a
         * thread (or saving its first draft) would otherwise fail the check and
         * lose the user's input with only a logged error. IGNORE keeps a
         * concurrently inserted real conversation intact.
         */
        private suspend fun ensureConversationRow(
            peerHash: String,
            identityHash: String,
            peerName: String?,
        ) {
            if (conversationDao.getConversation(peerHash, identityHash) != null) return
            conversationDao.insertConversationIgnore(
                ConversationEntity(
                    peerHash = peerHash,
                    identityHash = identityHash,
                    peerName = TextSanitizer.sanitizePeerName(peerName ?: "Unknown"),
                    peerPublicKey = null,
                    lastMessage = "",
                    lastMessageTimestamp = 0,
                    unreadCount = 0,
                    lastSeenTimestamp = 0,
                ),
            )
        }

        /**
         * Rename a thread (local label; never touches the wire). A null title
         * resets the thread to its automatic excerpt (threads-spec D8).
         *
         * A thread minted by `+ New` has no row until its first draft or
         * message, so naming it at creation inserts the row here: otherwise
         * the UPDATE would match nothing and the title would be dropped
         * (threads-spec §6.2 "title optional at creation"). Main (`X''`) is
         * not a `threads` row — its label is the resource default — so it is
         * a no-op.
         */
        suspend fun renameThread(
            peerHash: String,
            threadId: ByteArray,
            title: String?,
            peerName: String? = null,
        ) {
            if (threadId.isEmpty()) return
            val identityHash = localIdentityDao.getActiveIdentitySync()?.identityHash ?: return
            val sanitized = ThreadPolicy.sanitizeThreadTitle(title)
            val existing = threadDao.getThread(identityHash, peerHash, threadId)
            if (existing == null) {
                if (sanitized == null) return
                ensureConversationRow(peerHash, identityHash, peerName)
                val now = System.currentTimeMillis()
                threadDao.insertThreadIgnore(
                    ThreadEntity(
                        threadId = threadId,
                        conversationHash = peerHash,
                        identityHash = identityHash,
                        rootMessageId = null,
                        title = sanitized,
                        createdAt = now,
                        lastActivityAt = now,
                        archivedAt = null,
                    ),
                )
            } else {
                threadDao.renameThread(threadId, identityHash, peerHash, sanitized)
            }
        }

        /** Archive (true) / un-archive (false) a thread. Local presentation only; no wire traffic. */
        suspend fun setThreadArchived(
            peerHash: String,
            threadId: ByteArray,
            archived: Boolean,
        ) {
            val identityHash = localIdentityDao.getActiveIdentitySync()?.identityHash ?: return
            threadDao.setArchived(
                threadId,
                identityHash,
                peerHash,
                archivedAt = if (archived) System.currentTimeMillis() else null,
            )
        }

        /**
         * Archive / un-archive several threads at once (selection-mode batch
         * and the single-row swipe path). One UPDATE statement — atomic, so a
         * failure cannot leave a partially archived batch behind
         * (threads-spec §5.3). Local presentation only; no wire traffic.
         */
        suspend fun setThreadsArchived(
            peerHash: String,
            threadIds: List<ByteArray>,
            archived: Boolean,
        ) {
            if (threadIds.isEmpty()) return
            val identityHash = localIdentityDao.getActiveIdentitySync()?.identityHash ?: return
            threadDao.setArchivedBatch(
                threadIds = threadIds,
                identityHash = identityHash,
                conversationHash = peerHash,
                archivedAt = if (archived) System.currentTimeMillis() else null,
            )
        }

        /**
         * Oldest message per thread for a conversation — the automatic-title
         * source for threads whose local title was reset to NULL.
         */
        @Suppress("SuspendFunWithFlowReturnType") // Suspend fetches the active identity before building the Flow
        suspend fun observeFirstMessagesPerThread(peerHash: String): Flow<List<ThreadFirstMessage>> {
            val identityHash = localIdentityDao.getActiveIdentitySync()?.identityHash
                ?: return flowOf(emptyList())
            return messageDao.observeFirstMessagesPerThread(peerHash, identityHash)
        }

        /**
         * Delete a thread locally (thread sheet long-press, with confirm):
         * thread row + its messages + its draft. Main rows and the wire
         * history are untouched — this emits no wire traffic (threads-spec
         * §6.3 "local only"). The deletes run in a real Room transaction
         * (this class is not an @Dao, so a @Transaction annotation would be
         * inert) so an incoming message cannot slip between the message
         * delete and the thread-row delete and end up orphaned outside
         * Main. The conversation preview is rebuilt from the remaining
         * messages so a deleted thread's last message cannot linger in the
         * chat list (same pattern as deleteMessage).
         */
        suspend fun deleteThread(
            peerHash: String,
            threadId: ByteArray,
        ) {
            val identityHash = localIdentityDao.getActiveIdentitySync()?.identityHash ?: return
            database.withTransaction {
                messageDao.deleteMessagesForThread(peerHash, identityHash, threadId)
                draftDao.deleteDraft(peerHash, identityHash, threadId)
                threadDao.deleteThread(threadId, identityHash, peerHash)
                // Rebuild the summary inside the same transaction: a message
                // arriving between the deletes and this update must never be
                // clobbered by a stale copy (unread count / preview).
                val conversation = conversationDao.getConversation(peerHash, identityHash)
                if (conversation != null) {
                    val lastMessage = messageDao.getLastMessage(peerHash, identityHash)
                    conversationDao.updateConversation(
                        conversation.copy(
                            lastMessage = lastMessage?.let { TextSanitizer.sanitizePreview(it.content) } ?: "",
                            lastMessageTimestamp = lastMessage?.receivedAt ?: lastMessage?.timestamp ?: 0L,
                            lastMessageThreadId = lastMessage?.threadId,
                        ),
                    )
                }
            }
        }

        /**
         * Thread-aware read path for opening Main: clears the conversation
         * badge and Main's unread messages only — thread unread dots survive
         * (threads-spec §6.2).
         */
        suspend fun markMainAsRead(peerHash: String) {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return
            conversationDao.markAsRead(peerHash, activeIdentity.identityHash)
            messageDao.markMainMessagesAsRead(peerHash, activeIdentity.identityHash)
        }

        /** Total message counts per thread ("N replies" hook); null-threadId row = Main. */
        @Suppress("SuspendFunWithFlowReturnType") // Suspend fetches the active identity before building the Flow
        suspend fun observeMessageCountsPerThread(peerHash: String): Flow<List<ThreadMessageCount>> {
            val identityHash = localIdentityDao.getActiveIdentitySync()?.identityHash
                ?: return flowOf(emptyList())
            return messageDao.observeMessageCountsPerThread(peerHash, identityHash)
        }

        /** Newest message per thread (thread sheet / expanding card previews). */
        @Suppress("SuspendFunWithFlowReturnType") // Suspend fetches the active identity before building the Flow
        suspend fun observeLastMessagesPerThread(peerHash: String): Flow<List<ThreadLastMessage>> {
            val identityHash = localIdentityDao.getActiveIdentitySync()?.identityHash
                ?: return flowOf(emptyList())
            return messageDao.observeLastMessagesPerThread(peerHash, identityHash)
        }

        /** Mark Main received messages read (thread-aware read path; thread rows untouched). */
        suspend fun markMainMessagesAsRead(peerHash: String) {
            val identityHash = localIdentityDao.getActiveIdentitySync()?.identityHash ?: return
            messageDao.markMainMessagesAsRead(peerHash, identityHash)
        }

        /** Paged Main-only messages (threads-enabled Main chip list), newest first. */
        @Suppress("SuspendFunWithFlowReturnType") // Suspend fetches the active identity before building the Flow
        suspend fun getMainMessagesPaged(
            peerHash: String,
            sortBySent: Boolean = false,
        ): Flow<PagingData<Message>> {
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return emptyFlow()
            val identityHash = activeIdentity.identityHash
            return Pager(
                config =
                    PagingConfig(
                        pageSize = 30,
                        initialLoadSize = 30,
                        prefetchDistance = 20,
                        enablePlaceholders = false,
                    ),
                pagingSourceFactory = {
                    if (sortBySent) {
                        messageDao.getMainMessagesPagedBySentTime(peerHash, identityHash)
                    } else {
                        messageDao.getMainMessagesPaged(peerHash, identityHash)
                    }
                },
            ).flow.map { pagingData ->
                pagingData.map { entity -> entity.toMessage() }
            }
        }

        /** Newest Main message (expanding chat card Main-row preview). */
        @Suppress("SuspendFunWithFlowReturnType") // Suspend fetches the active identity before building the Flow
        suspend fun observeMainLastMessage(peerHash: String): Flow<ThreadLastMessage?> {
            val identityHash = localIdentityDao.getActiveIdentitySync()?.identityHash
                ?: return flowOf(null)
            return messageDao.observeMainLastMessage(peerHash, identityHash)
        }
    }

    /** Main sentinel for draft targeting: null or empty threadId -> empty blob. */
    internal fun ByteArray?.orMainThreadId(): ByteArray =
        if (this == null || isEmpty()) DraftEntity.MAIN_THREAD_ID else this

/**
 * Map a stored [MessageEntity] back to the domain [Message]. Used by the
 * thread-scoped and Main-scoped paged queries (which return entities) so
 * they can share the existing `Message.toMessageUi()` presentation mapping.
 */
fun MessageEntity.toDomainMessage(): Message =
    Message(
        id = id,
        destinationHash = conversationHash,
        content = content,
        timestamp = timestamp,
        isFromMe = isFromMe,
        status = status,
        fieldsJson = fieldsJson,
        deliveryMethod = deliveryMethod,
        errorMessage = errorMessage,
        replyToMessageId = replyToMessageId,
        receivedHopCount = receivedHopCount,
        receivedInterface = receivedInterface,
        receivedRssi = receivedRssi,
        receivedSnr = receivedSnr,
        receivedAt = receivedAt,
        sentInterface = sentInterface,
        signatureStatus = signatureStatus,
        reactionsJson = reactionsJson,
        threadId = threadId,
    )
