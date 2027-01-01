package network.columba.app.migration

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import network.columba.app.R
import network.columba.app.domain.util.HexCodec
import network.columba.app.data.crypto.IdentityKeyEncryptor
import network.columba.app.data.crypto.WrongPasswordException
import network.columba.app.data.database.InterfaceDatabase
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.entity.AnnounceEntity
import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.db.entity.ContactStatus
import network.columba.app.data.db.entity.ConversationEntity
import network.columba.app.data.db.entity.CustomThemeEntity
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.db.entity.MessageEntity
import network.columba.app.data.db.entity.ThreadEntity
import network.columba.app.data.db.entity.PeerIdentityEntity
import network.columba.app.data.model.InterfaceType
import network.columba.app.data.util.HashUtils
import network.columba.app.repository.SettingsRepository
import network.columba.app.service.PropagationNodeManager
import network.columba.app.telemetry.MemoryDiagnosticOperation
import network.columba.app.telemetry.MemoryDiagnostics
import network.columba.app.viewmodel.UiMessage
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles importing data from a migration bundle file.
 *
 * Key decryption:
 * - For encrypted exports (v7+), identity keys are decrypted with the provided password
 * - After decryption, keys are re-encrypted with the device key for secure storage
 */
@Suppress("TooManyFunctions", "LargeClass") // Helper methods extracted for readability
@Singleton
class MigrationImporter
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val database: ColumbaDatabase,
        private val interfaceDatabase: InterfaceDatabase,
        private val settingsRepository: SettingsRepository,
        private val propagationNodeManager: PropagationNodeManager,
        private val keyEncryptor: IdentityKeyEncryptor,
    ) {
        companion object {
            private const val TAG = "MigrationImporter"
            private const val MANIFEST_FILENAME = "manifest.json"
            private const val ATTACHMENTS_PREFIX = "attachments/"
            /** Upper bound on the `peerHash IN (...)` list of one preview repair. */
            private const val PREVIEW_REPAIR_CHUNK = 500
            /**
             * Staged import bundle files (local plaintext ZIPs) live here
             * while an import is in progress; [importData] removes the staged
             * file in a finally block.
             */
            const val IMPORT_CACHE_DIR = "migration_import"
        }

        /**
         * Delete staged import bundles left behind by a cancelled preview or a
         * crash. Safe: the directory is written only by this importer during
         * its import/preview flow.
         */
        fun cleanupStagedImports() {
            File(context.cacheDir, IMPORT_CACHE_DIR).listFiles()?.forEach { file ->
                if (file.isFile) file.delete()
            }
        }

        private val json =
            Json {
                ignoreUnknownKeys = true
                isLenient = true
            }

        /**
         * Check whether a migration file is encrypted (requires a password to import).
         */
        suspend fun isEncryptedExport(uri: Uri): Result<Boolean> =
            withContext(Dispatchers.IO) {
                try {
                    val inputStream =
                        context.contentResolver.openInputStream(uri)
                            ?: return@withContext Result.failure(
                                MigrationLocalizedException(UiMessage.Text(R.string.migration_cannot_open_file)),
                            )
                    inputStream.use { stream ->
                        val header = ByteArray(2)
                        val bytesRead = stream.read(header)
                        if (bytesRead < 1) {
                            return@withContext Result.failure(
                                MigrationLocalizedException(UiMessage.Text(R.string.migration_export_file_empty)),
                            )
                        }
                        Result.success(MigrationCrypto.isEncrypted(header))
                    }
                } catch (e: InvalidExportFileException) {
                    Result.failure(e)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to check export format", e)
                    Result.failure(e)
                }
            }

        /**
         * Preview a migration file before importing.
         *
         * The bundle is copied to the cache directory (and decrypted there if
         * needed) so the manifest can be parsed in a streaming pass and the
         * import can reuse the same local file without re-reading through the
         * content resolver or holding the bundle in memory.
         *
         * Ownership of the staged file transfers to the caller (the
         * ViewModel), which deletes it when the import completes, the state
         * resets, or the ViewModel is cleared.
         */
        suspend fun previewMigration(
            uri: Uri,
            password: String? = null,
        ): Result<PreviewWithData> =
            withContext(Dispatchers.IO) {
                val diagnosticSession = MemoryDiagnostics.operationStarted(MemoryDiagnosticOperation.IMPORT)
                try {
                    val (bundle, localFile) =
                        readMigrationBundle(uri, password)
                            ?: return@withContext Result.failure(
                                MigrationLocalizedException(UiMessage.Text(R.string.migration_failed_to_read_file)),
                            )

                    Result.success(
                        PreviewWithData(
                            preview =
                                MigrationPreview(
                                    version = bundle.version,
                                    exportedAt = bundle.exportedAt,
                                    identityCount = bundle.identities.size,
                                    conversationCount = bundle.conversations.size,
                                    messageCount = bundle.messages.size,
                                    contactCount = bundle.contacts.size,
                                    announceCount = bundle.announces.size,
                                    peerIdentityCount = bundle.peerIdentities.size,
                                    interfaceCount = bundle.interfaces.size,
                                    customThemeCount = bundle.customThemes.size,
                                    callHistoryCount = bundle.callHistory.size,
                                    identityNames = bundle.identities.map { it.displayName },
                                ),
                            file = localFile,
                        ),
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to preview migration", e)
                    Result.failure(e)
                } finally {
                    MemoryDiagnostics.operationFinished(MemoryDiagnosticOperation.IMPORT, diagnosticSession)
                }
            }

        /**
         * Import data from a migration bundle file.
         *
         * @param uri URI to the .columba file
         * @param onProgress Callback for progress updates (0.0 to 1.0)
         * @param importPassword Password to decrypt identity keys (required if keysEncrypted=true)
         * @return ImportResult indicating success or failure
         */
        suspend fun importData(
            uri: Uri,
            password: String? = null,
            cachedZipFile: File? = null,
            onProgress: (Float) -> Unit = {},
            importPassword: CharArray? = null,
        ): ImportResult =
            withContext(Dispatchers.IO) {
                val diagnosticSession = MemoryDiagnostics.operationStarted(MemoryDiagnosticOperation.IMPORT)
                try {
                    Log.i(TAG, "Starting migration import...")
                    onProgress(0.05f)

                    // Stage the bundle as a local plaintext ZIP: reuse the file
                    // prepared by the preview when available (it is already
                    // decrypted), otherwise copy + decrypt from the URI. The
                    // manifest is parsed in a single streaming pass either way.
                    val (bundle, stagedFile, importerOwnedFile) =
                        if (cachedZipFile != null && cachedZipFile.exists()) {
                            // Reuse the preview's local bundle (already a plaintext
                            // ZIP). The caller still owns this file, so do not
                            // delete it here.
                            val parsed = streamBundleFromZipFile(cachedZipFile)
                                ?: return@withContext ImportResult.Error(
                                    UiMessage.Text(R.string.migration_failed_to_read_file),
                                )
                            Triple(parsed.first, parsed.second, false)
                        } else {
                            val parsed = readMigrationBundle(uri, password)
                                ?: return@withContext ImportResult.Error(
                                    UiMessage.Text(R.string.migration_failed_to_read_file),
                                )
                            Triple(parsed.first, parsed.second, true)
                        }

                    try {
                        importDataInternal(bundle, stagedFile, onProgress, importPassword)
                    } finally {
                        // Only remove files this importer created; the caller
                        // (ViewModel) owns and re-cleans the preview's cache file.
                        if (importerOwnedFile) stagedFile.delete()
                    }
                } finally {
                    MemoryDiagnostics.operationFinished(MemoryDiagnosticOperation.IMPORT, diagnosticSession)
                }
            }

        @Suppress("LongMethod", "ComplexMethod", "ReturnCount")
        private suspend fun importDataInternal(
            bundle: MigrationBundle,
            stagedFile: File,
            onProgress: (Float) -> Unit,
            importPassword: CharArray?,
        ): ImportResult {
            return try {
                    if (bundle.version > MigrationBundle.CURRENT_VERSION) {
                        return ImportResult.Error(
                            UiMessage.Text(R.string.migration_file_newer_version, listOf(bundle.version)),
                        )
                    }

                    // Check minimum supported version for backwards compatibility
                    if (bundle.version < MigrationBundle.MINIMUM_VERSION) {
                        return ImportResult.Error(
                            UiMessage.Text(
                                R.string.migration_file_old_version,
                                listOf(bundle.version, MigrationBundle.MINIMUM_VERSION),
                            ),
                        )
                    }

                    if (bundle.version < 8 && bundle.callHistoryDeletions.isNotEmpty()) {
                        return ImportResult.Error(
                            UiMessage.Text(R.string.migration_call_history_requires_v8),
                        )
                    }

                    // Check if password is required but not provided
                    if (bundle.keysEncrypted && importPassword == null) {
                        return ImportResult.Error(
                            UiMessage.Text(R.string.migration_password_required),
                        )
                    }
                    onProgress(0.1f)

                    // Track successfully imported identities to filter dependent data
                    val importedIdentityHashes = mutableSetOf<String>()

                    // Wrap main database operations in a transaction for atomicity
                    val txResult =
                        database.withTransaction {
                            importDatabaseData(bundle, importedIdentityHashes, onProgress, importPassword)
                        }

                    // Interface database is separate, import outside main transaction
                    val interfacesImported = importInterfaces(bundle.interfaces)
                    onProgress(0.86f)

                    if (bundle.attachmentManifest.isNotEmpty()) importAttachments(stagedFile)
                    onProgress(0.90f)

                    importRatchets(bundle.ratchetFiles)
                    onProgress(0.93f)

                    importSettings(bundle.settings, txResult.themeIdMap)
                    try {
                        bundle.identities.backedUpHashes().filter { it in importedIdentityHashes }.forEach {
                            settingsRepository.markBackupHandled(it)
                        }
                    } catch (error: java.io.IOException) {
                        Log.w(TAG, "Could not persist restored identity reminder state", error)
                    }
                    onProgress(0.95f)

                    // Restore relay settings after both the DB transaction and settings import
                    // so DataStore writes are never inside a Room transaction scope.
                    restoreRelaySettings(txResult.restoredRelayHash)
                    onProgress(1.0f)

                    Log.i(TAG, "Migration import complete")
                    ImportResult.Success(
                        identitiesImported = txResult.identitiesImported,
                        messagesImported = txResult.messagesImported,
                        contactsImported = txResult.contactsImported,
                        announcesImported = txResult.announcesImported,
                        peerIdentitiesImported = txResult.peerIdentitiesImported,
                        interfacesImported = interfacesImported,
                        customThemesImported = txResult.customThemesImported,
                        callHistoryImported = txResult.callHistoryImported,
                        callHistoryConflictsSkipped = txResult.callHistoryConflictsSkipped,
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Migration import failed", e)
                    ImportResult.Error(UiMessage.Text(R.string.migration_import_failed, listOf(e.message ?: "null")), e)
                }
            }

        /**
         * Helper data class to return multiple values from transaction block.
         */
        private data class TransactionResult(
            val identitiesImported: Int,
            val messagesImported: Int,
            val contactsImported: Int,
            val announcesImported: Int,
            val peerIdentitiesImported: Int,
            val customThemesImported: Int,
            val callHistoryImported: Int,
            val callHistoryConflictsSkipped: Int,
            val themeIdMap: Map<Long, Long>,
            /** Destination hash of the relay contact restored from backup, if any. */
            val restoredRelayHash: String?,
        )

        /**
         * Import all database data within a transaction.
         * Extracted to keep importData under line limit.
         */
        private suspend fun importDatabaseData(
            bundle: MigrationBundle,
            importedIdentityHashes: MutableSet<String>,
            onProgress: (Float) -> Unit,
            importPassword: CharArray?,
        ): TransactionResult {
            val identities =
                importIdentities(bundle.identities, importedIdentityHashes, onProgress, importPassword, bundle.version)
            onProgress(0.4f)

            // Filter to only import data for valid identities
            val validConversations =
                bundle.conversations.filter {
                    it.identityHash in importedIdentityHashes ||
                        database.localIdentityDao().identityExists(it.identityHash)
                }
            importConversations(validConversations)
            onProgress(0.5f)

            val validMessages =
                bundle.messages.filter {
                    it.identityHash in importedIdentityHashes ||
                        database.localIdentityDao().identityExists(it.identityHash)
                }
            val messages = importMessages(validMessages, onProgress)

            val validThreads =
                bundle.threads.filter {
                    it.identityHash in importedIdentityHashes ||
                        database.localIdentityDao().identityExists(it.identityHash)
                }
            importThreads(validThreads)
            // A v10 bundle names the thread each preview came from next to the
            // preview itself. Older bundles do not, and there the pairing is only
            // recoverable once the message rows landed, from the preview text:
            // bundles export no arrival time, so for a received preview the
            // stored preview timestamp matches no imported row.
            if (bundle.version < MigrationBundle.PREVIEW_THREAD_FIELD_VERSION) {
                repairImportedPreviewThreads(validConversations)
            }
            onProgress(0.7f)

            val validContacts =
                bundle.contacts.filter {
                    it.identityHash in importedIdentityHashes ||
                        database.localIdentityDao().identityExists(it.identityHash)
                }
            val contactResult = importContacts(validContacts)
            onProgress(0.75f)

            val announces = importAnnounces(bundle.announces)
            onProgress(0.76f)

            val peerIdentities = importPeerIdentities(bundle.peerIdentities)
            onProgress(0.78f)

            val (themes, idMap) = importCustomThemes(bundle.customThemes)
            onProgress(0.82f)

            val callHistoryImporter = CallHistoryMigrationImporter(database)
            callHistoryImporter.validate(bundle.callHistory)
            callHistoryImporter.validateDeletions(bundle.callHistoryDeletions)

            callHistoryImporter.importDeletions(
                bundle.callHistoryDeletions.onEach { deletion ->
                    require(
                        deletion.localIdentityHash.lowercase() in importedIdentityHashes.map(String::lowercase) ||
                            database.localIdentityDao().identityExists(deletion.localIdentityHash.lowercase()),
                    ) { "Call deletion references an unavailable local identity" }
                },
            )

            val callHistoryResult =
                callHistoryImporter.import(
                    bundle.callHistory.onEach {
                        require(
                            it.localIdentityHash.lowercase() in importedIdentityHashes.map(String::lowercase) ||
                                database.localIdentityDao().identityExists(it.localIdentityHash.lowercase()),
                        ) { "Call history references an unavailable local identity" }
                    },
                )

            return TransactionResult(
                identities,
                messages,
                contactResult.imported,
                announces,
                peerIdentities,
                themes,
                callHistoryResult.imported,
                callHistoryResult.conflicts,
                idMap,
                contactResult.relayHash,
            )
        }

        private suspend fun importIdentities(
            identities: List<IdentityExport>,
            importedIdentityHashes: MutableSet<String>,
            onProgress: (Float) -> Unit,
            importPassword: CharArray?,
            bundleVersion: Int,
        ): Int {
            var imported = 0
            val activeIdentityFromExport = identities.find { it.isActive }?.identityHash

            identities.forEachIndexed { index, identityExport ->
                try {
                    if (importIdentity(identityExport, importPassword, bundleVersion)) {
                        imported++
                        importedIdentityHashes.add(identityExport.identityHash)
                    } else if (database.localIdentityDao().identityExists(identityExport.identityHash)) {
                        // Identity already exists, still counts as valid for dependent data
                        importedIdentityHashes.add(identityExport.identityHash)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to import identity ${identityExport.identityHash}", e)
                }
                onProgress(0.1f + (0.3f * (index + 1) / identities.size))
            }

            if (activeIdentityFromExport != null) {
                // Only switch if the row actually saved: a failed import
                // (e.g. Keystore wrap failure) skips the row, and setActive
                // clears every active flag first — activating a missing row
                // would leave the user with no active identity at all.
                if (database.localIdentityDao().identityExists(activeIdentityFromExport)) {
                    Log.d(TAG, "Switching to active identity from export: $activeIdentityFromExport")
                    database.localIdentityDao().setActive(activeIdentityFromExport)
                } else {
                    Log.w(
                        TAG,
                        "Active identity from export was not imported; keeping current active identity",
                    )
                }
            }
            Log.d(TAG, "Imported $imported identities")
            return imported
        }

        private suspend fun importConversations(conversations: List<ConversationExport>): Int {
            val entities =
                conversations.map { conv ->
                    ConversationEntity(
                        peerHash = conv.peerHash.lowercase(),
                        identityHash = conv.identityHash,
                        peerName = conv.peerName,
                        peerPublicKey = conv.peerPublicKey?.let { Base64.decode(it, Base64.NO_WRAP) },
                        lastMessage = conv.lastMessage,
                        lastMessageTimestamp = conv.lastMessageTimestamp,
                        unreadCount = conv.unreadCount,
                        lastSeenTimestamp = conv.lastSeenTimestamp,
                        lastMessageThreadId = conv.lastMessageThreadId?.hexToBytesOrNullBackup(),
                    )
                }
            database.conversationDao().insertConversations(entities)
            Log.d(TAG, "Imported ${entities.size} conversations")
            return entities.size
        }

        private suspend fun importMessages(
            messages: List<MessageExport>,
            onProgress: (Float) -> Unit,
        ): Int {
            val entities =
                messages.map { msg ->
                    // Bundles exported by older Columba builds carry
                    // reactions inside `fieldsJson.field16.reactions`
                    // and have no `reactionsJson` field; lift them out
                    // on import so the row lands in the v2+ shape.
                    val (lifedFieldsJson, lifedReactionsJson) =
                        if (msg.reactionsJson != null) {
                            msg.fieldsJson to msg.reactionsJson
                        } else {
                            val fieldsJson = msg.fieldsJson
                            if (fieldsJson != null) {
                                val split =
                                    network.columba.app.data.db.ColumbaDatabase
                                        .splitReactionsOutOfFieldsJson(fieldsJson)
                                if (split != null) split else fieldsJson to null
                            } else {
                                null to null
                            }
                        }
                    MessageEntity(
                        id = msg.id,
                        conversationHash = msg.conversationHash.lowercase(),
                        identityHash = msg.identityHash,
                        content = msg.content,
                        timestamp = msg.timestamp,
                        isFromMe = msg.isFromMe,
                        status = msg.status,
                        isRead = msg.isRead,
                        fieldsJson = lifedFieldsJson,
                        reactionsJson = lifedReactionsJson,
                        threadId = msg.threadId?.hexToBytesOrNullBackup(),
                    )
                }
            val batches = entities.chunked(100)
            batches.forEachIndexed { batchIndex, batch ->
                // Use IGNORE strategy to preserve existing messages
                // This prevents LXMF replay from overwriting imported message timestamps
                database.messageDao().insertMessagesIgnoreDuplicates(batch)
                onProgress(0.5f + (0.2f * (batchIndex + 1) / batches.size))
            }
            Log.d(TAG, "Imported ${entities.size} messages")
            return entities.size
        }

        /**
         * Restore thread rows (v9 bundles). IGNORE guards against a PK clash
         * when the row survived (bundles without the parent conversation);
         * a full re-import replaces the conversation row, whose FK cascade
         * removes and restores the bundle's thread state — same restore
         * semantics as messages and conversations.
         */
        private suspend fun importThreads(threads: List<ThreadExport>): Int {
            val entities =
                threads.mapNotNull { t ->
                    val threadId = t.threadId.hexToBytesOrNullBackup()
                    if (threadId == null) {
                        Log.w(TAG, "Skipping thread export with malformed threadId: ${t.threadId.take(16)}")
                        return@mapNotNull null
                    }
                    ThreadEntity(
                        threadId = threadId,
                        conversationHash = t.conversationHash.lowercase(),
                        identityHash = t.identityHash,
                        rootMessageId = t.rootMessageId,
                        title = t.title,
                        createdAt = t.createdAt,
                        lastActivityAt = t.lastActivityAt,
                        archivedAt = t.archivedAt,
                    )
                }
            entities.forEach { database.threadDao().insertThreadIgnore(it) }
            Log.d(TAG, "Imported ${entities.size} threads")
            return entities.size
        }

        /**
         * Pair the preview with its thread for the conversations of a bundle that
         * predates `ConversationExport.lastMessageThreadId`, by matching the
         * preview text (see [ConversationDao.repairPreviewThreadsFor]). Peers are
         * chunked per identity so one statement never exceeds SQLite's variable
         * limit on a large bundle.
         */
        private suspend fun repairImportedPreviewThreads(conversations: List<ConversationExport>) {
            conversations
                .groupBy { it.identityHash }
                .forEach { (identityHash, rows) ->
                    rows
                        .map { it.peerHash.lowercase() }
                        .distinct()
                        .chunked(PREVIEW_REPAIR_CHUNK)
                        .forEach { peerHashes ->
                            database.conversationDao().repairPreviewThreadsFor(identityHash, peerHashes)
                        }
                }
        }

        /** Backup hex -> raw opaque thread bytes; null on malformed input. */
        private fun String.hexToBytesOrNullBackup(): ByteArray? {
            if (isEmpty() || length % 2 != 0) return null
            return HexCodec.decodeStrictOrNull(this)
        }

        private suspend fun importContacts(contacts: List<ContactExport>): ContactImportResult {
            // Track relay restoration — written to DataStore after the transaction completes
            var restoredRelayHash: String? = null

            val entities =
                contacts.map { contact ->
                    // Determine status: use exported value, or infer from publicKey for backward compatibility
                    val status =
                        contact.status?.let {
                            try {
                                ContactStatus.valueOf(it)
                            } catch (_: Exception) {
                                null
                            }
                        } ?: if (contact.publicKey == null) {
                            ContactStatus.PENDING_IDENTITY
                        } else {
                            ContactStatus.ACTIVE
                        }

                    // Track which contact was the relay for settings restoration
                    val isMyRelay = contact.isMyRelay == true
                    if (isMyRelay) {
                        if (restoredRelayHash != null) {
                            Log.w(TAG, "Multiple relay contacts found in backup, using latest")
                        }
                        restoredRelayHash = contact.destinationHash
                        Log.d(TAG, "Found relay contact: ${contact.customNickname ?: contact.destinationHash.take(12)}")
                    }

                    ContactEntity(
                        destinationHash = contact.destinationHash.lowercase(),
                        identityHash = contact.identityHash,
                        publicKey = contact.publicKey?.let { Base64.decode(it, Base64.NO_WRAP) },
                        customNickname = contact.customNickname,
                        notes = contact.notes,
                        tags = contact.tags,
                        addedTimestamp = contact.addedTimestamp,
                        addedVia = contact.addedVia,
                        lastInteractionTimestamp = contact.lastInteractionTimestamp,
                        isPinned = contact.isPinned,
                        status = status,
                        isMyRelay = isMyRelay,
                    )
                }
            database.contactDao().insertContacts(entities)
            Log.d(TAG, "Imported ${entities.size} contacts")

            return ContactImportResult(entities.size, restoredRelayHash)
        }

        private suspend fun importAnnounces(announces: List<AnnounceExport>): Int {
            val entities =
                announces.map { announce ->
                    // Derive interface type from receivingInterface if not present (backward compatibility)
                    val interfaceType =
                        announce.receivingInterfaceType
                            ?: InterfaceType.fromName(announce.receivingInterface).storageName

                    val decodedPublicKey = Base64.decode(announce.publicKey, Base64.NO_WRAP)
                    AnnounceEntity(
                        destinationHash = announce.destinationHash.lowercase(),
                        peerName = announce.peerName,
                        publicKey = decodedPublicKey,
                        appData = announce.appData?.let { Base64.decode(it, Base64.NO_WRAP) },
                        hops = announce.hops,
                        lastSeenTimestamp = announce.lastSeenTimestamp,
                        nodeType = announce.nodeType,
                        receivingInterface = announce.receivingInterface,
                        receivingInterfaceType = interfaceType,
                        aspect = announce.aspect,
                        isFavorite = announce.isFavorite,
                        favoritedTimestamp = announce.favoritedTimestamp,
                        computedIdentityHash = HashUtils.computeIdentityHash(decodedPublicKey),
                    )
                }
            database.announceDao().insertAnnounces(entities)
            Log.d(TAG, "Imported ${entities.size} announces")
            return entities.size
        }

        private suspend fun importPeerIdentities(peerIdentities: List<PeerIdentityExport>): Int {
            val entities =
                peerIdentities.map { peer ->
                    PeerIdentityEntity(
                        peerHash = peer.peerHash,
                        publicKey = Base64.decode(peer.publicKey, Base64.NO_WRAP),
                        lastSeenTimestamp = peer.lastSeenTimestamp,
                    )
                }
            database.peerIdentityDao().insertPeerIdentities(entities)
            Log.d(TAG, "Imported ${entities.size} peer identities")
            return entities.size
        }

        private suspend fun importInterfaces(interfaces: List<InterfaceExport>): Int {
            var imported = 0
            val existingKeys =
                interfaceDatabase
                    .interfaceDao()
                    .getAllInterfaces()
                    .first()
                    .map { "${it.name}|${it.type}" }
                    .toSet()

            interfaces.forEach { iface ->
                val key = "${iface.name}|${iface.type}"
                if (key !in existingKeys) {
                    interfaceDatabase.interfaceDao().insertInterface(
                        InterfaceEntity(
                            name = iface.name,
                            type = iface.type,
                            enabled = iface.enabled,
                            configJson = iface.configJson,
                            displayOrder = iface.displayOrder,
                        ),
                    )
                    imported++
                } else {
                    Log.d(TAG, "Interface '${iface.name}' (${iface.type}) already exists, skipping")
                }
            }
            Log.d(TAG, "Imported $imported interfaces")
            return imported
        }

        private data class ContactImportResult(
            val imported: Int,
            val relayHash: String?,
        )

        private data class ThemeImportResult(
            val imported: Int,
            val idMap: Map<Long, Long>,
        )

        private suspend fun importCustomThemes(themes: List<CustomThemeExport>): ThemeImportResult {
            var imported = 0
            val themeIdMap = mutableMapOf<Long, Long>()
            val existingNames =
                database
                    .customThemeDao()
                    .getAllThemes()
                    .first()
                    .map { it.name }
                    .toSet()

            themes.forEach { theme ->
                if (theme.name !in existingNames) {
                    val newId = database.customThemeDao().insertTheme(createThemeEntity(theme))
                    themeIdMap[theme.originalId] = newId
                    imported++
                } else {
                    Log.d(TAG, "Custom theme '${theme.name}' already exists, skipping")
                    database.customThemeDao().getThemeByName(theme.name)?.let {
                        themeIdMap[theme.originalId] = it.id
                    }
                }
            }
            Log.d(TAG, "Imported $imported custom themes")
            return ThemeImportResult(imported, themeIdMap)
        }

        private fun createThemeEntity(theme: CustomThemeExport) =
            CustomThemeEntity(
                id = 0,
                name = theme.name,
                description = theme.description,
                baseTheme = theme.baseTheme,
                seedPrimary = theme.seedPrimary,
                seedSecondary = theme.seedSecondary,
                seedTertiary = theme.seedTertiary,
                createdTimestamp = theme.createdTimestamp,
                modifiedTimestamp = theme.modifiedTimestamp,
                lightPrimary = theme.lightPrimary,
                lightOnPrimary = theme.lightOnPrimary,
                lightPrimaryContainer = theme.lightPrimaryContainer,
                lightOnPrimaryContainer = theme.lightOnPrimaryContainer,
                lightSecondary = theme.lightSecondary,
                lightOnSecondary = theme.lightOnSecondary,
                lightSecondaryContainer = theme.lightSecondaryContainer,
                lightOnSecondaryContainer = theme.lightOnSecondaryContainer,
                lightTertiary = theme.lightTertiary,
                lightOnTertiary = theme.lightOnTertiary,
                lightTertiaryContainer = theme.lightTertiaryContainer,
                lightOnTertiaryContainer = theme.lightOnTertiaryContainer,
                lightError = theme.lightError,
                lightOnError = theme.lightOnError,
                lightErrorContainer = theme.lightErrorContainer,
                lightOnErrorContainer = theme.lightOnErrorContainer,
                lightBackground = theme.lightBackground,
                lightOnBackground = theme.lightOnBackground,
                lightSurface = theme.lightSurface,
                lightOnSurface = theme.lightOnSurface,
                lightSurfaceVariant = theme.lightSurfaceVariant,
                lightOnSurfaceVariant = theme.lightOnSurfaceVariant,
                lightOutline = theme.lightOutline,
                lightOutlineVariant = theme.lightOutlineVariant,
                darkPrimary = theme.darkPrimary,
                darkOnPrimary = theme.darkOnPrimary,
                darkPrimaryContainer = theme.darkPrimaryContainer,
                darkOnPrimaryContainer = theme.darkOnPrimaryContainer,
                darkSecondary = theme.darkSecondary,
                darkOnSecondary = theme.darkOnSecondary,
                darkSecondaryContainer = theme.darkSecondaryContainer,
                darkOnSecondaryContainer = theme.darkOnSecondaryContainer,
                darkTertiary = theme.darkTertiary,
                darkOnTertiary = theme.darkOnTertiary,
                darkTertiaryContainer = theme.darkTertiaryContainer,
                darkOnTertiaryContainer = theme.darkOnTertiaryContainer,
                darkError = theme.darkError,
                darkOnError = theme.darkOnError,
                darkErrorContainer = theme.darkErrorContainer,
                darkOnErrorContainer = theme.darkOnErrorContainer,
                darkBackground = theme.darkBackground,
                darkOnBackground = theme.darkOnBackground,
                darkSurface = theme.darkSurface,
                darkOnSurface = theme.darkOnSurface,
                darkSurfaceVariant = theme.darkSurfaceVariant,
                darkOnSurfaceVariant = theme.darkOnSurfaceVariant,
                darkOutline = theme.darkOutline,
                darkOutlineVariant = theme.darkOutlineVariant,
            )

        /**
         * Read the migration bundle from a URI, preparing a local cache file
         * for the rest of the import flow.
         *
         * The file is copied to the cache directory via [File.copyTo] (no
         * full in-memory read), encrypted files are decrypted in-place with a
         * streaming chunked pass, and the manifest is parsed with a streaming
         * JSON decoder (no full JSON String). Returns null on unreadable input;
         * password errors propagate to the caller.
         */
        @Suppress("ThrowsCount")
        private fun readMigrationBundle(
            uri: Uri,
            password: String? = null,
        ): Pair<MigrationBundle, File>? {
            var localFile: File? = null
            return try {
                val inputStream = context.contentResolver.openInputStream(uri) ?: return null
                val cacheDir = File(context.cacheDir, IMPORT_CACHE_DIR).also { it.mkdirs() }
                val stagedFile = File(cacheDir, "columba_import_${System.currentTimeMillis()}.columba")
                localFile = stagedFile
                try {
                    inputStream.use { stream -> stream.copyTo(stagedFile.outputStream()) }
                } catch (e: Exception) {
                    stagedFile.delete()
                    throw e
                }
                if (MigrationCrypto.isEncrypted(
                        stagedFile.inputStream().use { stream ->
                            val header = ByteArray(2)
                            stream.read(header).let { bytesRead ->
                                if (bytesRead < 1) ByteArray(0) else header
                            }
                        },
                    )
                ) {
                    if (password == null) {
                        stagedFile.delete()
                        throw PasswordRequiredException("This export file is encrypted")
                    }
                    MigrationCrypto.decryptFile(stagedFile, password)
                }
                streamBundleFromZipFile(stagedFile) ?: run {
                    stagedFile.delete()
                    null
                }
            } catch (e: network.columba.app.migration.WrongPasswordException) {
                // Thrown by MigrationCrypto (GCM auth tag mismatch). The staged
                // file is a full copy of the (encrypted) bundle, so remove it
                // rather than leaking it on every wrong-password attempt.
                localFile?.delete()
                Log.e(TAG, "Wrong password for encrypted export", e)
                throw e
            } catch (e: WrongPasswordException) {
                // data.crypto variant (identity-key decryption).
                localFile?.delete()
                Log.e(TAG, "Wrong password for encrypted export", e)
                throw e
            } catch (e: PasswordRequiredException) {
                localFile?.delete()
                Log.e(TAG, "Password required for encrypted export", e)
                throw e
            } catch (e: Exception) {
                // Decryption and manifest-decoding failures otherwise leave the
                // staged file (a full bundle copy, or a plaintext ZIP after a
                // successful decrypt) behind. Remove it on every failure path
                // that does not transfer ownership to a successful result.
                localFile?.delete()
                Log.e(TAG, "Failed to read migration bundle", e)
                null
            }
        }

        /**
         * Parse the manifest with a streaming JSON decoder and return the
         * bundle together with the local ZIP file (reused for attachments).
         */
        private fun streamBundleFromZipFile(localFile: File): Pair<MigrationBundle, File>? {
            localFile.inputStream().use { stream ->
                ZipInputStream(stream).use { zipIn ->
                    var entry = zipIn.nextEntry
                    while (entry != null) {
                        if (entry.name == MANIFEST_FILENAME) {
                            val bundle = json.decodeFromStream<MigrationBundle>(zipIn)
                            return bundle to localFile
                        }
                        entry = zipIn.nextEntry
                    }
                }
            }
            return null
        }

        /**
         * Import a single identity using the Reticulum protocol.
         */
        private suspend fun importIdentity(
            identityExport: IdentityExport,
            importPassword: CharArray?,
            bundleVersion: Int,
        ): Boolean {
            // Check if identity already exists
            if (database.localIdentityDao().identityExists(identityExport.identityHash)) {
                Log.d(TAG, "Identity ${identityExport.identityHash} already exists, updating icon if present")
                // Update icon fields for existing identity if they're present in the export
                if (identityExport.iconName != null ||
                    identityExport.iconForegroundColor != null ||
                    identityExport.iconBackgroundColor != null
                ) {
                    database.localIdentityDao().updateIconAppearance(
                        identityHash = identityExport.identityHash,
                        iconName = identityExport.iconName,
                        foregroundColor = identityExport.iconForegroundColor,
                        backgroundColor = identityExport.iconBackgroundColor,
                    )
                    Log.d(TAG, "Updated icon for existing identity ${identityExport.identityHash}")
                }
                return false
            }

            // Decode and decrypt the key data. For v11+ portable blobs this is
            // the password-encrypted key itself (never decrypted here): it is
            // re-wrapped with the local device key and stored as v3, so the
            // identity arrives still password-protected.
            val keyData = decryptExportedKeyData(identityExport, importPassword, bundleVersion)
            if (keyData == null) {
                Log.w(TAG, "No key data for identity ${identityExport.identityHash}")
                return false
            }

            return importNewIdentityKey(identityExport, keyData, bundleVersion)
        }

        /**
         * Encrypt and persist the key material for a freshly imported
         * identity. Returns false when the key cannot be decrypted or the
         * Keystore wrap fails: a keyless row can never be repaired by a
         * retry (the hash already exists, so the retry skips it), so the
         * identity is not saved at all.
         */
        private suspend fun importNewIdentityKey(
            identityExport: IdentityExport,
            keyData: ByteArray,
            bundleVersion: Int,
        ): Boolean {
            val portableKey = bundleVersion >= MigrationBundle.PORTABLE_KEY_VERSION && identityExport.isKeyEncrypted

            // No disk-side write here anymore: delivery keys live Keystore-
            // wrapped in Room (imported below). The native stack reads them
            // via ReticulumConfig.deliveryIdentityKey at init time.
            val filePath = ""

            // Encrypt the key data with device key for secure storage. A
            // wrap failure yields null: a keyless row can never be repaired
            // by a retry (the hash already exists, so the retry skips it),
            // so the identity is not saved at all.
            val (encryptedKeyData, keyVersion) =
                if (portableKey) {
                    try {
                        keyEncryptor.wrapPortableForLocalStore(keyData) to
                            IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt()
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to wrap portable key for storage", e)
                        null to 0
                    }
                } else {
                    try {
                        val encrypted = keyEncryptor.encryptWithDeviceKey(keyData)
                        encrypted to IdentityKeyEncryptor.VERSION_DEVICE_ONLY.toInt()
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to encrypt key for storage", e)
                        null to 0
                    }
                }
            if (encryptedKeyData == null) return false

            // Insert into database with encrypted key and profile icon data
            @Suppress("DEPRECATION")
            val entity =
                LocalIdentityEntity(
                    identityHash = identityExport.identityHash,
                    displayName = identityExport.displayName,
                    destinationHash = identityExport.destinationHash,
                    filePath = filePath,
                    keyData = null, // No longer store unencrypted
                    encryptedKeyData = encryptedKeyData,
                    keyEncryptionVersion = keyVersion,
                    // Carry the exported password-verification material so
                    // hash-based password verification (which needs no
                    // Keystore key) survives an Auto Backup restore. Absent in
                    // older bundles: verification then falls back to decrypting
                    // the stored blob on this device.
                    passwordSalt =
                        if (portableKey) {
                            identityExport.passwordSalt?.let { Base64.decode(it, Base64.NO_WRAP) }
                        } else {
                            null
                        },
                    passwordVerificationHash =
                        if (portableKey) {
                            identityExport.passwordVerificationHash?.let { Base64.decode(it, Base64.NO_WRAP) }
                        } else {
                            null
                        },
                    createdTimestamp = identityExport.createdTimestamp,
                    lastUsedTimestamp = identityExport.lastUsedTimestamp,
                    isActive = identityExport.isActive,
                    // Restore profile icon data (nullable for backward compatibility)
                    iconName = identityExport.iconName,
                    iconForegroundColor = identityExport.iconForegroundColor,
                    iconBackgroundColor = identityExport.iconBackgroundColor,
                )
            database.localIdentityDao().insert(entity)

            return true
        }

        /**
         * Import ratchet key files from the migration bundle.
         * Restores forward secrecy keys so messages encrypted with ratchets
         * can still be decrypted after migration.
         */
        private fun importRatchets(ratchetFiles: List<RatchetRef>): Int {
            if (ratchetFiles.isEmpty()) return 0

            val reticulumDir = File(context.filesDir, "reticulum")
            val imported = ratchetFiles.count { importSingleRatchet(it, reticulumDir) }

            Log.d(TAG, "Imported $imported ratchet files")
            return imported
        }

        private fun importSingleRatchet(
            ref: RatchetRef,
            reticulumDir: File,
        ): Boolean {
            val subPath =
                when (ref.type) {
                    "own" -> "lxmf/ratchets"
                    "peer" -> "storage/ratchets"
                    else -> {
                        Log.w(TAG, "Unknown ratchet type: ${ref.type}")
                        return false
                    }
                }
            val targetDir = File(reticulumDir, subPath).also { it.mkdirs() }

            // Security: prevent path traversal
            val destFile = File(targetDir, ref.filename)
            if (!destFile.canonicalPath.startsWith(targetDir.canonicalPath + File.separator)) {
                Log.w(TAG, "Skipping suspicious ratchet path: ${ref.filename}")
                return false
            }

            return try {
                destFile.writeBytes(Base64.decode(ref.data, Base64.NO_WRAP))
                true
            } catch (e: Exception) {
                Log.w(TAG, "Failed to import ratchet ${ref.filename}", e)
                false
            }
        }

        /**
         * Decrypt key data from an export, handling both encrypted and legacy formats.
         *
         * v11+ bundles carry password-protected identities as portable (v3)
         * blobs: the stored ciphertext re-wrapped for local storage, no
         * password needed at import — the password gate happens when the
         * identity is first used. Older bundles carry export-format blobs
         * that decrypt with the bundle password.
         */
        private fun decryptExportedKeyData(
            identityExport: IdentityExport,
            importPassword: CharArray?,
            bundleVersion: Int,
        ): ByteArray? {
            return if (identityExport.isKeyEncrypted && identityExport.encryptedKeyData != null) {
                val encryptedBytes = Base64.decode(identityExport.encryptedKeyData, Base64.NO_WRAP)
                if (bundleVersion >= MigrationBundle.PORTABLE_KEY_VERSION) {
                    // Portable (v3) blob: returned unwrapped-from-export; the
                    // caller re-wraps it with the local device key.
                    encryptedBytes
                } else {
                    // Legacy export format
                    if (importPassword == null) {
                        Log.e(TAG, "Password required but not provided for encrypted identity")
                        return null
                    }
                    try {
                        keyEncryptor.decryptFromExport(encryptedBytes, importPassword)
                    } catch (e: WrongPasswordException) {
                        Log.e(TAG, "Wrong password for identity ${identityExport.identityHash}", e)
                        throw e // Re-throw to stop import
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to decrypt identity key", e)
                        null
                    }
                }
            } else if (identityExport.keyData.isNotEmpty()) {
                // Legacy unencrypted format
                Base64.decode(identityExport.keyData, Base64.NO_WRAP)
            } else {
                null
            }
        }

        /**
         * Import attachments from the staged ZIP file.
         */
        private fun importAttachments(zipFile: File): Int {
            val attachmentsDir = File(context.filesDir, "attachments")
            attachmentsDir.mkdirs()

            return try {
                zipFile.inputStream().use { stream -> extractAttachmentsFromZip(stream, attachmentsDir) }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to import attachments", e)
                0
            }
        }

        private fun extractAttachmentsFromZip(
            inputStream: java.io.InputStream,
            destDir: File,
        ): Int {
            var imported = 0
            val destDirCanonical = destDir.canonicalPath
            ZipInputStream(inputStream).use { zipIn ->
                var entry = zipIn.nextEntry
                while (entry != null) {
                    if (entry.name.startsWith(ATTACHMENTS_PREFIX) && !entry.isDirectory) {
                        val relativePath = entry.name.removePrefix(ATTACHMENTS_PREFIX)
                        val destFile = File(destDir, relativePath)

                        // Security: Prevent path traversal attacks (e.g., "../../../sensitive_file")
                        if (!destFile.canonicalPath.startsWith(destDirCanonical + File.separator)) {
                            Log.w(TAG, "Skipping suspicious path (path traversal attempt): ${entry.name}")
                            entry = zipIn.nextEntry
                            continue
                        }

                        destFile.parentFile?.mkdirs()
                        FileOutputStream(destFile).use { output -> zipIn.copyTo(output) }
                        imported++
                    }
                    entry = zipIn.nextEntry
                }
            }
            return imported
        }

        /**
         * Import settings using SettingsRepository.
         * Handles both new automatic format and legacy format for backward compatibility.
         * @param themeIdMap Maps old custom theme IDs to new IDs for theme preference restoration
         */
        private suspend fun importSettings(
            settings: SettingsExport,
            themeIdMap: Map<Long, Long>,
        ) {
            // New format: Import all preferences automatically
            if (settings.preferences.isNotEmpty()) {
                Log.d(TAG, "Importing settings using automatic format (${settings.preferences.size} entries)")
                settingsRepository.importAllPreferences(settings.preferences)

                // Handle theme preference remapping for custom themes
                val themePreferenceEntry = settings.preferences.find { it.key == "app_theme" }
                if (themePreferenceEntry != null) {
                    remapThemePreference(themePreferenceEntry.value, themeIdMap)
                }
            } else {
                // Legacy format: Import manually from individual fields
                Log.d(TAG, "Importing settings using legacy format (backward compatibility)")
                importLegacySettings(settings, themeIdMap)
            }

            // Mark onboarding as completed since we're importing from another device
            settingsRepository.markOnboardingCompleted()
        }

        /**
         * Remap theme preference for custom themes after import.
         * Custom theme IDs may have changed during import, so we need to update the preference.
         */
        private suspend fun remapThemePreference(
            themePreference: String,
            themeIdMap: Map<Long, Long>,
        ) {
            try {
                val remappedThemePref =
                    if (themePreference.startsWith("custom:")) {
                        // Extract old ID and map to new ID
                        val oldId = themePreference.removePrefix("custom:").toLongOrNull()
                        if (oldId != null && themeIdMap.containsKey(oldId)) {
                            "custom:${themeIdMap[oldId]}"
                        } else {
                            Log.w(TAG, "Custom theme ID $oldId not found in mapping, using default")
                            null // Will use default theme
                        }
                    } else {
                        // Preset theme (e.g., "preset:VIBRANT") - use as-is
                        themePreference
                    }

                if (remappedThemePref != null && remappedThemePref != themePreference) {
                    settingsRepository.saveThemePreferenceByIdentifier(remappedThemePref)
                    Log.d(TAG, "Remapped theme preference: $themePreference -> $remappedThemePref")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to remap theme preference: ${e.message}")
                // Non-fatal - continue with imported theme
            }
        }

        /**
         * Import settings from legacy format (pre-automatic export).
         * Delegates to LegacySettingsImporter for backward compatibility with older exports.
         */
        private suspend fun importLegacySettings(
            settings: SettingsExport,
            themeIdMap: Map<Long, Long>,
        ) {
            LegacySettingsImporter(settingsRepository).importAll(settings, themeIdMap)
        }

        /**
         * Restore relay (propagation node) settings after the DB transaction and settings import.
         *
         * This runs AFTER importSettings, which may have already restored the relay preference
         * from the backup's DataStore preferences. We only write from the contact's isMyRelay
         * flag if importSettings didn't already restore a manual relay — this covers the case
         * where an old backup has the contact flag but not the DataStore preference.
         *
         * If no relay was restored from either source and auto-select is enabled,
         * trigger auto-selection so the user doesn't end up with no relay at all.
         */
        private suspend fun restoreRelaySettings(restoredRelayHash: String?) {
            try {
                val manualRelay = settingsRepository.getManualPropagationNode()

                if (manualRelay != null) {
                    // importSettings already restored the relay preference — nothing to do
                    Log.d(TAG, "Relay already restored from settings: $manualRelay")
                    return
                }

                if (restoredRelayHash != null) {
                    // Contact had isMyRelay=true but settings didn't include the preference
                    // (e.g., older backup format). Write it now.
                    settingsRepository.saveManualPropagationNode(restoredRelayHash)
                    settingsRepository.saveAutoSelectPropagationNode(false)
                    Log.d(TAG, "Restored manual propagation node from contact flag: $restoredRelayHash")
                    return
                }

                // No relay from either source — trigger auto-select if enabled
                val isAutoSelect = settingsRepository.getAutoSelectPropagationNode()
                if (isAutoSelect) {
                    Log.d(TAG, "No relay restored, auto-select enabled — triggering auto-selection")
                    propagationNodeManager.enableAutoSelect()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to restore relay settings after import", e)
                // Non-fatal — user can manually select a relay
            }
        }
    }
