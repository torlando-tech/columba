package network.columba.app.rns.host.persistence

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.ThreadGrouping
import network.columba.app.data.db.entity.AnnounceEntity
import network.columba.app.data.db.entity.AnnounceInterfaceSightingEntity
import network.columba.app.data.db.entity.ConversationEntity
import network.columba.app.data.db.entity.MessageEntity
import network.columba.app.data.db.entity.PeerActivityEventEntity
import network.columba.app.data.db.entity.PeerActivityType
import network.columba.app.data.db.entity.PeerIconEntity
import network.columba.app.data.db.entity.PeerIdentityEntity
import network.columba.app.data.util.HashUtils
import network.columba.app.data.util.TextSanitizer
import network.columba.app.data.model.InterfaceType
import network.columba.app.rns.api.model.DeliveryStatusUpdate
import network.columba.app.rns.api.util.ThreadFieldCodec
import network.columba.app.rns.host.di.ServiceDatabaseProvider
import network.columba.app.rns.host.util.PeerNameResolver
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.data.storage.AttachmentStorageManager
import network.columba.app.rns.api.model.ReceivedMessage
import network.columba.app.rns.api.model.IconAppearance
import network.columba.app.rns.api.util.toHex
import network.columba.app.data.repository.Message as DataMessage
import java.util.concurrent.atomic.AtomicInteger

/**
 * Result of one announce persistence attempt.
 *
 * [COMMITTED] wrote durable rows, [IGNORED] handled a duplicate/stale/no-op event
 * without writing, [REJECTED] tripped policy or validation, and [STORAGE_FAILURE]
 * failed inside Room and was rolled back. Only after-write storage failures are retryable.
 */
internal enum class AnnouncePersistOutcome {
    COMMITTED,
    IGNORED,
    REJECTED,
    STORAGE_FAILURE,
}

/**
 * Manages database persistence from the service process.
 *
 * This runs in the :reticulum process and writes directly to the database,
 * ensuring data is persisted even when the app process is killed.
 *
 * The service process receives announces and messages from Python/Reticulum,
 * and this manager persists them immediately rather than relying on IPC to
 * the app process (which may be dead).
 */
@Suppress("TooManyFunctions") // One persistence facade: peer activity, messages, claims, announces.
class ServicePersistenceManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settingsAccessor: ServiceSettingsAccessor,
    startDeliveryReconciliation: Boolean = true,
) {
    companion object {
        private const val TAG = "ServicePersistenceManager"
        private const val ANNOUNCE_TTL_MS = 30L * 24 * 60 * 60 * 1000 // 30 days
        private val ANNOUNCE_RETRY_DELAYS_MS = listOf(25L, 75L)
    }

    private val announcePersistenceFailures = AtomicInteger(0)

    /** Aggregate exhausted/storage failures; never contains destination, identity, or packet keys. */
    @androidx.annotation.VisibleForTesting
    internal val announcePersistenceFailureCount: Int
        get() = announcePersistenceFailures.get()

    /**
     * Check if a sender should be blocked based on privacy settings.
     * Returns true if the message should be blocked, false if it should be allowed.
     * Fails open: if checking contact status fails, the message is allowed through.
     */
    private suspend fun shouldBlockUnknownSender(
        sourceHash: String,
        identityHash: String,
    ): Boolean =
        try {
            if (settingsAccessor.getBlockUnknownSenders()) {
                val isKnownContact = contactDao.contactExists(sourceHash, identityHash)
                if (!isKnownContact) {
                    Log.d(TAG, "Blocking message from unknown sender: ${sourceHash.take(16)}")
                    true
                } else {
                    false
                }
            } else {
                false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Fail open: if we can't check the contact list, allow the message through
            Log.w(TAG, "Error checking contact status, allowing message: ${e.message}")
            false
        }

    private val database: ColumbaDatabase by lazy {
        ServiceDatabaseProvider.getDatabase(context)
    }

    private val announceDao by lazy { database.announceDao() }
    private val blockedPeerDao by lazy { database.blockedPeerDao() }
    private val contactDao by lazy { database.contactDao() }
    private val messageDao by lazy { database.messageDao() }
    private val conversationDao by lazy { database.conversationDao() }
    private val localIdentityDao by lazy { database.localIdentityDao() }
    private val peerIdentityDao by lazy { database.peerIdentityDao() }
    private val peerActivityDao by lazy { database.peerActivityDao() }
    private val peerIconDao by lazy { database.peerIconDao() }
    private val pendingDeliveryPersistence by lazy { PendingDeliveryPersistence(database) }
    private val pendingSignatureVerification by lazy { PendingSignatureVerification(database) }
    private val pendingFileNotificationSuperseder by lazy { PendingFileNotificationSuperseder(messageDao) }
    private val conversationRepository by lazy {
        ConversationRepository(
            conversationDao,
            messageDao,
            peerIdentityDao,
            localIdentityDao,
            AttachmentStorageManager(context),
            database.draftDao(),
            threadDao,
            database,
        )
    }

    init {
        if (startDeliveryReconciliation) {
            pendingDeliveryPersistence.startReconciliation(scope)
            pendingSignatureVerification.startReconciliation(scope)
        }
    }
    private val threadDao by lazy { database.threadDao() }

    /**
     * Check if a peer is explicitly blocked.
     * This is defense-in-depth: catches messages during the window between
     * Python init and LXMF ignore list restore.
     * Fails open: if DB check fails, message is allowed through.
     */
    private suspend fun isBlockedPeer(
        sourceHash: String,
        identityHash: String,
    ): Boolean =
        try {
            blockedPeerDao.isBlocked(sourceHash, identityHash)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Error checking blocked status, allowing message: ${e.message}")
            false
        }

    private data class AnnouncePersistAttempt(
        val outcome: AnnouncePersistOutcome,
        val retryable: Boolean = false,
    )

    @Suppress("LongParameterList") // Mirrors announce fields forwarded by PeerActivityCollector.
    private data class AnnouncePersistenceInput(
        val destinationHash: String,
        val peerName: String,
        val publicKey: ByteArray,
        val appData: ByteArray?,
        val hops: Int,
        val timestamp: Long,
        val nodeType: String,
        val receivingInterface: String?,
        val receivingInterfaceType: String?,
        val aspect: String?,
        val stampCost: Int?,
        val stampCostFlexibility: Int?,
        val peeringCost: Int?,
        val propagationTransferLimitKb: Int?,
        val announcePacketHash: String?,
        val isPathResponse: Boolean,
    )

    private data class AnnounceWriteState(
        var rejected: Boolean = false,
        var writesStarted: Boolean = false,
        var wroteAnyRow: Boolean = false,
        var wroteAnnounceRow: Boolean = false,
    )

    private data class AnnounceAdmission(
        val metadataMayAdvance: Boolean,
        val advancesAnnounceSighting: Boolean,
        val recordsInterfaceSighting: Boolean,
    )

    /**
     * Persist an announce to the database.
     * Called from PeerActivityCollector in the service process. This suspends
     * until the announce, activity, and derived peer identity are persisted.
     *
     * This preserves existing favorite status and icon appearance.
     */
    @Suppress("LongParameterList")
    suspend fun persistAnnounce(
        destinationHash: String,
        peerName: String,
        publicKey: ByteArray,
        appData: ByteArray?,
        hops: Int,
        timestamp: Long,
        nodeType: String,
        receivingInterface: String?,
        receivingInterfaceType: String?,
        aspect: String?,
        stampCost: Int?,
        stampCostFlexibility: Int?,
        peeringCost: Int?,
        propagationTransferLimitKb: Int?,
        announcePacketHash: String? = null,
        isPathResponse: Boolean = false,
    ): Boolean =
        when (
            persistAnnounceOutcome(
                destinationHash = destinationHash,
                peerName = peerName,
                publicKey = publicKey,
                appData = appData,
                hops = hops,
                timestamp = timestamp,
                nodeType = nodeType,
                receivingInterface = receivingInterface,
                receivingInterfaceType = receivingInterfaceType,
                aspect = aspect,
                stampCost = stampCost,
                stampCostFlexibility = stampCostFlexibility,
                peeringCost = peeringCost,
                propagationTransferLimitKb = propagationTransferLimitKb,
                announcePacketHash = announcePacketHash,
                isPathResponse = isPathResponse,
            )
        ) {
            AnnouncePersistOutcome.COMMITTED, AnnouncePersistOutcome.IGNORED -> true
            AnnouncePersistOutcome.REJECTED, AnnouncePersistOutcome.STORAGE_FAILURE -> false
        }

    @Suppress("LongParameterList", "LongMethod")
    internal suspend fun persistAnnounceOutcome(
        destinationHash: String,
        peerName: String,
        publicKey: ByteArray,
        appData: ByteArray?,
        hops: Int,
        timestamp: Long,
        nodeType: String,
        receivingInterface: String?,
        receivingInterfaceType: String?,
        aspect: String?,
        stampCost: Int?,
        stampCostFlexibility: Int?,
        peeringCost: Int?,
        propagationTransferLimitKb: Int?,
        announcePacketHash: String? = null,
        isPathResponse: Boolean = false,
    ): AnnouncePersistOutcome {
        val input =
            AnnouncePersistenceInput(
                destinationHash = destinationHash,
                peerName = peerName,
                publicKey = publicKey,
                appData = appData,
                hops = hops,
                timestamp = timestamp,
                nodeType = nodeType,
                receivingInterface = receivingInterface,
                receivingInterfaceType = receivingInterfaceType,
                aspect = aspect,
                stampCost = stampCost,
                stampCostFlexibility = stampCostFlexibility,
                peeringCost = peeringCost,
                propagationTransferLimitKb = propagationTransferLimitKb,
                announcePacketHash = announcePacketHash,
                isPathResponse = isPathResponse,
            )
        var attempt = persistAnnounceAttempt(input)
        for (delayMs in ANNOUNCE_RETRY_DELAYS_MS) {
            if (attempt.outcome != AnnouncePersistOutcome.STORAGE_FAILURE || !attempt.retryable) break
            currentCoroutineContext().ensureActive()
            delay(delayMs.coerceAtLeast(1L))
            currentCoroutineContext().ensureActive()
            attempt = persistAnnounceAttempt(input)
        }
        if (attempt.outcome == AnnouncePersistOutcome.STORAGE_FAILURE) {
            val failures = announcePersistenceFailures.incrementAndGet()
            Log.w(TAG, "Announce persistence failures=$failures")
        }
        return attempt.outcome
    }

    private suspend fun persistAnnounceAttempt(input: AnnouncePersistenceInput): AnnouncePersistAttempt {
        if (input.publicKey.isEmpty()) {
            Log.d(TAG, "Ignoring announce without validated public key")
            return AnnouncePersistAttempt(AnnouncePersistOutcome.REJECTED)
        }
        val normalizedHash = input.destinationHash.lowercase()
        val state = AnnounceWriteState()
        return try {
            database.withTransaction<Unit> {
                val activeIdentity = localIdentityDao.getActiveIdentitySync()
                if (activeIdentity != null && isBlockedPeer(normalizedHash, activeIdentity.identityHash)) {
                    Log.d(TAG, "Ignoring announce from blocked peer: ${normalizedHash.take(16)}")
                    state.rejected = true
                    return@withTransaction
                }
                val existing = announceDao.getAnnounce(normalizedHash)
                writeAnnounceRows(input, normalizedHash, existing, state)
            }
            val outcome =
                when {
                    state.rejected -> AnnouncePersistOutcome.REJECTED
                    state.wroteAnyRow -> AnnouncePersistOutcome.COMMITTED
                    else -> AnnouncePersistOutcome.IGNORED
                }
            Log.d(
                TAG,
                when {
                    state.wroteAnnounceRow -> "Service persisted announce: ${normalizedHash.take(16)}"
                    state.wroteAnyRow -> "Service recorded stale announce packet: ${normalizedHash.take(16)}"
                    else -> "Service skipped announce without a write: ${normalizedHash.take(16)}"
                },
            )
            AnnouncePersistAttempt(outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error persisting announce in service", e)
            AnnouncePersistAttempt(
                AnnouncePersistOutcome.STORAGE_FAILURE,
                retryable = state.writesStarted,
            )
        }
    }

    private suspend fun writeAnnounceRows(
        input: AnnouncePersistenceInput,
        normalizedHash: String,
        existing: AnnounceEntity?,
        state: AnnounceWriteState,
    ) {
        val persistedName = resolvePersistedName(input.peerName, existing, normalizedHash)
        val canonicalInterfaceType = resolveInterfaceType(input.receivingInterfaceType, input.receivingInterface)
        val identityHash = HashUtils.computeIdentityHash(input.publicKey)
        val admission = admitAnnouncePacket(input, normalizedHash, existing, state) ?: return
        val entity =
            buildAnnounceEntity(
                input = input,
                existing = existing,
                normalizedHash = normalizedHash,
                persistedName = persistedName,
                canonicalInterfaceType = canonicalInterfaceType,
                identityHash = identityHash,
                advancesAnnounceSighting = admission.advancesAnnounceSighting,
            )
        val parentNeedsWrite =
            admission.metadataMayAdvance ||
                (existing != null && input.timestamp == existing.lastSeenTimestamp && entity != existing)
        if (parentNeedsWrite) {
            state.writesStarted = true
            // The parent was loaded above in this same writer transaction: update
            // the existing row in place instead of paying an upsert's failed
            // insert. Missing parents keep the insert-capable upsert path.
            if (existing != null) {
                announceDao.updateAnnounce(entity)
            } else {
                announceDao.upsertAnnounce(entity)
            }
            state.wroteAnyRow = true
            state.wroteAnnounceRow = true
        }

        val sighting =
            AnnounceInterfaceSightingEntity(
                destinationHash = normalizedHash,
                interfaceType = canonicalInterfaceType.storageName,
                receivingInterface = input.receivingInterface,
                lastSeenTimestamp = if (admission.recordsInterfaceSighting) input.timestamp else 0L,
                hops = input.hops,
            )
        if (admission.recordsInterfaceSighting) {
            state.writesStarted = true
            announceDao.upsertInterfaceSighting(sighting)
            state.wroteAnyRow = true
            state.wroteAnnounceRow = true
        } else if (admission.metadataMayAdvance) {
            state.writesStarted = true
            announceDao.upsertInterfaceSightingMetadata(sighting)
            state.wroteAnyRow = true
            state.wroteAnnounceRow = true
        }

        if (admission.metadataMayAdvance || admission.recordsInterfaceSighting) {
            state.writesStarted = true
            persistAnnouncePeerIdentity(
                publicKey = input.publicKey,
                identityHash = identityHash,
                timestamp = input.timestamp,
                recordsInterfaceSighting = admission.recordsInterfaceSighting,
            )
            state.wroteAnyRow = true
            state.wroteAnnounceRow = true
        }
    }

    private suspend fun admitAnnouncePacket(
        input: AnnouncePersistenceInput,
        normalizedHash: String,
        existing: AnnounceEntity?,
        state: AnnounceWriteState,
    ): AnnounceAdmission? {
        val eligiblePacket = !input.isPathResponse && !input.announcePacketHash.isNullOrBlank()
        val stalePacket = eligiblePacket && existing != null && input.timestamp < existing.lastSeenTimestamp
        if (stalePacket) {
            state.writesStarted = true
            val eventId = "announce:${input.announcePacketHash.orEmpty()}"
            val inserted = peerActivityDao.insertEventIfMissing(PeerActivityEventEntity(eventId.lowercase()))
            state.wroteAnyRow = inserted != -1L
            Log.d(TAG, "Ignoring stale announce packet without advancing activity: ${normalizedHash.take(16)}")
            return null
        }
        if (eligiblePacket) state.writesStarted = true
        val admittedPacket =
            eligiblePacket &&
                peerActivityDao.recordActivityOnce(
                    eventId = "announce:${input.announcePacketHash}",
                    destinationHash = normalizedHash,
                    receivedAt = input.timestamp,
                    activityType = PeerActivityType.ANNOUNCE,
                )
        val repeatPacket = eligiblePacket && !admittedPacket
        if (repeatPacket) {
            Log.d(TAG, "Ignoring replayed announce packet: ${normalizedHash.take(16)}")
            return null
        }
        val newerObservation = existing == null || input.timestamp > existing.lastSeenTimestamp
        val metadataMayAdvance = newerObservation
        val advancesAnnounceSighting = admittedPacket && newerObservation
        val recordsInterfaceSighting =
            admittedPacket && (existing == null || input.timestamp >= existing.lastSeenTimestamp)
        return if (metadataMayAdvance || recordsInterfaceSighting) {
            AnnounceAdmission(metadataMayAdvance, advancesAnnounceSighting, recordsInterfaceSighting)
        } else {
            null
        }
    }

    private fun resolvePersistedName(
        peerName: String,
        existing: AnnounceEntity?,
        normalizedHash: String,
    ): String =
        peerName.takeIf(PeerNameResolver::isValidPeerName)
            ?: existing?.peerName?.takeIf(PeerNameResolver::isValidPeerName)
            ?: PeerNameResolver.formatHashAsFallback(normalizedHash)

    private fun resolveInterfaceType(
        receivingInterfaceType: String?,
        receivingInterface: String?,
    ): InterfaceType {
        val declaredInterfaceType = InterfaceType.fromName(receivingInterfaceType)
        return declaredInterfaceType.takeUnless { it == InterfaceType.UNKNOWN }
            ?: InterfaceType.fromName(receivingInterface)
    }

    private fun buildAnnounceEntity(
        input: AnnouncePersistenceInput,
        existing: AnnounceEntity?,
        normalizedHash: String,
        persistedName: String,
        canonicalInterfaceType: InterfaceType,
        identityHash: String,
        advancesAnnounceSighting: Boolean,
    ): AnnounceEntity =
        if (existing != null && input.timestamp == existing.lastSeenTimestamp) {
            mergeEqualTimestampAnnounce(
                input = input,
                existing = existing,
                normalizedHash = normalizedHash,
                persistedName = persistedName,
                canonicalInterfaceType = canonicalInterfaceType,
                identityHash = identityHash,
            )
        } else {
            newAnnounceEntity(
                input = input,
                existing = existing,
                normalizedHash = normalizedHash,
                persistedName = persistedName,
                canonicalInterfaceType = canonicalInterfaceType,
                identityHash = identityHash,
                advancesAnnounceSighting = advancesAnnounceSighting,
            )
        }

    private fun mergeEqualTimestampAnnounce(
        input: AnnouncePersistenceInput,
        existing: AnnounceEntity,
        normalizedHash: String,
        persistedName: String,
        canonicalInterfaceType: InterfaceType,
        identityHash: String,
    ): AnnounceEntity =
        // Equal-time observations preserve the chosen destination metadata, but fill
        // service-only fields the earlier writer could not derive (parsed display name).
        existing.copy(
            peerName =
                if (existing.peerName == PeerNameResolver.formatHashAsFallback(normalizedHash) ||
                    !PeerNameResolver.isValidPeerName(existing.peerName)
                ) {
                    persistedName
                } else {
                    existing.peerName
                },
            publicKey = existing.publicKey.takeIf { it.isNotEmpty() } ?: input.publicKey,
            appData = existing.appData ?: input.appData,
            lastSeenTimestamp = existing.lastSeenTimestamp,
            receivingInterface = existing.receivingInterface ?: input.receivingInterface,
            receivingInterfaceType = existing.receivingInterfaceType ?: canonicalInterfaceType.storageName,
            aspect = existing.aspect ?: input.aspect,
            stampCost = existing.stampCost ?: input.stampCost,
            stampCostFlexibility = existing.stampCostFlexibility ?: input.stampCostFlexibility,
            peeringCost = existing.peeringCost ?: input.peeringCost,
            propagationTransferLimitKb =
                existing.propagationTransferLimitKb ?: input.propagationTransferLimitKb,
            computedIdentityHash = existing.computedIdentityHash ?: identityHash,
        )

    private fun newAnnounceEntity(
        input: AnnouncePersistenceInput,
        existing: AnnounceEntity?,
        normalizedHash: String,
        persistedName: String,
        canonicalInterfaceType: InterfaceType,
        identityHash: String,
        advancesAnnounceSighting: Boolean,
    ): AnnounceEntity {
        val lastSeenTimestamp =
            if (advancesAnnounceSighting) {
                input.timestamp
            } else {
                existing?.lastSeenTimestamp ?: 0L
            }
        return AnnounceEntity(
            destinationHash = normalizedHash,
            peerName = persistedName,
            publicKey = input.publicKey,
            appData = input.appData,
            hops = input.hops,
            lastSeenTimestamp = lastSeenTimestamp,
            nodeType = input.nodeType,
            receivingInterface = input.receivingInterface,
            receivingInterfaceType = canonicalInterfaceType.storageName,
            aspect = input.aspect,
            isFavorite = existing?.isFavorite ?: false,
            favoritedTimestamp = existing?.favoritedTimestamp,
            stampCost = input.stampCost,
            stampCostFlexibility = input.stampCostFlexibility,
            peeringCost = input.peeringCost,
            propagationTransferLimitKb =
                input.propagationTransferLimitKb ?: existing?.propagationTransferLimitKb,
            computedIdentityHash = identityHash,
        )
    }

    private suspend fun persistAnnouncePeerIdentity(
        publicKey: ByteArray,
        identityHash: String,
        timestamp: Long,
        recordsInterfaceSighting: Boolean,
    ) {
        val existingPeerIdentity = peerIdentityDao.getPeerIdentity(identityHash)
        val lastSeen =
            if (recordsInterfaceSighting) {
                maxOf(existingPeerIdentity?.lastSeenTimestamp ?: Long.MIN_VALUE, timestamp)
            } else {
                existingPeerIdentity?.lastSeenTimestamp ?: 0L
            }
        // This read and write share the same Room write transaction. Keep the invalidation
        // for unchanged keys without rehashing the key and replacing both index entries.
        if (existingPeerIdentity != null && existingPeerIdentity.publicKey.contentEquals(publicKey)) {
            peerIdentityDao.updateSightingTimestamp(identityHash, lastSeen)
        } else {
            peerIdentityDao.insertPeerIdentity(PeerIdentityEntity(identityHash, publicKey, lastSeen))
        }
    }

    /**
     * Persist a peer's public key to the database.
     * Called when we receive an announce with a public key.
     */
    fun persistPeerIdentity(
        peerHash: String,
        publicKey: ByteArray,
    ) {
        scope.launch {
            try {
                val entity =
                    PeerIdentityEntity(
                        peerHash = peerHash,
                        publicKey = publicKey,
                        lastSeenTimestamp = System.currentTimeMillis(),
                    )
                peerIdentityDao.insertPeerIdentity(entity)
                Log.d(TAG, "Service persisted peer identity: $peerHash")
            } catch (e: Exception) {
                Log.e(TAG, "Error persisting peer identity in service: $peerHash", e)
            }
        }
    }

    /**
     * The service-local message consumer persists complete messages even with
     * no IPC observers. Use the same attachment extraction and atomic dedupe
     * as the UI fallback, scoped to the recipient on the original wire.
     *
     * @return [ReceivedMessagePersist.Inserted] when this call stored the message — the
     *   only outcome that may notify, [ReceivedMessagePersist.Duplicate] when the row was
     *   already stored (replay, or the app process stored it first) — the stored row is
     *   left untouched, because re-saving it would REPLACE it and re-arm
     *   `notificationHandled`, and
     *   [ReceivedMessagePersist.Dropped] when it was filtered out or the write failed.
     *
     *   Inserted-vs-Duplicate is advisory under a cross-process race (both processes can
     *   miss each other's insert); the notification claim is what guarantees exactly one
     *   notification, so a wrong Duplicate only delays the post to the app's reconciler.
     */
    suspend fun persistReceivedMessage(message: ReceivedMessage): ReceivedMessagePersist =
        try {
            val sender = message.sourceHash.toHex()
            val recipient = localIdentityDao.getIdentityByDestinationHash(message.destinationHash.toHex())
            val mayPersist =
                recipient != null &&
                    !isBlockedPeer(sender, recipient.identityHash) &&
                    !shouldBlockUnknownSender(sender, recipient.identityHash)
            // Prepare disk-backed fields before the outer transaction as well:
            // repository.saveMessage's transaction nests inside this one.
            val alreadyStored =
                recipient != null && messageDao.messageExists(message.messageHash, recipient.identityHash)
            val preparedFields =
                if (recipient != null && mayPersist && !alreadyStored) {
                    conversationRepository.extractLargeAttachments(message.messageHash, message.fieldsJson)
                } else {
                    message.fieldsJson
                }
            val preparedMessage = message.toStoredMessage(sender, preparedFields)
            database.withTransaction {
                val identity = recipient ?: return@withTransaction ReceivedMessagePersist.Dropped
                if (!mayPersist || isBlockedPeer(sender, identity.identityHash) || shouldBlockUnknownSender(sender, identity.identityHash)) {
                    return@withTransaction ReceivedMessagePersist.Dropped
                }
                val existing = conversationDao.getConversation(sender, identity.identityHash)
                val peerName =
                    PeerNameResolver.resolve(
                        peerHash = sender,
                        cachedName = existing?.peerName,
                        contactNicknameLookup = { contactDao.getContact(sender, identity.identityHash)?.customNickname },
                        announcePeerNameLookup = { announceDao.getAnnounce(sender)?.peerName },
                    )
                if (messageDao.messageExists(message.messageHash, identity.identityHash)) {
                    // A second delivery of the same message id: the original already owns
                    // (or will own) the notification. Never re-save — REPLACE would
                    // overwrite the stored content/status and reset notificationHandled.
                    return@withTransaction ReceivedMessagePersist.Duplicate
                }
                conversationRepository.saveMessage(
                    peerHash = sender,
                    peerName = peerName,
                    message = preparedMessage,
                    peerPublicKey = message.publicKey,
                    localIdentityHash = identity.identityHash,
                    attachmentsPrepared = true,
                )
                // Restore/export reads peer_identities, not conversation keys. Only
                // retain key material deriving this sender's LXMF destination, and
                // store its identity hash just as announce persistence does.
                val publicKey = message.publicKey
                if (publicKey != null && LxmfSignatureVerifier.senderHash(publicKey) == sender) {
                    peerIdentityDao.insertPeerIdentity(
                        PeerIdentityEntity(
                            peerHash = HashUtils.computeIdentityHash(publicKey),
                            publicKey = publicKey,
                            lastSeenTimestamp = System.currentTimeMillis(),
                        ),
                    )
                }
                // A live IPC callback is not guaranteed after an app restart, so icon
                // appearance must survive from the service process itself. Invalid or
                // missing appearance leaves any existing icon untouched.
                persistReceivedIcon(sender, message.iconAppearance)
                ReceivedMessagePersist.Inserted(
                    identityHash = identity.identityHash,
                    messageId = message.messageHash,
                    peerHash = sender,
                    peerName = peerName,
                    preview = preparedMessage.content,
                    threadIdHex = preparedMessage.threadId?.toHex(),
                    // Same rule as MessageCollector.isSavedPeer: a contact, or a
                    // favourited announce (the legacy "Save Peer" star).
                    isSavedPeer =
                        announceDao.getAnnounce(sender)?.isFavorite == true ||
                            contactDao.contactExists(sender, identity.identityHash),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Could not persist received message ${message.messageHash}", e)
            ReceivedMessagePersist.Dropped
        }

    /**
     * Claim the notification for a stored message.
     *
     * A conditional UPDATE on `messages.notificationHandled`: true means this caller owns
     * the notification for [messageId]; false means the app process (or an earlier pass)
     * already claimed it, so nothing may be posted.
     */
    suspend fun claimNotification(
        messageId: String,
        identityHash: String,
    ): Boolean = messageDao.ackNotificationHandled(messageId, identityHash) == 1

    /**
     * Release a claim whose post failed, so the message is retried by the app's reconciler
     * or the next service pass instead of being silently dropped.
     */
    suspend fun releaseNotification(
        messageId: String,
        identityHash: String,
    ) {
        runCatching { messageDao.unackNotificationHandled(messageId, identityHash) }
            .onFailure { Log.w(TAG, "Could not release notification claim for ${messageId.take(16)}", it) }
    }

    private suspend fun persistReceivedIcon(
        sender: String,
        appearance: IconAppearance?,
    ) {
        if (appearance == null) return
        if (appearance.iconName.isNotEmpty() &&
            appearance.foregroundColor.isNotEmpty() &&
            appearance.backgroundColor.isNotEmpty()
        ) {
            peerIconDao.upsertIcon(
                PeerIconEntity(
                    destinationHash = sender,
                    iconName = appearance.iconName,
                    foregroundColor = appearance.foregroundColor,
                    backgroundColor = appearance.backgroundColor,
                    updatedTimestamp = System.currentTimeMillis(),
                ),
            )
        }
    }

    /**
     * Persist a received message to the database.
     * Called from EventHandler.handleMessageEvent() in the service process.
     *
     * This includes identity scoping to ensure messages are saved to the correct identity.
     *
     * This is a suspend function that completes before returning, ensuring the message
     * is fully persisted before sync completion is reported to the UI.
     *
     * @return true if the message was persisted (or already exists), false if blocked or error.
     *         The caller should only broadcast to the app process if this returns true.
     */
    @Suppress("LongParameterList", "LongMethod", "ReturnCount") // Parameters mirror MessageEntity fields; early returns for clarity
    suspend fun persistMessage(
        messageHash: String,
        content: String,
        sourceHash: String,
        timestamp: Long,
        fieldsJson: String?,
        publicKey: ByteArray?,
        replyToMessageId: String?,
        deliveryMethod: String?,
        hasFileAttachments: Boolean = false,
        receivedHopCount: Int? = null,
        receivedInterface: String? = null,
        receivedRssi: Int? = null,
        receivedSnr: Float? = null,
    ): Boolean {
        try {
            // Get active identity to scope the message correctly
            val activeIdentity = localIdentityDao.getActiveIdentitySync()
            if (activeIdentity == null) {
                Log.w(TAG, "No active identity - cannot persist message")
                return false
            }

            // Check if this peer is explicitly blocked (defense-in-depth for LXMF ignore list)
            if (isBlockedPeer(sourceHash, activeIdentity.identityHash)) {
                Log.d(TAG, "Blocking message from blocked peer: ${sourceHash.take(16)}")
                return false
            }

            // Check if we should block this sender
            if (shouldBlockUnknownSender(sourceHash, activeIdentity.identityHash)) {
                return false
            }

            // Local wall-clock time at the protocol ingestion boundary. The
            // sender-provided LXMF timestamp is display data, not presence.
            val receivedAt = System.currentTimeMillis()

            // Check for duplicates (composite key is id + identityHash)
            val existingMessage = messageDao.getMessageById(messageHash, activeIdentity.identityHash)
            if (existingMessage != null) {
                Log.d(TAG, "Message already exists - skipping duplicate: $messageHash")
                // Accept duplicate admission; the durable notification marker determines whether to alert.
                return true
            }

            // Create/update conversation
            val existingConversation =
                conversationDao.getConversation(
                    sourceHash,
                    activeIdentity.identityHash,
                )

            // Sanitize content to remove control characters and normalize whitespace
            val sanitizedContent = TextSanitizer.sanitizeMessage(content)
            val sanitizedPreview = TextSanitizer.sanitizePreview(content)

            // Get peer name using centralized resolver, then sanitize
            val resolvedName =
                PeerNameResolver.resolve(
                    peerHash = sourceHash,
                    cachedName = existingConversation?.peerName,
                    contactNicknameLookup = {
                        contactDao.getContact(sourceHash, activeIdentity.identityHash)?.customNickname
                    },
                    announcePeerNameLookup = {
                        announceDao.getAnnounce(sourceHash)?.peerName
                    },
                )
            val peerName = TextSanitizer.sanitizePeerName(resolvedName)

            // One real Room transaction: the conversation preview, the message
            // row, the peer-activity stamp, and the thread bump commit together,
            // so a reader can never see a message without its preview or its
            // thread state.
            database.withTransaction {
                // The earlier lookup avoids needless work, but only this check
                // under the write lock makes concurrent UI/service replay safe.
                if (messageDao.messageExists(messageHash, activeIdentity.identityHash)) return@withTransaction
                val currentConversation = conversationDao.getConversation(sourceHash, activeIdentity.identityHash)
                // Insert/update conversation
                if (currentConversation != null) {
                    // Update peerName if we resolved a better name (nickname or announce)
                    val updatedPeerName =
                        if (PeerNameResolver.isValidPeerName(resolvedName)) peerName else currentConversation.peerName
                    val updated =
                        currentConversation.copy(
                            peerName = updatedPeerName,
                            lastMessage = sanitizedPreview,
                            lastMessageTimestamp = receivedAt,
                            unreadCount = currentConversation.unreadCount + 1,
                            peerPublicKey = publicKey ?: currentConversation.peerPublicKey,
                        )
                    conversationDao.updateConversation(updated)
                } else {
                    val newConversation =
                        ConversationEntity(
                            peerHash = sourceHash,
                            identityHash = activeIdentity.identityHash,
                            peerName = peerName,
                            peerPublicKey = publicKey,
                            lastMessage = sanitizedPreview,
                            lastMessageTimestamp = receivedAt,
                            unreadCount = 1,
                            lastSeenTimestamp = 0,
                        )
                    conversationDao.insertConversation(newConversation)
                }

                // Insert message
                val messageEntity =
                    MessageEntity(
                        id = messageHash,
                        conversationHash = sourceHash,
                        identityHash = activeIdentity.identityHash,
                        content = sanitizedContent,
                        timestamp = timestamp,
                        isFromMe = false,
                        status = "delivered",
                        isRead = false,
                        fieldsJson = fieldsJson,
                        replyToMessageId = replyToMessageId,
                        deliveryMethod = deliveryMethod,
                        errorMessage = null,
                        receivedHopCount = receivedHopCount,
                        receivedInterface = receivedInterface,
                        receivedRssi = receivedRssi,
                        receivedSnr = receivedSnr,
                        receivedAt = receivedAt,
                        threadId = ThreadFieldCodec.threadIdFromFieldsJson(fieldsJson),
                        notificationHandled = false,
                    )
                messageDao.insertMessage(messageEntity)
                peerActivityDao.recordActivity(sourceHash, receivedAt, PeerActivityType.MESSAGE)

                // Threads-spec §4.3: implicit thread creation / activity bump /
                // first-sighting root hook. T comes from fieldsJson key "8"; the
                // root candidate is the explicit replyToMessageId parameter or
                // the canonical 0x30 field. Unresolved targets degrade to no
                // root — the message is already persisted and never dropped.
                if (messageEntity.threadId != null) {
                    ThreadGrouping.applyMessageActivity(
                        threadDao = threadDao,
                        messageDao = messageDao,
                        identityHash = activeIdentity.identityHash,
                        conversationHash = sourceHash,
                        threadId = messageEntity.threadId,
                        replyToMessageId = replyToMessageId
                            ?: ThreadFieldCodec.replyHashFromFieldsJson(fieldsJson),
                        content = sanitizedContent,
                        activityAt = receivedAt,
                    )
                }
            }

            // Check if this message has file attachments and should supersede a pending notification
            if (hasFileAttachments) {
                pendingFileNotificationSuperseder.supersede(
                    sourceHash,
                    activeIdentity.identityHash,
                    messageHash,
                )
            }

            // Store peer public key if available
            if (publicKey != null) {
                persistPeerIdentity(sourceHash, publicKey)
            }

            Log.d(TAG, "Service persisted message from ${sourceHash.take(16)}")
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Error persisting message in service from $sourceHash", e)
            return false
        }
    }

    /**
     * Admit one fresh inbound LXMF message for presence after applying the
     * same identity-scoped privacy policy as message persistence.
     */
    suspend fun persistIncomingMessageActivity(
        messageHash: String,
        sourceHash: String,
        deliveryMethod: String?,
        receivedAt: Long = System.currentTimeMillis(),
    ): Boolean =
        try {
            if (messageHash.isBlank() || sourceHash.isBlank()) return false
            // A propagated fetch proves relay availability, not current sender activity.
            if (deliveryMethod.equals("propagated", ignoreCase = true)) return false
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return false
            if (isBlockedPeer(sourceHash, activeIdentity.identityHash)) return false
            if (shouldBlockUnknownSender(sourceHash, activeIdentity.identityHash)) return false
            peerActivityDao.recordActivityOnce(
                eventId = "message:$messageHash",
                destinationHash = sourceHash,
                receivedAt = receivedAt,
                activityType = PeerActivityType.MESSAGE,
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error persisting inbound message activity for $sourceHash", e)
            false
        }

    /** Admit one authenticated reaction-only LXMF frame once. */
    suspend fun persistReactionActivity(
        eventId: String,
        sourceHash: String,
        receivedAt: Long = System.currentTimeMillis(),
    ): Boolean =
        try {
            if (eventId.isBlank() || sourceHash.isBlank()) return false
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return false
            if (isBlockedPeer(sourceHash, activeIdentity.identityHash)) return false
            if (shouldBlockUnknownSender(sourceHash, activeIdentity.identityHash)) return false
            peerActivityDao.recordActivityOnce(
                eventId = "reaction:$eventId",
                destinationHash = sourceHash,
                receivedAt = receivedAt,
                activityType = PeerActivityType.MESSAGE,
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error persisting reaction activity for $sourceHash", e)
            false
        }

    /** Record an activity event captured directly by the service-owned backend. */
    suspend fun recordPeerActivity(
        destinationHash: String,
        activityType: String,
        receivedAt: Long = System.currentTimeMillis(),
    ): Boolean =
        try {
            if (destinationHash.isBlank()) return false
            peerActivityDao.recordActivity(destinationHash, receivedAt, activityType)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error persisting peer activity for $destinationHash", e)
            false
        }

    /** Persist a verified delivery proof received for one of our outgoing messages. */
    suspend fun persistDeliveryProof(
        update: DeliveryStatusUpdate,
        receivedAt: Long = System.currentTimeMillis(),
    ): Boolean = pendingDeliveryPersistence.persistProof(update, receivedAt)

    /** Persist protocol lifecycle state in the service process, independent of UI ownership. */
    suspend fun persistDeliveryStatus(update: DeliveryStatusUpdate): Boolean =
        pendingDeliveryPersistence.persistStatus(update)

    /** Reconcile the durable inbox after startup, Room invalidation, or a new event. */
    @androidx.annotation.VisibleForTesting
    internal suspend fun reconcilePendingDeliveryStatuses(): Boolean =
        pendingDeliveryPersistence.reconcile()

    /**
     * Persist direct telemetry reception. Collector-stream entries are
     * historical relays and must not impersonate their original authors.
     */
    suspend fun persistTelemetryActivity(
        sourceHash: String,
        eventId: String,
        receivedAt: Long = System.currentTimeMillis(),
        isDirect: Boolean,
    ): Boolean =
        try {
            if (!isDirect || sourceHash.isBlank() || eventId.isBlank()) return false
            val activeIdentity = localIdentityDao.getActiveIdentitySync() ?: return false
            if (isBlockedPeer(sourceHash, activeIdentity.identityHash)) return false
            if (shouldBlockUnknownSender(sourceHash, activeIdentity.identityHash)) return false
            peerActivityDao.recordActivityOnce(
                eventId = "telemetry:$eventId",
                destinationHash = sourceHash,
                receivedAt = receivedAt,
                activityType = PeerActivityType.TELEMETRY,
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error persisting telemetry activity for $sourceHash", e)
            false
        }

    /**
     * Check if an announce exists (for de-duplication in app process).
     */
    suspend fun announceExists(destinationHash: String): Boolean =
        try {
            announceDao.announceExists(destinationHash)
        } catch (e: Exception) {
            Log.e(TAG, "Error checking announce existence: $destinationHash", e)
            false
        }

    /**
     * Check if a message exists (for de-duplication in app process).
     */
    suspend fun messageExists(messageHash: String): Boolean {
        return try {
            val activeIdentity = localIdentityDao.getActiveIdentitySync()
            if (activeIdentity == null) {
                Log.w(TAG, "No active identity for message existence check")
                return false
            }
            messageDao.getMessageById(messageHash, activeIdentity.identityHash) != null
        } catch (e: Exception) {
            Log.e(TAG, "Error checking message existence: $messageHash", e)
            false
        }
    }

    /**
     * Look up display name for a peer with priority:
     * 1. Contact's custom nickname (user-set, by destination hash)
     * 2. Announce peer name (from network, by destination hash)
     * 3. Contact nickname, then announce peer name, resolved through the announce
     *    that carries the given identity hash (for LXST calls, which provide an
     *    identity hash instead of a destination hash; contacts are keyed by
     *    destination hash, so the announce is the bridge)
     * 4. null (caller should use formatted hash as fallback)
     *
     * @param peerHash Either a destination hash or an identity hash (32-char hex).
     *   LXST incoming calls provide identity hashes; standard lookups use destination hashes.
     */
    suspend fun lookupDisplayName(peerHash: String): String? {
        return try {
            Log.d(TAG, "Looking up display name for: $peerHash")

            // Get active identity for contact lookup
            val activeIdentity = localIdentityDao.getActiveIdentitySync()
            Log.d(TAG, "Active identity: ${activeIdentity?.identityHash?.take(16)}")

            // Try destination-hash-based lookups first (contact nickname, then announce name)
            val resolvedName =
                PeerNameResolver.resolve(
                    peerHash = peerHash,
                    contactNicknameLookup = {
                        activeIdentity?.let {
                            contactDao.getContact(peerHash, it.identityHash)?.customNickname
                        }
                    },
                    announcePeerNameLookup = {
                        announceDao.getAnnounce(peerHash)?.peerName
                    },
                )

            if (PeerNameResolver.isValidPeerName(resolvedName)) {
                return resolvedName
            }

            // Destination hash lookup failed — try as identity hash.
            // This path is used by LXST calls, which provide identity hashes. Contacts
            // are keyed by destination hash, so resolve the announce behind the identity
            // first and re-run the same nickname -> peer-name chain against its
            // destination; without that bridge a caller shown under a saved nickname
            // while ringing would flip to the advertised name once answered.
            Log.d(TAG, "Trying identity hash lookup...")
            val announceByIdentity = announceDao.getAnnounceByIdentityHash(peerHash.lowercase())
            if (announceByIdentity != null) {
                val destinationHash = announceByIdentity.destinationHash
                val resolvedByIdentity =
                    PeerNameResolver.resolve(
                        peerHash = destinationHash,
                        contactNicknameLookup = {
                            activeIdentity?.let {
                                contactDao.getContact(destinationHash, it.identityHash)?.customNickname
                            }
                        },
                        announcePeerNameLookup = { announceByIdentity.peerName },
                    )
                if (PeerNameResolver.isValidPeerName(resolvedByIdentity)) {
                    Log.d(TAG, "Found by identity hash")
                    return resolvedByIdentity
                }
            }

            Log.d(TAG, "No display name found for $peerHash")
            null
        } catch (e: Exception) {
            Log.e(TAG, "Error looking up display name for $peerHash", e)
            null
        }
    }

    /**
     * Delete announces older than 30 days, preserving favorites and contacts.
     * Intended to be called once per service lifecycle (e.g., in onCreate).
     */
    fun cleanupStaleAnnounces() {
        scope.launch {
            try {
                val cutoffTime = System.currentTimeMillis() - ANNOUNCE_TTL_MS
                val deletedSightings = announceDao.deleteStaleInterfaceSightings(cutoffTime)
                val deleted = announceDao.deleteStaleAnnounces(cutoffTime)
                if (deletedSightings > 0) {
                    Log.d(TAG, "Cleaned up $deletedSightings stale interface sightings (>30 days old)")
                }
                if (deleted > 0) {
                    Log.d(TAG, "Cleaned up $deleted stale announces (>30 days old)")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error cleaning up stale announces", e)
            }
        }
    }

    /**
     * Close the database connection.
     * Should be called when the service is destroyed.
     */
    fun close() {
        ServiceDatabaseProvider.close()
        Log.d(TAG, "Service database connection closed")
    }
}

private fun ReceivedMessage.toStoredMessage(
    sender: String,
    processedFieldsJson: String?,
) =
    DataMessage(
        id = messageHash,
        destinationHash = sender,
        content = content,
        timestamp = timestamp,
        isFromMe = false,
        status = "delivered",
        fieldsJson = processedFieldsJson,
        deliveryMethod = deliveryMethod,
        replyToMessageId = ThreadFieldCodec.replyHashFromFieldsJson(fieldsJson),
        receivedHopCount = receivedHopCount,
        receivedInterface = receivedInterface,
        receivedRssi = receivedRssi,
        receivedSnr = receivedSnr,
        receivedAt = System.currentTimeMillis(),
        signatureStatus = signatureStatus,
        signatureEvidence = signatureEvidence,
        threadId = ThreadFieldCodec.threadIdFromFieldsJson(fieldsJson),
    )
