package network.columba.app.migration

import network.columba.app.data.db.entity.CustomThemeEntity
import network.columba.app.viewmodel.UiMessage
import kotlinx.serialization.Serializable
import java.io.File

/**
 * Migration bundle containing all exportable app data.
 * This is the root object serialized to manifest.json in the migration ZIP.
 */
@Serializable
data class MigrationBundle(
    val version: Int = CURRENT_VERSION,
    val exportedAt: Long = System.currentTimeMillis(),
    val identities: List<IdentityExport>,
    val conversations: List<ConversationExport>,
    val messages: List<MessageExport>,
    /** Thread rows (threads-spec §5); empty in bundles from before v9. */
    val threads: List<ThreadExport> = emptyList(),
    val contacts: List<ContactExport>,
    val announces: List<AnnounceExport> = emptyList(),
    val peerIdentities: List<PeerIdentityExport> = emptyList(),
    val interfaces: List<InterfaceExport> = emptyList(),
    val customThemes: List<CustomThemeExport> = emptyList(),
    val callHistory: List<CallHistoryExport> = emptyList(),
    val callHistoryDeletions: List<CallHistoryDeletionExport> = emptyList(),
    val settings: SettingsExport,
    val attachmentManifest: List<AttachmentRef> = emptyList(),
    val ratchetFiles: List<RatchetRef> = emptyList(),
    /** True if identity keys are encrypted with a password (added in v7) */
    val keysEncrypted: Boolean = false,
) {
    companion object {
        const val CURRENT_VERSION = 11

        /** First bundle version whose protected identities carry portable (v3) blobs. */
        const val PORTABLE_KEY_VERSION = 11

        /** First bundle version whose `ConversationExport` carries the preview's thread. */
        const val PREVIEW_THREAD_FIELD_VERSION = 10

        // Minimum version we can import - older files may have incompatible structure
        const val MINIMUM_VERSION = 1
    }
}

/**
 * Exported identity data including the private key for restoration.
 *
 * Key encryption for export:
 * - If export password is provided: keyData is encrypted with PBKDF2-derived key
 * - If no password: keyData is Base64-encoded plaintext (legacy format)
 *
 * Format when encrypted:
 * - encryptedKeyData: [32-byte salt][12-byte IV][encrypted data][16-byte auth tag]
 * - keyData should be empty or null when encryptedKeyData is present
 */
@Serializable
data class IdentityExport(
    val identityHash: String,
    val displayName: String,
    val destinationHash: String,
    /** Base64 encoded 64-byte private key (legacy unencrypted format) */
    val keyData: String,
    /** Base64 encoded password-encrypted key data (new encrypted format) */
    val encryptedKeyData: String? = null,
    /** True if encryptedKeyData is present and requires password to decrypt */
    val isKeyEncrypted: Boolean = false,
    val createdTimestamp: Long,
    val lastUsedTimestamp: Long,
    val isActive: Boolean,
    // Profile icon data (nullable for backward compatibility with older exports)
    val iconName: String? = null,
    val iconForegroundColor: String? = null,
    val iconBackgroundColor: String? = null,
    /**
     * Base64 password-verification material for portable (v3) identities.
     * Carried so the importer can store them and hash-based password
     * verification (which needs no Keystore key) keeps working after an
     * Auto Backup restore. Absent in bundles older than this field.
     */
    val passwordSalt: String? = null,
    val passwordVerificationHash: String? = null,
)

/**
 * Exported conversation metadata.
 */
@Serializable
data class ConversationExport(
    val peerHash: String,
    val identityHash: String,
    val peerName: String,
    /** Base64 encoded public key */
    val peerPublicKey: String?,
    val lastMessage: String,
    val lastMessageTimestamp: Long,
    val unreadCount: Int,
    val lastSeenTimestamp: Long,
    /**
     * Hex of the raw `FIELD_THREAD` (0x08) bytes of the message this preview came
     * from; null means Main. Bundles from before v10 carry no value, and the
     * import recovers the pairing from the preview text there.
     */
    val lastMessageThreadId: String? = null,
)

/**
 * Exported message data.
 */
@Serializable
data class MessageExport(
    val id: String,
    val conversationHash: String,
    val identityHash: String,
    val content: String,
    val timestamp: Long,
    val isFromMe: Boolean,
    val status: String,
    val isRead: Boolean,
    val fieldsJson: String?,
    // DB v2+ — per-target-message reactions aggregation, flat
    // `{emoji: [senderHex, ...]}`. Optional for backwards-compat with
    // older export bundles that still encode reactions under
    // `fieldsJson.field16.reactions`; MigrationImporter routes either
    // shape into the new column.
    val reactionsJson: String? = null,
    /** Hex of the raw `FIELD_THREAD` (0x08) bytes; null = Main (pre-v9 bundles: null). */
    val threadId: String? = null,
)

/**
 * Exported thread row (threads-spec §5). `threadId` is hex of the raw wire
 * bytes; `rootMessageId` is a soft reference (same caveat as ThreadEntity).
 */
@Serializable
data class ThreadExport(
    val threadId: String,
    val conversationHash: String,
    val identityHash: String,
    val rootMessageId: String? = null,
    val title: String? = null,
    val createdAt: Long,
    val lastActivityAt: Long,
    val archivedAt: Long? = null,
)

/**
 * Exported contact data.
 */
@Serializable
data class ContactExport(
    val destinationHash: String,
    val identityHash: String,
    /** Base64 encoded public key (nullable for pending contacts) */
    val publicKey: String?,
    val customNickname: String?,
    val notes: String?,
    val tags: String?,
    val addedTimestamp: Long,
    val addedVia: String,
    val lastInteractionTimestamp: Long,
    val isPinned: Boolean,
    /** Contact status: ACTIVE, PENDING_IDENTITY, or UNRESOLVED (nullable for backward compatibility) */
    val status: String? = null,
    /** Whether this contact is the user's selected propagation node relay (nullable for backward compatibility) */
    val isMyRelay: Boolean? = null,
)

/**
 * Exported announce data for known peers.
 */
@Serializable
data class AnnounceExport(
    val destinationHash: String,
    val peerName: String,
    /** Base64 encoded 64-byte public key */
    val publicKey: String,
    /** Base64 encoded */
    val appData: String?,
    val hops: Int,
    val lastSeenTimestamp: Long,
    val nodeType: String,
    val receivingInterface: String?,
    val receivingInterfaceType: String? = null,
    val aspect: String?,
    val isFavorite: Boolean,
    val favoritedTimestamp: Long?,
)

/**
 * Exported peer identity data for identity restoration.
 * Peer identities store public keys indexed by identity hash (SHA256 of public key).
 */
@Serializable
data class PeerIdentityExport(
    /** Identity hash (SHA256 of public key) */
    val peerHash: String,
    /** Base64 encoded public key */
    val publicKey: String,
    val lastSeenTimestamp: Long,
)

/**
 * Exported interface configuration.
 */
@Serializable
data class InterfaceExport(
    val name: String,
    val type: String,
    val enabled: Boolean,
    val configJson: String,
    val displayOrder: Int,
)

/**
 * Exported custom theme data.
 */
@Serializable
data class CustomThemeExport(
    val originalId: Long,
    val name: String,
    val description: String,
    val baseTheme: String?,
    val seedPrimary: Int,
    val seedSecondary: Int,
    val seedTertiary: Int,
    val createdTimestamp: Long,
    val modifiedTimestamp: Long,
    // Light mode colors
    val lightPrimary: Int,
    val lightOnPrimary: Int,
    val lightPrimaryContainer: Int,
    val lightOnPrimaryContainer: Int,
    val lightSecondary: Int,
    val lightOnSecondary: Int,
    val lightSecondaryContainer: Int,
    val lightOnSecondaryContainer: Int,
    val lightTertiary: Int,
    val lightOnTertiary: Int,
    val lightTertiaryContainer: Int,
    val lightOnTertiaryContainer: Int,
    val lightError: Int,
    val lightOnError: Int,
    val lightErrorContainer: Int,
    val lightOnErrorContainer: Int,
    val lightBackground: Int,
    val lightOnBackground: Int,
    val lightSurface: Int,
    val lightOnSurface: Int,
    val lightSurfaceVariant: Int,
    val lightOnSurfaceVariant: Int,
    val lightOutline: Int,
    val lightOutlineVariant: Int,
    // Dark mode colors
    val darkPrimary: Int,
    val darkOnPrimary: Int,
    val darkPrimaryContainer: Int,
    val darkOnPrimaryContainer: Int,
    val darkSecondary: Int,
    val darkOnSecondary: Int,
    val darkSecondaryContainer: Int,
    val darkOnSecondaryContainer: Int,
    val darkTertiary: Int,
    val darkOnTertiary: Int,
    val darkTertiaryContainer: Int,
    val darkOnTertiaryContainer: Int,
    val darkError: Int,
    val darkOnError: Int,
    val darkErrorContainer: Int,
    val darkOnErrorContainer: Int,
    val darkBackground: Int,
    val darkOnBackground: Int,
    val darkSurface: Int,
    val darkOnSurface: Int,
    val darkSurfaceVariant: Int,
    val darkOnSurfaceVariant: Int,
    val darkOutline: Int,
    val darkOutlineVariant: Int,
)

/** Call evidence. Service-process ownership is intentionally not transferable. */
@Serializable
data class CallHistoryExport(
    val callAttemptId: String,
    val localIdentityHash: String,
    val remoteIdentityHash: String,
    val direction: String,
    val peerDisplayNameSnapshot: String?,
    val codecProfileCode: Int?,
    val attemptedAt: Long,
    val ringingAt: Long?,
    val connectedAt: Long?,
    val endedAt: Long?,
    val outcome: String?,
    val inferredEnding: Boolean,
    val failureReason: String?,
)

/** Minimal authority preventing a deleted call from being recreated by a later import. */
@Serializable
data class CallHistoryDeletionExport(
    val callAttemptId: String,
    val localIdentityHash: String,
    val deletedAt: Long,
)

/**
 * A single preference entry for serialization.
 * Stores the key name, type identifier, and string-encoded value.
 */
@Serializable
data class PreferenceEntry(
    val key: String,
    /** "boolean", "int", "long", "float", "string", "string_set" */
    val type: String,
    /** String representation of the value */
    val value: String,
)

/**
 * Exported user settings.
 * Uses automatic DataStore export - all preferences are captured automatically.
 * New settings added to SettingsRepository will be included without code changes.
 * Unknown preferences are safely ignored during import for backward/forward compatibility.
 */
@Serializable
data class SettingsExport(
    val preferences: List<PreferenceEntry> = emptyList(),
    // Legacy fields for backward compatibility with v6 exports (will be deprecated)
    @Deprecated("Use preferences list instead")
    val notificationsEnabled: Boolean? = null,
    @Deprecated("Use preferences list instead")
    val notificationReceivedMessage: Boolean? = null,
    @Deprecated("Use preferences list instead")
    val notificationReceivedMessageFavorite: Boolean? = null,
    @Deprecated("Use preferences list instead")
    val notificationHeardAnnounce: Boolean? = null,
    @Deprecated("Use preferences list instead")
    val notificationBleConnected: Boolean? = null,
    @Deprecated("Use preferences list instead")
    val notificationBleDisconnected: Boolean? = null,
    @Deprecated("Use preferences list instead")
    val hasRequestedNotificationPermission: Boolean? = null,
    @Deprecated("Use preferences list instead")
    val autoAnnounceEnabled: Boolean? = null,
    @Deprecated("Use preferences list instead")
    val autoAnnounceIntervalMinutes: Int? = null,
    @Deprecated("Use preferences list instead")
    val autoAnnounceIntervalHours: Int? = null,
    @Deprecated("Use preferences list instead")
    val lastAutoAnnounceTime: Long? = null,
    @Deprecated("Use preferences list instead")
    val themePreference: String? = null,
    @Deprecated("Use preferences list instead")
    val preferOwnInstance: Boolean? = null,
    @Deprecated("Use preferences list instead")
    val rpcKey: String? = null,
    @Deprecated("Use preferences list instead")
    val defaultDeliveryMethod: String? = null,
    @Deprecated("Use preferences list instead")
    val tryPropagationOnFail: Boolean? = null,
    @Deprecated("Use preferences list instead")
    val manualPropagationNode: String? = null,
    @Deprecated("Use preferences list instead")
    val lastPropagationNode: String? = null,
    @Deprecated("Use preferences list instead")
    val autoSelectPropagationNode: Boolean? = null,
    @Deprecated("Use preferences list instead")
    val autoRetrieveEnabled: Boolean? = null,
    @Deprecated("Use preferences list instead")
    val retrievalIntervalSeconds: Int? = null,
    @Deprecated("Use preferences list instead")
    val lastSyncTimestamp: Long? = null,
    @Deprecated("Use preferences list instead")
    val transportNodeEnabled: Boolean? = null,
    @Deprecated("Use preferences list instead")
    val locationSharingEnabled: Boolean? = null,
    @Deprecated("Use preferences list instead")
    val defaultSharingDuration: String? = null,
    @Deprecated("Use preferences list instead")
    val locationPrecisionRadius: Int? = null,
)

/**
 * Reference to an attachment file in the migration archive.
 */
@Serializable
data class AttachmentRef(
    val messageId: String,
    val fieldKey: String,
    /** Path within attachments/ in the ZIP */
    val relativePath: String,
    val sizeBytes: Long,
)

/**
 * Reference to a ratchet key file for migration.
 * Ratchets provide forward secrecy — without them, messages encrypted with
 * ephemeral X25519 keys become permanently undecryptable after reinstall.
 */
@Serializable
data class RatchetRef(
    /** "own" for LXMF delivery destination ratchet keys, "peer" for learned peer ratchet public keys */
    val type: String,
    /** Filename (hex destination hash, possibly with .ratchets extension) */
    val filename: String,
    /** Base64-encoded file contents */
    val data: String,
)

/**
 * Result of an export operation.
 */
sealed class ExportResult {
    data class Success(
        val identityCount: Int,
        val messageCount: Int,
        val contactCount: Int,
        val announceCount: Int,
        val peerIdentityCount: Int,
        val interfaceCount: Int,
        val customThemeCount: Int,
        val callHistoryCount: Int = 0,
    ) : ExportResult()

    data class Error(
        val message: UiMessage,
        val cause: Throwable? = null,
    ) : ExportResult()
}

/**
 * Result of an import operation.
 */
sealed class ImportResult {
    data class Success(
        val identitiesImported: Int,
        val messagesImported: Int,
        val contactsImported: Int,
        val announcesImported: Int,
        val peerIdentitiesImported: Int,
        val interfacesImported: Int,
        val customThemesImported: Int,
        val callHistoryImported: Int = 0,
        val callHistoryConflictsSkipped: Int = 0,
    ) : ImportResult()

    data class Error(
        val message: UiMessage,
        val cause: Throwable? = null,
    ) : ImportResult()
}

/**
 * Thrown when a migration failure has a localized user-facing message. The
 * ViewModel maps [uiMessage] straight into the error state instead of
 * wrapping the raw exception text, so the render site resolves the resource.
 */
class MigrationLocalizedException(
    val uiMessage: UiMessage,
    cause: Throwable? = null,
) : Exception(cause)

/**
 * Preview of migration data before import.
 */
data class MigrationPreview(
    val version: Int,
    val exportedAt: Long,
    val identityCount: Int,
    val conversationCount: Int,
    val messageCount: Int,
    val contactCount: Int,
    val announceCount: Int,
    val peerIdentityCount: Int,
    val interfaceCount: Int,
    val customThemeCount: Int,
    val callHistoryCount: Int = 0,
    val identityNames: List<String>,
)

/**
 * Result of previewing a migration file, including the local copy of the
 * bundle so the import can re-stream it without redundant key derivation
 * or re-copying from the content resolver.
 */
class PreviewWithData(
    val preview: MigrationPreview,
    val file: File,
)

/**
 * Convert a CustomThemeEntity to CustomThemeExport for migration.
 */
fun CustomThemeEntity.toExport(): CustomThemeExport =
    CustomThemeExport(
        originalId = id,
        name = name,
        description = description,
        baseTheme = baseTheme,
        seedPrimary = seedPrimary,
        seedSecondary = seedSecondary,
        seedTertiary = seedTertiary,
        createdTimestamp = createdTimestamp,
        modifiedTimestamp = modifiedTimestamp,
        lightPrimary = lightPrimary,
        lightOnPrimary = lightOnPrimary,
        lightPrimaryContainer = lightPrimaryContainer,
        lightOnPrimaryContainer = lightOnPrimaryContainer,
        lightSecondary = lightSecondary,
        lightOnSecondary = lightOnSecondary,
        lightSecondaryContainer = lightSecondaryContainer,
        lightOnSecondaryContainer = lightOnSecondaryContainer,
        lightTertiary = lightTertiary,
        lightOnTertiary = lightOnTertiary,
        lightTertiaryContainer = lightTertiaryContainer,
        lightOnTertiaryContainer = lightOnTertiaryContainer,
        lightError = lightError,
        lightOnError = lightOnError,
        lightErrorContainer = lightErrorContainer,
        lightOnErrorContainer = lightOnErrorContainer,
        lightBackground = lightBackground,
        lightOnBackground = lightOnBackground,
        lightSurface = lightSurface,
        lightOnSurface = lightOnSurface,
        lightSurfaceVariant = lightSurfaceVariant,
        lightOnSurfaceVariant = lightOnSurfaceVariant,
        lightOutline = lightOutline,
        lightOutlineVariant = lightOutlineVariant,
        darkPrimary = darkPrimary,
        darkOnPrimary = darkOnPrimary,
        darkPrimaryContainer = darkPrimaryContainer,
        darkOnPrimaryContainer = darkOnPrimaryContainer,
        darkSecondary = darkSecondary,
        darkOnSecondary = darkOnSecondary,
        darkSecondaryContainer = darkSecondaryContainer,
        darkOnSecondaryContainer = darkOnSecondaryContainer,
        darkTertiary = darkTertiary,
        darkOnTertiary = darkOnTertiary,
        darkTertiaryContainer = darkTertiaryContainer,
        darkOnTertiaryContainer = darkOnTertiaryContainer,
        darkError = darkError,
        darkOnError = darkOnError,
        darkErrorContainer = darkErrorContainer,
        darkOnErrorContainer = darkOnErrorContainer,
        darkBackground = darkBackground,
        darkOnBackground = darkOnBackground,
        darkSurface = darkSurface,
        darkOnSurface = darkOnSurface,
        darkSurfaceVariant = darkSurfaceVariant,
        darkOnSurfaceVariant = darkOnSurfaceVariant,
        darkOutline = darkOutline,
        darkOutlineVariant = darkOutlineVariant,
    )

/**
 * Convert a CustomThemeExport to CustomThemeEntity for import.
 */
fun CustomThemeExport.toEntity(): CustomThemeEntity =
    CustomThemeEntity(
        // New entity, will be auto-generated
        id = 0,
        name = name,
        description = description,
        baseTheme = baseTheme,
        seedPrimary = seedPrimary,
        seedSecondary = seedSecondary,
        seedTertiary = seedTertiary,
        createdTimestamp = createdTimestamp,
        modifiedTimestamp = modifiedTimestamp,
        lightPrimary = lightPrimary,
        lightOnPrimary = lightOnPrimary,
        lightPrimaryContainer = lightPrimaryContainer,
        lightOnPrimaryContainer = lightOnPrimaryContainer,
        lightSecondary = lightSecondary,
        lightOnSecondary = lightOnSecondary,
        lightSecondaryContainer = lightSecondaryContainer,
        lightOnSecondaryContainer = lightOnSecondaryContainer,
        lightTertiary = lightTertiary,
        lightOnTertiary = lightOnTertiary,
        lightTertiaryContainer = lightTertiaryContainer,
        lightOnTertiaryContainer = lightOnTertiaryContainer,
        lightError = lightError,
        lightOnError = lightOnError,
        lightErrorContainer = lightErrorContainer,
        lightOnErrorContainer = lightOnErrorContainer,
        lightBackground = lightBackground,
        lightOnBackground = lightOnBackground,
        lightSurface = lightSurface,
        lightOnSurface = lightOnSurface,
        lightSurfaceVariant = lightSurfaceVariant,
        lightOnSurfaceVariant = lightOnSurfaceVariant,
        lightOutline = lightOutline,
        lightOutlineVariant = lightOutlineVariant,
        darkPrimary = darkPrimary,
        darkOnPrimary = darkOnPrimary,
        darkPrimaryContainer = darkPrimaryContainer,
        darkOnPrimaryContainer = darkOnPrimaryContainer,
        darkSecondary = darkSecondary,
        darkOnSecondary = darkOnSecondary,
        darkSecondaryContainer = darkSecondaryContainer,
        darkOnSecondaryContainer = darkOnSecondaryContainer,
        darkTertiary = darkTertiary,
        darkOnTertiary = darkOnTertiary,
        darkTertiaryContainer = darkTertiaryContainer,
        darkOnTertiaryContainer = darkOnTertiaryContainer,
        darkError = darkError,
        darkOnError = darkOnError,
        darkErrorContainer = darkErrorContainer,
        darkOnErrorContainer = darkOnErrorContainer,
        darkBackground = darkBackground,
        darkOnBackground = darkOnBackground,
        darkSurface = darkSurface,
        darkOnSurface = darkOnSurface,
        darkSurfaceVariant = darkSurfaceVariant,
        darkOnSurfaceVariant = darkOnSurfaceVariant,
        darkOutline = darkOutline,
        darkOutlineVariant = darkOutlineVariant,
    )
