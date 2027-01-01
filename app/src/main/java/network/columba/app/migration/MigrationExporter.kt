package network.columba.app.migration

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.core.content.FileProvider
import network.columba.app.R
import network.columba.app.domain.util.HexCodec
import network.columba.app.data.crypto.IdentityKeyEncryptor
import network.columba.app.data.crypto.IdentityKeyProvider
import network.columba.app.data.database.InterfaceDatabase
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.repository.SettingsRepository
import network.columba.app.telemetry.MemoryDiagnosticOperation
import network.columba.app.telemetry.MemoryDiagnostics
import network.columba.app.viewmodel.UiMessage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles exporting all app data to a migration bundle file.
 *
 * The export creates a .columba file (ZIP archive) containing:
 * - manifest.json: Serialized MigrationBundle with all data
 * - attachments/: Directory with message attachments
 *
 * Key encryption:
 * - If a password is provided, identity keys are encrypted with PBKDF2 + AES-256-GCM
 * - This allows the export to be safely shared and only opened with the password
 */
@Suppress("TooManyFunctions") // Helper methods extracted for readability
@Singleton
class MigrationExporter
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val database: ColumbaDatabase,
        private val interfaceDatabase: InterfaceDatabase,
        private val settingsRepository: SettingsRepository,
        private val keyEncryptor: IdentityKeyEncryptor,
        private val keyProvider: IdentityKeyProvider,
    ) {
        companion object {
            private const val TAG = "MigrationExporter"
            private const val MANIFEST_FILENAME = "manifest.json"
            private const val ATTACHMENTS_DIR = "attachments"
            private const val EXPORT_DIR = "migration_export"
        }

        private val json =
            Json {
                prettyPrint = true
                ignoreUnknownKeys = true
            }

        // Cache generation alone is not a backup. Match the SAF copy to the exact export.
        @Volatile
        private var pendingBackup: Pair<Uri, List<String>>? = null

        internal suspend fun recordSavedBackup(source: Uri) {
            val hashes = pendingBackup?.takeIf { it.first == source }?.second ?: return
            try {
                hashes.forEach { settingsRepository.markBackupHandled(it) }
            } catch (error: java.io.IOException) {
                Log.w(TAG, "Could not persist backup reminder state", error)
            }
        }

        /**
         * Export all app data to a migration bundle file.
         *
         * @param onProgress Callback for progress updates (0.0 to 1.0)
         * @param includeAttachments Whether to include file/image attachments in the export
         *                         Password-protected (v3) identities export
         *                         their portable encrypted blob regardless; the
         *                         password never touches the export flow.
         * @return URI to the exported file via FileProvider, or null on failure
         */
        suspend fun exportData(
            password: String,
            onProgress: (Float) -> Unit = {},
            includeAttachments: Boolean = true,
        ): Result<Uri> =
            withContext(Dispatchers.IO) {
                val diagnosticSession = MemoryDiagnostics.operationStarted(MemoryDiagnosticOperation.EXPORT)
                try {
                    Log.i(TAG, "Starting migration export...")
                    onProgress(0.05f)

                    // Collect all data
                    val identities = database.localIdentityDao().getAllIdentitiesSync()
                    Log.d(TAG, "Found ${identities.size} identities to export")
                    onProgress(0.1f)

                    val userData = collectUserData(identities, onProgress)
                    onProgress(0.5f)

                    val identityExports = exportIdentities(identities)
                    onProgress(0.55f)

                    val announceExports = exportAnnounces()
                    onProgress(0.58f)

                    val peerIdentityExports = exportPeerIdentities()
                    onProgress(0.6f)

                    val interfaceExports = exportInterfaces()
                    onProgress(0.62f)

                    val customThemeExports = exportCustomThemes()
                    onProgress(0.64f)

                    val callHistoryExports = exportCallHistory(identities)
                    val callHistoryDeletionExports = exportCallHistoryDeletions()
                    onProgress(0.645f)

                    val settingsExport = exportSettings()
                    onProgress(0.65f)

                    val attachmentRefs = if (includeAttachments) collectAttachments() else emptyList()
                    onProgress(0.7f)

                    val ratchetRefs = collectRatchets()
                    onProgress(0.72f)

                    // Create migration bundle
                    val bundle =
                        MigrationBundle(
                            identities = identityExports,
                            conversations = userData.conversations,
                            messages = userData.messages,
                            threads = userData.threads,
                            contacts = userData.contacts,
                            announces = announceExports,
                            peerIdentities = peerIdentityExports,
                            interfaces = interfaceExports,
                            customThemes = customThemeExports,
                            callHistory = callHistoryExports,
                            callHistoryDeletions = callHistoryDeletionExports,
                            settings = settingsExport,
                            attachmentManifest = attachmentRefs,
                            ratchetFiles = ratchetRefs,
                            keysEncrypted = false,
                        )

                    // Create ZIP file, then encrypt it
                    val exportFile = createExportZip(bundle, attachmentRefs, onProgress)
                    onProgress(0.95f)

                    Log.i(TAG, "Encrypting export file...")
                    MigrationCrypto.encryptFile(exportFile, password)
                    Log.i(TAG, "Export complete: ${exportFile.absolutePath}")
                    onProgress(1.0f)

                    val uri =
                        FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            exportFile,
                        )
                    pendingBackup = uri to identityExports.backedUpHashes()
                    Result.success(uri)
                } catch (e: Exception) {
                    Log.e(TAG, "Export failed", e)
                    Result.failure(e)
                } finally {
                    MemoryDiagnostics.operationFinished(MemoryDiagnosticOperation.EXPORT, diagnosticSession)
                }
            }

        private data class UserData(
            val conversations: List<ConversationExport>,
            val messages: List<MessageExport>,
            val threads: List<ThreadExport>,
            val contacts: List<ContactExport>,
        )

        private suspend fun collectUserData(
            identities: List<network.columba.app.data.db.entity.LocalIdentityEntity>,
            onProgress: (Float) -> Unit,
        ): UserData {
            val allConversations = mutableListOf<ConversationExport>()
            val allMessages = mutableListOf<MessageExport>()
            val allThreads = mutableListOf<ThreadExport>()
            val allContacts = mutableListOf<ContactExport>()

            for ((index, identity) in identities.withIndex()) {
                allConversations.addAll(exportConversationsForIdentity(identity.identityHash))
                allMessages.addAll(exportMessagesForIdentity(identity.identityHash))
                allThreads.addAll(exportThreadsForIdentity(identity.identityHash))
                allContacts.addAll(exportContactsForIdentity(identity.identityHash))

                val progress = 0.1f + (0.4f * (index + 1) / identities.size)
                onProgress(progress)
            }

            Log.d(
                TAG,
                "Collected ${allConversations.size} conversations, " +
                    "${allMessages.size} messages, ${allContacts.size} contacts",
            )
            return UserData(allConversations, allMessages, allThreads, allContacts)
        }

        private suspend fun exportConversationsForIdentity(identityHash: String): List<ConversationExport> =
            database.conversationDao().getAllConversationsList(identityHash).map { conv ->
                ConversationExport(
                    peerHash = conv.peerHash,
                    identityHash = conv.identityHash,
                    peerName = conv.peerName,
                    peerPublicKey = conv.peerPublicKey?.let { Base64.encodeToString(it, Base64.NO_WRAP) },
                    lastMessage = conv.lastMessage,
                    lastMessageTimestamp = conv.lastMessageTimestamp,
                    unreadCount = conv.unreadCount,
                    lastSeenTimestamp = conv.lastSeenTimestamp,
                    lastMessageThreadId = conv.lastMessageThreadId?.let { HexCodec.encode(it) },
                )
            }

        private suspend fun exportMessagesForIdentity(identityHash: String): List<MessageExport> =
            database.messageDao().getAllMessagesForIdentity(identityHash).map { msg ->
                MessageExport(
                    id = msg.id,
                    conversationHash = msg.conversationHash,
                    identityHash = msg.identityHash,
                    content = msg.content,
                    timestamp = msg.timestamp,
                    isFromMe = msg.isFromMe,
                    status = msg.status,
                    isRead = msg.isRead,
                    fieldsJson = msg.fieldsJson,
                    reactionsJson = msg.reactionsJson,
                    threadId = msg.threadId?.let { HexCodec.encode(it) },
                )
            }

        private suspend fun exportThreadsForIdentity(identityHash: String): List<ThreadExport> =
            database.threadDao().getAllThreadsList(identityHash).map { thread ->
                ThreadExport(
                    threadId = HexCodec.encode(thread.threadId),
                    conversationHash = thread.conversationHash,
                    identityHash = thread.identityHash,
                    rootMessageId = thread.rootMessageId,
                    title = thread.title,
                    createdAt = thread.createdAt,
                    lastActivityAt = thread.lastActivityAt,
                    archivedAt = thread.archivedAt,
                )
            }


        private suspend fun exportContactsForIdentity(identityHash: String): List<ContactExport> =
            database.contactDao().getAllContactsSync(identityHash).map { contact ->
                ContactExport(
                    destinationHash = contact.destinationHash,
                    identityHash = contact.identityHash,
                    publicKey = contact.publicKey?.let { Base64.encodeToString(it, Base64.NO_WRAP) },
                    customNickname = contact.customNickname,
                    notes = contact.notes,
                    tags = contact.tags,
                    addedTimestamp = contact.addedTimestamp,
                    addedVia = contact.addedVia,
                    lastInteractionTimestamp = contact.lastInteractionTimestamp,
                    isPinned = contact.isPinned,
                    status = contact.status.name,
                    isMyRelay = contact.isMyRelay,
                )
            }

        private suspend fun exportIdentities(
            identities: List<network.columba.app.data.db.entity.LocalIdentityEntity>,
        ): List<IdentityExport> {
            return identities.map { identity ->
                if (identity.keyEncryptionVersion == IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt()) {
                    // Password-protected (v3): export the portable password
                    // blob AS-IS. The device layer peels without the password,
                    // and the importer re-wraps it locally, so the identity
                    // arrives still password-protected. Never decrypted here.
                    val storedBlob = identity.encryptedKeyData
                    if (storedBlob == null) {
                        Log.w(TAG, "v3 identity ${identity.identityHash} has no stored blob; exporting without key")
                    }
                    IdentityExport(
                        identityHash = identity.identityHash,
                        displayName = identity.displayName,
                        destinationHash = identity.destinationHash,
                        keyData = "",
                        encryptedKeyData = storedBlob?.let {
                            Base64.encodeToString(
                                keyEncryptor.peelToPortableEncrypted(it),
                                Base64.NO_WRAP,
                            )
                        },
                        isKeyEncrypted = true,
                        createdTimestamp = identity.createdTimestamp,
                        lastUsedTimestamp = identity.lastUsedTimestamp,
                        isActive = identity.isActive,
                        iconName = identity.iconName,
                        iconForegroundColor = identity.iconForegroundColor,
                        iconBackgroundColor = identity.iconBackgroundColor,
                        passwordSalt = identity.passwordSalt?.let { Base64.encodeToString(it, Base64.NO_WRAP) },
                        passwordVerificationHash =
                            identity.passwordVerificationHash?.let {
                                Base64.encodeToString(it, Base64.NO_WRAP)
                            },
                    )
                } else {
                    // Unprotected (v0/v1) or legacy v2: decrypt what we can and
                    // export the plaintext key inside the password-encrypted
                    // bundle. v2 blobs whose keys are not cached cannot be
                    // decrypted without their password — they export metadata-
                    // only, with a warning (pre-existing behavior).
                    val plainKeyData = getDecryptedKeyData(identity)
                    if (plainKeyData == null &&
                        identity.keyEncryptionVersion == IdentityKeyEncryptor.VERSION_DEVICE_AND_PASSWORD.toInt()
                    ) {
                        Log.w(
                            TAG,
                            "Password-protected identity ${identity.identityHash} not cached; exporting without " +
                                "key. Change its password to upgrade it to portable storage.",
                        )
                    }
                    IdentityExport(
                        identityHash = identity.identityHash,
                        displayName = identity.displayName,
                        destinationHash = identity.destinationHash,
                        keyData = plainKeyData?.let { Base64.encodeToString(it, Base64.NO_WRAP) }.orEmpty(),
                        encryptedKeyData = null,
                        isKeyEncrypted = false,
                        createdTimestamp = identity.createdTimestamp,
                        lastUsedTimestamp = identity.lastUsedTimestamp,
                        isActive = identity.isActive,
                        iconName = identity.iconName,
                        iconForegroundColor = identity.iconForegroundColor,
                        iconBackgroundColor = identity.iconBackgroundColor,
                    )
                }
            }
        }

        /**
         * Get decrypted key data for an identity.
         * Handles both encrypted (new) and unencrypted (legacy) storage.
         */
        @Suppress("DEPRECATION")
        private suspend fun getDecryptedKeyData(
            identity: network.columba.app.data.db.entity.LocalIdentityEntity,
        ): ByteArray? {
            // Try to get from encrypted storage first
            if (identity.keyEncryptionVersion > 0 && identity.encryptedKeyData != null) {
                return try {
                    keyProvider.getDecryptedKeyData(identity.identityHash).getOrNull()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to decrypt key from encrypted storage", e)
                    null
                }
            }

            // Fall back to legacy unencrypted sources
            return identity.keyData ?: loadIdentityKeyFromFile(identity.filePath)
        }

        private suspend fun exportAnnounces(): List<AnnounceExport> {
            val announces = database.announceDao().getAllAnnouncesSync()
            Log.d(TAG, "Collected ${announces.size} announces")
            return announces.map { announce ->
                AnnounceExport(
                    destinationHash = announce.destinationHash,
                    peerName = announce.peerName,
                    publicKey = Base64.encodeToString(announce.publicKey, Base64.NO_WRAP),
                    appData = announce.appData?.let { Base64.encodeToString(it, Base64.NO_WRAP) },
                    hops = announce.hops,
                    lastSeenTimestamp = announce.lastSeenTimestamp,
                    nodeType = announce.nodeType,
                    receivingInterface = announce.receivingInterface,
                    receivingInterfaceType = announce.receivingInterfaceType,
                    aspect = announce.aspect,
                    isFavorite = announce.isFavorite,
                    favoritedTimestamp = announce.favoritedTimestamp,
                )
            }
        }

        private suspend fun exportPeerIdentities(): List<PeerIdentityExport> {
            val peerIdentities = database.peerIdentityDao().getAllPeerIdentities()
            Log.d(TAG, "Collected ${peerIdentities.size} peer identities")
            return peerIdentities.map { peer ->
                PeerIdentityExport(
                    peerHash = peer.peerHash,
                    publicKey = Base64.encodeToString(peer.publicKey, Base64.NO_WRAP),
                    lastSeenTimestamp = peer.lastSeenTimestamp,
                )
            }
        }

        private suspend fun exportInterfaces(): List<InterfaceExport> {
            val interfaces = interfaceDatabase.interfaceDao().getAllInterfaces().first()
            Log.d(TAG, "Collected ${interfaces.size} interfaces")
            return interfaces.map { iface ->
                InterfaceExport(
                    name = iface.name,
                    type = iface.type,
                    enabled = iface.enabled,
                    configJson = iface.configJson,
                    displayOrder = iface.displayOrder,
                )
            }
        }

        private suspend fun exportCustomThemes(): List<CustomThemeExport> {
            val customThemes = database.customThemeDao().getAllThemes().first()
            Log.d(TAG, "Collected ${customThemes.size} custom themes")
            return customThemes.map { it.toExport() }
        }

        private suspend fun exportCallHistory(
            identities: List<network.columba.app.data.db.entity.LocalIdentityEntity>,
        ): List<CallHistoryExport> {
            val records =
                identities.flatMap { identity ->
                    database.callHistoryDao().getForExport(identity.identityHash)
                }
            Log.d(TAG, "Collected ${records.size} call history records")
            return records.map { record ->
                CallHistoryExport(
                    callAttemptId = record.callAttemptId,
                    localIdentityHash = record.localIdentityHash,
                    remoteIdentityHash = record.remoteIdentityHash,
                    direction = record.direction,
                    peerDisplayNameSnapshot = record.peerDisplayNameSnapshot,
                    codecProfileCode = record.codecProfileCode,
                    attemptedAt = record.attemptedAt,
                    ringingAt = record.ringingAt,
                    connectedAt = record.connectedAt,
                    endedAt = record.endedAt,
                    outcome = record.outcome,
                    inferredEnding = record.inferredEnding,
                    failureReason = record.failureReason,
                )
            }
        }

        private suspend fun exportCallHistoryDeletions(): List<CallHistoryDeletionExport> {
            val deletions = database.callHistoryDeletionDao().getAllForExport()
            Log.d(TAG, "Collected ${deletions.size} call history deletions")
            return deletions.map { deletion ->
                CallHistoryDeletionExport(
                    callAttemptId = deletion.callAttemptId,
                    localIdentityHash = deletion.localIdentityHash,
                    deletedAt = deletion.deletedAt,
                )
            }
        }

        private suspend fun exportSettings(): SettingsExport {
            // Automatic export of all DataStore preferences - includes any future settings automatically
            val allPreferences = settingsRepository.exportAllPreferences()
            Log.d(TAG, "Exported ${allPreferences.size} preference entries")
            return SettingsExport(preferences = allPreferences)
        }

        private fun collectAttachments(): List<AttachmentRef> {
            val attachmentsDir = File(context.filesDir, "attachments")
            val attachmentRefs = mutableListOf<AttachmentRef>()

            if (attachmentsDir.exists()) {
                attachmentsDir.listFiles()?.forEach { messageDir ->
                    if (messageDir.isDirectory) {
                        messageDir.listFiles()?.forEach { fieldFile ->
                            attachmentRefs.add(
                                AttachmentRef(
                                    messageId = messageDir.name,
                                    fieldKey = fieldFile.name,
                                    relativePath = "${messageDir.name}/${fieldFile.name}",
                                    sizeBytes = fieldFile.length(),
                                ),
                            )
                        }
                    }
                }
            }
            Log.d(TAG, "Found ${attachmentRefs.size} attachments to export")
            return attachmentRefs
        }

        private fun collectRatchets(): List<RatchetRef> {
            val reticulumDir = File(context.filesDir, "reticulum")
            val refs = mutableListOf<RatchetRef>()

            // Own ratchets (LXMF delivery destination ratchet private keys)
            val ownRatchetsDir = File(reticulumDir, "lxmf/ratchets")
            if (ownRatchetsDir.exists()) {
                ownRatchetsDir.listFiles()?.filter { it.isFile }?.forEach { file ->
                    try {
                        refs.add(
                            RatchetRef(
                                type = "own",
                                filename = file.name,
                                data = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP),
                            ),
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to read own ratchet file: ${file.name}", e)
                    }
                }
            }

            // Peer ratchets (known ratchet public keys from announces)
            val peerRatchetsDir = File(reticulumDir, "storage/ratchets")
            if (peerRatchetsDir.exists()) {
                peerRatchetsDir.listFiles()?.filter { it.isFile }?.forEach { file ->
                    try {
                        refs.add(
                            RatchetRef(
                                type = "peer",
                                filename = file.name,
                                data = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP),
                            ),
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to read peer ratchet file: ${file.name}", e)
                    }
                }
            }

            Log.d(
                TAG,
                "Found ${refs.size} ratchet files to export " +
                    "(own=${refs.count { it.type == "own" }}, peer=${refs.count { it.type == "peer" }})",
            )
            return refs
        }

        private fun createExportZip(
            bundle: MigrationBundle,
            attachmentRefs: List<AttachmentRef>,
            onProgress: (Float) -> Unit,
        ): File {
            val exportDir = File(context.cacheDir, EXPORT_DIR).also { it.mkdirs() }
            val dateFormat = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US)
            val timestamp = dateFormat.format(Date())
            val exportFile = File(exportDir, "columba_export_$timestamp.columba")

            ZipOutputStream(FileOutputStream(exportFile)).use { zipOut ->
                zipOut.putNextEntry(ZipEntry(MANIFEST_FILENAME))
                // Stream the manifest into the zip entry so the full JSON
                // text is never buffered in memory (COLUMBA-DS).
                json.encodeToStream(MigrationBundle.serializer(), bundle, zipOut)
                zipOut.closeEntry()
                onProgress(0.8f)

                val attachmentsDir = File(context.filesDir, "attachments")
                if (attachmentsDir.exists() && attachmentRefs.isNotEmpty()) {
                    attachmentRefs.forEachIndexed { index, ref ->
                        val sourceFile = File(attachmentsDir, ref.relativePath)
                        if (sourceFile.exists()) {
                            zipOut.putNextEntry(ZipEntry("$ATTACHMENTS_DIR/${ref.relativePath}"))
                            sourceFile.inputStream().use { it.copyTo(zipOut) }
                            zipOut.closeEntry()
                        }
                        val progress = 0.8f + (0.15f * (index + 1) / attachmentRefs.size)
                        onProgress(progress)
                    }
                }
            }
            return exportFile
        }

        /**
         * Load identity key data from a file path.
         */
        private fun loadIdentityKeyFromFile(filePath: String): ByteArray? =
            try {
                val file = File(filePath)
                if (file.exists()) {
                    file.readBytes()
                } else {
                    Log.w(TAG, "Identity file not found: $filePath")
                    null
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load identity key from $filePath", e)
                null
            }

        /**
         * Get a preview of what would be exported.
         */
        suspend fun getExportPreview(): ExportResult =
            withContext(Dispatchers.IO) {
                try {
                    val identities = database.localIdentityDao().getAllIdentitiesSync()
                    var messageCount = 0
                    var contactCount = 0

                    identities.forEach { identity ->
                        messageCount +=
                            database
                                .messageDao()
                                .getAllMessagesForIdentity(identity.identityHash)
                                .size
                        contactCount +=
                            database
                                .contactDao()
                                .getAllContactsSync(identity.identityHash)
                                .size
                    }

                    val announceCount = database.announceDao().getAnnounceCount()
                    val peerIdentityCount = database.peerIdentityDao().getAllPeerIdentities().size
                    val interfaceCount =
                        interfaceDatabase
                            .interfaceDao()
                            .getAllInterfaces()
                            .first()
                            .size
                    val customThemeCount = database.customThemeDao().getThemeCount()
                    val callHistoryCount =
                        identities.sumOf { identity ->
                            database.callHistoryDao().getForExport(identity.identityHash).size
                        }

                    ExportResult.Success(
                        identityCount = identities.size,
                        messageCount = messageCount,
                        contactCount = contactCount,
                        announceCount = announceCount,
                        peerIdentityCount = peerIdentityCount,
                        interfaceCount = interfaceCount,
                        customThemeCount = customThemeCount,
                        callHistoryCount = callHistoryCount,
                    )
                } catch (e: Exception) {
                    ExportResult.Error(UiMessage.Text(R.string.migration_export_preview_failed, listOf(e.message ?: "null")), e)
                }
            }

        /**
         * Clean up old export files from cache.
         */
        fun cleanupExportFiles() {
            try {
                val exportDir = File(context.cacheDir, EXPORT_DIR)
                if (exportDir.exists()) {
                    exportDir.deleteRecursively()
                    Log.d(TAG, "Cleaned up export cache")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to cleanup export files", e)
            }
        }
    }

internal fun List<IdentityExport>.backedUpHashes(): List<String> =
    filter { it.keyData.isNotEmpty() || !it.encryptedKeyData.isNullOrEmpty() }.map { it.identityHash }
